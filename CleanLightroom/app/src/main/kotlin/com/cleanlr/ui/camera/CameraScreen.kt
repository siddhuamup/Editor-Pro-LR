package com.cleanlr.ui.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.media.Image
import android.media.ImageReader
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.HapticFeedbackConstants
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.cleanlr.R
import com.cleanlr.ui.components.RampedSlider
import com.cleanlr.ui.theme.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

enum class CameraShootMode { AUTO, PRO }
enum class CameraProTarget { NONE, EXP, SEC, ISO, WB, FOCUS }
enum class CameraAspectRatio(val label: String, val ratio: Float) {
    RATIO_4_3("4:3", 4f / 3f),
    RATIO_16_9("16:9", 16f / 9f),
    RATIO_1_1("1:1", 1f)
}
enum class CameraCapturePreset(val label: String) {
    STD("STD"),
    HDR("HDR"),
    LONG_1S("1s"),
    LONG_2S("2s")
}

private const val CAM_TAG = "CleanLrCamera2"

/**
 * Real Hardware Camera2 + DngCreator Pro Camera Viewfinder
 */
@SuppressLint("MissingPermission")
@Composable
fun CameraScreen(
    onClose: () -> Unit,
    onPhotoCaptured: (Uri) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }
    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    var shootMode by remember { mutableStateOf(CameraShootMode.AUTO) }
    var isDngFormat by remember { mutableStateOf(true) }
    var sensorSupportsRaw by remember { mutableStateOf(true) }
    var flashMode by remember { mutableStateOf(0) } // 0=Auto, 1=On, 2=Off
    var showGrid by remember { mutableStateOf(true) }
    var timerSeconds by remember { mutableStateOf(0) } // 0, 2, 5, 10
    var countdownRemaining by remember { mutableIntStateOf(0) }
    var isRearCamera by remember { mutableStateOf(true) }
    var aspectRatio by remember { mutableStateOf(CameraAspectRatio.RATIO_4_3) }
    var capturePreset by remember { mutableStateOf(CameraCapturePreset.STD) }
    var captureStatusText by remember { mutableStateOf<String?>(null) }
    var activeBurstCollector by remember { mutableStateOf<((ByteArray) -> Unit)?>(null) }
    var cameraErrorText by remember { mutableStateOf<String?>(null) }

    // Pro Mode Parameters
    var activeProTarget by remember { mutableStateOf(CameraProTarget.NONE) }
    var proExposure by remember { mutableFloatStateOf(0.0f) } // -3.0 .. +3.0 EV
    var proShutterIndex by remember { mutableIntStateOf(0) } // 0=Auto
    var proIsoIndex by remember { mutableIntStateOf(0) } // 0=Auto
    var proWbIndex by remember { mutableIntStateOf(0) } // 0=Auto
    var proFocusDist by remember { mutableFloatStateOf(0.5f) } // 0.0 (near) .. 1.0 (far)
    var isFocusPeakingEnabled by remember { mutableStateOf(true) }

    // Viewfinder & Reticle + Live SensorManager Horizon Tilt
    var focusPointNorm by remember { mutableStateOf<Offset?>(Offset(0.5f, 0.5f)) }
    var isShutterFlashing by remember { mutableStateOf(false) }
    var deviceRollDegrees by remember { mutableFloatStateOf(0f) }
    var peakingOverlayBmp by remember { mutableStateOf<Bitmap?>(null) }

    val shutterSpeeds = listOf("AUTO", "1/4000", "1/2000", "1/1000", "1/500", "1/250", "1/125", "1/60", "1/30", "1/15", "1/4", "1s")
    val shutterNsValues = listOf(0L, 250_000L, 500_000L, 1_000_000L, 2_000_000L, 4_000_000L, 8_000_000L, 16_666_666L, 33_333_333L, 66_666_666L, 250_000_000L, 1_000_000_000L)
    val isoValues = listOf("AUTO", "50", "100", "200", "400", "800", "1600", "3200", "6400")
    val wbPresets = listOf("AUTO", "Daylight", "Cloudy", "Shade", "Tungsten", "Fluorescent")

    DisposableEffect(Unit) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val accel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val ax = event.values[0]
                val ay = event.values[1]
                val roll = Math.toDegrees(atan2(ax.toDouble(), ay.toDouble())).toFloat()
                deviceRollDegrees = deviceRollDegrees * 0.8f + roll * 0.2f
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (accel != null) sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm?.unregisterListener(listener) }
    }

    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }
    var surfaceTextureReady by remember { mutableStateOf<SurfaceTexture?>(null) }
    var activeCameraDevice by remember { mutableStateOf<CameraDevice?>(null) }
    var activeSession by remember { mutableStateOf<CameraCaptureSession?>(null) }
    var activeCharacteristics by remember { mutableStateOf<CameraCharacteristics?>(null) }
    var previewSurfaceRef by remember { mutableStateOf<Surface?>(null) }
    var jpegReaderRef by remember { mutableStateOf<ImageReader?>(null) }
    var rawReaderRef by remember { mutableStateOf<ImageReader?>(null) }
    var bgHandlerRef by remember { mutableStateOf<Handler?>(null) }

    val dngLock = remember { Any() }
    var pendingRawImage by remember { mutableStateOf<Image?>(null) }
    var pendingRawResult by remember { mutableStateOf<TotalCaptureResult?>(null) }
    var pendingCaptureTime by remember { mutableStateOf("") }

    fun saveAndPublishCapturedBytes(filename: String, mimeType: String, writerBlock: (java.io.OutputStream) -> Unit): Uri? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                    put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/CleanLightroom")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    context.contentResolver.openOutputStream(uri)?.use { out -> writerBlock(out) }
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    context.contentResolver.update(uri, values, null, null)
                    return uri
                }
            }
            val dir = File(context.cacheDir, "captured").apply { mkdirs() }
            val file = File(dir, filename)
            FileOutputStream(file).use { out -> writerBlock(out) }
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } catch (e: Exception) {
            Log.e(CAM_TAG, "Failed writing captured photo", e)
            null
        }
    }

    fun tryFinalizeDngIfReady(chars: CameraCharacteristics) {
        val safeRawImg: Image
        val safeCapRes: TotalCaptureResult
        val stamp: String
        synchronized(dngLock) {
            safeRawImg = pendingRawImage ?: return
            safeCapRes = pendingRawResult ?: return
            pendingRawImage = null
            pendingRawResult = null
            stamp = pendingCaptureTime
        }
        scope.launch(Dispatchers.IO) {
            var published: Uri? = null
            try {
                val dngCreator = DngCreator(chars, safeCapRes)
                published = saveAndPublishCapturedBytes("LR_CAP_$stamp.dng", "image/x-adobe-dng") { out ->
                    dngCreator.writeImage(out, safeRawImg)
                }
                dngCreator.close()
            } catch (e: Exception) {
                Log.e(CAM_TAG, "DngCreator write failed", e)
            } finally {
                safeRawImg.close()
            }
            if (published != null) {
                withContext(Dispatchers.Main) { onPhotoCaptured(published) }
            }
        }
    }

    fun configureCaptureBuilder(builder: CaptureRequest.Builder, chars: CameraCharacteristics) {
        val isManualExposure = shootMode == CameraShootMode.PRO && (proShutterIndex > 0 || proIsoIndex > 0)
        if (isManualExposure) {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            val expRange: Range<Long>? = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            val chosenExp = if (proShutterIndex > 0) shutterNsValues[proShutterIndex] else 8_000_000L
            builder.set(
                CaptureRequest.SENSOR_EXPOSURE_TIME,
                if (expRange != null) chosenExp.coerceIn(expRange.lower, expRange.upper) else chosenExp
            )
            val isoRange: Range<Int>? = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            val chosenIso = isoValues[proIsoIndex].toIntOrNull() ?: 200
            builder.set(
                CaptureRequest.SENSOR_SENSITIVITY,
                if (isoRange != null) chosenIso.coerceIn(isoRange.lower, isoRange.upper) else chosenIso
            )
        } else {
            builder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
            val aeMode = when (flashMode) {
                1 -> CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH
                0 -> CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH
                else -> CameraMetadata.CONTROL_AE_MODE_ON
            }
            builder.set(CaptureRequest.CONTROL_AE_MODE, aeMode)
            val aeStep = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
            val aeRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
            if (aeStep != null && aeRange != null && shootMode == CameraShootMode.PRO) {
                val steps = (proExposure / aeStep.toFloat()).roundToInt().coerceIn(aeRange.lower, aeRange.upper)
                builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, steps)
            }
        }
        builder.set(
            CaptureRequest.FLASH_MODE,
            if (flashMode == 1) CameraMetadata.FLASH_MODE_SINGLE else CameraMetadata.FLASH_MODE_OFF
        )
        val awbMode = if (shootMode == CameraShootMode.PRO) {
            when (proWbIndex) {
                1 -> CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT
                2 -> CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
                3 -> CameraMetadata.CONTROL_AWB_MODE_SHADE
                4 -> CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT
                5 -> CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT
                else -> CameraMetadata.CONTROL_AWB_MODE_AUTO
            }
        } else CameraMetadata.CONTROL_AWB_MODE_AUTO
        builder.set(CaptureRequest.CONTROL_AWB_MODE, awbMode)

        val minFocus = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        if (shootMode == CameraShootMode.PRO && (activeProTarget == CameraProTarget.FOCUS || abs(proFocusDist - 0.5f) > 0.02f) && minFocus > 0f) {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, ((1f - proFocusDist).coerceIn(0f, 1f)) * minFocus)
        } else {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            focusPointNorm?.let { pt ->
                val activeArray = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
                if (activeArray != null) {
                    val mx = (pt.x.coerceIn(0.05f, 0.95f) * activeArray.width()).toInt()
                    val my = (pt.y.coerceIn(0.05f, 0.95f) * activeArray.height()).toInt()
                    val half = (minOf(activeArray.width(), activeArray.height()) * 0.12f).toInt().coerceAtLeast(32)
                    val rect = android.graphics.Rect(
                        (mx - half).coerceAtLeast(0),
                        (my - half).coerceAtLeast(0),
                        (mx + half).coerceAtMost(activeArray.width()),
                        (my + half).coerceAtMost(activeArray.height())
                    )
                    val mr = arrayOf(MeteringRectangle(rect, MeteringRectangle.METERING_WEIGHT_MAX))
                    builder.set(CaptureRequest.CONTROL_AF_REGIONS, mr)
                    builder.set(CaptureRequest.CONTROL_AE_REGIONS, mr)
                }
            }
        }
    }

    LaunchedEffect(shootMode, flashMode, proExposure, proShutterIndex, proIsoIndex, proWbIndex, proFocusDist, activeProTarget, focusPointNorm) {
        val device = activeCameraDevice ?: return@LaunchedEffect
        val session = activeSession ?: return@LaunchedEffect
        val pSurface = previewSurfaceRef ?: return@LaunchedEffect
        val chars = activeCharacteristics ?: return@LaunchedEffect
        val handler = bgHandlerRef ?: return@LaunchedEffect
        try {
            val req = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(pSurface)
                configureCaptureBuilder(this, chars)
            }
            session.setRepeatingRequest(req.build(), null, handler)
        } catch (e: Exception) {
            Log.w(CAM_TAG, "Failed updating preview settings: ${e.message}")
        }
    }

    LaunchedEffect(hasCameraPermission, shootMode, activeProTarget, isFocusPeakingEnabled) {
        val peakingOn = hasCameraPermission && shootMode == CameraShootMode.PRO && (activeProTarget == CameraProTarget.FOCUS || isFocusPeakingEnabled)
        if (!peakingOn) {
            peakingOverlayBmp = null
            return@LaunchedEffect
        }
        while (isActive) {
            val tv = textureViewRef
            if (tv != null && tv.isAvailable) {
                val sample = withContext(Dispatchers.Main) { tv.getBitmap(160, 120) }
                if (sample != null) {
                    val edgeBmp = withContext(Dispatchers.Default) {
                        val w = sample.width
                        val h = sample.height
                        val px = IntArray(w * h)
                        sample.getPixels(px, 0, w, 0, 0, w, h)
                        sample.recycle()
                        val lum = IntArray(w * h) { i ->
                            val c = px[i]
                            (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
                        }
                        val out = IntArray(w * h)
                        for (y in 1 until h - 1) {
                            for (x in 1 until w - 1) {
                                val gx = -lum[(y - 1) * w + x - 1] + lum[(y - 1) * w + x + 1] -
                                    2 * lum[y * w + x - 1] + 2 * lum[y * w + x + 1] -
                                    lum[(y + 1) * w + x - 1] + lum[(y + 1) * w + x + 1]
                                val gy = -lum[(y - 1) * w + x - 1] - 2 * lum[(y - 1) * w + x] - lum[(y - 1) * w + x + 1] +
                                    lum[(y + 1) * w + x - 1] + 2 * lum[(y + 1) * w + x] + lum[(y + 1) * w + x + 1]
                                if (abs(gx) + abs(gy) > 165) {
                                    out[y * w + x] = android.graphics.Color.argb(195, 0, 255, 68)
                                }
                            }
                        }
                        Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
                    }
                    peakingOverlayBmp = edgeBmp
                }
            }
            delay(140L)
        }
    }

    DisposableEffect(hasCameraPermission, isRearCamera, surfaceTextureReady) {
        val st = surfaceTextureReady
        if (!hasCameraPermission || st == null) return@DisposableEffect onDispose {}
        val thread = HandlerThread("CleanLrCamera2Thread").apply { start() }
        val handler = Handler(thread.looper)
        bgHandlerRef = handler
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        var isDisposed = false
        var openedDevice: CameraDevice? = null
        var createdSession: CameraCaptureSession? = null
        var createdJpgReader: ImageReader? = null
        var createdRawReader: ImageReader? = null
        var createdPreviewSurface: Surface? = null

        try {
            val desiredFacing = if (isRearCamera) CameraMetadata.LENS_FACING_BACK else CameraMetadata.LENS_FACING_FRONT
            val camId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == desiredFacing
            } ?: manager.cameraIdList.firstOrNull()

            if (camId == null) {
                cameraErrorText = "No hardware camera found on this device"
            } else {
                val chars = manager.getCameraCharacteristics(camId)
                activeCharacteristics = chars
                val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
                val rawSizes = map?.getOutputSizes(ImageFormat.RAW_SENSOR)
                val hasRaw = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW) && !rawSizes.isNullOrEmpty()
                sensorSupportsRaw = hasRaw
                if (!hasRaw && isDngFormat) isDngFormat = false

                val previewChoices = map?.getOutputSizes(SurfaceTexture::class.java) ?: arrayOf(Size(1280, 720))
                val previewSize = previewChoices
                    .filter { it.width <= 1920 && it.height <= 1080 }
                    .maxByOrNull { it.width * it.height }
                    ?: previewChoices.first()
                st.setDefaultBufferSize(previewSize.width, previewSize.height)
                val pSurface = Surface(st)
                createdPreviewSurface = pSurface
                previewSurfaceRef = pSurface

                val jpgSize = map?.getOutputSizes(ImageFormat.JPEG)?.maxByOrNull { it.width * it.height } ?: Size(1920, 1080)
                val jpgReader = ImageReader.newInstance(jpgSize.width, jpgSize.height, ImageFormat.JPEG, 4)
                jpgReader.setOnImageAvailableListener({ reader ->
                    val img = reader.acquireNextImage() ?: return@setOnImageAvailableListener
                    val stamp = pendingCaptureTime.ifEmpty { SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) }
                    val buffer = img.planes[0].buffer
                    val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
                    img.close()
                    val burstCb = activeBurstCollector
                    if (burstCb != null) {
                        burstCb(bytes)
                        return@setOnImageAvailableListener
                    }
                    scope.launch(Dispatchers.IO) {
                        val finalBytes = applyAspectRatioCropToJpegBytes(bytes, aspectRatio)
                        val uri = saveAndPublishCapturedBytes("LR_CAP_$stamp.jpg", "image/jpeg") { out -> out.write(finalBytes) }
                        if (uri != null) withContext(Dispatchers.Main) { onPhotoCaptured(uri) }
                    }
                }, handler)
                createdJpgReader = jpgReader
                jpegReaderRef = jpgReader

                if (hasRaw && rawSizes != null) {
                    val rawSize = rawSizes.maxByOrNull { it.width * it.height }!!
                    val rawReader = ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 2)
                    rawReader.setOnImageAvailableListener({ reader ->
                        val img = reader.acquireNextImage() ?: return@setOnImageAvailableListener
                        synchronized(dngLock) {
                            pendingRawImage?.close()
                            pendingRawImage = img
                        }
                        tryFinalizeDngIfReady(chars)
                    }, handler)
                    createdRawReader = rawReader
                    rawReaderRef = rawReader
                }

                manager.openCamera(camId, object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (isDisposed) {
                            runCatching { camera.close() }
                            return
                        }
                        openedDevice = camera
                        activeCameraDevice = camera
                        cameraErrorText = null
                        val targets = mutableListOf(pSurface, jpgReader.surface)
                        createdRawReader?.let { targets.add(it.surface) }
                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(targets, object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(session: CameraCaptureSession) {
                                if (isDisposed) {
                                    runCatching { session.close() }
                                    return
                                }
                                createdSession = session
                                activeSession = session
                                try {
                                    val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                        addTarget(pSurface)
                                        configureCaptureBuilder(this, chars)
                                    }
                                    session.setRepeatingRequest(req.build(), null, handler)
                                } catch (e: Exception) {
                                    Log.e(CAM_TAG, "Preview start failed", e)
                                }
                            }
                            override fun onConfigureFailed(session: CameraCaptureSession) {
                                if (!isDisposed) cameraErrorText = "Camera session configuration failed"
                            }
                        }, handler)
                    }
                    override fun onDisconnected(camera: CameraDevice) { runCatching { camera.close() } }
                    override fun onError(camera: CameraDevice, error: Int) {
                        runCatching { camera.close() }
                        if (!isDisposed) cameraErrorText = "Hardware camera error ($error)"
                    }
                }, handler)
            }
        } catch (e: Exception) {
            cameraErrorText = "Camera init error: ${e.message}"
        }

        onDispose {
            isDisposed = true
            activeSession = null
            activeCameraDevice = null
            previewSurfaceRef = null
            jpegReaderRef = null
            rawReaderRef = null
            bgHandlerRef = null
            synchronized(dngLock) {
                pendingRawImage?.close()
                pendingRawImage = null
                pendingRawResult = null
            }
            runCatching { createdSession?.stopRepeating() }
            runCatching { createdSession?.close() }
            runCatching { openedDevice?.close() }
            runCatching { createdJpgReader?.close() }
            runCatching { createdRawReader?.close() }
            runCatching { createdPreviewSurface?.release() }
            handler.postDelayed({ runCatching { thread.quitSafely() } }, 150L)
        }
    }

    fun capturePhoto() {
        val device = activeCameraDevice ?: return
        val session = activeSession ?: return
        val chars = activeCharacteristics ?: return
        val handler = bgHandlerRef ?: return

        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        scope.launch {
            if (timerSeconds > 0) {
                for (s in timerSeconds downTo 1) {
                    countdownRemaining = s
                    delay(1000L)
                }
                countdownRemaining = 0
            }
            isShutterFlashing = true
            delay(100L)
            isShutterFlashing = false

            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90

            if (capturePreset == CameraCapturePreset.HDR || capturePreset == CameraCapturePreset.LONG_1S || capturePreset == CameraCapturePreset.LONG_2S) {
                val jpgSurface = jpegReaderRef?.surface ?: return@launch
                val frameCount = when (capturePreset) {
                    CameraCapturePreset.HDR -> 3
                    CameraCapturePreset.LONG_1S -> 4
                    CameraCapturePreset.LONG_2S -> 6
                    else -> 1
                }
                val aeRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
                val aeStep = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0.333f
                val stepDelayMs = when (capturePreset) {
                    CameraCapturePreset.LONG_1S -> 220L
                    CameraCapturePreset.LONG_2S -> 310L
                    else -> 40L
                }
                val collectedFrames = mutableListOf<Bitmap>()
                try {
                    for (idx in 0 until frameCount) {
                        captureStatusText = if (capturePreset == CameraCapturePreset.HDR) {
                            "HDR Bracket ${idx + 1}/$frameCount..."
                        } else {
                            "Long Exp ${idx + 1}/$frameCount..."
                        }
                        val frameDeferred = CompletableDeferred<ByteArray>()
                        activeBurstCollector = { frameBytes ->
                            if (!frameDeferred.isCompleted) frameDeferred.complete(frameBytes)
                        }
                        val capReq = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                            addTarget(jpgSurface)
                            configureCaptureBuilder(this, chars)
                            set(CaptureRequest.JPEG_ORIENTATION, sensorOrientation)
                            if (capturePreset == CameraCapturePreset.HDR && aeRange != null) {
                                val targetEv = when (idx) {
                                    0 -> -2.0f
                                    1 -> 0.0f
                                    else -> 2.0f
                                }
                                set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
                                val compSteps = (targetEv / aeStep.coerceAtLeast(0.1f)).roundToInt()
                                    .coerceIn(aeRange.lower, aeRange.upper)
                                set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, compSteps)
                            }
                        }
                        session.capture(capReq.build(), null, handler)
                        val bytes = withTimeoutOrNull(2500L) { frameDeferred.await() }
                        if (bytes != null) {
                            withContext(Dispatchers.Default) {
                                decodeDownscaledCapture(bytes)
                            }?.let { collectedFrames.add(it) }
                        }
                        if (idx < frameCount - 1 && stepDelayMs > 0L) delay(stepDelayMs)
                    }
                } finally {
                    activeBurstCollector = null
                }

                if (collectedFrames.isNotEmpty()) {
                    captureStatusText = if (capturePreset == CameraCapturePreset.HDR) "Fusing HDR..." else "Blending Light..."
                    val merged = withContext(Dispatchers.Default) {
                        val combined = if (capturePreset == CameraCapturePreset.HDR) {
                            fuseHdrBracketBitmaps(collectedFrames)
                        } else {
                            blendLongExposureBitmaps(collectedFrames)
                        }
                        collectedFrames.forEach { if (it !== combined && !it.isRecycled) it.recycle() }
                        cropBitmapToAspectRatio(combined, aspectRatio).also { cropped ->
                            if (cropped !== combined && !combined.isRecycled) combined.recycle()
                        }
                    }
                    val published = withContext(Dispatchers.IO) {
                        saveAndPublishCapturedBytes("LR_${capturePreset.name}_$stamp.jpg", "image/jpeg") { out ->
                            merged.compress(Bitmap.CompressFormat.JPEG, 94, out)
                        }
                    }
                    merged.recycle()
                    captureStatusText = null
                    if (published != null) onPhotoCaptured(published)
                    return@launch
                }
                captureStatusText = null
            }

            val wantDng = isDngFormat && sensorSupportsRaw && rawReaderRef != null
            val targetSurface = if (wantDng) rawReaderRef!!.surface else jpegReaderRef!!.surface
            synchronized(dngLock) {
                pendingCaptureTime = stamp
                pendingRawResult = null
            }
            try {
                val capReq = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(targetSurface)
                    configureCaptureBuilder(this, chars)
                    set(CaptureRequest.JPEG_ORIENTATION, sensorOrientation)
                }
                session.capture(capReq.build(), object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        s: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult
                    ) {
                        if (wantDng) {
                            synchronized(dngLock) { pendingRawResult = result }
                            tryFinalizeDngIfReady(chars)
                        }
                    }
                }, handler)
            } catch (e: Exception) {
                cameraErrorText = "Capture failed: ${e.message}"
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // ─── 1. REAL CAMERA2 HARDWARE VIEWFINDER ───
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val normX = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0.05f, 0.95f)
                        val normY = (offset.y / size.height.toFloat().coerceAtLeast(1f)).coerceIn(0.1f, 0.85f)
                        focusPointNorm = Offset(normX, normY)
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    }
                }
        ) {
            if (hasCameraPermission) {
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            textureViewRef = this
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                                    surfaceTextureReady = surface
                                }
                                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}
                                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                    surfaceTextureReady = null
                                    return true
                                }
                                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Camera permission required", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                        Text("Allow Camera")
                    }
                }
            }

            if (cameraErrorText != null) {
                Surface(
                    color = Color(0xCC1C1C1E),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.align(Alignment.Center).padding(24.dp)
                ) {
                    Text(cameraErrorText ?: "", color = Color(0xFFFF8A80), fontSize = 13.sp, modifier = Modifier.padding(14.dp))
                }
            }

            if (countdownRemaining > 0) {
                Text(
                    text = countdownRemaining.toString(),
                    color = Color.White,
                    fontSize = 64.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            val peakBmp = peakingOverlayBmp
            if (peakBmp != null && !peakBmp.isRecycled && shootMode == CameraShootMode.PRO && (activeProTarget == CameraProTarget.FOCUS || isFocusPeakingEnabled)) {
                Image(
                    bitmap = peakBmp.asImageBitmap(),
                    contentDescription = "Focus peaking",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = androidx.compose.ui.layout.ContentScale.FillBounds
                )
            }

            // Viewfinder Grid Overlay (Rule of thirds + Real SensorManager Horizon Spirit Level)
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cw = size.width
                val ch = size.height

                if (showGrid) {
                    val gridColor = Color.White.copy(alpha = 0.22f)
                    drawLine(gridColor, Offset(cw / 3f, 0f), Offset(cw / 3f, ch), strokeWidth = 1.dp.toPx())
                    drawLine(gridColor, Offset(cw * 2f / 3f, 0f), Offset(cw * 2f / 3f, ch), strokeWidth = 1.dp.toPx())
                    drawLine(gridColor, Offset(0f, ch / 3f), Offset(cw, ch / 3f), strokeWidth = 1.dp.toPx())
                    drawLine(gridColor, Offset(0f, ch * 2f / 3f), Offset(cw, ch * 2f / 3f), strokeWidth = 1.dp.toPx())

                    val midY = ch / 2f
                    val midX = cw / 2f
                    val isLevel = abs(deviceRollDegrees) < 1.5f
                    val levelColor = if (isLevel) Color(0xFF00E676) else Color.White.copy(alpha = 0.72f)
                    drawLine(Color.White.copy(alpha = 0.35f), Offset(cw * 0.36f, midY), Offset(cw * 0.43f, midY), strokeWidth = 1.5.dp.toPx())
                    drawLine(Color.White.copy(alpha = 0.35f), Offset(cw * 0.57f, midY), Offset(cw * 0.64f, midY), strokeWidth = 1.5.dp.toPx())
                    rotate(degrees = -deviceRollDegrees.coerceIn(-45f, 45f), pivot = Offset(midX, midY)) {
                        drawLine(levelColor, Offset(cw * 0.44f, midY), Offset(cw * 0.56f, midY), strokeWidth = if (isLevel) 2.5.dp.toPx() else 1.8.dp.toPx())
                    }
                }

                // Focus reticle box
                focusPointNorm?.let { pt ->
                    val rx = pt.x * cw
                    val ry = pt.y * ch
                    val boxSize = 64.dp.toPx()
                    val half = boxSize / 2f
                    val bracketLen = 14.dp.toPx()
                    val reticleColor = Color(0xFFFFCC00)

                    drawLine(reticleColor, Offset(rx - half, ry - half), Offset(rx - half + bracketLen, ry - half), strokeWidth = 2.dp.toPx())
                    drawLine(reticleColor, Offset(rx - half, ry - half), Offset(rx - half, ry - half + bracketLen), strokeWidth = 2.dp.toPx())
                    drawLine(reticleColor, Offset(rx + half, ry - half), Offset(rx + half - bracketLen, ry - half), strokeWidth = 2.dp.toPx())
                    drawLine(reticleColor, Offset(rx + half, ry - half), Offset(rx + half, ry - half + bracketLen), strokeWidth = 2.dp.toPx())
                    drawLine(reticleColor, Offset(rx - half, ry + half), Offset(rx - half + bracketLen, ry + half), strokeWidth = 2.dp.toPx())
                    drawLine(reticleColor, Offset(rx - half, ry + half), Offset(rx - half, ry + half - bracketLen), strokeWidth = 2.dp.toPx())
                    drawLine(reticleColor, Offset(rx + half, ry + half), Offset(rx + half - bracketLen, ry + half), strokeWidth = 2.dp.toPx())
                    drawLine(reticleColor, Offset(rx + half, ry + half), Offset(rx + half, ry + half - bracketLen), strokeWidth = 2.dp.toPx())
                }

                // Live Aspect Ratio framing matte bars (4:3 / 16:9 / 1:1)
                if (aspectRatio != CameraAspectRatio.RATIO_4_3 && cw > 10f && ch > 10f) {
                    val portraitTargetRatio = 1f / aspectRatio.ratio
                    val currentRatio = cw / ch
                    val matteColor = Color(0xAA000000)
                    if (currentRatio > portraitTargetRatio) {
                        val frameW = ch * portraitTargetRatio
                        val barW = (cw - frameW) * 0.5f
                        drawRect(matteColor, topLeft = Offset(0f, 0f), size = androidx.compose.ui.geometry.Size(barW, ch))
                        drawRect(matteColor, topLeft = Offset(cw - barW, 0f), size = androidx.compose.ui.geometry.Size(barW, ch))
                    } else {
                        val frameH = cw / portraitTargetRatio
                        val barH = (ch - frameH) * 0.5f
                        drawRect(matteColor, topLeft = Offset(0f, 0f), size = androidx.compose.ui.geometry.Size(cw, barH))
                        drawRect(matteColor, topLeft = Offset(0f, ch - barH), size = androidx.compose.ui.geometry.Size(cw, barH))
                    }
                }
            }

            captureStatusText?.let { statusMsg ->
                Surface(
                    color = Color(0xCC1473E6),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 64.dp)
                ) {
                    Text(
                        text = statusMsg,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
            }

            if (isShutterFlashing) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.White.copy(alpha = 0.85f))
                )
            }
        }

        // ─── 2. TOP HUD BAR (DNG Pill | Flash | Timer | Grid | Close) ───
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Close Button
            IconButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onClose()
                },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_close),
                    contentDescription = "Close Camera",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }

            // DNG / JPG Pill Switcher (only enables DNG if hardware sensor supports RAW_SENSOR)
            Surface(
                color = if (isDngFormat && sensorSupportsRaw) SpectrumBlue else Color(0xFF262628),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, if (isDngFormat && sensorSupportsRaw) SpectrumBlue else Color(0xFF404040)),
                modifier = Modifier.clickable {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    if (sensorSupportsRaw) {
                        isDngFormat = !isDngFormat
                    } else {
                        cameraErrorText = "Sensor lacks RAW_SENSOR — using JPEG"
                    }
                }
            ) {
                Text(
                    text = if (isDngFormat && sensorSupportsRaw) "DNG" else "JPG",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }

            // Flash Mode Toggle
            IconButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    flashMode = (flashMode + 1) % 3
                },
                modifier = Modifier.size(36.dp)
            ) {
                val flashIcon = when (flashMode) {
                    0 -> R.drawable.ic_lr_flash_auto
                    1 -> R.drawable.ic_lr_flash_on
                    else -> R.drawable.ic_lr_flash_off
                }
                Icon(
                    painter = painterResource(flashIcon),
                    contentDescription = "Flash",
                    tint = if (flashMode == 1) Color(0xFFFFCC00) else Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }

            // Timer Toggle (0s / 2s / 5s / 10s)
            IconButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    timerSeconds = when (timerSeconds) {
                        0 -> 2
                        2 -> 5
                        5 -> 10
                        else -> 0
                    }
                },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_timer_self),
                    contentDescription = "Timer",
                    tint = if (timerSeconds > 0) SpectrumBlue else Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }

            // Aspect Ratio Switcher (4:3 | 16:9 | 1:1)
            Surface(
                color = if (aspectRatio != CameraAspectRatio.RATIO_4_3) SpectrumBlue else Color(0xFF262628),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, if (aspectRatio != CameraAspectRatio.RATIO_4_3) SpectrumBlue else Color(0xFF404040)),
                modifier = Modifier.clickable {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    aspectRatio = when (aspectRatio) {
                        CameraAspectRatio.RATIO_4_3 -> CameraAspectRatio.RATIO_16_9
                        CameraAspectRatio.RATIO_16_9 -> CameraAspectRatio.RATIO_1_1
                        CameraAspectRatio.RATIO_1_1 -> CameraAspectRatio.RATIO_4_3
                    }
                }
            ) {
                Text(
                    text = aspectRatio.label,
                    color = Color.White,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            // Capture Preset Switcher (STD | HDR | 1s | 2s)
            Surface(
                color = if (capturePreset != CameraCapturePreset.STD) SpectrumBlue else Color(0xFF262628),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, if (capturePreset != CameraCapturePreset.STD) SpectrumBlue else Color(0xFF404040)),
                modifier = Modifier.clickable {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    capturePreset = when (capturePreset) {
                        CameraCapturePreset.STD -> CameraCapturePreset.HDR
                        CameraCapturePreset.HDR -> CameraCapturePreset.LONG_1S
                        CameraCapturePreset.LONG_1S -> CameraCapturePreset.LONG_2S
                        CameraCapturePreset.LONG_2S -> CameraCapturePreset.STD
                    }
                }
            ) {
                Text(
                    text = capturePreset.label,
                    color = Color.White,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            // Grid Toggle
            IconButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    showGrid = !showGrid
                },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_grid_segmentation),
                    contentDescription = "Grid",
                    tint = if (showGrid) SpectrumBlue else Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // ─── 3. BOTTOM CONTROLS & SHUTTER DOCK ───
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xCC111112))
                .padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // PRO MODE PARAMETER WHEEL / SLIDER (Appears above pro buttons when selected)
            if (shootMode == CameraShootMode.PRO && activeProTarget != CameraProTarget.NONE) {
                Surface(
                    color = Color(0xFF1E1E22),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(0.5.dp, Color(0xFF383838)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    when (activeProTarget) {
                        CameraProTarget.EXP -> {
                            RampedSlider(
                                label = "Exposure Compensation",
                                value = proExposure,
                                minVal = -3.0f,
                                maxVal = 3.0f,
                                defaultValue = 0.0f,
                                isBipolar = true,
                                formatPattern = "%.1f EV",
                                onValueChange = { proExposure = it }
                            )
                        }
                        CameraProTarget.SEC -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(8.dp),
                                horizontalArrangement = Arrangement.SpaceAround
                            ) {
                                shutterSpeeds.forEachIndexed { idx, speed ->
                                    val isSel = idx == proShutterIndex
                                    Text(
                                        text = speed,
                                        color = if (isSel) SpectrumBlue else Color(0xFFAAAAAA),
                                        fontSize = 12.sp,
                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                        modifier = Modifier.clickable {
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                            proShutterIndex = idx
                                        }
                                    )
                                }
                            }
                        }
                        CameraProTarget.ISO -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(8.dp),
                                horizontalArrangement = Arrangement.SpaceAround
                            ) {
                                isoValues.forEachIndexed { idx, iso ->
                                    val isSel = idx == proIsoIndex
                                    Text(
                                        text = iso,
                                        color = if (isSel) SpectrumBlue else Color(0xFFAAAAAA),
                                        fontSize = 12.sp,
                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                        modifier = Modifier.clickable {
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                            proIsoIndex = idx
                                        }
                                    )
                                }
                            }
                        }
                        CameraProTarget.WB -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(8.dp),
                                horizontalArrangement = Arrangement.SpaceAround
                            ) {
                                wbPresets.forEachIndexed { idx, wb ->
                                    val isSel = idx == proWbIndex
                                    Text(
                                        text = wb,
                                        color = if (isSel) SpectrumBlue else Color(0xFFAAAAAA),
                                        fontSize = 12.sp,
                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                        modifier = Modifier.clickable {
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                            proWbIndex = idx
                                        }
                                    )
                                }
                            }
                        }
                        CameraProTarget.FOCUS -> {
                            Column(modifier = Modifier.padding(8.dp)) {
                                RampedSlider(
                                    label = "Focus Distance",
                                    value = proFocusDist,
                                    minVal = 0.0f,
                                    maxVal = 1.0f,
                                    defaultValue = 0.5f,
                                    isBipolar = false,
                                    formatPattern = "%.2f",
                                    onValueChange = { proFocusDist = it }
                                )
                                Spacer(Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        listOf(
                                            "Macro" to 0.10f,
                                            "Mid" to 0.50f,
                                            "Infinity" to 1.0f
                                        ).forEach { (lbl, dist) ->
                                            Surface(
                                                color = if (abs(proFocusDist - dist) < 0.12f) SpectrumBlue else Color(0xFF2C2C2E),
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier.clickable {
                                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                                    proFocusDist = dist
                                                }
                                            ) {
                                                Text(
                                                    text = lbl,
                                                    color = Color.White,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                    }

                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(if (isFocusPeakingEnabled) Color(0xFF00FF44) else Color(0xFF666666))
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "Highlight in-focus edges",
                                            color = if (isFocusPeakingEnabled) Color.White else Color(0xFFA0A0A0),
                                            fontSize = 11.sp
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Switch(
                                            checked = isFocusPeakingEnabled,
                                            onCheckedChange = { isFocusPeakingEnabled = it },
                                            modifier = Modifier.scale(0.8f)
                                        )
                                    }
                                }
                            }
                        }
                        else -> {}
                    }
                }
            }

            // PRO BUTTONS ROW (EXP | SEC | ISO | WB | FOCUS | RESET) (Screenshot 201435)
            if (shootMode == CameraShootMode.PRO) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val proItems = listOf(
                        CameraProTarget.EXP to ("EXP" to "${if (proExposure > 0) "+" else ""}${String.format(Locale.US, "%.1f", proExposure)}"),
                        CameraProTarget.SEC to ("SEC" to shutterSpeeds[proShutterIndex]),
                        CameraProTarget.ISO to ("ISO" to isoValues[proIsoIndex]),
                        CameraProTarget.WB to ("WB" to wbPresets[proWbIndex]),
                        CameraProTarget.FOCUS to ("FOCUS" to "${(proFocusDist * 100).toInt()}%")
                    )

                    proItems.forEach { (target, labels) ->
                        val (title, value) = labels
                        val isSelected = target == activeProTarget
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clickable {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    activeProTarget = if (activeProTarget == target) CameraProTarget.NONE else target
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = title,
                                color = if (isSelected) SpectrumBlue else Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = value,
                                color = if (isSelected) SpectrumBlue else Color(0xFF999999),
                                fontSize = 10.sp
                            )
                        }
                    }

                    // Reset Pro button
                    Text(
                        text = "RESET",
                        color = Color(0xFFB0B0B0),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                proExposure = 0f
                                proShutterIndex = 0
                                proIsoIndex = 0
                                proWbIndex = 0
                                proFocusDist = 0.5f
                                activeProTarget = CameraProTarget.NONE
                            }
                            .padding(4.dp)
                    )
                }
            }

            // MODE SWITCHER PILL (AUTO | PRO)
            Surface(
                color = Color(0xFF222224),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, Color(0xFF333333)),
                modifier = Modifier.padding(vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(3.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    listOf(CameraShootMode.AUTO, CameraShootMode.PRO).forEach { mode ->
                        val isSel = mode == shootMode
                        Surface(
                            color = if (isSel) Color(0xFF38383A) else Color.Transparent,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                shootMode = mode
                                if (mode == CameraShootMode.AUTO) activeProTarget = CameraProTarget.NONE
                            }
                        ) {
                            Text(
                                text = mode.name,
                                color = if (isSel) Color.White else Color(0xFF888888),
                                fontSize = 11.sp,
                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }

            // BOTTOM SHUTTER ROW (Exit Thumbnail | Shutter Button | Camera Flip)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 32.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Exit to gallery button
                Surface(
                    color = Color(0xFF222224),
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, Color(0xFF444444)),
                    modifier = Modifier
                        .size(44.dp)
                        .clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onClose()
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_back_chevron),
                            contentDescription = "Exit to Library",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Authentic Adobe Lightroom Shutter Button (72dp Outer Ring + 56dp Inner Circle)
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .clickable { capturePhoto() },
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokeW = 4.dp.toPx()
                        val rOuter = size.minDimension / 2f - strokeW / 2f
                        drawCircle(
                            color = Color.White,
                            radius = rOuter,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokeW)
                        )
                        // Inner trigger solid circle
                        val rInner = rOuter - 8.dp.toPx()
                        drawCircle(
                            color = Color.White,
                            radius = rInner
                        )
                    }
                }

                // Camera Flip / Lens Switcher
                IconButton(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        isRearCamera = !isRearCamera
                    },
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_camera_flip),
                        contentDescription = "Flip Camera",
                        tint = Color.White,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        }
    }
}

