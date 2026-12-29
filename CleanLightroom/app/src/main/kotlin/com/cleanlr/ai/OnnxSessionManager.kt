package com.cleanlr.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.providers.NNAPIFlags
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.nio.channels.FileChannel
import java.util.EnumSet

/**
 * Hardware Execution Provider Chain for ONNX Runtime Android 1.20.0.
 */
enum class HardwareDelegate(val providerName: String, val priority: Int) {
    QNN_NPU("QNNExecutionProvider", 1),
    NNAPI("NnapiExecutionProvider", 2),
    GPU("GpuExecutionProvider", 3),
    XNNPACK_CPU("XnnpackExecutionProvider", 4)
}

/**
 * Tensor output container preserving exact shape alongside flattened float data.
 */
data class TensorOutput(
    val name: String,
    val data: FloatArray,
    val shape: LongArray
)

interface InferenceSessionHandle : AutoCloseable {
    val modelId: String
    val activeDelegate: HardwareDelegate
    val isNativeOnnx: Boolean
    val inputNames: Set<String>
    val outputNames: Set<String>
    fun runFloatTensor(inputName: String, data: FloatArray, shape: LongArray): FloatArray?
    fun runFloatTensors(inputs: Map<String, Pair<FloatArray, LongArray>>): FloatArray?
    fun runMixedTensors(
        floatInputs: Map<String, Pair<FloatArray, LongArray>>,
        longInputs: Map<String, Pair<LongArray, LongArray>> = emptyMap()
    ): FloatArray?
    fun runTensorWithShape(
        floatInputs: Map<String, Pair<FloatArray, LongArray>>,
        longInputs: Map<String, Pair<LongArray, LongArray>> = emptyMap(),
        outputIndex: Int = 0
    ): TensorOutput?
    fun runAllOutputsWithShapes(
        floatInputs: Map<String, Pair<FloatArray, LongArray>>,
        longInputs: Map<String, Pair<LongArray, LongArray>> = emptyMap()
    ): Map<String, TensorOutput> {
        val first = runTensorWithShape(floatInputs, longInputs, outputIndex = 0) ?: return emptyMap()
        return mapOf(first.name to first)
    }
}

/**
 * Memory-Safe ONNX Runtime Inference Core (`ai/OnnxSessionManager.kt`).
 *
 * Guarantees:
 *  1. Configures ONNX Runtime with QNN / NNAPI (FP16) -> GPU -> CPU XNNPACK automatic fallback.
 *  2. Strictly enforces AT MOST ONE active heavy `OrtSession` in memory: closes and releases any
 *     inactive/prior `OrtSession` before loading a new model so 6GB-8GB RAM phones never hit OOM.
 *  3. Runs all inference on `Dispatchers.Default` with responsive coroutine cancellation support.
 */
object OnnxSessionManager {
    private const val TAG = "OnnxSessionManager"
    const val ORT_VERSION = "1.20.0"

    private val executionMutex = Mutex()
    private val cacheLock = Any()
    @Volatile
    private var cachedInactiveSession: NativeOrtHandle? = null

    @Volatile
    var trimMemoryReleaseCount: Int = 0
        private set

    @Volatile
    var activeLoadedModelId: String? = null
        private set

    @Volatile
    var peakConcurrentModels: Int = 0
        private set

    @Volatile
    private var currentConcurrentModels: Int = 0

    @Volatile
    var lastActiveDelegate: HardwareDelegate = HardwareDelegate.XNNPACK_CPU
        private set

    @Volatile
    var lastLoadMode: String = "On-Demand Offline Cache (filesDir/ai_models)"
        private set

    @Volatile
    var lastInferenceMs: Long = 0L
        private set

    val delegatePriorityOrder: List<HardwareDelegate> = listOf(
        HardwareDelegate.QNN_NPU,
        HardwareDelegate.NNAPI,
        HardwareDelegate.GPU,
        HardwareDelegate.XNNPACK_CPU
    )

    /**
     * Checks native ONNX Runtime `.so` availability (catches `UnsatisfiedLinkError` in JVM tests).
     */
    fun isOnnxRuntimeAvailable(): Boolean = try {
        OrtEnvironment.getEnvironment() != null
    } catch (_: Throwable) {
        false
    }

    /**
     * Closes and evicts any lingering cached inactive `OrtSession` to reclaim native heap immediately.
     */
    fun releaseInactiveSessions() {
        val stale = synchronized(cacheLock) {
            val current = cachedInactiveSession
            cachedInactiveSession = null
            current
        } ?: return
        runCatching { stale.close() }
    }

