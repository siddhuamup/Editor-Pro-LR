package com.cleanlr.ui.camera

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageFormat
import android.graphics.Paint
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
import android.location.Location
import android.location.LocationManager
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
import android.view.KeyEvent
import android.view.Surface
import android.view.TextureView
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.cleanlr.R
import com.cleanlr.export.ExportMetadataWriter
import com.cleanlr.model.BasicAdjustments
import com.cleanlr.model.ColorGrading
import com.cleanlr.model.ColorGradingWheel
import com.cleanlr.model.EditRecipe
import com.cleanlr.model.EffectsAdjustments
import com.cleanlr.storage.LibraryAlbum
import com.cleanlr.storage.LocalDocumentStore
import com.cleanlr.ui.components.*
import com.cleanlr.ui.theme.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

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
    PANO("PANO"),
    LONG_1S("1s"),
    LONG_2S("2s")
}

enum class CameraFilmProfile(val label: String, val lrProfileName: String) {
    ORIGINAL("Original", "Adobe Color"),
    HIGH_CONTRAST("High Contrast", "Artistic 01"),
    FLAT("Flat", "Adobe Neutral"),
    WARM("Warm", "Vintage 02"),
    BW("B&W", "Adobe Monochrome"),
    FILM("Film", "Film-Inspired 01"),
    VIVID("Vivid", "Adobe Vivid")
}

