package com.cleanlr.ai

import android.content.Context
import android.net.Uri
import android.os.StatFs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Lightweight On-Demand AI Model Downloader & Offline Cache Manager.
 *
 * Storage Hierarchy:
 *  1. Primary on-demand cache: `context.filesDir/ai_models/<id>/<fileName>` (and flat `ai_models/<fileName>`).
 *  2. Dev local storage fallback: `context.filesDir/byom_models/...`, app external `ai_models/`, or `/sdcard/Download/cleanlr_ai_models/`.
 *  3. Optional dev asset fallback: `assets/models/<fileName>` only if manually placed during local dev builds.
 *
 * Once downloaded and SHA-256 verified, models execute 100% offline with zero network dependency.
 */
class ModelManager(internal val context: Context) {

    private val modelsRoot: File = File(context.filesDir, ModelRegistry.FILES_AI_MODELS_DIR).apply { mkdirs() }
    private val legacyRoot: File = File(context.filesDir, ModelRegistry.LEGACY_MODELS_DIR)
    private val prefs by lazy {
        context.getSharedPreferences("cleanlr_ai_model_urls", Context.MODE_PRIVATE)
    }

    private val activeCancellations = mutableSetOf<String>()
    private val bundledManifestSha = HashMap<String, String>()
    private val bundledManifestSize = HashMap<String, Long>()

    private val _states = MutableStateFlow<Map<String, ModelRuntimeState>>(emptyMap())
    val states: StateFlow<Map<String, ModelRuntimeState>> = _states.asStateFlow()

    private val _downloadProgress = MutableStateFlow<DownloadProgressState>(DownloadProgressState.Idle)
    val downloadProgress: StateFlow<DownloadProgressState> = _downloadProgress.asStateFlow()

    init {
        loadManifestMetadata()
        refreshAllStates()
    }