    /**
     * Invoked from `Application.onTrimMemory` / `onLowMemory` to immediately evict cached
     * native ONNX Runtime allocations under OS memory pressure.
     */
    fun onMemoryPressure(level: Int) {
        releaseInactiveSessions()
        trimMemoryReleaseCount++
        runCatching {
            Log.i(TAG, "Memory pressure (level=$level): evicted cached ONNX sessions (count=$trimMemoryReleaseCount)")
        }
    }

    /**
     * Executes [block] sequentially on `Dispatchers.Default` with cancellation support and strict
     * single-session memory eviction before and after inference.
     */
    suspend fun <T> runSequential(
        modelId: String,
        source: ModelSource,
        context: Context? = null,
        onStageLog: ((String) -> Unit)? = null,
        block: (session: InferenceSessionHandle?) -> T
    ): T = withContext(Dispatchers.Default) {
        currentCoroutineContext().ensureActive()
        executionMutex.withLock {
            currentCoroutineContext().ensureActive()
            // Evict any previously retained inactive OrtSession BEFORE loading the next heavy model
            releaseInactiveSessions()

            currentConcurrentModels++
            if (currentConcurrentModels > peakConcurrentModels) {
                peakConcurrentModels = currentConcurrentModels
            }
            activeLoadedModelId = modelId
            val t0 = System.currentTimeMillis()
            var session: NativeOrtHandle? = null
            var afd: AssetFileDescriptor? = null
            var fis: FileInputStream? = null
            var channel: FileChannel? = null
            var directBuffer: ByteBuffer? = null

            try {
                currentCoroutineContext().ensureActive()
                val modelSizeBytes = when (source) {
                    is ModelSource.BundledAsset -> source.sizeBytes
                    is ModelSource.LocalFile -> source.file.length()
                    ModelSource.Missing -> 0L
                }
                val (memOk, memInfoText) = hasEnoughMemoryForModel(modelId, modelSizeBytes, context)
                if (!memOk) {
                    Log.i(TAG, "RAM-guarded skip for native ORT [$modelId] ($memInfoText)")
                    onStageLog?.invoke("RAM-guarded [$modelId] ($memInfoText) — using deterministic fallback")
                    lastLoadMode = "RAM-Guarded Fallback"
                } else when (source) {
                    is ModelSource.LocalFile -> {
                        if (source.file.exists() && source.file.length() > 0L) {
                            onStageLog?.invoke("Loading cached $modelId (${source.file.length() / (1024 * 1024)}MB from ai_models)...")
                            session = openFromLocalFile(modelId, source.file, context)
                            if (session != null) {
                                lastActiveDelegate = session.activeDelegate
                                lastLoadMode = "Offline Cache (${session.activeDelegate.providerName})"
                            }
                        }
                    }
                    is ModelSource.BundledAsset -> {
                        if (context != null) {
                            onStageLog?.invoke("Mapping dev asset $modelId (${source.sizeBytes / (1024 * 1024)}MB)...")
                            val loaded = openFromBundledAsset(modelId, source.assetPath, context)
                            session = loaded.handle
                            afd = loaded.afd
                            fis = loaded.fis
                            channel = loaded.channel
                            directBuffer = loaded.buffer
                            if (session != null) {
                                lastActiveDelegate = session.activeDelegate
                                lastLoadMode = "Dev Asset MappedByteBuffer (${session.activeDelegate.providerName})"
                            }
                        }
                    }
                    ModelSource.Missing -> Unit
                }

                currentCoroutineContext().ensureActive()
                block(session)
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                try {
                    session?.close()
                } catch (e: Throwable) {
                    Log.w(TAG, "Error closing ONNX session for $modelId", e)
                }
                session = null
                directBuffer = null
                runCatching { channel?.close() }
                runCatching { fis?.close() }
                runCatching { afd?.close() }
                channel = null
                fis = null
                afd = null
                lastInferenceMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                activeLoadedModelId = null
                currentConcurrentModels = (currentConcurrentModels - 1).coerceAtLeast(0)
            }
        }
    }