private fun decodeDownscaledCapture(bytes: ByteArray): Bitmap? {
    val opts = android.graphics.BitmapFactory.Options().apply {
        inJustDecodeBounds = true
    }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    val maxDim = maxOf(opts.outWidth, opts.outHeight)
    var sample = 1
    while (maxDim / sample > 2048) sample *= 2
    val decOpts = android.graphics.BitmapFactory.Options().apply {
        inSampleSize = sample
    }
    return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decOpts)
}

private fun applyAspectRatioCropToJpegBytes(bytes: ByteArray, aspectRatio: CameraAspectRatio): ByteArray {
    if (aspectRatio == CameraAspectRatio.RATIO_4_3) return bytes
    val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return bytes
    val cropped = cropBitmapToAspectRatio(bmp, aspectRatio)
    if (cropped === bmp) {
        bmp.recycle()
        return bytes
    }
    val out = java.io.ByteArrayOutputStream()
    cropped.compress(Bitmap.CompressFormat.JPEG, 94, out)
    cropped.recycle()
    bmp.recycle()
    return out.toByteArray()
}

private fun cropBitmapToAspectRatio(src: Bitmap, aspectRatio: CameraAspectRatio): Bitmap {
    val w = src.width
    val h = src.height
    if (w <= 2 || h <= 2) return src
    val isLandscape = w >= h
    val targetRatio = if (isLandscape) aspectRatio.ratio else (1f / aspectRatio.ratio)
    val currentRatio = w.toFloat() / h.toFloat()
    if (abs(currentRatio - targetRatio) < 0.02f) return src
    val cropW: Int
    val cropH: Int
    if (currentRatio > targetRatio) {
        cropH = h
        cropW = (h * targetRatio).roundToInt().coerceIn(2, w)
    } else {
        cropW = w
        cropH = (w / targetRatio).roundToInt().coerceIn(2, h)
    }
    val x0 = ((w - cropW) / 2).coerceIn(0, w - cropW)
    val y0 = ((h - cropH) / 2).coerceIn(0, h - cropH)
    return Bitmap.createBitmap(src, x0, y0, cropW, cropH)
}