    private fun loadManifestMetadata() {
        runCatching {
            context.assets.open(ModelRegistry.MANIFEST_ASSET_PATH).bufferedReader().use { reader ->
                val json = JSONObject(reader.readText())
                val arr = json.optJSONArray("models") ?: return
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val id = obj.optString("id")
                    val sha = obj.optString("sha256")
                    val sz = obj.optLong("sizeBytes", 0L)
                    if (id.isNotBlank()) {
                        if (sha.isNotBlank()) bundledManifestSha[id] = sha
                        if (sz > 0L) bundledManifestSize[id] = sz
                    }
                }
            }
        }
    }

    fun getCustomBaseUrl(): String =
        runCatching { prefs.getString("custom_base_url", null).orEmpty().trim() }.getOrDefault("")

    fun setCustomBaseUrl(baseUrl: String) {
        val clean = baseUrl.trim().trimEnd('/')
        runCatching {
            if (clean.isEmpty()) prefs.edit().remove("custom_base_url").apply()
            else prefs.edit().putString("custom_base_url", clean).apply()
        }
        refreshAllStates()
    }

    fun getEffectiveDownloadUrl(modelId: String): String {
        val custom = runCatching { prefs.getString("url_$modelId", null) }.getOrNull()
        if (!custom.isNullOrBlank()) return custom.trim()
        val spec = ModelRegistry.byId(modelId) ?: return ""
        val fromBase = ModelRegistry.resolveUrlFromBase(getCustomBaseUrl(), spec.fileName)
        if (fromBase.isNotEmpty()) return fromBase
        return spec.downloadUrl
    }

    fun hasAnyRemoteDownloadUrlConfigured(): Boolean =
        ModelRegistry.MOBILE_MODELS.any { !ModelRegistry.isPlaceholderUrl(getEffectiveDownloadUrl(it.id)) }

    fun setCustomDownloadUrl(modelId: String, url: String) {
        val trimmed = url.trim()
        runCatching {
            if (trimmed.isEmpty()) {
                prefs.edit().remove("url_$modelId").apply()
            } else {
                prefs.edit().putString("url_$modelId", trimmed).apply()
            }
        }
        refreshAllStates()
    }

    /**
     * Checks whether a model was manually bundled in `assets/models/` as a local dev fallback.
     */
    fun getBundledAssetSize(modelId: String): Long {
        val spec = ModelRegistry.byId(modelId) ?: return 0L
        val assetPath = "${ModelRegistry.ASSETS_MODELS_DIR}/${spec.fileName}"
        return try {
            context.assets.openFd(assetPath).use { afd ->
                afd.declaredLength.coerceAtLeast(0L)
            }
        } catch (_: Exception) {
            val listed = runCatching {
                context.assets.list(ModelRegistry.ASSETS_MODELS_DIR)?.contains(spec.fileName) == true
            }.getOrDefault(false)
            if (listed) bundledManifestSize[modelId] ?: (spec.approxSizeMb.toLong() * 1024L * 1024L) else 0L
        }
    }

    private fun findLocalCachedFile(spec: ModelSpec): File? {
        val publicDownloads = runCatching {
            @Suppress("DEPRECATION")
            android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
        }.getOrNull()
        val candidates = listOfNotNull(
            File(File(modelsRoot, spec.id), spec.fileName),
            File(modelsRoot, spec.fileName),
            File(File(legacyRoot, spec.id), spec.fileName),
            context.getExternalFilesDir(ModelRegistry.FILES_AI_MODELS_DIR)?.let { File(it, spec.fileName) },
            context.getExternalFilesDir(ModelRegistry.FILES_AI_MODELS_DIR)?.let { File(File(it, spec.id), spec.fileName) },
            publicDownloads?.let { File(File(it, "cleanlr_ai_models"), spec.fileName) },
            File(ModelRegistry.SIDELOAD_DEVICE_DIR, spec.fileName)
        )
        return candidates.firstOrNull { it.exists() && it.length() > 0L }
    }

    /**
     * Resolves the offline-ready [ModelSource] in priority order:
     *  1. Cached/downloaded model inside `context.filesDir/ai_models/` (or dev storage fallback)
     *  2. Optional dev bundled APK asset inside `assets/models/`
     *  3. [ModelSource.Missing]
     */
    fun resolveModelSource(modelId: String): ModelSource {
        val spec = ModelRegistry.byId(modelId) ?: return ModelSource.Missing
        val localFile = findLocalCachedFile(spec)
        if (localFile != null) {
            return ModelSource.LocalFile(localFile)
        }
        val bundledBytes = getBundledAssetSize(modelId)
        if (bundledBytes > 0L) {
            return ModelSource.BundledAsset(
                assetPath = "${ModelRegistry.ASSETS_MODELS_DIR}/${spec.fileName}",
                sizeBytes = bundledBytes
            )
        }
        return ModelSource.Missing
    }

    fun getModelFile(modelId: String): File? {
        val spec = ModelRegistry.byId(modelId) ?: return null
        return findLocalCachedFile(spec)
    }

    fun isBundledReady(modelId: String): Boolean = getBundledAssetSize(modelId) > 0L

    fun isInstalled(modelId: String): Boolean = resolveModelSource(modelId) !is ModelSource.Missing

    /**
     * Loads precomputed CLIP ViT-L/14 prompt embeddings (`[2, 77, 768]` FP32 = 473 KB):
     *  - checks `filesDir/ai_models/sd_prompt_embeds.bin` first, then `assets/models/sd_prompt_embeds.bin`.
     */
    fun loadSdPromptEmbeds(): Pair<FloatArray, FloatArray>? {
        val singleCount = 77 * 768
        val expectedBytes = singleCount * 2 * 4
        return runCatching {
            val localFile = File(modelsRoot, "sd_prompt_embeds.bin").takeIf { it.exists() && it.length() >= expectedBytes }
            val raw = if (localFile != null) {
                localFile.readBytes()
            } else {
                context.assets.open(ModelRegistry.SD_PROMPT_EMBEDS_ASSET_PATH).use { it.readBytes() }
            }
            if (raw.size < expectedBytes) return null
            val bb = java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val pos = FloatArray(singleCount) { bb.float }
            val nul = FloatArray(singleCount) { bb.float }
            Pair(pos, nul)
        }.getOrNull()
    }

    fun refreshAllStates() {
        val map = LinkedHashMap<String, ModelRuntimeState>()
        for (spec in ModelRegistry.ALL_MODELS) {
            val dir = File(modelsRoot, spec.id)
            val finalFile = findLocalCachedFile(spec)
            val partFile = File(dir, "${spec.fileName}.part")
            val shaFile = File(dir, "${spec.fileName}.sha256")
            val bundledBytes = getBundledAssetSize(spec.id)

            val state = when {
                finalFile != null -> ModelRuntimeState(
                    spec = spec,
                    status = ModelStatus.READY,
                    downloadedBytes = finalFile.length(),
                    totalBytes = finalFile.length(),
                    verifiedSha256 = if (shaFile.exists()) shaFile.readText().trim() else spec.expectedSha256,
                    isZeroCopyAsset = false
                )
                bundledBytes > 0L -> ModelRuntimeState(
                    spec = spec,
                    status = ModelStatus.BUNDLED_READY,
                    downloadedBytes = bundledBytes,
                    totalBytes = bundledBytes,
                    verifiedSha256 = bundledManifestSha[spec.id] ?: spec.expectedSha256,
                    isZeroCopyAsset = true
                )
                partFile.exists() && partFile.length() > 0L -> ModelRuntimeState(
                    spec = spec,
                    status = ModelStatus.PAUSED,
                    downloadedBytes = partFile.length(),
                    totalBytes = spec.approxSizeMb.toLong() * 1024L * 1024L
                )
                else -> ModelRuntimeState(
                    spec = spec,
                    status = ModelStatus.IDLE,
                    totalBytes = spec.approxSizeMb.toLong() * 1024L * 1024L
                )
            }
            map[spec.id] = state
        }
        _states.value = map
    }

    fun getStorageSummary(): StorageSummary {
        var bundledBytes = 0L
        var localBytes = 0L
        var bundledCount = 0
        var installedCount = 0
        for (spec in ModelRegistry.ALL_MODELS) {
            when (val src = resolveModelSource(spec.id)) {
                is ModelSource.BundledAsset -> {
                    bundledBytes += src.sizeBytes
                    bundledCount++
                    installedCount++
                }
                is ModelSource.LocalFile -> {
                    localBytes += src.file.length()
                    installedCount++
                }
                ModelSource.Missing -> Unit
            }
        }
        val avail = try {
            StatFs(modelsRoot.absolutePath).availableBytes
        } catch (_: Exception) {
            0L
        }
        return StorageSummary(
            installedModelsBytes = bundledBytes + localBytes,
            bundledAssetsBytes = bundledBytes,
            localOverrideBytes = localBytes,
            availableDeviceBytes = avail,
            bundledCount = bundledCount,
            installedCount = installedCount,
            totalRegistryCount = ModelRegistry.ALL_MODELS.size
        )
    }

    fun pauseDownload(modelId: String) {
        synchronized(activeCancellations) { activeCancellations.add(modelId) }
    }

    fun clearDownloadBanner() {
        if (_downloadProgress.value !is DownloadProgressState.Downloading &&
            _downloadProgress.value !is DownloadProgressState.Verifying
        ) {
            _downloadProgress.value = DownloadProgressState.Idle
        }
    }

    /**
     * First-feature-tap helper: ensures every requested model is available offline.
     * Any missing model triggers an on-demand download + SHA-256 verification into `filesDir/ai_models/`.
     */
    suspend fun ensureModelsReady(
        modelIds: List<String>,
        autoDownload: Boolean = true,
        hfBearerToken: String? = null,
        skipPlaceholderUrls: Boolean = true
    ): Boolean {
        for (modelId in modelIds.distinct()) {
            currentCoroutineContext().ensureActive()
            if (isInstalled(modelId)) continue
            if (!autoDownload) return false
            if (skipPlaceholderUrls && ModelRegistry.isPlaceholderUrl(getEffectiveDownloadUrl(modelId))) {
                return false
            }
            val res = downloadModel(modelId, hfBearerToken)
            if (res.isFailure) return false
        }
        return true
    }

    suspend fun downloadModel(
        modelId: String,
        hfBearerToken: String? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        val spec = ModelRegistry.byId(modelId)
            ?: return@withContext Result.failure(IllegalArgumentException("Unknown model: $modelId"))

        // If already cached offline (or bundled for dev), return immediately with zero network I/O
        findLocalCachedFile(spec)?.let { cached ->
            val sha = File(File(modelsRoot, spec.id), "${spec.fileName}.sha256")
                .takeIf { it.exists() }?.readText()?.trim() ?: spec.expectedSha256
            updateState(modelId) {
                it.copy(
                    status = ModelStatus.READY,
                    downloadedBytes = cached.length(),
                    totalBytes = cached.length(),
                    verifiedSha256 = sha,
                    errorMessage = null
                )
            }
            _downloadProgress.value = DownloadProgressState.Ready(modelId, spec.displayName, sha)
            return@withContext Result.success(cached)
        }

        val urlStr = getEffectiveDownloadUrl(modelId)
        if (ModelRegistry.isPlaceholderUrl(urlStr)) {
            val err = "Remote URL not configured for ${spec.fileName}. Enter an HTTPS Base URL above or push models to ${ModelRegistry.SIDELOAD_DEVICE_DIR}/ (note: ${ModelRegistry.MISSING_SEGFORMER_NOTE})."
            updateState(modelId) { it.copy(status = ModelStatus.ERROR, errorMessage = err) }
            _downloadProgress.value = DownloadProgressState.Error(modelId, spec.displayName, err)
            return@withContext Result.failure(IllegalStateException(err))
        }

        synchronized(activeCancellations) { activeCancellations.remove(modelId) }

        val dir = File(modelsRoot, spec.id).apply { mkdirs() }
        val partFile = File(dir, "${spec.fileName}.part")
        val finalFile = File(dir, spec.fileName)
        val shaFile = File(dir, "${spec.fileName}.sha256")
        var conn: HttpURLConnection? = null

        try {
            val existingBytes = if (partFile.exists()) partFile.length() else 0L
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                if (existingBytes > 0L) setRequestProperty("Range", "bytes=$existingBytes-")
                if (!hfBearerToken.isNullOrBlank()) setRequestProperty("Authorization", "Bearer ${hfBearerToken.trim()}")
            }

            val code = conn.responseCode
            val isResumed = (code == HttpURLConnection.HTTP_PARTIAL)
            if (code !in 200..299 && code != HttpURLConnection.HTTP_PARTIAL) {
                val err = "Download failed: HTTP $code"
                updateState(modelId) { it.copy(status = ModelStatus.ERROR, errorMessage = err) }
                _downloadProgress.value = DownloadProgressState.Error(modelId, spec.displayName, err)
                return@withContext Result.failure(IllegalStateException(err))
            }

            val contentLen = conn.contentLengthLong
            val totalExpected = if (contentLen > 0L) {
                if (isResumed) existingBytes + contentLen else contentLen
            } else {
                spec.approxSizeMb.toLong() * 1024L * 1024L
            }

            var downloaded = if (isResumed) existingBytes else 0L
            fun publishDownloading(bytes: Long) {
                val pct = if (totalExpected > 0L) ((bytes * 100L) / totalExpected).toInt().coerceIn(0, 100) else 0
                updateState(modelId) {
                    it.copy(
                        status = ModelStatus.DOWNLOADING,
                        downloadedBytes = bytes,
                        totalBytes = totalExpected,
                        errorMessage = null
                    )
                }
                _downloadProgress.value = DownloadProgressState.Downloading(
                    modelId = modelId,
                    displayName = spec.displayName,
                    progressPercent = pct,
                    downloadedBytes = bytes,
                    totalBytes = totalExpected
                )
            }
            publishDownloading(downloaded)

            conn.inputStream.use { input ->
                FileOutputStream(partFile, isResumed).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var lastReport = System.currentTimeMillis()
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val paused = synchronized(activeCancellations) { activeCancellations.contains(modelId) }
                        if (paused) {
                            updateState(modelId) { it.copy(status = ModelStatus.PAUSED, downloadedBytes = downloaded) }
                            _downloadProgress.value = DownloadProgressState.Idle
                            return@withContext Result.failure(IllegalStateException("Download paused"))
                        }
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 150L) {
                            publishDownloading(downloaded)
                            lastReport = now
                        }
                    }
                }
            }
            publishDownloading(downloaded)

            currentCoroutineContext().ensureActive()
            updateState(modelId) { it.copy(status = ModelStatus.VERIFYING, downloadedBytes = downloaded) }
            _downloadProgress.value = DownloadProgressState.Verifying(modelId, spec.displayName)

            val actualSha = computeSha256(partFile)
            val expectedSha = spec.expectedSha256 ?: bundledManifestSha[modelId]
            if (!expectedSha.isNullOrBlank() && !expectedSha.equals(actualSha, ignoreCase = true)) {
                partFile.delete()
                val err = "SHA-256 mismatch (expected ${expectedSha.take(12)}, got ${actualSha.take(12)})"
                updateState(modelId) { it.copy(status = ModelStatus.ERROR, errorMessage = err) }
                _downloadProgress.value = DownloadProgressState.Error(modelId, spec.displayName, err)
                return@withContext Result.failure(SecurityException(err))
            }

            if (finalFile.exists()) finalFile.delete()
            partFile.renameTo(finalFile)
            shaFile.writeText(actualSha)

            updateState(modelId) {
                it.copy(
                    status = ModelStatus.READY,
                    downloadedBytes = finalFile.length(),
                    totalBytes = finalFile.length(),
                    verifiedSha256 = actualSha,
                    errorMessage = null,
                    isZeroCopyAsset = false
                )
            }
            _downloadProgress.value = DownloadProgressState.Ready(modelId, spec.displayName, actualSha)
            Result.success(finalFile)
        } catch (ce: CancellationException) {
            updateState(modelId) { it.copy(status = ModelStatus.PAUSED) }
            _downloadProgress.value = DownloadProgressState.Idle
            throw ce
        } catch (e: Exception) {
            val msg = e.message ?: "Network error"
            updateState(modelId) { it.copy(status = ModelStatus.ERROR, errorMessage = msg) }
            _downloadProgress.value = DownloadProgressState.Error(modelId, spec.displayName, msg)
            Result.failure(e)
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    suspend fun importLocalModel(modelId: String, sourceUri: Uri): Result<File> = withContext(Dispatchers.IO) {
        val spec = ModelRegistry.byId(modelId)
            ?: return@withContext Result.failure(IllegalArgumentException("Unknown model: $modelId"))
        val dir = File(modelsRoot, spec.id).apply { mkdirs() }
        val finalFile = File(dir, spec.fileName)
        val shaFile = File(dir, "${spec.fileName}.sha256")

        try {
            updateState(modelId) { it.copy(status = ModelStatus.VERIFYING, errorMessage = null) }
            _downloadProgress.value = DownloadProgressState.Verifying(modelId, spec.displayName)
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(finalFile).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: return@withContext Result.failure(IllegalStateException("Unable to open selected file"))

            val sha = computeSha256(finalFile)
            shaFile.writeText(sha)
            updateState(modelId) {
                it.copy(
                    status = ModelStatus.READY,
                    downloadedBytes = finalFile.length(),
                    totalBytes = finalFile.length(),
                    verifiedSha256 = sha,
                    errorMessage = null,
                    isZeroCopyAsset = false
                )
            }
            _downloadProgress.value = DownloadProgressState.Ready(modelId, spec.displayName, sha)
            Result.success(finalFile)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val msg = e.message ?: "Import failed"
            updateState(modelId) { it.copy(status = ModelStatus.ERROR, errorMessage = msg) }
            _downloadProgress.value = DownloadProgressState.Error(modelId, spec.displayName, msg)
            Result.failure(e)
        }
    }

    fun deleteModel(modelId: String) {
        val spec = ModelRegistry.byId(modelId) ?: return
        if (spec.id in ModelRegistry.FIXED_BUNDLED_IDS || spec.bundledInApk) return
        pauseDownload(modelId)
        File(modelsRoot, spec.id).deleteRecursively()
        File(modelsRoot, spec.fileName).delete()
        File(legacyRoot, spec.id).deleteRecursively()
        refreshAllStates()
    }

    private fun updateState(modelId: String, transform: (ModelRuntimeState) -> ModelRuntimeState) {
        val current = _states.value.toMutableMap()
        val existing = current[modelId] ?: return
        current[modelId] = transform(existing)
        _states.value = current
    }

    companion object {
        fun computeSha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { fis ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = fis.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        fun computeSha256Bytes(bytes: ByteArray): String {
            val md = MessageDigest.getInstance("SHA-256")
            return md.digest(bytes).joinToString("") { "%02x".format(it) }
        }
    }
}