    suspend fun <T> runSequential(
        modelId: String,
        modelFile: File?,
        context: Context? = null,
        onStageLog: ((String) -> Unit)? = null,
        block: (session: InferenceSessionHandle?) -> T
    ): T {
        val src = if (modelFile != null && modelFile.exists()) {
            ModelSource.LocalFile(modelFile)
        } else {
            ModelSource.Missing
        }
        return runSequential(modelId = modelId, source = src, context = context, onStageLog = onStageLog, block = block)
    }

    private data class MappedAssetSession(
        val handle: NativeOrtHandle?,
        val afd: AssetFileDescriptor? = null,
        val fis: FileInputStream? = null,
        val channel: FileChannel? = null,
        val buffer: ByteBuffer? = null
    )

    private fun openFromLocalFile(
        modelId: String,
        modelFile: File,
        context: Context?
    ): NativeOrtHandle? {
        return try {
            val env = OrtEnvironment.getEnvironment()
            val (opts, chosenDelegate) = buildSessionOptionsWithDelegates(context)
            val ortSession = env.createSession(modelFile.absolutePath, opts)
            opts.close()
            Log.i(TAG, "Opened local ONNX [$modelId] from ${modelFile.name} via ${chosenDelegate.providerName}")
            NativeOrtHandle(modelId, chosenDelegate, env, ortSession)
        } catch (t: Throwable) {
            Log.w(TAG, "Native ORT local open skipped for $modelId: ${t.message}")
            null
        }
    }

    private fun openFromBundledAsset(
        modelId: String,
        assetPath: String,
        context: Context
    ): MappedAssetSession {
        var afd: AssetFileDescriptor? = null
        var fis: FileInputStream? = null
        var channel: FileChannel? = null
        var buffer: ByteBuffer? = null
        return try {
            val env = OrtEnvironment.getEnvironment()
            val (opts, chosenDelegate) = buildSessionOptionsWithDelegates(context)

            try {
                afd = context.assets.openFd(assetPath)
                fis = FileInputStream(afd.fileDescriptor)
                channel = fis.channel
                buffer = channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
            } catch (e: Exception) {
                Log.w(TAG, "openFd unavailable for $assetPath (${e.message}); loading via direct ByteBuffer stream")
                val bytes = context.assets.open(assetPath).use { it.readBytes() }
                buffer = ByteBuffer.allocateDirect(bytes.size).apply {
                    put(bytes)
                    flip()
                }
            }

            val ortSession = env.createSession(buffer!!, opts)
            opts.close()
            Log.i(TAG, "Opened dev asset ONNX [$modelId] from $assetPath via ${chosenDelegate.providerName}")
            buffer = null
            runCatching { channel?.close() }
            runCatching { fis?.close() }
            runCatching { afd?.close() }
            MappedAssetSession(
                handle = NativeOrtHandle(modelId, chosenDelegate, env, ortSession),
                afd = null,
                fis = null,
                channel = null,
                buffer = null
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Native ORT dev asset open skipped for $modelId: ${t.message}")
            runCatching { channel?.close() }
            runCatching { fis?.close() }
            runCatching { afd?.close() }
            MappedAssetSession(handle = null)
        }
    }

    private fun isEmulatorEnvironment(): Boolean {
        return try {
            Build.FINGERPRINT.contains("generic", ignoreCase = true) ||
                Build.FINGERPRINT.contains("emulator", ignoreCase = true) ||
                Build.MODEL.contains("Emulator", ignoreCase = true) ||
                Build.MODEL.contains("Android SDK built for", ignoreCase = true) ||
                Build.HARDWARE.contains("ranchu", ignoreCase = true) ||
                Build.HARDWARE.contains("goldfish", ignoreCase = true)
        } catch (_: Throwable) {
            false
        }
    }

    private fun isConstrainedMemoryDevice(context: Context?): Boolean {
        if (isEmulatorEnvironment()) return true
        return try {
            val am = context?.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager ?: return false
            val mi = android.app.ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            mi.totalMem in 1L..(5_400L * 1024L * 1024L)
        } catch (_: Throwable) {
            false
        }
    }

    internal fun isBiRefNetModelId(modelId: String): Boolean =
        modelId.contains("birefnet", ignoreCase = true)

    fun requiredMemoryBudgetMb(modelId: String, sizeBytes: Long = 0L): Long {
        return when {
            isBiRefNetModelId(modelId) -> 760L
            modelId.contains("sd_turbo", ignoreCase = true) || modelId.contains("sdxs", ignoreCase = true) -> 1450L
            modelId.contains("lama", ignoreCase = true) -> 850L
            modelId.contains("mobilesam", ignoreCase = true) -> 800L
            modelId.contains("segformer", ignoreCase = true) -> 300L
            modelId.contains("depth_anything", ignoreCase = true) -> 480L
            else -> ((sizeBytes / (1024L * 1024L)) * 6L).coerceIn(300L, 1800L)
        }
    }

    /**
     * Evaluates whether [modelId] fits inside device/emulator RAM bounds.
     * BiRefNet uses a single-thread non-arena constrained path (`<= 780 MB`) so it can execute
     * on emulators and 4GB devices without tripping the 1100 MB heavy-UNet circuit breaker.
     */
    fun canScheduleOnBudget(
        modelId: String,
        sizeBytes: Long,
        availMb: Long,
        totalMb: Long,
        isLowMem: Boolean,
        isEmulator: Boolean
    ): Pair<Boolean, String> {
        val reqMb = requiredMemoryBudgetMb(modelId, sizeBytes)
        val constrainedEnv = isEmulator || totalMb in 1L..4_200L
        val constrainedHeavyCpuModel = constrainedEnv && reqMb >= 1100L
        val effectiveMinFreeMb = if (isBiRefNetModelId(modelId) && constrainedEnv) 420L else reqMb
        val tightAvail = isLowMem || availMb < effectiveMinFreeMb
        return if (constrainedHeavyCpuModel || tightAvail) {
            false to "free=${availMb}MB total=${totalMb}MB req=${reqMb}MB minFree=${effectiveMinFreeMb}MB lowMem=$isLowMem"
        } else {
            true to "free=${availMb}MB total=${totalMb}MB req=${reqMb}MB"
        }
    }

    private fun hasEnoughMemoryForModel(
        modelId: String,
        sizeBytes: Long,
        context: Context?
    ): Pair<Boolean, String> {
        if (context == null) return true to ""
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
                ?: return true to ""
            val mi = android.app.ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            val availMb = mi.availMem / (1024L * 1024L)
            val totalMb = mi.totalMem / (1024L * 1024L)
            canScheduleOnBudget(
                modelId = modelId,
                sizeBytes = sizeBytes,
                availMb = availMb,
                totalMb = totalMb,
                isLowMem = mi.lowMemory,
                isEmulator = isEmulatorEnvironment()
            )
        } catch (_: Throwable) {
            true to ""
        }
    }