private fun fuseHdrBracketBitmaps(frames: List<Bitmap>): Bitmap {
    if (frames.size == 1) return frames.first().copy(Bitmap.Config.ARGB_8888, false)
    val ref = frames.first()
    val w = ref.width
    val h = ref.height
    val count = w * h
    val sumR = FloatArray(count)
    val sumG = FloatArray(count)
    val sumB = FloatArray(count)
    val sumW = FloatArray(count)
    val rowPx = IntArray(count)
    for (bmp in frames) {
        val aligned = if (bmp.width != w || bmp.height != h) Bitmap.createScaledBitmap(bmp, w, h, true) else bmp
        aligned.getPixels(rowPx, 0, w, 0, 0, w, h)
        for (i in 0 until count) {
            val c = rowPx[i]
            val r = ((c shr 16) and 0xFF) / 255f
            val g = ((c shr 8) and 0xFF) / 255f
            val b = (c and 0xFF) / 255f
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            val diff = (lum - 0.5f) / 0.24f
            val wt = kotlin.math.exp((-0.5f * diff * diff).toDouble()).toFloat().coerceAtLeast(0.02f)
            sumR[i] += r * wt
            sumG[i] += g * wt
            sumB[i] += b * wt
            sumW[i] += wt
        }
        if (aligned !== bmp && !aligned.isRecycled) aligned.recycle()
    }
    val out = IntArray(count)
    for (i in 0 until count) {
        val inv = 1f / sumW[i].coerceAtLeast(1e-4f)
        val r = (sumR[i] * inv * 255f).roundToInt().coerceIn(0, 255)
        val g = (sumG[i] * inv * 255f).roundToInt().coerceIn(0, 255)
        val b = (sumB[i] * inv * 255f).roundToInt().coerceIn(0, 255)
        out[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
    return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
}

private fun blendLongExposureBitmaps(frames: List<Bitmap>): Bitmap {
    if (frames.size == 1) return frames.first().copy(Bitmap.Config.ARGB_8888, false)
    val ref = frames.first()
    val w = ref.width
    val h = ref.height
    val count = w * h
    val accR = IntArray(count)
    val accG = IntArray(count)
    val accB = IntArray(count)
    val rowPx = IntArray(count)
    for (bmp in frames) {
        val aligned = if (bmp.width != w || bmp.height != h) Bitmap.createScaledBitmap(bmp, w, h, true) else bmp
        aligned.getPixels(rowPx, 0, w, 0, 0, w, h)
        for (i in 0 until count) {
            val c = rowPx[i]
            accR[i] += (c shr 16) and 0xFF
            accG[i] += (c shr 8) and 0xFF
            accB[i] += c and 0xFF
        }
        if (aligned !== bmp && !aligned.isRecycled) aligned.recycle()
    }
    val n = frames.size.coerceAtLeast(1)
    val out = IntArray(count)
    for (i in 0 until count) {
        out[i] = (0xFF shl 24) or ((accR[i] / n) shl 16) or ((accG[i] / n) shl 8) or (accB[i] / n)
    }
    return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
}