private const val CAM_TAG = "CleanLrCamera2"
private const val PREF_CAMERA = "cleanlr_camera_prefs"
private const val KEY_FILM_PROFILE = "film_profile"
private const val KEY_SHOW_FILM_STRIP = "show_film_strip"
private const val KEY_ADD_COPYRIGHT = "add_copyright_enabled"
private const val KEY_COPYRIGHT_TEXT = "copyright_text"
private const val KEY_GEO_TAG = "geo_tag_photos"
private const val KEY_VOLUME_SHUTTER = "volume_keys_shutter"
private const val KEY_MAX_BRIGHTNESS = "max_screen_brightness"
private const val KEY_AUTO_ALBUM_ID = "auto_add_album_id"
private const val KEY_FILE_NAMING_TPL = "file_naming_template"
private const val KEY_CUSTOM_PREFIX = "custom_naming_prefix"

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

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
    val activity = remember(context) { context.findActivity() }
    val prefs = remember(context) { context.getSharedPreferences(PREF_CAMERA, Context.MODE_PRIVATE) }
    val docStore = remember(context) { LocalDocumentStore(context) }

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

    // Live Film / Profile Preview Strip State
    var showFilmStrip by remember {
        mutableStateOf(prefs.getBoolean(KEY_SHOW_FILM_STRIP, false))
    }
    var selectedFilmProfile by remember {
        val savedLabel = prefs.getString(KEY_FILM_PROFILE, CameraFilmProfile.ORIGINAL.label)
        mutableStateOf(
            CameraFilmProfile.values().firstOrNull { it.label == savedLabel } ?: CameraFilmProfile.ORIGINAL
        )
    }

    // Camera Settings Modal State (Persisted in SharedPreferences)
    var showSettingsModal by remember { mutableStateOf(false) }
    var addCopyrightEnabled by remember { mutableStateOf(prefs.getBoolean(KEY_ADD_COPYRIGHT, false)) }
    var copyrightText by remember { mutableStateOf(prefs.getString(KEY_COPYRIGHT_TEXT, "") ?: "") }
    var geoTagEnabled by remember { mutableStateOf(prefs.getBoolean(KEY_GEO_TAG, true)) }
    var volumeKeysAsShutter by remember { mutableStateOf(prefs.getBoolean(KEY_VOLUME_SHUTTER, true)) }
    var maxScreenBrightness by remember { mutableStateOf(prefs.getBoolean(KEY_MAX_BRIGHTNESS, false)) }
    var autoAddAlbumId by remember { mutableStateOf(prefs.getString(KEY_AUTO_ALBUM_ID, "") ?: "") }
    var fileNamingTemplate by remember {
        mutableStateOf(prefs.getString(KEY_FILE_NAMING_TPL, "LR_CAP_YYYYMMDD") ?: "LR_CAP_YYYYMMDD")
    }
    var customNamingPrefix by remember {
        mutableStateOf(prefs.getString(KEY_CUSTOM_PREFIX, "CL_") ?: "CL_")
    }
    var availableAlbums by remember { mutableStateOf<List<LibraryAlbum>>(emptyList()) }

    LaunchedEffect(showSettingsModal) {
        if (showSettingsModal) {
            availableAlbums = withContext(Dispatchers.IO) { docStore.loadAlbums() }
        }
    }

    // Pro Mode Parameters
    var activeProTarget by remember { mutableStateOf(CameraProTarget.NONE) }
    var proExposure by remember { mutableFloatStateOf(0.0f) } // -3.0 .. +3.0 EV
    var proShutterIndex by remember { mutableIntStateOf(0) } // 0=Auto
    var proIsoIndex by remember { mutableIntStateOf(0) } // 0=Auto
    var proWbIndex by remember { mutableIntStateOf(0) } // 0=Auto
    var proFocusDist by remember { mutableFloatStateOf(0.5f) } // 0.0 (near) .. 1.0 (far)
    var isFocusPeakingEnabled by remember { mutableStateOf(true) }
    var isZebraEnabled by remember { mutableStateOf(false) }
    var isLiveHistogramEnabled by remember { mutableStateOf(true) }

    // Viewfinder & Reticle + Live SensorManager Horizon Tilt + Live Pro Histogram
    var focusPointNorm by remember { mutableStateOf<Offset?>(Offset(0.5f, 0.5f)) }
    var isShutterFlashing by remember { mutableStateOf(false) }
    var deviceRollDegrees by remember { mutableFloatStateOf(0f) }
    var peakingOverlayBmp by remember { mutableStateOf<Bitmap?>(null) }
    var liveViewfinderHistogram by remember { mutableStateOf<FloatArray?>(null) }

    val shutterSpeeds = listOf("AUTO", "1/4000", "1/2000", "1/1000", "1/500", "1/250", "1/125", "1/60", "1/30", "1/15", "1/4", "1s")
    val shutterNsValues = listOf(0L, 250_000L, 500_000L, 1_000_000L, 2_000_000L, 4_000_000L, 8_000_000L, 16_666_666L, 33_333_333L, 66_666_666L, 250_000_000L, 1_000_000_000L)
    val isoValues = listOf("AUTO", "50", "100", "200", "400", "800", "1600", "3200", "6400")
    val wbPresets = listOf("AUTO", "Daylight", "Cloudy", "Shade", "Tungsten", "Fluorescent")

    // Max Screen Brightness Window Integration
    val initialWindowBrightness = remember(activity) {
        activity?.window?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    }
    DisposableEffect(activity, maxScreenBrightness) {
        val win = activity?.window
        if (win != null) {
            val lp = win.attributes
            lp.screenBrightness = if (maxScreenBrightness) 1.0f else initialWindowBrightness
            win.attributes = lp
        }
        onDispose {
            if (win != null) {
                val lp = win.attributes
                lp.screenBrightness = initialWindowBrightness
                win.attributes = lp
            }
        }
    }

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
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/StudioRAW")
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

    fun finalizeCapturedAssetSideEffects(uri: Uri, profile: CameraFilmProfile, isRawDng: Boolean) {
        val recipeKey = LocalDocumentStore.recipeKeyForUri(uri.toString())
        val recipeToPersist = if (isRawDng) {
            buildRecipeForFilmProfile(profile, assetId = recipeKey)
        } else {
            EditRecipe(assetId = recipeKey, profile = profile.lrProfileName)
        }
        if (profile != CameraFilmProfile.ORIGINAL || isRawDng) {
            docStore.saveRecipeDirect(recipeKey, recipeToPersist)
        }
        if (autoAddAlbumId.isNotBlank()) {
            docStore.addPhotosToAlbum(autoAddAlbumId, listOf(uri.toString()))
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
        val activeProfile = selectedFilmProfile
        val useGeo = geoTagEnabled
        val namingTpl = fileNamingTemplate
        val namingPrefix = customNamingPrefix
        scope.launch(Dispatchers.IO) {
            var published: Uri? = null
            try {
                val dngCreator = DngCreator(chars, safeCapRes)
                if (useGeo) {
                    resolveLastKnownLocation(context)?.let { loc ->
                        runCatching { dngCreator.setLocation(loc) }
                    }
                }
                val fileName = resolveCaptureFilename(
                    defaultPrefix = "LR_CAP",
                    template = namingTpl,
                    customPrefix = namingPrefix,
                    stamp = stamp,
                    ext = "dng"
                )
                published = saveAndPublishCapturedBytes(fileName, "image/x-adobe-dng") { out ->
                    dngCreator.writeImage(out, safeRawImg)
                }
                dngCreator.close()
                if (published != null) {
                    finalizeCapturedAssetSideEffects(published, activeProfile, isRawDng = true)
                }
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

    LaunchedEffect(hasCameraPermission, shootMode, activeProTarget, isFocusPeakingEnabled, isZebraEnabled, isLiveHistogramEnabled) {
        val peakingOn = hasCameraPermission && shootMode == CameraShootMode.PRO && (activeProTarget == CameraProTarget.FOCUS || isFocusPeakingEnabled)
        val zebraOn = hasCameraPermission && shootMode == CameraShootMode.PRO && isZebraEnabled
        val histoOn = hasCameraPermission && shootMode == CameraShootMode.PRO && isLiveHistogramEnabled
        if (!peakingOn && !zebraOn && !histoOn) {
            peakingOverlayBmp = null
            liveViewfinderHistogram = null
            return@LaunchedEffect
        }
        while (isActive) {
            val tv = textureViewRef
            if (tv != null && tv.isAvailable && surfaceTextureReady != null) {
                val sample = withContext(Dispatchers.Main) {
                    if (tv.isAvailable) runCatching { tv.getBitmap(160, 120) }.getOrNull() else null
                }
                if (sample != null) {
                    val (overlayBmp, histoBins) = withContext(Dispatchers.Default) {
                        val w = sample.width
                        val h = sample.height
                        val px = IntArray(w * h)
                        try {
                            sample.getPixels(px, 0, w, 0, 0, w, h)
                        } finally {
                            if (!sample.isRecycled) sample.recycle()
                        }
                        val lum = IntArray(w * h)
                        val rawBins = if (histoOn) IntArray(64) else null
                        for (i in 0 until w * h) {
                            val c = px[i]
                            val l = (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
                            lum[i] = l
                            if (rawBins != null) { rawBins[(l shr 2).coerceIn(0, 63)]++ }
                        }
                        val normBins = rawBins?.let { bins ->
                            val maxCount = (bins.maxOrNull() ?: 1).coerceAtLeast(1).toFloat()
                            FloatArray(64) { idx -> (bins[idx] / maxCount).coerceIn(0f, 1f) }
                        }
                        val bmp = if (peakingOn || zebraOn) {
                            val out = IntArray(w * h)
                            for (y in 1 until h - 1) {
                                val row = y * w
                                for (x in 1 until w - 1) {
                                    val idx = row + x
                                    if (zebraOn && lum[idx] >= 244 && (((x + y) shr 1) and 1) == 0) {
                                        out[idx] = android.graphics.Color.argb(195, 255, 72, 66)
                                    } else if (peakingOn) {
                                        val gx = -lum[(y - 1) * w + x - 1] + lum[(y - 1) * w + x + 1] -
                                            2 * lum[row + x - 1] + 2 * lum[row + x + 1] -
                                            lum[(y + 1) * w + x - 1] + lum[(y + 1) * w + x + 1]
                                        val gy = -lum[(y - 1) * w + x - 1] - 2 * lum[(y - 1) * w + x] - lum[(y - 1) * w + x + 1] +
                                            lum[(y + 1) * w + x - 1] + 2 * lum[(y + 1) * w + x] + lum[(y + 1) * w + x + 1]
                                        if (abs(gx) + abs(gy) > 165) {
                                            out[idx] = android.graphics.Color.argb(195, 0, 255, 68)
                                        }
                                    }
                                }
                            }
                            Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
                        } else null
                        Pair(bmp, normBins)
                    }
                    peakingOverlayBmp = overlayBmp
                    liveViewfinderHistogram = histoBins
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
                    val activeProfile = selectedFilmProfile
                    val useCopyright = addCopyrightEnabled && copyrightText.isNotBlank()
                    val cpyText = copyrightText.trim()
                    val useGeo = geoTagEnabled
                    val namingTpl = fileNamingTemplate
                    val namingPrefix = customNamingPrefix
                    scope.launch(Dispatchers.IO) {
                        val processedBytes = applyAspectProfileAndMetadataToJpegBytes(
                            context = context,
                            bytes = bytes,
                            aspectRatio = aspectRatio,
                            filmProfile = activeProfile,
                            copyrightText = if (useCopyright) cpyText else null,
                            geoTagEnabled = useGeo
                        )
                        val fileName = resolveCaptureFilename(
                            defaultPrefix = "LR_CAP",
                            template = namingTpl,
                            customPrefix = namingPrefix,
                            stamp = stamp,
                            ext = "jpg"
                        )
                        val uri = saveAndPublishCapturedBytes(fileName, "image/jpeg") { out -> out.write(processedBytes) }
                        if (uri != null) {
                            finalizeCapturedAssetSideEffects(uri, activeProfile, isRawDng = false)
                            withContext(Dispatchers.Main) { onPhotoCaptured(uri) }
                        }
                    }
                }, handler)
                createdJpgReader = jpgReader
                jpegReaderRef = jpgReader

                if (hasRaw && !rawSizes.isNullOrEmpty()) {
                    val rawSize = rawSizes.maxByOrNull { it.width * it.height }
                    if (rawSize != null) {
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

            if (capturePreset == CameraCapturePreset.HDR || capturePreset == CameraCapturePreset.PANO || capturePreset == CameraCapturePreset.LONG_1S || capturePreset == CameraCapturePreset.LONG_2S) {
                val jpgSurface = jpegReaderRef?.surface ?: return@launch
                val frameCount = when (capturePreset) {
                    CameraCapturePreset.HDR -> 3
                    CameraCapturePreset.PANO -> 4
                    CameraCapturePreset.LONG_1S -> 4
                    CameraCapturePreset.LONG_2S -> 6
                    else -> 1
                }
                val aeRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
                val aeStep = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0.333f
                val stepDelayMs = when (capturePreset) {
                    CameraCapturePreset.PANO -> 650L
                    CameraCapturePreset.LONG_1S -> 220L
                    CameraCapturePreset.LONG_2S -> 310L
                    else -> 40L
                }
                val collectedFrames = mutableListOf<Bitmap>()
                try {
                    for (idx in 0 until frameCount) {
                        captureStatusText = when (capturePreset) {
                            CameraCapturePreset.HDR -> "HDR Bracket ${idx + 1}/$frameCount..."
                            CameraCapturePreset.PANO -> "Pan Slowly -> Frame ${idx + 1}/$frameCount..."
                            else -> "Long Exp ${idx + 1}/$frameCount..."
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
                    captureStatusText = when (capturePreset) {
                        CameraCapturePreset.HDR -> "Aligning & Fusing HDR..."
                        CameraCapturePreset.PANO -> "Stitching Panorama..."
                        else -> "Aligning & Blending Light..."
                    }
                    val activeProfile = selectedFilmProfile
                    val useCopyright = addCopyrightEnabled && copyrightText.isNotBlank()
                    val cpyText = copyrightText.trim()
                    val useGeo = geoTagEnabled
                    val namingTpl = fileNamingTemplate
                    val namingPrefix = customNamingPrefix

                    val merged = withContext(Dispatchers.Default) {
                        val combined = when (capturePreset) {
                            CameraCapturePreset.HDR -> fuseHdrBracketBitmaps(collectedFrames)
                            CameraCapturePreset.PANO -> com.cleanlr.engine.hdr.MultiFrameCaptureEngine.stitchPanorama(collectedFrames)
                                ?: collectedFrames.first().copy(Bitmap.Config.ARGB_8888, false)
                            else -> blendLongExposureBitmaps(collectedFrames)
                        }
                        collectedFrames.forEach { if (it !== combined && !it.isRecycled) it.recycle() }
                        val cropped = cropBitmapToAspectRatio(combined, aspectRatio).also { c ->
                            if (c !== combined && !combined.isRecycled) combined.recycle()
                        }
                        applyFilmProfileToBitmap(cropped, activeProfile).also { graded ->
                            if (graded !== cropped && !cropped.isRecycled) cropped.recycle()
                        }
                    }
                    val rawOut = ByteArrayOutputStream().apply {
                        merged.compress(Bitmap.CompressFormat.JPEG, 94, this)
                    }.toByteArray()
                    merged.recycle()

                    val finalBytes = withContext(Dispatchers.IO) {
                        injectCaptureExif(
                            context = context,
                            jpegBytes = rawOut,
                            sourceBytes = null,
                            copyrightText = if (useCopyright) cpyText else null,
                            geoTagEnabled = useGeo
                        )
                    }
                    val fileName = resolveCaptureFilename(
                        defaultPrefix = "LR_${capturePreset.name}",
                        template = namingTpl,
                        customPrefix = namingPrefix,
                        stamp = stamp,
                        ext = "jpg"
                    )
                    val published = withContext(Dispatchers.IO) {
                        saveAndPublishCapturedBytes(fileName, "image/jpeg") { out ->
                            out.write(finalBytes)
                        }?.also { uri ->
                            finalizeCapturedAssetSideEffects(uri, activeProfile, isRawDng = false)
                        }
                    }
                    captureStatusText = null
                    if (published != null) onPhotoCaptured(published)
                    return@launch
                }
                captureStatusText = null
            }

            val wantDng = isDngFormat && sensorSupportsRaw && rawReaderRef != null
            val targetSurface = (if (wantDng) rawReaderRef?.surface else jpegReaderRef?.surface)
                ?: jpegReaderRef?.surface
                ?: return@launch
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

    // Volume Keys as Shutter via Window.Callback + Focus fallback
    val volumeShutterEnabledState = rememberUpdatedState(volumeKeysAsShutter && !showSettingsModal)
    val captureActionState = rememberUpdatedState<() -> Unit>({ capturePhoto() })
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    DisposableEffect(activity) {
        val win: Window? = activity?.window
        val origCallback = win?.callback
        if (win != null && origCallback != null) {
            val wrapper = object : Window.Callback by origCallback {
                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    if (volumeShutterEnabledState.value &&
                        (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
                    ) {
                        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                            captureActionState.value.invoke()
                        }
                        return true
                    }
                    return origCallback.dispatchKeyEvent(event)
                }
            }
            win.callback = wrapper
            onDispose {
                if (win.callback === wrapper) {
                    win.callback = origCallback
                }
            }
        } else {
            onDispose { }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                val nativeCode = keyEvent.nativeKeyEvent.keyCode
                if (volumeShutterEnabledState.value &&
                    (nativeCode == KeyEvent.KEYCODE_VOLUME_UP || nativeCode == KeyEvent.KEYCODE_VOLUME_DOWN)
                ) {
                    if (keyEvent.type == KeyEventType.KeyDown && keyEvent.nativeKeyEvent.repeatCount == 0) {
                        captureActionState.value.invoke()
                    }
                    true
                } else {
                    false
                }
            }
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
                    update = { tv ->
                        val cm = filmProfileColorMatrix(selectedFilmProfile)
                        if (cm == null) {
                            tv.setLayerPaint(null)
                        } else {
                            tv.setLayerPaint(Paint().apply { colorFilter = ColorMatrixColorFilter(cm) })
                        }
                        tv.invalidate()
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
            if (peakBmp != null && !peakBmp.isRecycled && shootMode == CameraShootMode.PRO && (activeProTarget == CameraProTarget.FOCUS || isFocusPeakingEnabled || isZebraEnabled)) {
                Image(
                    bitmap = peakBmp.asImageBitmap(),
                    contentDescription = "Focus peaking and zebra overlay",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = androidx.compose.ui.layout.ContentScale.FillBounds
                )
            }

            // Phase 4 Pro Viewfinder HUD: Live 64-bin Luminance Histogram + Zebra Clipping Toggle
            if (shootMode == CameraShootMode.PRO) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 12.dp, end = 12.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val histBins = liveViewfinderHistogram
                    if (isLiveHistogramEnabled && histBins != null && histBins.size == 64) {
                        Box(
                            modifier = Modifier
                                .width(116.dp)
                                .height(42.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.Black.copy(alpha = 0.58f))
                                .border(0.75.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                                .clickable { isLiveHistogramEnabled = false }
                                .padding(horizontal = 4.dp, vertical = 4.dp)
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val stepX = size.width / 63f
                                val path = Path().apply {
                                    moveTo(0f, size.height)
                                    for (i in 0 until 64) {
                                        lineTo(i * stepX, size.height * (1f - histBins[i] * 0.92f))
                                    }
                                    lineTo(size.width, size.height)
                                    close()
                                }
                                drawPath(path = path, color = Color.White.copy(alpha = 0.72f))
                                if (histBins[63] > 0.25f) {
                                    drawCircle(color = Color(0xFFFF5252), radius = 2.5.dp.toPx(), center = Offset(size.width - 3.dp.toPx(), 3.dp.toPx()))
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!isLiveHistogramEnabled) {
                            Surface(
                                color = Color.Black.copy(alpha = 0.58f),
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.18f)),
                                modifier = Modifier.clickable { isLiveHistogramEnabled = true }
                            ) {
                                Text("HIST", color = Color.White.copy(alpha = 0.85f), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
                            }
                        }
                        Surface(
                            color = if (isZebraEnabled) Color(0xFFD32F2F).copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.58f),
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(0.75.dp, if (isZebraEnabled) Color(0xFFFF8A80) else Color.White.copy(alpha = 0.18f)),
                            modifier = Modifier.clickable { isZebraEnabled = !isZebraEnabled }
                        ) {
                            Text("ZEBRA", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
                        }
                    }
                }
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
                    color = spectrum_400_blue.copy(alpha = 0.80f),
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

        // ─── 2. TOP HUD BAR (Close | DNG | Flash | Timer | Ratio | Preset | Grid | Film | Settings) ───
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onClose()
                },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_close),
                    contentDescription = "Close Camera",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }

            Surface(
                color = if (isDngFormat && sensorSupportsRaw) SpectrumBlue else SpectrumElevated,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, if (isDngFormat && sensorSupportsRaw) SpectrumBlue else SpectrumBorder),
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
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }

            IconButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    flashMode = (flashMode + 1) % 3
                },
                modifier = Modifier.size(32.dp)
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
                    modifier = Modifier.size(18.dp)
                )
            }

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
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_timer_self),
                    contentDescription = "Timer",
                    tint = if (timerSeconds > 0) SpectrumBlue else Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }

            Surface(
                color = if (aspectRatio != CameraAspectRatio.RATIO_4_3) SpectrumBlue else SpectrumElevated,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, if (aspectRatio != CameraAspectRatio.RATIO_4_3) SpectrumBlue else SpectrumBorder),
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
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                )
            }

            Surface(
                color = if (capturePreset != CameraCapturePreset.STD) SpectrumBlue else SpectrumElevated,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, if (capturePreset != CameraCapturePreset.STD) SpectrumBlue else SpectrumBorder),
                modifier = Modifier.clickable {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    capturePreset = when (capturePreset) {
                        CameraCapturePreset.STD -> CameraCapturePreset.HDR
                        CameraCapturePreset.HDR -> CameraCapturePreset.PANO
                        CameraCapturePreset.PANO -> CameraCapturePreset.LONG_1S
                        CameraCapturePreset.LONG_1S -> CameraCapturePreset.LONG_2S
                        CameraCapturePreset.LONG_2S -> CameraCapturePreset.STD
                    }
                }
            ) {
                Text(
                    text = capturePreset.label,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                )
            }

            IconButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    showGrid = !showGrid
                },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_grid_segmentation),
                    contentDescription = "Grid",
                    tint = if (showGrid) SpectrumBlue else Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }

            // Live Film / Profile Strip Toggle
            IconButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    showFilmStrip = !showFilmStrip
                    prefs.edit().putBoolean(KEY_SHOW_FILM_STRIP, showFilmStrip).apply()
                },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_profiles),
                    contentDescription = "Film Profiles",
                    tint = if (showFilmStrip || selectedFilmProfile != CameraFilmProfile.ORIGINAL) SpectrumBlue else Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }

            // Settings Gear Button
            IconButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    showSettingsModal = true
                },
                modifier = Modifier.size(32.dp)
            ) {
                SettingsGearIcon(
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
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
            // Live Film / Profile Preview Horizontal Strip
            if (showFilmStrip) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CameraFilmProfile.values().forEach { profile ->
                        val isSel = profile == selectedFilmProfile
                        val cm = remember(profile) { filmProfileColorMatrix(profile) }
                        Surface(
                            color = if (isSel) SpectrumBlue.copy(alpha = 0.22f) else SpectrumElevated,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                width = if (isSel) 1.5.dp else 0.8.dp,
                                color = if (isSel) SpectrumBlue else SpectrumBorder
                            ),
                            modifier = Modifier.clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                selectedFilmProfile = profile
                                prefs.edit().putString(KEY_FILM_PROFILE, profile.label).apply()
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(CircleShape)
                                        .background(
                                            Brush.linearGradient(
                                                listOf(Color(0xFF4A90E2), Color(0xFFE69D53), Color(0xFF33B864))
                                            )
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (cm != null) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_lr_profiles),
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = profile.label,
                                    color = if (isSel) Color.White else Color(0xFFCCCCCC),
                                    fontSize = 11.5.sp,
                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }

            // PRO MODE INTERACTIVE WHEEL RULERS & SLIDERS (Appears above pro buttons when selected)
            if (shootMode == CameraShootMode.PRO && activeProTarget != CameraProTarget.NONE) {
                Surface(
                    color = SpectrumSurface,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(0.5.dp, SpectrumBorder),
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
                            CameraWheelRuler(
                                title = "Shutter Speed",
                                items = shutterSpeeds,
                                selectedIndex = proShutterIndex,
                                onSelect = { proShutterIndex = it }
                            )
                        }
                        CameraProTarget.ISO -> {
                            CameraWheelRuler(
                                title = "ISO Sensitivity",
                                items = isoValues,
                                selectedIndex = proIsoIndex,
                                onSelect = { proIsoIndex = it }
                            )
                        }
                        CameraProTarget.WB -> {
                            CameraWheelRuler(
                                title = "White Balance",
                                items = wbPresets,
                                selectedIndex = proWbIndex,
                                onSelect = { proWbIndex = it }
                            )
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
                                        SpectrumSwitch(
                                            checked = isFocusPeakingEnabled,
                                            onCheckedChange = { isFocusPeakingEnabled = it },
                                            modifier = Modifier.scale(0.85f)
                                        )
                                    }
                                }
                            }
                        }
                        else -> {}
                    }
                }
            }

            // PRO BUTTONS ROW (EXP | SEC | ISO | WB | FOCUS | RESET)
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
                            style = Stroke(width = strokeW)
                        )
                        val rInner = rOuter - 8.dp.toPx()
                        drawCircle(
                            color = Color.White,
                            radius = rInner
                        )
                    }
                }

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

    if (showSettingsModal) {
        CameraSettingsModalDialog(
            addCopyrightEnabled = addCopyrightEnabled,
            onAddCopyrightEnabledChange = {
                addCopyrightEnabled = it
                prefs.edit().putBoolean(KEY_ADD_COPYRIGHT, it).apply()
            },
            copyrightText = copyrightText,
            onCopyrightTextChange = {
                copyrightText = it
                prefs.edit().putString(KEY_COPYRIGHT_TEXT, it).apply()
            },
            geoTagEnabled = geoTagEnabled,
            onGeoTagEnabledChange = {
                geoTagEnabled = it
                prefs.edit().putBoolean(KEY_GEO_TAG, it).apply()
            },
            volumeKeysAsShutter = volumeKeysAsShutter,
            onVolumeKeysAsShutterChange = {
                volumeKeysAsShutter = it
                prefs.edit().putBoolean(KEY_VOLUME_SHUTTER, it).apply()
            },
            maxScreenBrightness = maxScreenBrightness,
            onMaxScreenBrightnessChange = {
                maxScreenBrightness = it
                prefs.edit().putBoolean(KEY_MAX_BRIGHTNESS, it).apply()
            },
            albums = availableAlbums,
            selectedAlbumId = autoAddAlbumId,
            onSelectedAlbumIdChange = {
                autoAddAlbumId = it
                prefs.edit().putString(KEY_AUTO_ALBUM_ID, it).apply()
            },
            onCreateQuickCameraAlbum = {
                val created = docStore.createAlbum("Camera Captures")
                availableAlbums = docStore.loadAlbums()
                autoAddAlbumId = created.id
                prefs.edit().putString(KEY_AUTO_ALBUM_ID, created.id).apply()
            },
            fileNamingTemplate = fileNamingTemplate,
            onFileNamingTemplateChange = {
                fileNamingTemplate = it
                prefs.edit().putString(KEY_FILE_NAMING_TPL, it).apply()
            },
            customPrefix = customNamingPrefix,
            onCustomPrefixChange = {
                customNamingPrefix = it
                prefs.edit().putString(KEY_CUSTOM_PREFIX, it).apply()
            },
            onDismiss = { showSettingsModal = false }
        )
    }
}