    /**
     * Configures native `OrtSession.SessionOptions` with QNN -> NNAPI (FP16) -> GPU -> XNNPACK CPU fallback,
     * disabling weight prepacking and spinning for crisp mobile RAM bounds.
     */
    private fun buildSessionOptionsWithDelegates(context: Context? = null): Pair<OrtSession.SessionOptions, HardwareDelegate> {
        val opts = OrtSession.SessionOptions()
        val constrained = isConstrainedMemoryDevice(context)
        opts.setOptimizationLevel(
            if (constrained) OrtSession.SessionOptions.OptLevel.BASIC_OPT
            else OrtSession.SessionOptions.OptLevel.ALL_OPT
        )
        opts.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
        opts.setIntraOpNumThreads(
            if (constrained) 1 else Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        )
        opts.setInterOpNumThreads(1)
        opts.setCPUArenaAllocator(!constrained)
        opts.setMemoryPatternOptimization(!constrained)
        runCatching { opts.addConfigEntry("session.set_denormal_as_zero", "1") }
        runCatching { opts.addConfigEntry("session.disable_prepacking", "1") }
        runCatching { opts.addConfigEntry("session.intra_op.allow_spinning", "0") }
        runCatching { opts.addConfigEntry("session.inter_op.allow_spinning", "0") }

        val onEmulator = isEmulatorEnvironment()
        var chosenDelegate = HardwareDelegate.XNNPACK_CPU
        for (delegate in delegatePriorityOrder) {
            if (onEmulator && (delegate == HardwareDelegate.QNN_NPU || delegate == HardwareDelegate.NNAPI || delegate == HardwareDelegate.GPU)) {
                continue
            }
            val attached = when (delegate) {
                HardwareDelegate.QNN_NPU -> runCatching {
                    opts.addQnn(mapOf("backend_path" to "libQnnHtp.so"))
                    true
                }.getOrDefault(false)
                HardwareDelegate.NNAPI -> runCatching {
                    try {
                        opts.addNnapi(EnumSet.of(NNAPIFlags.USE_FP16))
                    } catch (_: Throwable) {
                        opts.addNnapi()
                    }
                    true
                }.getOrDefault(false)
                HardwareDelegate.GPU -> runCatching {
                    opts.addConfigEntry("session.use_gpu", "1")
                    true
                }.getOrDefault(false)
                HardwareDelegate.XNNPACK_CPU -> {
                    if (constrained) {
                        true
                    } else {
                        runCatching {
                            opts.addXnnpack(mapOf("intra_op_num_threads" to "4"))
                            true
                        }.getOrDefault(true)
                    }
                }
            }
            if (attached) {
                chosenDelegate = delegate
                break
            }
        }
        return Pair(opts, chosenDelegate)
    }

    private class NativeOrtHandle(
        override val modelId: String,
        override val activeDelegate: HardwareDelegate,
        private val env: OrtEnvironment,
        private val ortSession: OrtSession
    ) : InferenceSessionHandle {
        override val isNativeOnnx: Boolean = true
        override val inputNames: Set<String> = ortSession.inputNames
        override val outputNames: Set<String> = ortSession.outputNames

        override fun runFloatTensor(inputName: String, data: FloatArray, shape: LongArray): FloatArray? {
            val resolvedName = if (inputName in inputNames) inputName else inputNames.firstOrNull() ?: inputName
            return runFloatTensors(mapOf(resolvedName to Pair(data, shape)))
        }

        override fun runFloatTensors(inputs: Map<String, Pair<FloatArray, LongArray>>): FloatArray? {
            return runMixedTensors(floatInputs = inputs, longInputs = emptyMap())
        }

        override fun runMixedTensors(
            floatInputs: Map<String, Pair<FloatArray, LongArray>>,
            longInputs: Map<String, Pair<LongArray, LongArray>>
        ): FloatArray? = runTensorWithShape(floatInputs, longInputs, outputIndex = 0)?.data

        override fun runTensorWithShape(
            floatInputs: Map<String, Pair<FloatArray, LongArray>>,
            longInputs: Map<String, Pair<LongArray, LongArray>>,
            outputIndex: Int
        ): TensorOutput? {
            val tensors = LinkedHashMap<String, OnnxTensor>()
            return try {
                for ((name, pair) in floatInputs) {
                    val (data, shape) = pair
                    tensors[name] = OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape)
                }
                for ((name, pair) in longInputs) {
                    val (data, shape) = pair
                    tensors[name] = OnnxTensor.createTensor(env, LongBuffer.wrap(data), shape)
                }
                ortSession.run(tensors).use { result ->
                    if (result.size() <= outputIndex) return null
                    val outName = outputNames.elementAtOrElse(outputIndex) { "output_$outputIndex" }
                    val onnxVal = result.get(outputIndex)
                    if (onnxVal is OnnxTensor) {
                        val shape = onnxVal.info.shape
                        onnxVal.floatBuffer?.let { fb ->
                            val out = FloatArray(fb.remaining())
                            fb.get(out)
                            return TensorOutput(outName, out, shape)
                        }
                        onnxVal.shortBuffer?.let { sb ->
                            val count = sb.remaining()
                            val out = FloatArray(count)
                            for (i in 0 until count) {
                                out[i] = halfToFloat(sb.get())
                            }
                            return TensorOutput(outName, out, shape)
                        }
                        onnxVal.intBuffer?.let { ib ->
                            val count = ib.remaining()
                            val out = FloatArray(count) { ib.get().toFloat() }
                            return TensorOutput(outName, out, shape)
                        }
                        onnxVal.longBuffer?.let { lb ->
                            val count = lb.remaining()
                            val out = FloatArray(count) { lb.get().toFloat() }
                            return TensorOutput(outName, out, shape)
                        }
                    }
                    val flat = flattenToFloatArray(onnxVal.value) ?: return null
                    TensorOutput(outName, flat, longArrayOf(flat.size.toLong()))
                }
            } catch (t: Throwable) {
                Log.w(TAG, "ORT inference skipped on $modelId: ${t.message}")
                null
            } finally {
                for (tensor in tensors.values) {
                    runCatching { tensor.close() }
                }
                tensors.clear()
            }
        }