@Composable
private fun CameraWheelRuler(
    title: String,
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val scrollState = rememberScrollState()
    val maxCharLen = remember(items) { items.maxOfOrNull { it.length } ?: 4 }
    val itemWidthDp = if (maxCharLen > 6) 80.dp else 62.dp
    val itemWidthPx = with(density) { itemWidthDp.toPx() }
    val selectedIdxState = rememberUpdatedState(selectedIndex)
    val onSelectState = rememberUpdatedState(onSelect)

    // Scroll to selectedIndex when changed programmatically (tap / RESET)
    LaunchedEffect(selectedIndex, itemWidthPx) {
        if (!scrollState.isScrollInProgress) {
            val targetPx = (selectedIndex * itemWidthPx).roundToInt()
            if (abs(scrollState.value - targetPx) > 2) {
                scrollState.animateScrollTo(targetPx)
            }
        }
    }

    // Track drag/fling and snap nearest item to centered active indicator
    LaunchedEffect(scrollState, itemWidthPx) {
        var wasScrolling = false
        snapshotFlow { scrollState.value to scrollState.isScrollInProgress }
            .collect { (scrollVal, inProgress) ->
                val nearest = (scrollVal / itemWidthPx).roundToInt().coerceIn(0, items.lastIndex)
                if (inProgress) {
                    wasScrolling = true
                    if (nearest != selectedIdxState.value) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onSelectState.value.invoke(nearest)
                    }
                } else if (wasScrolling) {
                    wasScrolling = false
                    if (nearest != selectedIdxState.value) {
                        onSelectState.value.invoke(nearest)
                    }
                    val targetPx = (nearest * itemWidthPx).roundToInt()
                    if (abs(scrollVal - targetPx) > 1) {
                        scrollState.animateScrollTo(targetPx)
                    }
                }
            }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title.uppercase(Locale.US),
                color = SpectrumTextSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.8.sp
            )
            Text(
                text = items.getOrElse(selectedIndex) { "" },
                color = SpectrumBlue,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(4.dp))
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            val sidePadding = ((maxWidth - itemWidthDp) / 2f).coerceAtLeast(0.dp)
            val totalRulerWidth = itemWidthDp * items.size + sidePadding * 2f

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .horizontalScroll(scrollState)
            ) {
                Column(
                    modifier = Modifier.width(totalRulerWidth)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = sidePadding),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        items.forEachIndexed { idx, label ->
                            val isSel = idx == selectedIndex
                            Box(
                                modifier = Modifier
                                    .width(itemWidthDp)
                                    .height(26.dp)
                                    .clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        onSelect(idx)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    color = if (isSel) Color.White else Color(0xFF8E8E96),
                                    fontSize = if (isSel) 12.5.sp else 11.sp,
                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }

                    // Tick-mark Ruler Canvas
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(18.dp)
                    ) {
                        val sidePadPx = sidePadding.toPx()
                        val subDivs = 4
                        val yBottom = size.height
                        for (i in items.indices) {
                            val centerX = sidePadPx + (i + 0.5f) * itemWidthPx
                            val isSel = i == selectedIndex
                            drawLine(
                                color = if (isSel) SpectrumBlue else Color(0xFF9C9CA4),
                                start = Offset(centerX, yBottom - 12.dp.toPx()),
                                end = Offset(centerX, yBottom),
                                strokeWidth = if (isSel) 2.dp.toPx() else 1.4.dp.toPx()
                            )
                            if (i < items.lastIndex) {
                                for (sub in 1 until subDivs) {
                                    val subX = centerX + (itemWidthPx * sub / subDivs.toFloat())
                                    drawLine(
                                        color = Color(0xFF56565E),
                                        start = Offset(subX, yBottom - 6.dp.toPx()),
                                        end = Offset(subX, yBottom),
                                        strokeWidth = 1.dp.toPx()
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Centered Active Indicator Needle & Triangle
            Canvas(
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(14.dp)
                    .fillMaxHeight()
            ) {
                val cx = size.width / 2f
                val tri = Path().apply {
                    moveTo(cx - 4.dp.toPx(), 0f)
                    lineTo(cx + 4.dp.toPx(), 0f)
                    lineTo(cx, 5.dp.toPx())
                    close()
                }
                drawPath(tri, color = SpectrumBlue)
                drawLine(
                    color = SpectrumBlue,
                    start = Offset(cx, size.height - 16.dp.toPx()),
                    end = Offset(cx, size.height),
                    strokeWidth = 2.dp.toPx()
                )
            }
        }
    }
}

@Composable
private fun SettingsGearIcon(
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val rOuter = size.minDimension * 0.44f
        val rInner = size.minDimension * 0.28f
        val toothLen = size.minDimension * 0.14f
        val strokeW = (size.minDimension * 0.11f).coerceAtLeast(1.5f)
        drawCircle(
            color = tint,
            radius = rInner,
            center = Offset(cx, cy),
            style = Stroke(width = strokeW)
        )
        for (i in 0 until 8) {
            val angle = Math.toRadians((i * 45).toDouble())
            val sx = cx + ((rOuter - toothLen) * cos(angle)).toFloat()
            val sy = cy + ((rOuter - toothLen) * sin(angle)).toFloat()
            val ex = cx + (rOuter * cos(angle)).toFloat()
            val ey = cy + (rOuter * sin(angle)).toFloat()
            drawLine(color = tint, start = Offset(sx, sy), end = Offset(ex, ey), strokeWidth = strokeW)
        }
    }
}

@Composable
private fun CameraSettingsModalDialog(
    addCopyrightEnabled: Boolean,
    onAddCopyrightEnabledChange: (Boolean) -> Unit,
    copyrightText: String,
    onCopyrightTextChange: (String) -> Unit,
    geoTagEnabled: Boolean,
    onGeoTagEnabledChange: (Boolean) -> Unit,
    volumeKeysAsShutter: Boolean,
    onVolumeKeysAsShutterChange: (Boolean) -> Unit,
    maxScreenBrightness: Boolean,
    onMaxScreenBrightnessChange: (Boolean) -> Unit,
    albums: List<LibraryAlbum>,
    selectedAlbumId: String,
    onSelectedAlbumIdChange: (String) -> Unit,
    onCreateQuickCameraAlbum: () -> Unit,
    fileNamingTemplate: String,
    onFileNamingTemplateChange: (String) -> Unit,
    customPrefix: String,
    onCustomPrefixChange: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var albumMenuExpanded by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = LrModalBg,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(0.8.dp, LrHairlineBorder),
            tonalElevation = 0.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Camera Settings",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_close),
                            contentDescription = "Close",
                            tint = SpectrumTextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                HorizontalDivider(color = SpectrumBorder)

                CameraSettingsSwitchRow(
                    title = "Add Copyright",
                    subtitle = "Embeds copyright & artist EXIF on capture",
                    checked = addCopyrightEnabled,
                    onCheckedChange = onAddCopyrightEnabledChange
                )
                if (addCopyrightEnabled) {
                    OutlinedTextField(
                        value = copyrightText,
                        onValueChange = onCopyrightTextChange,
                        label = { Text("Copyright notice (e.g. © 2026 Studio)", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = spectrumTextFieldColors()
                    )
                }

                CameraSettingsSwitchRow(
                    title = "Geo-tag Photos",
                    subtitle = "Include device GPS coordinates when available",
                    checked = geoTagEnabled,
                    onCheckedChange = onGeoTagEnabledChange
                )

                CameraSettingsSwitchRow(
                    title = "Volume Keys as Shutter",
                    subtitle = "Capture photo using Volume Up / Down",
                    checked = volumeKeysAsShutter,
                    onCheckedChange = onVolumeKeysAsShutterChange
                )

                CameraSettingsSwitchRow(
                    title = "Max Screen Brightness",
                    subtitle = "Boost display brightness while framing shots",
                    checked = maxScreenBrightness,
                    onCheckedChange = onMaxScreenBrightnessChange
                )

                HorizontalDivider(color = SpectrumBorder)

                // Auto-Add to Album Picker
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "AUTO-ADD TO ALBUM",
                        color = SpectrumTextSecondary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.8.sp
                    )
                    val activeAlbumName = albums.firstOrNull { it.id == selectedAlbumId }?.name ?: "None"
                    Box {
                        Surface(
                            color = Color(0xFF28282E),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, SpectrumBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { albumMenuExpanded = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(activeAlbumName, color = Color.White, fontSize = 13.sp)
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_chevron_down),
                                    contentDescription = null,
                                    tint = SpectrumTextSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = albumMenuExpanded,
                            onDismissRequest = { albumMenuExpanded = false },
                            modifier = Modifier.spectrumMenuSurface()
                        ) {
                            DropdownMenuItem(
                                text = { Text("None") },
                                onClick = {
                                    onSelectedAlbumIdChange("")
                                    albumMenuExpanded = false
                                }
                            )
                            albums.forEach { album ->
                                DropdownMenuItem(
                                    text = { Text(album.name) },
                                    onClick = {
                                        onSelectedAlbumIdChange(album.id)
                                        albumMenuExpanded = false
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("+ Create 'Camera Captures' Album", color = SpectrumBlue) },
                                onClick = {
                                    onCreateQuickCameraAlbum()
                                    albumMenuExpanded = false
                                }
                            )
                        }
                    }
                }

                // File Naming Template
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "FILE NAMING TEMPLATE",
                        color = SpectrumTextSecondary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.8.sp
                    )
                    listOf("LR_CAP_YYYYMMDD", "IMG_YYYYMMDD", "Custom Prefix").forEach { tpl ->
                        val isSel = fileNamingTemplate == tpl
                        Surface(
                            color = if (isSel) SpectrumAccentContainer else Color(0xFF26262C),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, if (isSel) SpectrumBlue else SpectrumBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onFileNamingTemplateChange(tpl) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(tpl, color = Color.White, fontSize = 12.5.sp, fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal)
                                if (isSel) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_lr_select_checkmark),
                                        contentDescription = null,
                                        tint = SpectrumBlue,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                    if (fileNamingTemplate == "Custom Prefix") {
                        OutlinedTextField(
                            value = customPrefix,
                            onValueChange = onCustomPrefixChange,
                            label = { Text("Custom Filename Prefix", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = SpectrumBlue,
                                unfocusedBorderColor = SpectrumBorder,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            )
                        )
                    }
                }

                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = SpectrumBlue, contentColor = Color.White),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Done", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun CameraSettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = SpectrumTextSecondary, fontSize = 11.sp)
        }
        SpectrumSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

private fun filmProfileColorMatrix(profile: CameraFilmProfile): ColorMatrix? {
    return when (profile) {
        CameraFilmProfile.ORIGINAL -> null
        CameraFilmProfile.HIGH_CONTRAST -> {
            val scale = 1.32f
            val trans = 128f * (1f - scale)
            ColorMatrix(
                floatArrayOf(
                    scale, 0f, 0f, 0f, trans,
                    0f, scale, 0f, 0f, trans,
                    0f, 0f, scale, 0f, trans,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        }
        CameraFilmProfile.FLAT -> {
            val sat = ColorMatrix().apply { setSaturation(0.84f) }
            val scale = 0.78f
            val trans = 28f
            val tone = ColorMatrix(
                floatArrayOf(
                    scale, 0f, 0f, 0f, trans,
                    0f, scale, 0f, 0f, trans,
                    0f, 0f, scale, 0f, trans,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            sat.postConcat(tone)
            sat
        }
        CameraFilmProfile.WARM -> {
            val sat = ColorMatrix().apply { setSaturation(1.08f) }
            val tone = ColorMatrix(
                floatArrayOf(
                    1.12f, 0f, 0f, 0f, 6f,
                    0f, 1.03f, 0f, 0f, 2f,
                    0f, 0f, 0.88f, 0f, -4f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            sat.postConcat(tone)
            sat
        }
        CameraFilmProfile.BW -> {
            val sat = ColorMatrix().apply { setSaturation(0f) }
            val scale = 1.18f
            val trans = 128f * (1f - scale)
            val tone = ColorMatrix(
                floatArrayOf(
                    scale, 0f, 0f, 0f, trans,
                    0f, scale, 0f, 0f, trans,
                    0f, 0f, scale, 0f, trans,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            sat.postConcat(tone)
            sat
        }
        CameraFilmProfile.FILM -> {
            val sat = ColorMatrix().apply { setSaturation(0.90f) }
            val tone = ColorMatrix(
                floatArrayOf(
                    1.08f, 0f, 0f, 0f, 8f,
                    0f, 1.05f, 0f, 0f, 6f,
                    0f, 0f, 0.96f, 0f, 10f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            sat.postConcat(tone)
            sat
        }
        CameraFilmProfile.VIVID -> {
            val sat = ColorMatrix().apply { setSaturation(1.38f) }
            val scale = 1.12f
            val trans = 128f * (1f - scale)
            val tone = ColorMatrix(
                floatArrayOf(
                    scale, 0f, 0f, 0f, trans,
                    0f, scale, 0f, 0f, trans,
                    0f, 0f, scale, 0f, trans,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            sat.postConcat(tone)
            sat
        }
    }
}

private fun buildRecipeForFilmProfile(profile: CameraFilmProfile, assetId: String): EditRecipe {
    return when (profile) {
        CameraFilmProfile.ORIGINAL -> EditRecipe(assetId = assetId, profile = profile.lrProfileName)
        CameraFilmProfile.HIGH_CONTRAST -> EditRecipe(
            assetId = assetId,
            profile = profile.lrProfileName,
            basic = BasicAdjustments(contrast = 35f, highlights = -12f, blacks = -10f)
        )
        CameraFilmProfile.FLAT -> EditRecipe(
            assetId = assetId,
            profile = profile.lrProfileName,
            basic = BasicAdjustments(contrast = -24f, shadows = 22f, blacks = 18f, saturation = -15f)
        )
        CameraFilmProfile.WARM -> EditRecipe(
            assetId = assetId,
            profile = profile.lrProfileName,
            basic = BasicAdjustments(temperature = 6450f, tint = 6f, vibrance = 12f)
        )
        CameraFilmProfile.BW -> EditRecipe(
            assetId = assetId,
            profile = profile.lrProfileName,
            isBlackAndWhite = true,
            basic = BasicAdjustments(contrast = 20f, saturation = -100f, vibrance = -100f)
        )
        CameraFilmProfile.FILM -> EditRecipe(
            assetId = assetId,
            profile = profile.lrProfileName,
            basic = BasicAdjustments(contrast = 10f, blacks = 16f, saturation = -10f),
            effects = EffectsAdjustments(grainAmount = 20f, grainSize = 28f),
            colorGrading = ColorGrading(
                shadows = ColorGradingWheel(hue = 215f, saturation = 16f),
                highlights = ColorGradingWheel(hue = 42f, saturation = 18f)
            )
        )
        CameraFilmProfile.VIVID -> EditRecipe(
            assetId = assetId,
            profile = profile.lrProfileName,
            basic = BasicAdjustments(contrast = 15f, vibrance = 35f, saturation = 18f)
        )
    }.syncLegacyFields()
}

private fun applyFilmProfileToBitmap(src: Bitmap, profile: CameraFilmProfile): Bitmap {
    val cm = filmProfileColorMatrix(profile) ?: return src
    val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(cm)
    }
    canvas.drawBitmap(src, 0f, 0f, paint)
    return out
}

private fun resolveCaptureFilename(
    defaultPrefix: String,
    template: String,
    customPrefix: String,
    stamp: String,
    ext: String
): String {
    val sanitizedPrefix = when (template) {
        "IMG_YYYYMMDD" -> "IMG"
        "Custom Prefix" -> customPrefix.trim().ifBlank { "CL" }.replace(Regex("[/\\\\:*?\"<>|\\s]+"), "_")
        else -> defaultPrefix
    }
    val sep = if (sanitizedPrefix.endsWith("_") || sanitizedPrefix.endsWith("-")) "" else "_"
    return "$sanitizedPrefix$sep$stamp.$ext"
}

private fun resolveLastKnownLocation(context: Context): Location? {
    val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!hasFine && !hasCoarse) return null
    val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
    val providers = buildList {
        if (hasFine) add(LocationManager.GPS_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
    }
    var best: Location? = null
    for (p in providers) {
        val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: continue
        if (best == null || loc.time > best.time) best = loc
    }
    return best
}

private fun applyAspectProfileAndMetadataToJpegBytes(
    context: Context,
    bytes: ByteArray,
    aspectRatio: CameraAspectRatio,
    filmProfile: CameraFilmProfile,
    copyrightText: String?,
    geoTagEnabled: Boolean
): ByteArray {
    val needsPixelTransform = aspectRatio != CameraAspectRatio.RATIO_4_3 || filmProfile != CameraFilmProfile.ORIGINAL
    val encodedBytes = if (!needsPixelTransform) {
        bytes
    } else {
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return bytes
        val cropped = cropBitmapToAspectRatio(bmp, aspectRatio)
        val graded = applyFilmProfileToBitmap(cropped, filmProfile)
        val out = ByteArrayOutputStream()
        graded.compress(Bitmap.CompressFormat.JPEG, 94, out)
        if (graded !== cropped && !graded.isRecycled) graded.recycle()
        if (cropped !== bmp && !cropped.isRecycled) cropped.recycle()
        if (!bmp.isRecycled) bmp.recycle()
        out.toByteArray()
    }
    return injectCaptureExif(
        context = context,
        jpegBytes = encodedBytes,
        sourceBytes = if (needsPixelTransform) bytes else null,
        copyrightText = copyrightText,
        geoTagEnabled = geoTagEnabled
    )
}

private fun injectCaptureExif(
    context: Context,
    jpegBytes: ByteArray,
    sourceBytes: ByteArray?,
    copyrightText: String?,
    geoTagEnabled: Boolean
): ByteArray {
    val needsExifTouch = !copyrightText.isNullOrBlank() || !geoTagEnabled || sourceBytes != null || geoTagEnabled
    if (!needsExifTouch) return jpegBytes
    return runCatching {
        val tempFile = File.createTempFile("cam_exif_", ".jpg", context.cacheDir)
        try {
            tempFile.writeBytes(jpegBytes)
            val targetExif = ExifInterface(tempFile.absolutePath)
            if (sourceBytes != null) {
                val srcExif = ByteArrayInputStream(sourceBytes).use { ExifInterface(it) }
                ExportMetadataWriter.copyExifTags(srcExif, targetExif, stripLocationInfo = !geoTagEnabled)
                srcExif.getAttribute(ExifInterface.TAG_ORIENTATION)?.let {
                    targetExif.setAttribute(ExifInterface.TAG_ORIENTATION, it)
                }
            }
            if (!copyrightText.isNullOrBlank()) {
                targetExif.setAttribute(ExifInterface.TAG_COPYRIGHT, copyrightText)
                targetExif.setAttribute(ExifInterface.TAG_ARTIST, copyrightText)
            }
            if (geoTagEnabled) {
                resolveLastKnownLocation(context)?.let { loc ->
                    targetExif.setGpsInfo(loc)
                }
            } else {
                listOf(
                    ExifInterface.TAG_GPS_LATITUDE,
                    ExifInterface.TAG_GPS_LATITUDE_REF,
                    ExifInterface.TAG_GPS_LONGITUDE,
                    ExifInterface.TAG_GPS_LONGITUDE_REF,
                    ExifInterface.TAG_GPS_ALTITUDE,
                    ExifInterface.TAG_GPS_ALTITUDE_REF
                ).forEach { targetExif.setAttribute(it, null) }
            }
            targetExif.saveAttributes()
            tempFile.readBytes()
        } finally {
            runCatching { tempFile.delete() }
        }
    }.getOrDefault(jpegBytes)
}

private fun decodeDownscaledCapture(bytes: ByteArray): Bitmap? {
    val opts = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
    }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    val maxDim = maxOf(opts.outWidth, opts.outHeight)
    var sample = 1
    while (maxDim / sample > 2048) sample *= 2
    val decOpts = BitmapFactory.Options().apply {
        inSampleSize = sample
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decOpts)
}

private fun cropBitmapToAspectRatio(src: Bitmap, aspectRatio: CameraAspectRatio): Bitmap {
    if (aspectRatio == CameraAspectRatio.RATIO_4_3) return src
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

private fun computeLuminanceArray(pixels: IntArray): FloatArray {
    return FloatArray(pixels.size) { i ->
        val c = pixels[i]
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        0.299f * r + 0.587f * g + 0.114f * b
    }
}

/**
 * Fast gain-normalized translational luminance alignment within [-maxShift..+maxShift] px
 * against the reference middle exposure frame so handheld captures align before fusion.
 */
private fun findTranslationalShift(
    refLum: FloatArray,
    curLum: FloatArray,
    w: Int,
    h: Int,
    maxShift: Int = 8
): Pair<Int, Int> {
    if (w < maxShift * 4 || h < maxShift * 4) return 0 to 0
    val xStart = (w * 0.12f).toInt().coerceAtLeast(maxShift)
    val xEnd = (w * 0.88f).toInt().coerceAtMost(w - maxShift - 1)
    val yStart = (h * 0.12f).toInt().coerceAtLeast(maxShift)
    val yEnd = (h * 0.88f).toInt().coerceAtMost(h - maxShift - 1)
    if (xEnd <= xStart || yEnd <= yStart) return 0 to 0

    val stepX = ((xEnd - xStart) / 40).coerceAtLeast(1)
    val stepY = ((yEnd - yStart) / 40).coerceAtLeast(1)

    var refSum = 0.0
    var curSum = 0.0
    var sampleCount = 0
    var sy = yStart
    while (sy <= yEnd) {
        val row = sy * w
        var sx = xStart
        while (sx <= xEnd) {
            refSum += refLum[row + sx]
            curSum += curLum[row + sx]
            sampleCount++
            sx += stepX
        }
        sy += stepY
    }
    if (sampleCount == 0) return 0 to 0
    val gainScale = (refSum / curSum.coerceAtLeast(1.0)).toFloat().coerceIn(0.25f, 4.0f)

    var bestDx = 0
    var bestDy = 0
    var bestSad = Float.MAX_VALUE

    for (dy in -maxShift..maxShift) {
        for (dx in -maxShift..maxShift) {
            var sad = 0f
            var y = yStart
            while (y <= yEnd) {
                val refRow = y * w
                val curRow = (y + dy) * w
                var x = xStart
                while (x <= xEnd) {
                    val diff = abs(curLum[curRow + x + dx] * gainScale - refLum[refRow + x])
                    sad += diff
                    x += stepX
                }
                y += stepY
            }
            if (sad < bestSad) {
                bestSad = sad
                bestDx = dx
                bestDy = dy
            }
        }
    }
    return bestDx to bestDy
}

private fun fuseHdrBracketBitmaps(frames: List<Bitmap>): Bitmap {
    if (frames.size == 1) return frames.first().copy(Bitmap.Config.ARGB_8888, false)
    val refIdx = frames.size / 2
    val ref = frames[refIdx]
    val w = ref.width
    val h = ref.height
    val count = w * h

    val refPx = IntArray(count)
    ref.getPixels(refPx, 0, w, 0, 0, w, h)
    val refLum = computeLuminanceArray(refPx)
    val refMean = (refLum.average().toFloat()).coerceAtLeast(1f)

    val sumR = FloatArray(count)
    val sumG = FloatArray(count)
    val sumB = FloatArray(count)
    val sumW = FloatArray(count)
    val rowPx = IntArray(count)

    for ((idx, bmp) in frames.withIndex()) {
        val framePx: IntArray
        val dx: Int
        val dy: Int
        val gainScale: Float
        if (idx == refIdx) {
            framePx = refPx
            dx = 0
            dy = 0
            gainScale = 1f
        } else {
            val resized = if (bmp.width != w || bmp.height != h) Bitmap.createScaledBitmap(bmp, w, h, true) else bmp
            resized.getPixels(rowPx, 0, w, 0, 0, w, h)
            if (resized !== bmp && !resized.isRecycled) resized.recycle()
            val curLum = computeLuminanceArray(rowPx)
            val shift = findTranslationalShift(refLum, curLum, w, h, maxShift = 8)
            dx = shift.first
            dy = shift.second
            val curMean = (curLum.average().toFloat()).coerceAtLeast(1f)
            gainScale = (refMean / curMean).coerceIn(0.25f, 4.0f)
            framePx = rowPx
        }

        for (y in 0 until h) {
            val sy = (y + dy).coerceIn(0, h - 1)
            val dstRow = y * w
            val srcRow = sy * w
            for (x in 0 until w) {
                val sx = (x + dx).coerceIn(0, w - 1)
                val i = dstRow + x
                val c = framePx[srcRow + sx]
                val r = ((c shr 16) and 0xFF) / 255f
                val g = ((c shr 8) and 0xFF) / 255f
                val b = (c and 0xFF) / 255f
                val lum = 0.299f * r + 0.587f * g + 0.114f * b
                val diff = (lum - 0.5f) / 0.24f
                var wt = kotlin.math.exp((-0.5f * diff * diff).toDouble()).toFloat().coerceAtLeast(0.02f)

                // De-ghosting penalty when aligned mid-tone luminance diverges strongly from middle reference
                if (idx != refIdx) {
                    val refL = refLum[i] / 255f
                    if (refL in 0.08f..0.92f && lum in 0.08f..0.92f) {
                        val normDelta = abs((lum * gainScale) - refL)
                        if (normDelta > 0.22f) {
                            wt *= 0.15f
                        }
                    }
                }

                sumR[i] += r * wt
                sumG[i] += g * wt
                sumB[i] += b * wt
                sumW[i] += wt
            }
        }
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
    val refIdx = frames.size / 2
    val ref = frames[refIdx]
    val w = ref.width
    val h = ref.height
    val count = w * h

    val refPx = IntArray(count)
    ref.getPixels(refPx, 0, w, 0, 0, w, h)
    val refLum = computeLuminanceArray(refPx)

    val accR = IntArray(count)
    val accG = IntArray(count)
    val accB = IntArray(count)
    val rowPx = IntArray(count)

    for ((idx, bmp) in frames.withIndex()) {
        val framePx: IntArray
        val dx: Int
        val dy: Int
        if (idx == refIdx) {
            framePx = refPx
            dx = 0
            dy = 0
        } else {
            val resized = if (bmp.width != w || bmp.height != h) Bitmap.createScaledBitmap(bmp, w, h, true) else bmp
            resized.getPixels(rowPx, 0, w, 0, 0, w, h)
            if (resized !== bmp && !resized.isRecycled) resized.recycle()
            val curLum = computeLuminanceArray(rowPx)
            val shift = findTranslationalShift(refLum, curLum, w, h, maxShift = 8)
            dx = shift.first
            dy = shift.second
            framePx = rowPx
        }

        for (y in 0 until h) {
            val sy = (y + dy).coerceIn(0, h - 1)
            val dstRow = y * w
            val srcRow = sy * w
            for (x in 0 until w) {
                val sx = (x + dx).coerceIn(0, w - 1)
                val i = dstRow + x
                val c = framePx[srcRow + sx]
                accR[i] += (c shr 16) and 0xFF
                accG[i] += (c shr 8) and 0xFF
                accB[i] += c and 0xFF
            }
        }
    }

    val n = frames.size.coerceAtLeast(1)
    val out = IntArray(count)
    for (i in 0 until count) {
        out[i] = (0xFF shl 24) or ((accR[i] / n) shl 16) or ((accG[i] / n) shl 8) or (accB[i] / n)
    }
    return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
}