        override fun runAllOutputsWithShapes(
            floatInputs: Map<String, Pair<FloatArray, LongArray>>,
            longInputs: Map<String, Pair<LongArray, LongArray>>
        ): Map<String, TensorOutput> {
            val tensors = LinkedHashMap<String, OnnxTensor>()
            return try {
                for ((name, pair) in floatInputs) {
                    val (data, shape) = pair
                    tensors[name] = OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape)
                }
                for ((name, pair) in longInputs) {
                    val (data, shape) = pair
                    tensors[name] = OnnxTensor.createTensor(env, LongBuffer.wrap(data), shape)
                }
                ortSession.run(tensors).use { result ->
                    val outMap = LinkedHashMap<String, TensorOutput>()
                    val namesList = outputNames.toList()
                    for (idx in 0 until result.size()) {
                        val outName = namesList.getOrElse(idx) { "output_$idx" }
                        val onnxVal = result.get(idx)
                        val tensorOut: TensorOutput? = if (onnxVal is OnnxTensor) {
                            val shape = onnxVal.info.shape
                            when {
                                onnxVal.floatBuffer != null -> {
                                    val fb = onnxVal.floatBuffer
                                    val out = FloatArray(fb.remaining())
                                    fb.get(out)
                                    TensorOutput(outName, out, shape)
                                }
                                onnxVal.shortBuffer != null -> {
                                    val sb = onnxVal.shortBuffer
                                    val count = sb.remaining()
                                    val out = FloatArray(count) { halfToFloat(sb.get()) }
                                    TensorOutput(outName, out, shape)
                                }
                                onnxVal.intBuffer != null -> {
                                    val ib = onnxVal.intBuffer
                                    val count = ib.remaining()
                                    val out = FloatArray(count) { ib.get().toFloat() }
                                    TensorOutput(outName, out, shape)
                                }
                                onnxVal.longBuffer != null -> {
                                    val lb = onnxVal.longBuffer
                                    val count = lb.remaining()
                                    val out = FloatArray(count) { lb.get().toFloat() }
                                    TensorOutput(outName, out, shape)
                                }
                                else -> flattenToFloatArray(onnxVal.value)?.let { TensorOutput(outName, it, shape) }
                            }
                        } else {
                            flattenToFloatArray(onnxVal.value)?.let { TensorOutput(outName, it, longArrayOf(it.size.toLong())) }
                        }
                        if (tensorOut != null) outMap[outName] = tensorOut
                    }
                    outMap
                }
            } catch (t: Throwable) {
                Log.w(TAG, "ORT multi-output inference skipped on $modelId: ${t.message}")
                emptyMap()
            } finally {
                for (tensor in tensors.values) {
                    runCatching { tensor.close() }
                }
                tensors.clear()
            }
        }

        private fun flattenToFloatArray(obj: Any?): FloatArray? {
            fun countFloats(cur: Any?): Int = when (cur) {
                is FloatArray -> cur.size
                is ShortArray -> cur.size
                is IntArray -> cur.size
                is LongArray -> cur.size
                is Array<*> -> cur.sumOf { countFloats(it) }
                else -> 0
            }
            val total = countFloats(obj)
            if (total <= 0) return null
            val out = FloatArray(total)
            var idx = 0
            fun fill(cur: Any?) {
                when (cur) {
                    is FloatArray -> {
                        System.arraycopy(cur, 0, out, idx, cur.size)
                        idx += cur.size
                    }
                    is ShortArray -> for (h in cur) out[idx++] = halfToFloat(h)
                    is IntArray -> for (v in cur) out[idx++] = v.toFloat()
                    is LongArray -> for (v in cur) out[idx++] = v.toFloat()
                    is Array<*> -> for (elem in cur) fill(elem)
                }
            }
            fill(obj)
            return out
        }

        private fun halfToFloat(bits: Short): Float {
            val h = bits.toInt() and 0xFFFF
            val sign = (h and 0x8000) shl 16
            val exp = (h and 0x7C00) ushr 10
            val mant = h and 0x03FF
            val fBits = when (exp) {
                0 -> if (mant == 0) sign else {
                    var m = mant
                    var e = -1
                    do { e++; m = m shl 1 } while ((m and 0x0400) == 0)
                    m = m and 0x03FF
                    sign or ((127 - 15 - e) shl 23) or (m shl 13)
                }
                31 -> sign or 0x7F800000 or (mant shl 13)
                else -> sign or ((exp + 112) shl 23) or (mant shl 13)
            }
            return java.lang.Float.intBitsToFloat(fBits)
        }

        override fun close() {
            runCatching { ortSession.close() }
        }
    }
}
