package com.cleanlr.ui.editor

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.view.HapticFeedbackConstants
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.ui.res.painterResource
import com.cleanlr.R
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cleanlr.engine.HistogramData
import com.cleanlr.engine.RenderPipeline
import com.cleanlr.engine.SplineInterpolator
import com.cleanlr.model.CurvePoint
import com.cleanlr.model.EditRecipe
import com.cleanlr.model.GridOverlayType
import com.cleanlr.model.InfoOverlayMode
import com.cleanlr.model.ToneCurves
import com.cleanlr.ui.theme.SpectrumBlue
import com.cleanlr.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * LoupeGLView — Native OpenGL ES 3.0 Viewport
 *
 * Tip 105: preserveEGLContextOnPause = true prevents expensive shader & FBO recompilation on pause.
 * Tip 107: setZoomFilter switches between GL_LINEAR and GL_NEAREST at 400%+ zoom.
 * Tips 92–95: Hardware split-screen before/after wipe.
 */
class LoupeGLView(context: Context) : GLSurfaceView(context) {

    private val renderer = LoupeRenderer(context)
    private var currentBitmap: Bitmap? = null

    init {
        setEGLContextClientVersion(3)
        // Tip 105: Preserve EGL context when app pauses to avoid shader/FBO recompilation
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun setBitmap(bitmap: Bitmap, onHistogramExtracted: (HistogramData) -> Unit) {
        if (currentBitmap === bitmap) return
        currentBitmap = bitmap
        renderer.onHistogramUpdated = { histo ->
            post { onHistogramExtracted(histo) }
        }
        queueEvent {
            renderer.loadBitmap(bitmap)
            requestRender()
        }
    }

    fun updateRecipe(
        recipe: EditRecipe,
        altClippingMode: Int,
        showOriginal: Boolean,
        splitPosition: Float? = null,
        isSplitHorizontal: Boolean = false,
        isCropActive: Boolean = false
    ) {
        queueEvent {
            renderer.updateRecipe(recipe, altClippingMode, showOriginal, splitPosition, isSplitHorizontal, isCropActive)
            requestRender()
        }
    }

    fun setZoomFilter(isNearest: Boolean) {
        queueEvent {
            renderer.setZoomFilter(isNearest)
            requestRender()
        }
    }

    // Tips 201 & 202: 3D Film Emulation LUTs
    fun setFilm3dLut(lut: com.cleanlr.engine.stage.Film3dLut, intensity: Float) {
        queueEvent {
            renderer.setFilm3dLut(lut, intensity)
            requestRender()
        }
    }

    // Phase 3: Upload 5-Stage Optical Lens Blur textures (Clean-Plate + AlphaMatte + 16-bit Depth)
    fun setOpticalBlurPack(pack: com.cleanlr.ai.AiVisionPipeline.OpticalBlurPack?) {
        queueEvent {
            renderer.setOpticalBlurPack(pack)
            requestRender()
        }
    }

    fun setVisualizeDepth(active: Boolean) {
        queueEvent {
            renderer.setVisualizeDepth(active)
            requestRender()
        }
    }

    fun setActiveMaskBitmap(bitmap: Bitmap?) {
        queueEvent {
            renderer.setActiveMaskBitmap(bitmap)
            requestRender()
        }
    }

    fun setLayerMaskBitmaps(bitmaps: Map<String, Bitmap>) {
        queueEvent {
            renderer.setLayerMaskBitmaps(bitmaps)
            requestRender()
        }
    }

    fun setPointColorVisualize(active: Boolean) {
        queueEvent {
            renderer.setPointColorVisualize(active)
            requestRender()
        }
    }

    fun releaseGL() {
        queueEvent {
            renderer.release()
        }
        onPause()
    }
}

class LoupeRenderer(private val context: Context) : GLSurfaceView.Renderer {

    private var pipeline: RenderPipeline? = null
    private var currentBitmap: Bitmap? = null
    private var currentRecipe = EditRecipe()
    private var altClippingMode = 0
    private var showOriginal = false
    private var splitPosition: Float? = null
    private var isSplitHorizontal = false
    private var isCropActive = false
    private var film3dLut = com.cleanlr.engine.stage.Film3dLut.NONE
    private var film3dLutIntensity = 1.0f
    private var currentOpticalPack: com.cleanlr.ai.AiVisionPipeline.OpticalBlurPack? = null
    private var currentActiveMaskBitmap: Bitmap? = null
    private var currentLayerMaskBitmaps: Map<String, Bitmap>? = null
    private var currentVisualizeDepth = false
    private var currentPointColorVisualize = false
    private var currentZoomNearest = false
    private var lastCurves: ToneCurves? = null
    private var lastHistogramExtractMs: Long = 0L
    private var surfaceWidth = 0
    private var surfaceHeight = 0

    var onHistogramUpdated: ((HistogramData) -> Unit)? = null

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        lastCurves = null
        lastHistogramExtractMs = 0L
        pipeline = RenderPipeline(context).apply {
            initGL()
            setFilm3dLut(film3dLut, film3dLutIntensity)
            setZoomFilter(currentZoomNearest)
            isLensBlurVisualizeDepth = currentVisualizeDepth
            isPointColorVisualizeActive = currentPointColorVisualize
            if (surfaceWidth > 0 && surfaceHeight > 0) {
                setSurfaceSize(surfaceWidth, surfaceHeight)
            }
        }
        // Re-upload all retained GPU textures seamlessly if Android recreated the EGL context after pause/background
        currentBitmap?.takeIf { !it.isRecycled }?.let {
            pipeline?.loadBitmap(it)
        }
        currentOpticalPack?.takeIf {
            !it.decontaminatedForeground.isRecycled &&
                !it.cleanBackgroundPlate.isRecycled &&
                !it.alphaMatte.isRecycled &&
                !it.depthMap16Bit.isRecycled
        }?.let {
            pipeline?.uploadOpticalBlurPack(it)
        }
        val activeMask = currentActiveMaskBitmap
        if (activeMask != null && !activeMask.isRecycled) {
            pipeline?.uploadMaskBitmap(activeMask)
        } else {
            pipeline?.clearMaskTexture()
        }
        currentLayerMaskBitmaps?.let { layers ->
            val validLayers = layers.filterValues { !it.isRecycled }
            if (validLayers.isNotEmpty()) {
                pipeline?.uploadLayerMaskBitmaps(validLayers)
            }
        }
    }

    fun setOpticalBlurPack(pack: com.cleanlr.ai.AiVisionPipeline.OpticalBlurPack?) {
        currentOpticalPack = pack
        val p = pipeline
        if (p != null) {
            if (pack != null &&
                !pack.decontaminatedForeground.isRecycled &&
                !pack.cleanBackgroundPlate.isRecycled &&
                !pack.alphaMatte.isRecycled &&
                !pack.depthMap16Bit.isRecycled
            ) {
                p.uploadOpticalBlurPack(pack)
            } else {
                p.clearOpticalBlurPack()
            }
        }
    }

    fun setVisualizeDepth(active: Boolean) {
        currentVisualizeDepth = active
        pipeline?.isLensBlurVisualizeDepth = active
    }

    fun setActiveMaskBitmap(bitmap: Bitmap?) {
        currentActiveMaskBitmap = bitmap
        val p = pipeline
        if (p != null) {
            if (bitmap != null && !bitmap.isRecycled) {
                p.uploadMaskBitmap(bitmap)
            } else {
                p.clearMaskTexture()
            }
        }
    }

    fun setLayerMaskBitmaps(bitmaps: Map<String, Bitmap>) {
        currentLayerMaskBitmaps = bitmaps
        val p = pipeline
        if (p != null) {
            p.uploadLayerMaskBitmaps(bitmaps.filterValues { !it.isRecycled })
        }
    }

    fun setPointColorVisualize(active: Boolean) {
        currentPointColorVisualize = active
        pipeline?.isPointColorVisualizeActive = active
    }

    fun setFilm3dLut(lut: com.cleanlr.engine.stage.Film3dLut, intensity: Float) {
        film3dLut = lut
        film3dLutIntensity = intensity
        pipeline?.setFilm3dLut(lut, intensity)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        surfaceWidth = width
        surfaceHeight = height
        pipeline?.setSurfaceSize(width, height)
        GLES30.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (surfaceWidth > 0 && surfaceHeight > 0) {
            GLES30.glViewport(0, 0, surfaceWidth, surfaceHeight)
        }
        GLES30.glClearColor(0.0f, 0.0f, 0.0f, 1.0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        // Only recompute & upload 256-entry tone curve LUT when curves actually changed
        val curves = currentRecipe.curves
        if (curves != lastCurves) {
            val lutData = SplineInterpolator.generateLut256(curves)
            pipeline?.updateToneCurve(lutData)
            lastCurves = curves
        }
        pipeline?.render(currentRecipe, altClippingMode, showOriginal, splitPosition, isSplitHorizontal, isCropActive)

        // Throttle GPU histogram extraction to ~15fps (66ms) to prevent 60fps Main-thread recomposition storms
        val nowMs = android.os.SystemClock.uptimeMillis()
        if (nowMs - lastHistogramExtractMs >= 66L) {
            lastHistogramExtractMs = nowMs
            pipeline?.extractHistogram()?.let { histo ->
                onHistogramUpdated?.invoke(histo)
            }
        }
    }

    fun loadBitmap(bitmap: Bitmap) {
        currentBitmap = bitmap
        if (pipeline != null && !bitmap.isRecycled) {
            pipeline?.loadBitmap(bitmap)
        }
    }

    fun updateRecipe(
        recipe: EditRecipe,
        clippingMode: Int,
        original: Boolean,
        splitPos: Float? = null,
        splitHorizontal: Boolean = false,
        cropActive: Boolean = false
    ) {
        currentRecipe = recipe
        altClippingMode = clippingMode
        showOriginal = original
        splitPosition = splitPos
        isSplitHorizontal = splitHorizontal
        isCropActive = cropActive
    }

    fun setZoomFilter(isNearest: Boolean) {
        currentZoomNearest = isNearest
        pipeline?.setZoomFilter(isNearest)
    }

    fun release() {
        pipeline?.release()
        pipeline = null
        lastCurves = null
    }
}

/**
 * Pro LoupeCanvas — Tips 81–125 Complete Implementation:
 *
 * 81: Fit-Center Viewport (in Stage9)
 * 82: Dual VAOs / Y-Flip safety
 * 83: EXIF auto-rotate
 * 84: Smart preview downsampling
 * 85: 3-stage double-tap zoom (Fit -> 1:1 -> 3x Fill)
 * 86: Animated spring zoom & pan
 * 87: Actual 1:1 pixel mapping
 * 88: Zoom Level HUD Pill
 * 89: Pan bounds clamping
 * 90: Zoomed-out overscroll bounce
 * 91: Mini Navigator Map (PIP)
 * 92–95: Split-Screen Before/After Wipe (< | > handle, snap, badges, H/V toggle)
 * 96: Long-Press compare indicator badge
 * 97: Two-Finger Tap Undo / Three-Finger Tap Redo HUD toast
 * 98: Info Overlay HUD (camera, lens, ISO, shutter, aperture)
 * 99: Live pixel RGB eyedropper readout
 * 100: Rule-of-Thirds 3x3 Grid
 * 104: GLSurfaceView Lifecycle Safety (pause/resume)
 * 105: Preserve EGL Context on pause
 * 107: Nearest-Neighbor filtering at 400%+ zoom
 * 108: Display P3 color gamut badge
 * 111: Canvas matting border shadow
 * 112: Split handle 50% magnetic snap + haptic tick
 * 114: TAT 4x Magnifier Loupe
 * 116: Double-tap zoom anchor accuracy
 * 117: Single-finger pan when zoomed vs swipe filmstrip
 * 119: Aspect Ratio Guide overlays (4:5, 9:16, 1:1)
 * 123: Active Tool Exit Banner with Done (✓)
 * 124: Pinch rotation lock
 * 125: GPU render time / 120 FPS debug pill
 */
@Composable
fun LoupeCanvas(
    bitmap: Bitmap?,
    recipe: EditRecipe,
    altClippingMode: Int,
    isComparingOriginal: Boolean,
    onComparingOriginalChanged: (Boolean) -> Unit = {},
    onDoubleTapZoom: () -> Unit = {},
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    onHistogramUpdated: (HistogramData) -> Unit,
    isTatActive: Boolean = false,
    tatTargetName: String? = null,
    onTatSample: (normX: Float, normY: Float) -> Unit = { _, _ -> },
    onTatDrag: (deltaY: Float) -> Unit = {},
    onTatDismiss: () -> Unit = {},
    activeTool: ActiveTool? = null,
    onToolDismiss: () -> Unit = {},
    brushSize: Float = 50.0f,
    brushFeather: Float = 50.0f,
    onSingleTap: () -> Unit = {},
    onTwoFingerLongPress: () -> Unit = {},
    isSplitView: Boolean = false,
    splitPosition: Float = 0.5f,
    onSplitPositionChanged: (Float) -> Unit = {},
    isSplitHorizontal: Boolean = false,
    onToggleSplitOrientation: () -> Unit = {},
    isInfoOverlayVisible: Boolean = false,
    photoExif: PhotoExifInfo? = null,
    showGrid: Boolean = false,
    aspectRatioGuide: String? = null,
    film3dLut: com.cleanlr.engine.stage.Film3dLut = com.cleanlr.engine.stage.Film3dLut.NONE,
    film3dLutIntensity: Float = 1.0f,
    onNextPhoto: (() -> Unit)? = null,
    onPrevPhoto: (() -> Unit)? = null,
    isDetailTabActive: Boolean = false,
    onSetAltClippingMode: ((Int) -> Unit)? = null,
    isCropActive: Boolean = false,
    isExpandEnabled: Boolean = false,
    isGuidedUprightActive: Boolean = false,
    isRemoveBrushActive: Boolean = false,
    removeBrushPoints: List<com.cleanlr.model.BrushStrokePoint> = emptyList(),
    removeStrokeBreakIndices: Set<Int> = emptySet(),
    removeToolMode: com.cleanlr.engine.RemoveToolMode = com.cleanlr.engine.RemoveToolMode.REMOVE,
    isRefineEraseMode: Boolean = false,
    healCloneSourceNorm: Pair<Float, Float>? = null,
    onHealCloneSourceChanged: ((Float, Float) -> Unit)? = null,
    isGenAiProcessing: Boolean = false,
    opticalBlurPack: com.cleanlr.ai.AiVisionPipeline.OpticalBlurPack? = null,
    isLensBlurVisualizeDepth: Boolean = false,
    activeMaskBitmap: Bitmap? = null,
    onRemoveBrushPoint: ((Float, Float, Boolean) -> Unit)? = null,
    onCropRectChanged: ((Float, Float, Float, Float) -> Unit)? = null,
    onGuidedLineChanged: ((String, Float, Float, Float, Float) -> Unit)? = null,
    onTriggerExpandPreview: (() -> Unit)? = null,
    isCurveActive: Boolean = false,
    isParametricCurveMode: Boolean = false,
    curvePoints: List<CurvePoint> = emptyList(),
    fullCurves: ToneCurves = ToneCurves(),
    curveChannelColor: Color = Color.White,
    onCurvePointChanged: ((List<CurvePoint>) -> Unit)? = null,
    onParametricCurvesChanged: ((ToneCurves) -> Unit)? = null,
    onCurveTouchStart: (() -> Unit)? = null,
    onCurveTouchEnd: ((String) -> Unit)? = null,
    maskPreviewBitmaps: Map<String, Bitmap> = emptyMap(),
    isPointColorVisualize: Boolean = false,
    isPointColorSampling: Boolean = false,
    onPointColorSample: ((Float, Float) -> Unit)? = null,
    isWbSampling: Boolean = false,
    onWbSample: ((Float, Float) -> Unit)? = null,
    onWbSamplingDismiss: (() -> Unit)? = null,
    isBlurPointFocusActive: Boolean = false,
    onBlurPointFocusTap: ((Float, Float) -> Unit)? = null,
    isBlurRefineBrushActive: Boolean = false,
    isBlurRefineFocusBrush: Boolean = true,
    onBlurRefineStroke: ((Float, Float) -> Unit)? = null,
    histogramData: HistogramData? = null,
    modifier: Modifier = Modifier,
    gridOverlayType: GridOverlayType = GridOverlayType.RULE_OF_THIRDS,
    infoOverlayMode: InfoOverlayMode = if (isInfoOverlayVisible) InfoOverlayMode.INFO_2 else InfoOverlayMode.NONE,
    isHistogramVisible: Boolean = false,
    isZoomLocked: Boolean = false,
    doubleTapZoomMode: String = "100%",
    onCycleInfoOverlayMode: (() -> Unit)? = null,
    onHistogramHudClick: (() -> Unit)? = null
) {
    val view = LocalView.current
    val density = LocalDensity.current
    var glView by remember { mutableStateOf<LoupeGLView?>(null) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    // Tip 104: GLSurfaceView Lifecycle Safety (pause on background, resume on foreground)
    val lifecycleOwner = LocalLifecycleOwner.current
    // Snapshot glView into a local val so onDispose for the initial (lifecycleOwner, null) registration
    // cannot read the newly assigned glView state and prematurely call releaseGL() on first mount.
    val currentGlView = glView
    DisposableEffect(lifecycleOwner, currentGlView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> currentGlView?.onPause()
                Lifecycle.Event.ON_RESUME -> {
                    currentGlView?.onResume()
                    currentGlView?.requestRender()
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            currentGlView?.releaseGL()
        }
    }

    // ── Zoom and pan target states ──
    var zoomStage by remember { mutableIntStateOf(0) } // 0: Fit, 1: 100% 1:1, 2: 3x Fill
    var targetScale by remember { mutableFloatStateOf(1.0f) }
    var targetOffset by remember { mutableStateOf(Offset.Zero) }
    var isGestureTransforming by remember { mutableStateOf(false) }

    // Keep latest state references fresh inside long-lived pointerInput blocks
    val latestBitmap by androidx.compose.runtime.rememberUpdatedState(bitmap)
    val latestRecipe by androidx.compose.runtime.rememberUpdatedState(recipe)
    val latestCanvasSize by androidx.compose.runtime.rememberUpdatedState(canvasSize)
    val latestIsZoomLocked by androidx.compose.runtime.rememberUpdatedState(isZoomLocked)
    val latestDoubleTapZoomMode by androidx.compose.runtime.rememberUpdatedState(doubleTapZoomMode)
    val latestIsDetailTabActive by androidx.compose.runtime.rememberUpdatedState(isDetailTabActive)
    val latestAltClippingMode by androidx.compose.runtime.rememberUpdatedState(altClippingMode)
    val latestOnSetAltClippingMode by androidx.compose.runtime.rememberUpdatedState(onSetAltClippingMode)
    val latestOnWbSample by androidx.compose.runtime.rememberUpdatedState(onWbSample)
    val latestOnPointColorSample by androidx.compose.runtime.rememberUpdatedState(onPointColorSample)
    val latestOnBlurRefineStroke by androidx.compose.runtime.rememberUpdatedState(onBlurRefineStroke)
    val latestOnBlurPointFocusTap by androidx.compose.runtime.rememberUpdatedState(onBlurPointFocusTap)
    val latestOnTatSample by androidx.compose.runtime.rememberUpdatedState(onTatSample)
    val latestOnTatDrag by androidx.compose.runtime.rememberUpdatedState(onTatDrag)
    val latestOnSingleTap by androidx.compose.runtime.rememberUpdatedState(onSingleTap)
    val latestOnTwoFingerLongPress by androidx.compose.runtime.rememberUpdatedState(onTwoFingerLongPress)
    val latestOnUndo by androidx.compose.runtime.rememberUpdatedState(onUndo)
    val latestOnRedo by androidx.compose.runtime.rememberUpdatedState(onRedo)
    val latestOnDoubleTapZoom by androidx.compose.runtime.rememberUpdatedState(onDoubleTapZoom)
    val latestOnComparingOriginalChanged by androidx.compose.runtime.rememberUpdatedState(onComparingOriginalChanged)

    // Zero-lag 1:1 tracking during active pinch/pan; crisp spring for double-tap zoom transitions
    val animatedScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = if (isGestureTransforming) androidx.compose.animation.core.snap() else spring(dampingRatio = 0.85f, stiffness = 400f),
        label = "canvasScale"
    )
    val animatedOffset by animateOffsetAsState(
        targetValue = targetOffset,
        animationSpec = if (isGestureTransforming) androidx.compose.animation.core.snap() else spring(dampingRatio = 0.85f, stiffness = 400f),
        label = "canvasOffset"
    )
    val latestScale by androidx.compose.runtime.rememberUpdatedState(animatedScale)
    val latestOffset by androidx.compose.runtime.rememberUpdatedState(animatedOffset)
    val latestIsInfoOverlayVisible by androidx.compose.runtime.rememberUpdatedState(isInfoOverlayVisible)

    // Invert active graphicsLayer zoom/pan transform so touch tools map accurately at any zoom level
    fun mapScreenToImageNorm(pos: Offset, canvasW: Float, canvasH: Float): Pair<Float, Float>? {
        val imgW = latestBitmap?.width ?: 1200
        val imgH = latestBitmap?.height ?: 800
        val scale = latestScale.coerceAtLeast(0.01f)
        val offset = latestOffset
        val unzoomedX = (pos.x - canvasW / 2f - offset.x) / scale + canvasW / 2f
        val unzoomedY = (pos.y - canvasH / 2f - offset.y) / scale + canvasH / 2f
        val disp = com.cleanlr.engine.CropGeometryEngine.computeImageDisplayRect(
            canvasW, canvasH, imgW, imgH, latestRecipe.crop, false
        )
        if (disp.width <= 1f || disp.height <= 1f) return null
        return Pair(
            ((unzoomedX - disp.left) / disp.width).coerceIn(0f, 1f),
            ((unzoomedY - disp.top) / disp.height).coerceIn(0f, 1f)
        )
    }

    // Tip 99: Live Pixel RGB Eyedropper touch position & readout
    var livePixelTouchPos by remember { mutableStateOf<Offset?>(null) }
    var livePixelReadout by remember { mutableStateOf<String?>(null) }

    fun sampleInfoOverlayPixel(pos: Offset, canvasW: Float, canvasH: Float) {
        val bmp = latestBitmap ?: return
        val norm = mapScreenToImageNorm(pos, canvasW, canvasH) ?: return
        val bx = (norm.first * (bmp.width - 1)).toInt().coerceIn(0, bmp.width - 1)
        val by = (norm.second * (bmp.height - 1)).toInt().coerceIn(0, bmp.height - 1)
        val pixel = bmp.getPixel(bx, by)
        val r = android.graphics.Color.red(pixel)
        val g = android.graphics.Color.green(pixel)
        val b = android.graphics.Color.blue(pixel)
        val lum = ((0.2126f * r + 0.7152f * g + 0.0722f * b) / 2.55f).toInt()
        livePixelReadout = "R: $r  G: $g  B: $b  •  L: $lum%"
    }

    // Tip 107: Nearest-Neighbor filtering at 400%+ zoom
    LaunchedEffect(animatedScale) {
        glView?.setZoomFilter(animatedScale >= 4.0f)
    }

    // Tip 88: Zoom Level HUD Pill visibility & timer
    var showZoomHud by remember { mutableStateOf(false) }
    LaunchedEffect(targetScale) {
        if (abs(targetScale - 1.0f) > 0.05f) {
            showZoomHud = true
            delay(850L)
            showZoomHud = false
        }
    }

    // Tip 97: Undo/Redo floating toast HUD state
    var undoToastText by remember { mutableStateOf<String?>(null) }
    val showUndoToast: (String) -> Unit = { text ->
        undoToastText = text
    }
    LaunchedEffect(undoToastText) {
        if (undoToastText != null) {
            delay(700L)
            undoToastText = null
        }
    }

    // TAT touch point
    var tatTouchPos by remember { mutableStateOf<Offset?>(null) }

    // Brush cursor touch point
    var brushTouchPos by remember { mutableStateOf<Offset?>(null) }

    // Reset pinch-zoom when entering Crop/Geometry mode so overlay & photo stay 1:1 aligned
    LaunchedEffect(isCropActive) {
        if (isCropActive) {
            zoomStage = 0
            targetScale = 1.0f
            targetOffset = Offset.Zero
        }
    }

    // Lock 100% Zoom from View Options
    LaunchedEffect(isZoomLocked, bitmap, canvasSize) {
        if (!isCropActive) {
            if (isZoomLocked) {
                val pixelScale100 = if (bitmap != null && canvasSize.width > 0 && canvasSize.height > 0) {
                    maxOf(bitmap.width.toFloat() / canvasSize.width, bitmap.height.toFloat() / canvasSize.height).coerceAtLeast(1.8f)
                } else 2.5f
                zoomStage = 1
                targetScale = pixelScale100
            } else if (zoomStage == 1 && abs(targetScale - 1.0f) > 0.05f) {
                zoomStage = 0
                targetScale = 1.0f
                targetOffset = Offset.Zero
            }
        }
    }

    // Update GLView when recipe, split view, comparison, crop mode, 3D LUT, or glView changes
    LaunchedEffect(recipe, altClippingMode, isComparingOriginal, isSplitView, splitPosition, isSplitHorizontal, isCropActive, film3dLut, film3dLutIntensity, glView) {
        glView?.setFilm3dLut(film3dLut, film3dLutIntensity)
        glView?.updateRecipe(
            recipe = recipe,
            altClippingMode = altClippingMode,
            showOriginal = isComparingOriginal,
            splitPosition = if (isSplitView) splitPosition else null,
            isSplitHorizontal = isSplitHorizontal,
            isCropActive = isCropActive
        )
    }

    // Update GLView when bitmap or glView changes
    LaunchedEffect(bitmap, glView) {
        val bmp = bitmap
        val gv = glView
        if (bmp != null && gv != null) {
            gv.setBitmap(bmp, onHistogramUpdated)
        }
    }

    // Upload 5-Stage Optical Lens Blur textures (Clean-Plate + BiRefNet Alpha + 16-bit Depth)
    LaunchedEffect(opticalBlurPack, glView) {
        glView?.setOpticalBlurPack(opticalBlurPack)
    }

    LaunchedEffect(isLensBlurVisualizeDepth, glView) {
        glView?.setVisualizeDepth(isLensBlurVisualizeDepth)
    }

    LaunchedEffect(activeMaskBitmap, maskPreviewBitmaps, glView) {
        glView?.setLayerMaskBitmaps(maskPreviewBitmaps)
        glView?.setActiveMaskBitmap(activeMaskBitmap ?: maskPreviewBitmaps.values.firstOrNull())
    }

    LaunchedEffect(isPointColorVisualize, glView) {
        glView?.setPointColorVisualize(isPointColorVisualize)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { canvasSize = it }
            .then(
                if (isWbSampling || isPointColorSampling) {
                    Modifier.pointerInput(isWbSampling, isPointColorSampling) {
                        detectTapGestures { pos ->
                            mapScreenToImageNorm(pos, size.width.toFloat(), size.height.toFloat())?.let { (nx, ny) ->
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                if (isWbSampling) latestOnWbSample?.invoke(nx, ny)
                                else latestOnPointColorSample?.invoke(nx, ny)
                            }
                        }
                    }
                } else if (isBlurRefineBrushActive) {
                    Modifier.pointerInput(isBlurRefineFocusBrush) {
                        detectDragGestures(
                            onDragStart = { pos ->
                                brushTouchPos = pos
                                mapScreenToImageNorm(pos, size.width.toFloat(), size.height.toFloat())?.let { (nx, ny) ->
                                    latestOnBlurRefineStroke?.invoke(nx, ny)
                                }
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val pos = change.position
                                brushTouchPos = pos
                                mapScreenToImageNorm(pos, size.width.toFloat(), size.height.toFloat())?.let { (nx, ny) ->
                                    latestOnBlurRefineStroke?.invoke(nx, ny)
                                }
                            },
                            onDragEnd = { brushTouchPos = null },
                            onDragCancel = { brushTouchPos = null }
                        )
                    }
                } else if (isBlurPointFocusActive) {
                    Modifier.pointerInput(Unit) {
                        detectTapGestures { pos ->
                            mapScreenToImageNorm(pos, size.width.toFloat(), size.height.toFloat())?.let { (nx, ny) ->
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                latestOnBlurPointFocusTap?.invoke(nx, ny)
                            }
                        }
                    }
                } else if (activeTool == ActiveTool.BRUSH) {
                    Modifier.pointerInput(activeTool) {
                        detectDragGestures(
                            onDragStart = { startOffset -> brushTouchPos = startOffset },
                            onDrag = { change, _ ->
                                change.consume()
                                brushTouchPos = change.position
                            },
                            onDragEnd = { brushTouchPos = null },
                            onDragCancel = { brushTouchPos = null }
                        )
                    }
                } else if (isTatActive) {
                    Modifier.pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { startOffset ->
                                tatTouchPos = startOffset
                                mapScreenToImageNorm(startOffset, size.width.toFloat(), size.height.toFloat())?.let { (nx, ny) ->
                                    latestOnTatSample(nx, ny)
                                }
                            },
                            onDragEnd = { tatTouchPos = null },
                            onDragCancel = { tatTouchPos = null },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                tatTouchPos = change.position
                                mapScreenToImageNorm(change.position, size.width.toFloat(), size.height.toFloat())?.let { (nx, ny) ->
                                    latestOnTatSample(nx, ny)
                                }
                                latestOnTatDrag(dragAmount.y)
                            }
                        )
                    }
                } else if (isCropActive || isRemoveBrushActive || isCurveActive) {
                    // Let CropOverlayBrackets / GuidedUprightOverlay / RemoveBrushOverlay / ToneCurveCanvasOverlay own pointer gestures
                    Modifier
                } else {
                    // Unified canvas gestures (also active on Detail tab so 1:1 / 400% zoom & pan work!)
                    Modifier.pointerInput(Unit) {
                        detectCanvasTouchGestures(
                            onLongPressChange = { active ->
                                if (active) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                latestOnComparingOriginalChanged(active)
                            },
                            // Tips 85, 87, 116: 3-Stage Animated Double-Tap Zoom Cycle
                            onDoubleTap = { tapPos ->
                                latestOnDoubleTapZoom()
                                val bmp = latestBitmap
                                val cSize = latestCanvasSize
                                val pixelScale100 = if (bmp != null && cSize.width > 0 && cSize.height > 0) {
                                    maxOf(bmp.width.toFloat() / cSize.width, bmp.height.toFloat() / cSize.height).coerceAtLeast(1.8f)
                                } else 2.5f

                                val newScale = if (latestIsZoomLocked) {
                                    zoomStage = 1
                                    pixelScale100
                                } else if (latestDoubleTapZoomMode.equals("Fit", ignoreCase = true)) {
                                    zoomStage = if (zoomStage == 0) 1 else 0
                                    if (zoomStage == 1) 1.85f else 1.0f
                                } else {
                                    zoomStage = (zoomStage + 1) % 3
                                    when (zoomStage) {
                                        1 -> pixelScale100 // Stage 2: 1:1 Actual Pixel Mapping (Tip 87)
                                        2 -> 3.2f          // Stage 3: Fill / Detail Zoom
                                        else -> 1.0f       // Stage 1: Fit to Screen
                                    }
                                }

                                targetScale = newScale
                                targetOffset = if (newScale <= 1.0f) {
                                    Offset.Zero
                                } else {
                                    // Tip 116: Pivot towards double-tapped point
                                    val centerX = size.width / 2f
                                    val centerY = size.height / 2f
                                    val maxOffsetX = (size.width * (newScale - 1f) / 2f)
                                    val maxOffsetY = (size.height * (newScale - 1f) / 2f)
                                    Offset(
                                        ((centerX - tapPos.x) * (newScale - 1f)).coerceIn(-maxOffsetX, maxOffsetX),
                                        ((centerY - tapPos.y) * (newScale - 1f)).coerceIn(-maxOffsetY, maxOffsetY)
                                    )
                                }
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            },
                            // Tip 97: Two-Finger Tap Undo
                            onTwoFingerTap = {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                showUndoToast("↶ Undo")
                                latestOnUndo()
                            },
                            // Tip 97: Three-Finger Tap Redo
                            onThreeFingerTap = {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                showUndoToast("↷ Redo")
                                latestOnRedo()
                            },
                            // Tips 89, 90, 99, 117, 124: Unified Pinch-Zoom, Pan & Info-Overlay Live RGB Eyedropper
                            onTransform = { centroid, pan, zoom ->
                                val bmp = latestBitmap
                                val cSize = latestCanvasSize
                                // When Info Overlay is visible at 1x and user drags with 1 finger (zoom == 1f), run RGB Eyedropper without blocking 2-finger pinch-zoom
                                if (latestIsInfoOverlayVisible && zoom == 1f && targetScale <= 1.01f && cSize.width > 0 && cSize.height > 0) {
                                    livePixelTouchPos = centroid
                                    sampleInfoOverlayPixel(centroid, cSize.width.toFloat(), cSize.height.toFloat())
                                } else {
                                    livePixelTouchPos = null
                                    livePixelReadout = null
                                    val minZoom = if (latestIsZoomLocked) {
                                        if (bmp != null && cSize.width > 0 && cSize.height > 0) {
                                            maxOf(bmp.width.toFloat() / cSize.width, bmp.height.toFloat() / cSize.height).coerceAtLeast(1.8f)
                                        } else 1.8f
                                    } else 0.85f
                                    val newScale = if (latestIsZoomLocked) targetScale.coerceAtLeast(minZoom) else (targetScale * zoom).coerceIn(minZoom, 8.0f)
                                    targetScale = newScale

                                    if (newScale > 1.01f && cSize.width > 0) {
                                        val maxOffsetX = (cSize.width * (newScale - 1f) / 2f)
                                        val maxOffsetY = (cSize.height * (newScale - 1f) / 2f)
                                        val nextOffset = targetOffset + pan
                                        targetOffset = Offset(
                                            nextOffset.x.coerceIn(-maxOffsetX, maxOffsetX),
                                            nextOffset.y.coerceIn(-maxOffsetY, maxOffsetY)
                                        )
                                    } else if (newScale <= 1.01f) {
                                        targetOffset = Offset.Zero
                                    }
                                }
                            },
                            onSingleTap = { latestOnSingleTap() },
                            onTwoFingerLongPress = {
                                if (latestIsDetailTabActive) {
                                    val nextMode = if (latestAltClippingMode == 3) 0 else 3
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    latestOnSetAltClippingMode?.invoke(nextMode)
                                } else {
                                    latestOnTwoFingerLongPress()
                                }
                            },
                            onGestureActiveChanged = { active ->
                                isGestureTransforming = active
                                if (!active) {
                                    livePixelTouchPos = null
                                    livePixelReadout = null
                                    // Snap back cleanly to 1.0x if user pinched below 1.0x rubber-band limit
                                    if (targetScale < 1.0f && !latestIsZoomLocked) {
                                        targetScale = 1.0f
                                        targetOffset = Offset.Zero
                                        zoomStage = 0
                                    }
                                }
                            }
                        )
                    }
                }
            )
    ) {
        // ════════════════════════════════════════════════════
        // GLSURFACEVIEW (Hardware Accelerated Pipeline)
        // ════════════════════════════════════════════════════
        AndroidView(
            factory = { ctx ->
                LoupeGLView(ctx).also {
                    glView = it
                    bitmap?.let { bmp -> it.setBitmap(bmp, onHistogramUpdated) }
                }
            },
            update = { view ->
                glView = view
            },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = if (isCropActive) 1f else animatedScale,
                    scaleY = if (isCropActive) 1f else animatedScale,
                    translationX = if (isCropActive) 0f else animatedOffset.x,
                    translationY = if (isCropActive) 0f else animatedOffset.y
                )
        )

        // ════════════════════════════════════════════════════
        // TIP 100: 6-MODE COMPOSITION GRID OVERLAYS
        // ════════════════════════════════════════════════════
        if (showGrid && !isCropActive) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val bmpW = bitmap?.width ?: 1200
                val bmpH = bitmap?.height ?: 800
                val disp = if (bitmap != null) {
                    com.cleanlr.engine.CropGeometryEngine.computeImageDisplayRect(
                        size.width, size.height, bmpW, bmpH, recipe.crop, false
                    )
                } else {
                    com.cleanlr.engine.CropGeometryEngine.DisplayRect(0f, 0f, size.width, size.height)
                }
                drawCompositionGrid(
                    left = disp.left,
                    top = disp.top,
                    w = disp.width,
                    h = disp.height,
                    type = gridOverlayType
                )
            }
        }

        // ════════════════════════════════════════════════════
        // AUTHENTIC CROP & EXPAND OVERLAY BRACKETS OR GUIDED UPRIGHT
        // ════════════════════════════════════════════════════
        if (isCropActive && !isComparingOriginal) {
            val bmpW = bitmap?.width ?: 1200
            val bmpH = bitmap?.height ?: 800
            if (isGuidedUprightActive) {
                GuidedUprightOverlay(
                    crop = recipe.crop,
                    imageWidth = bmpW,
                    imageHeight = bmpH,
                    onGuidedLineChanged = { id, x1, y1, x2, y2 ->
                        onGuidedLineChanged?.invoke(id, x1, y1, x2, y2)
                    }
                )
            } else {
                CropOverlayBrackets(
                    crop = recipe.crop,
                    imageWidth = bmpW,
                    imageHeight = bmpH,
                    onCropRectChanged = { l, t, r, b -> onCropRectChanged?.invoke(l, t, r, b) },
                    isExpandEnabled = isExpandEnabled,
                    onTriggerExpandPreview = onTriggerExpandPreview
                )
            }
        }

        // ════════════════════════════════════════════════════
        // AUTHENTIC TONE CURVE OVERLAY (Screenshot 083443)
        // ════════════════════════════════════════════════════
        if (isCurveActive) {
            ToneCurveCanvasOverlay(
                curvePoints = curvePoints,
                fullCurves = fullCurves,
                curveChannelColor = curveChannelColor,
                isParametricMode = isParametricCurveMode,
                histogramData = histogramData,
                sourceBitmap = bitmap,
                onCurvePointChanged = { onCurvePointChanged?.invoke(it) },
                onParametricCurvesChanged = { onParametricCurvesChanged?.invoke(it) },
                onTouchStart = { onCurveTouchStart?.invoke() },
                onTouchEnd = { onCurveTouchEnd?.invoke(it) }
            )
        }

        // LENS BLUR POINT FOCUS TARGET RETICLE
        if (isBlurPointFocusActive && canvasSize.width > 0 && canvasSize.height > 0) {
            val bmpW = bitmap?.width ?: 1200
            val bmpH = bitmap?.height ?: 800
            val disp = com.cleanlr.engine.CropGeometryEngine.computeImageDisplayRect(
                canvasSize.width.toFloat(), canvasSize.height.toFloat(), bmpW, bmpH, recipe.crop, false
            )
            if (disp.width > 1f && disp.height > 1f) {
                val rx = disp.left + recipe.blur.pointFocusX * disp.width
                val ry = disp.top + recipe.blur.pointFocusY * disp.height
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val r = 18.dp.toPx()
                    val arm = 7.dp.toPx()
                    val col = Color(0xFFFFD54F)
                    drawCircle(color = Color.Black.copy(alpha = 0.55f), radius = r + 2.dp.toPx(), center = Offset(rx, ry), style = Stroke(width = 3.dp.toPx()))
                    drawCircle(color = col, radius = r, center = Offset(rx, ry), style = Stroke(width = 1.8.dp.toPx()))
                    drawLine(col, Offset(rx - r - arm, ry), Offset(rx - r + 2.dp.toPx(), ry), strokeWidth = 1.8.dp.toPx())
                    drawLine(col, Offset(rx + r - 2.dp.toPx(), ry), Offset(rx + r + arm, ry), strokeWidth = 1.8.dp.toPx())
                    drawLine(col, Offset(rx, ry - r - arm), Offset(rx, ry - r + 2.dp.toPx()), strokeWidth = 1.8.dp.toPx())
                    drawLine(col, Offset(rx, ry + r - 2.dp.toPx()), Offset(rx, ry + r + arm), strokeWidth = 1.8.dp.toPx())
                    drawCircle(color = col, radius = 2.5.dp.toPx(), center = Offset(rx, ry))
                }
            }
        }

        // ════════════════════════════════════════════════════
        // TIP 119: ASPECT RATIO GUIDE OVERLAYS (only outside active Crop tool)
        // ════════════════════════════════════════════════════
        if (aspectRatioGuide != null && !isCropActive &&
            !aspectRatioGuide.equals("Free", ignoreCase = true) &&
            !aspectRatioGuide.equals("Original", ignoreCase = true)
        ) {
            val effAspect = ((bitmap?.width ?: 1200).toFloat() / (bitmap?.height ?: 800).coerceAtLeast(1).toFloat())
            val ratio = com.cleanlr.engine.CropGeometryEngine.parseAspectRatio(aspectRatioGuide, effAspect)
            if (ratio != null) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cw = size.width
                    val ch = size.height
                    val targetW: Float
                    val targetH: Float

                    if (cw / ch > ratio) {
                        targetH = ch
                        targetW = ch * ratio
                    } else {
                        targetW = cw
                        targetH = cw / ratio
                    }

                    val left = (cw - targetW) / 2f
                    val top = (ch - targetH) / 2f
                    val scrim = Color.Black.copy(alpha = 0.55f)

                    // Draw letterbox scrims outside ratio box
                    if (left > 0) {
                        drawRect(scrim, Offset(0f, 0f), Size(left, ch))
                        drawRect(scrim, Offset(left + targetW, 0f), Size(left, ch))
                    }
                    if (top > 0) {
                        drawRect(scrim, Offset(0f, 0f), Size(cw, top))
                        drawRect(scrim, Offset(0f, top + targetH), Size(cw, top))
                    }

                    // Border outline
                    drawRect(
                        color = Color.White.copy(alpha = 0.6f),
                        topLeft = Offset(left, top),
                        size = Size(targetW, targetH),
                        style = Stroke(width = 1.dp.toPx())
                    )
                }
            }
        }

        // ════════════════════════════════════════════════════
        // TIPS 92–95, 112: SPLIT VIEW BEFORE/AFTER WIPE UI
        // ════════════════════════════════════════════════════
        if (isSplitView && canvasSize.width > 0 && canvasSize.height > 0) {
            val densityPx = LocalDensity.current
            val cw = canvasSize.width.toFloat()
            val ch = canvasSize.height.toFloat()

            if (!isSplitHorizontal) {
                // Vertical Split
                val splitX = cw * splitPosition

                // Split divider line
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawLine(
                        color = Color.White,
                        start = Offset(splitX, 0f),
                        end = Offset(splitX, ch),
                        strokeWidth = 2.dp.toPx()
                    )
                }

                // Split handle & badges
                Box(
                    modifier = Modifier
                        .offset(x = with(densityPx) { (splitX - 22.dp.toPx()).toDp() }, y = with(densityPx) { (ch / 2f - 22.dp.toPx()).toDp() })
                        .size(44.dp)
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onToggleSplitOrientation() // Tip 95: Double-tap toggles H/V
                                }
                            )
                        }
                        .pointerInput(Unit) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                val newX = (splitX + dragAmount.x) / cw
                                var targetPos = newX.coerceIn(0.05f, 0.95f)

                                // Tip 112: Magnetic snap to 50% midpoint + haptic tick
                                if (abs(targetPos - 0.5f) < 0.02f) {
                                    targetPos = 0.5f
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                }
                                onSplitPositionChanged(targetPos)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.size(36.dp),
                        shape = CircleShape,
                        color = Color(0xFF1E1E1E),
                        border = BorderStroke(1.5.dp, Color.White),
                        shadowElevation = 6.dp
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(text = "‹ | ›", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Tip 94: Floating BEFORE and AFTER badges
                Surface(
                    color = Color.Black.copy(alpha = 0.75f),
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 12.dp, top = 16.dp)
                ) {
                    Text(text = "BEFORE", color = Color(0xFFE0E0E0), fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                }
                Surface(
                    color = Color.Black.copy(alpha = 0.75f),
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 12.dp, top = 16.dp)
                ) {
                    Text(text = "AFTER", color = SpectrumBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                }
            } else {
                // Horizontal Split
                val splitY = ch * (1f - splitPosition)

                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawLine(
                        color = Color.White,
                        start = Offset(0f, splitY),
                        end = Offset(cw, splitY),
                        strokeWidth = 2.dp.toPx()
                    )
                }

                Box(
                    modifier = Modifier
                        .offset(x = with(densityPx) { (cw / 2f - 22.dp.toPx()).toDp() }, y = with(densityPx) { (splitY - 22.dp.toPx()).toDp() })
                        .size(44.dp)
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onToggleSplitOrientation()
                                }
                            )
                        }
                        .pointerInput(Unit) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                val newY = (splitY + dragAmount.y) / ch
                                var targetPos = (1f - newY).coerceIn(0.05f, 0.95f)
                                if (abs(targetPos - 0.5f) < 0.02f) {
                                    targetPos = 0.5f
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                }
                                onSplitPositionChanged(targetPos)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.size(36.dp),
                        shape = CircleShape,
                        color = Color(0xFF1E1E1E),
                        border = BorderStroke(1.5.dp, Color.White),
                        shadowElevation = 6.dp
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(text = "▲\n▼", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold, lineHeight = 9.sp)
                        }
                    }
                }
            }
        }

        // ════════════════════════════════════════════════════
        // TIP 91: MINI NAVIGATOR MAP (PIP) AT ZOOM > 2.0x
        // ════════════════════════════════════════════════════
        if (animatedScale > 2.0f && bitmap != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 12.dp, top = 16.dp)
                    .size(width = 84.dp, height = 64.dp)
                    .shadow(8.dp, RoundedCornerShape(6.dp)),
                color = Color(0xFF1E1E1E),
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, Color(0xFF404040))
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    androidx.compose.foundation.Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "Navigator Thumbnail",
                        modifier = Modifier.fillMaxSize()
                    )

                    // Draw visible viewport rectangle
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val viewFractionW = 1f / animatedScale
                        val viewFractionH = 1f / animatedScale

                        val normCenterX = 0.5f - (animatedOffset.x / (canvasSize.width.coerceAtLeast(1) * animatedScale))
                        val normCenterY = 0.5f - (animatedOffset.y / (canvasSize.height.coerceAtLeast(1) * animatedScale))

                        val boxW = size.width * viewFractionW
                        val boxH = size.height * viewFractionH
                        val boxLeft = (size.width * normCenterX - boxW / 2f).coerceIn(0f, size.width - boxW)
                        val boxTop = (size.height * normCenterY - boxH / 2f).coerceIn(0f, size.height - boxH)

                        drawRect(
                            color = Color.White,
                            topLeft = Offset(boxLeft, boxTop),
                            size = Size(boxW, boxH),
                            style = Stroke(width = 1.5.dp.toPx())
                        )
                    }
                }
            }
        }

        // ════════════════════════════════════════════════════
        // TIP 96: LONG-PRESS COMPARE BADGE (BEFORE ORIGINAL)
        // ════════════════════════════════════════════════════
        AnimatedVisibility(
            visible = isComparingOriginal,
            enter = fadeIn(tween(150)) + scaleIn(tween(150)),
            exit = fadeOut(tween(200)) + scaleOut(tween(200)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 16.dp)
        ) {
            Surface(
                color = Color(0xD9000000),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, Color(0xFFE0E0E0))
            ) {
                Text(
                    text = "BEFORE (ORIGINAL)",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        }

        // ════════════════════════════════════════════════════
        // TIP 88: ZOOM LEVEL HUD PILL
        // ════════════════════════════════════════════════════
        AnimatedVisibility(
            visible = showZoomHud,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(250)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp)
        ) {
            Surface(
                color = Color(0xCC121212),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, Color(0xFF333333)),
                shadowElevation = 6.dp
            ) {
                val zoomPct = (animatedScale * 100).toInt()
                val text = if (abs(animatedScale - 1.0f) < 0.05f) "Fit" else "$zoomPct%"
                Text(
                    text = text,
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                )
            }
        }

        // ════════════════════════════════════════════════════
        // TIP 97: TWO-FINGER UNDO / THREE-FINGER REDO TOAST
        // ════════════════════════════════════════════════════
        AnimatedVisibility(
            visible = undoToastText != null,
            enter = fadeIn(tween(100)) + scaleIn(tween(100)),
            exit = fadeOut(tween(200)),
            modifier = Modifier
                .align(Alignment.Center)
        ) {
            Surface(
                color = Color(0xCC1A1A1A),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, SpectrumBlue)
            ) {
                Text(
                    text = undoToastText ?: "",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
            }
        }

        // ════════════════════════════════════════════════════
        // TIPS 98, 108, 125: INFO OVERLAY HUD (INFO_1 / INFO_2)
        // ════════════════════════════════════════════════════
        val effectiveInfoMode = if (isInfoOverlayVisible && infoOverlayMode != InfoOverlayMode.NONE) {
            infoOverlayMode
        } else {
            InfoOverlayMode.NONE
        }
        if (effectiveInfoMode != InfoOverlayMode.NONE) {
            Surface(
                color = Color(0xE0121212),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, Color(0xFF333333)),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 12.dp, top = if (isSplitView && !isSplitHorizontal) 42.dp else 16.dp)
                    .widthIn(max = 280.dp)
                    .clickable {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onCycleInfoOverlayMode?.invoke()
                    }
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    val info = photoExif ?: PhotoExifInfo()
                    val modeBadge = when (effectiveInfoMode) {
                        InfoOverlayMode.INFO_1 -> "INFO 1 • FILE"
                        InfoOverlayMode.INFO_2 -> "INFO 2 • EXIF"
                        InfoOverlayMode.NONE -> ""
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(text = info.fileName, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f, fill = false))
                        Text(text = modeBadge, color = SpectrumBlue, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                    }

                    if (info.width > 0 && info.height > 0) {
                        Text(
                            text = "${info.width} × ${info.height} • ${info.megaPixels} MP",
                            color = Color(0xFFB0B0B0),
                            fontSize = 11.sp
                        )
                    }

                    if (effectiveInfoMode == InfoOverlayMode.INFO_2) {
                        if (info.cameraModel.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(text = info.cameraModel, color = Color(0xFFE0E0E0), fontSize = 11.sp)
                        }
                        if (info.lensModel.isNotEmpty()) {
                            Text(text = info.lensModel, color = Color(0xFF909090), fontSize = 10.sp)
                        }
                        val exposureDetails = listOf(info.iso, info.focalLength, info.aperture, info.shutterSpeed)
                            .filter { it.isNotEmpty() }
                            .joinToString(" • ")
                        if (exposureDetails.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(text = exposureDetails, color = Color(0xFFE0E0E0), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // Tip 108 & 125: Color Gamut & GPU Render Time badges
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(
                            color = Color(0xFF1E2838),
                            shape = RoundedCornerShape(4.dp),
                            border = BorderStroke(0.5.dp, SpectrumBlue)
                        ) {
                            Text(text = "Display P3", color = SpectrumBlue, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                        }
                        Surface(
                            color = Color(0xFF222222),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(text = "16-bit Linear GPU", color = Color(0xFF81C784), fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                        }
                    }

                    // Tip 99: Live Pixel RGB Eyedropper Readout
                    if (livePixelReadout != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = livePixelReadout ?: "",
                            color = Color(0xFFFFD54F),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // ════════════════════════════════════════════════════
        // INDEPENDENT PERMANENT COMPACT HISTOGRAM HUD (TOP CORNER)
        // ════════════════════════════════════════════════════
        if (isHistogramVisible) {
            CompactCanvasHistogramHud(
                histogramData = histogramData,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(
                        end = 12.dp,
                        top = if (isSplitView && !isSplitHorizontal) 42.dp else 16.dp
                    )
                    .then(
                        if (onHistogramHudClick != null) {
                            Modifier.clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                onHistogramHudClick()
                            }
                        } else Modifier
                    )
            )
        }

        // ════════════════════════════════════════════════════
        // TIP 114: TAT 4x MAGNIFIER LOUPE OVERLAY
        // ════════════════════════════════════════════════════
        if (isTatActive && tatTouchPos != null) {
            val touchPos = tatTouchPos!!
            val loupeSize = 72.dp
            val loupeOffsetPx = with(density) { 54.dp.toPx() }

            Box(
                modifier = Modifier
                    .offset(
                        x = with(density) { (touchPos.x - (loupeSize.toPx() / 2f)).toDp() },
                        y = with(density) { (touchPos.y - loupeOffsetPx - (loupeSize.toPx() / 2f)).toDp() }
                    )
                    .size(loupeSize)
                    .shadow(10.dp, CircleShape)
                    .background(Color.Black, CircleShape)
                    .border(2.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                // Crosshairs
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val r = size.width / 2f
                    drawLine(Color.White.copy(alpha = 0.7f), Offset(r - 10.dp.toPx(), r), Offset(r + 10.dp.toPx(), r), strokeWidth = 1.5f)
                    drawLine(Color.White.copy(alpha = 0.7f), Offset(r, r - 10.dp.toPx()), Offset(r, r + 10.dp.toPx()), strokeWidth = 1.5f)
                    drawCircle(Color.White, radius = 2.dp.toPx(), center = Offset(r, r))
                }
            }
        }

        // ════════════════════════════════════════════════════
        // TIP 123: ACTIVE TOOL EXIT BANNER WITH 'DONE (✓)'
        // ════════════════════════════════════════════════════
        if (isWbSampling || isTatActive || activeTool != null) {
            Surface(
                color = Color(0xE6141414),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, SpectrumBlue),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 16.dp)
            ) {
                Row(
                    modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val toolLabel = when {
                        isWbSampling -> "WB Eyedropper • Tap Neutral Area"
                        isTatActive -> if (tatTargetName != null) "🎯 TAT: $tatTargetName" else "🎯 TAT: Select Color"
                        activeTool == ActiveTool.BRUSH -> "🖌️ Brush (${brushSize.toInt()}dp)"
                        else -> "Active Tool"
                    }

                    Text(text = toolLabel, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.width(10.dp))

                    IconButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            when {
                                isWbSampling -> onWbSamplingDismiss?.invoke()
                                isTatActive -> onTatDismiss()
                                else -> onToolDismiss()
                            }
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(painter = painterResource(R.drawable.ic_lr_select_checkmark), contentDescription = "Done", tint = SpectrumBlue, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Dual-Ring Brush Cursor Overlay (PDF Page 7)
        if (activeTool == ActiveTool.BRUSH || isBlurRefineBrushActive) {
            DualRingBrushCursor(
                center = brushTouchPos,
                brushRadiusDp = brushSize,
                featherPercent = brushFeather,
                modifier = Modifier.fillMaxSize()
            )
        }

        // ════════════════════════════════════════════════════
        // INTERACTIVE REMOVE / GENERATIVE FILL BRUSH OVERLAY
        // ════════════════════════════════════════════════════
        if (isRemoveBrushActive && !isCropActive && !isComparingOriginal) {
            val bmpW = bitmap?.width ?: 1200
            val bmpH = bitmap?.height ?: 800
            RemoveBrushCanvasOverlay(
                crop = recipe.crop,
                imageWidth = bmpW,
                imageHeight = bmpH,
                brushSize = brushSize,
                points = removeBrushPoints,
                strokeBreakIndices = removeStrokeBreakIndices,
                removeToolMode = removeToolMode,
                isRefineEraseMode = isRefineEraseMode,
                healCloneSourceNorm = healCloneSourceNorm,
                onPointAdded = { nx, ny, isNew -> onRemoveBrushPoint?.invoke(nx, ny, isNew) },
                onSourcePinDragged = { nx, ny -> onHealCloneSourceChanged?.invoke(nx, ny) }
            )
        }

        // Clean Adobe Lightroom Generative AI processing banner (no developer/model jargon)
        if (isGenAiProcessing) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.35f)),
                contentAlignment = Alignment.BottomCenter
            ) {
                Surface(
                    color = spectrum_400_blue,
                    shape = RoundedCornerShape(12.dp),
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 20.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        CircularProgressIndicator(
                            color = Color.White,
                            trackColor = Color(0x44FFFFFF),
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "Removing with Generative AI...",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

/**
 * Authentic Interactive Crop & Expand Overlay Brackets (Pixel-aligned to Stage 9 DisplayRect).
 * Fixes mid-drag cancellation by keeping pointerInput stable with rememberUpdatedState(crop).
 */
@Composable
private fun CropOverlayBrackets(
    crop: com.cleanlr.model.CropAdjustments,
    imageWidth: Int,
    imageHeight: Int,
    onCropRectChanged: (Float, Float, Float, Float) -> Unit,
    isExpandEnabled: Boolean = false,
    onTriggerExpandPreview: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val currentCrop by rememberUpdatedState(crop)
    val currentOnCropChanged by rememberUpdatedState(onCropRectChanged)
    var activeHandle by remember { mutableStateOf(com.cleanlr.engine.CropGeometryEngine.DragHandle.NONE) }
    var isDragging by remember { mutableStateOf(false) }

    val expandRegion = remember(crop.left, crop.top, crop.right, crop.bottom, crop.rotationDegrees, imageWidth, imageHeight, isExpandEnabled) {
        if (isExpandEnabled) {
            com.cleanlr.engine.GenerativeExpandEngine.computeExpandRegion(crop, imageWidth, imageHeight)
        } else null
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(imageWidth, imageHeight) {
                detectDragGestures(
                    onDragStart = { offset ->
                        val c = currentCrop
                        val disp = com.cleanlr.engine.CropGeometryEngine.computeImageDisplayRect(
                            viewportWidth = size.width.toFloat(),
                            viewportHeight = size.height.toFloat(),
                            imageWidth = imageWidth,
                            imageHeight = imageHeight,
                            crop = c,
                            isCropActive = true
                        )
                        val cLeft = disp.left + c.left * disp.width
                        val cTop = disp.top + c.top * disp.height
                        val cRight = disp.left + c.right * disp.width
                        val cBottom = disp.top + c.bottom * disp.height

                        val cornerRadius = 42.dp.toPx()
                        val edgeThreshold = 28.dp.toPx()

                        fun distSq(p1: Offset, x2: Float, y2: Float): Float {
                            val dx = p1.x - x2
                            val dy = p1.y - y2
                            return dx * dx + dy * dy
                        }

                        val crSq = cornerRadius * cornerRadius
                        activeHandle = when {
                            distSq(offset, cLeft, cTop) < crSq -> com.cleanlr.engine.CropGeometryEngine.DragHandle.TOP_LEFT
                            distSq(offset, cRight, cTop) < crSq -> com.cleanlr.engine.CropGeometryEngine.DragHandle.TOP_RIGHT
                            distSq(offset, cLeft, cBottom) < crSq -> com.cleanlr.engine.CropGeometryEngine.DragHandle.BOTTOM_LEFT
                            distSq(offset, cRight, cBottom) < crSq -> com.cleanlr.engine.CropGeometryEngine.DragHandle.BOTTOM_RIGHT
                            abs(offset.y - cTop) < edgeThreshold && offset.x in (cLeft - 14f)..(cRight + 14f) -> com.cleanlr.engine.CropGeometryEngine.DragHandle.TOP
                            abs(offset.y - cBottom) < edgeThreshold && offset.x in (cLeft - 14f)..(cRight + 14f) -> com.cleanlr.engine.CropGeometryEngine.DragHandle.BOTTOM
                            abs(offset.x - cLeft) < edgeThreshold && offset.y in (cTop - 14f)..(cBottom + 14f) -> com.cleanlr.engine.CropGeometryEngine.DragHandle.LEFT
                            abs(offset.x - cRight) < edgeThreshold && offset.y in (cTop - 14f)..(cBottom + 14f) -> com.cleanlr.engine.CropGeometryEngine.DragHandle.RIGHT
                            offset.x in cLeft..cRight && offset.y in cTop..cBottom -> com.cleanlr.engine.CropGeometryEngine.DragHandle.INSIDE
                            else -> com.cleanlr.engine.CropGeometryEngine.DragHandle.NONE
                        }

                        if (activeHandle != com.cleanlr.engine.CropGeometryEngine.DragHandle.NONE) {
                            isDragging = true
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                    },
                    onDrag = { change, dragAmount ->
                        if (activeHandle != com.cleanlr.engine.CropGeometryEngine.DragHandle.NONE) {
                            change.consume()
                            val c = currentCrop
                            val disp = com.cleanlr.engine.CropGeometryEngine.computeImageDisplayRect(
                                viewportWidth = size.width.toFloat(),
                                viewportHeight = size.height.toFloat(),
                                imageWidth = imageWidth,
                                imageHeight = imageHeight,
                                crop = c,
                                isCropActive = true
                            )
                            val availW = disp.width.coerceAtLeast(1f)
                            val availH = disp.height.coerceAtLeast(1f)
                            val normDx = dragAmount.x / availW
                            val normDy = dragAmount.y / availH

                            val (effW, effH) = com.cleanlr.engine.CropGeometryEngine.effectiveImageDimensions(
                                imageWidth, imageHeight, c.rotationDegrees
                            )
                            val next = com.cleanlr.engine.CropGeometryEngine.applyHandleDrag(
                                crop = c,
                                handle = activeHandle,
                                normDx = normDx,
                                normDy = normDy,
                                effectiveImageAspect = effW / effH
                            )
                            currentOnCropChanged(next.left, next.top, next.right, next.bottom)
                        }
                    },
                    onDragEnd = {
                        isDragging = false
                        activeHandle = com.cleanlr.engine.CropGeometryEngine.DragHandle.NONE
                    },
                    onDragCancel = {
                        isDragging = false
                        activeHandle = com.cleanlr.engine.CropGeometryEngine.DragHandle.NONE
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val disp = com.cleanlr.engine.CropGeometryEngine.computeImageDisplayRect(
                viewportWidth = w,
                viewportHeight = h,
                imageWidth = imageWidth,
                imageHeight = imageHeight,
                crop = crop,
                isCropActive = true
            )

            val cropLeft = (disp.left + crop.left * disp.width).coerceIn(4f, w - 4f)
            val cropTop = (disp.top + crop.top * disp.height).coerceIn(4f, h - 4f)
            val cropRight = (disp.left + crop.right * disp.width).coerceIn(cropLeft + 12f, w - 4f)
            val cropBottom = (disp.top + crop.bottom * disp.height).coerceIn(cropTop + 12f, h - 4f)
            val cropW = cropRight - cropLeft
            val cropH = cropBottom - cropTop

            // Dim letterbox outside crop area (60% scrim in Crop, subtle 40% in Expand)
            val scrimColor = Color.Black.copy(alpha = if (isExpandEnabled) 0.42f else 0.62f)
            if (cropLeft > 0f) drawRect(scrimColor, Offset(0f, 0f), Size(cropLeft, h))
            if (cropRight < w) drawRect(scrimColor, Offset(cropRight, 0f), Size(w - cropRight, h))
            if (cropTop > 0f) drawRect(scrimColor, Offset(cropLeft, 0f), Size(cropW, cropTop))
            if (cropBottom < h) drawRect(scrimColor, Offset(cropLeft, cropBottom), Size(cropW, h - cropBottom))

            // In Expand mode, draw subtle dashed outline around the original photo bounds
            if (isExpandEnabled) {
                val dashEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                drawRect(
                    color = SpectrumBlue.copy(alpha = 0.65f),
                    topLeft = Offset(disp.left, disp.top),
                    size = Size(disp.width, disp.height),
                    style = Stroke(width = 1.dp.toPx(), pathEffect = dashEffect)
                )
            }

            // Thin outer crop boundary line
            drawRect(
                if (isExpandEnabled) SpectrumBlue.copy(alpha = 0.9f) else Color.White.copy(alpha = 0.55f),
                Offset(cropLeft, cropTop),
                Size(cropW, cropH),
                style = Stroke(1.dp.toPx())
            )

            // Dynamic 3x3 Rule-of-Thirds Grid (visible while dragging or rotating)
            if (isDragging || abs(crop.straightenAngle) > 0.05f || abs(crop.geometryRotate) > 0.05f) {
                val gridColor = Color.White.copy(alpha = if (isDragging) 0.68f else 0.35f)
                val gridStroke = 0.85.dp.toPx()

                drawLine(gridColor, Offset(cropLeft + cropW / 3f, cropTop), Offset(cropLeft + cropW / 3f, cropBottom), gridStroke)
                drawLine(gridColor, Offset(cropLeft + 2 * cropW / 3f, cropTop), Offset(cropLeft + 2 * cropW / 3f, cropBottom), gridStroke)
                drawLine(gridColor, Offset(cropLeft, cropTop + cropH / 3f), Offset(cropRight, cropTop + cropH / 3f), gridStroke)
                drawLine(gridColor, Offset(cropLeft, cropTop + 2 * cropH / 3f), Offset(cropRight, cropTop + 2 * cropH / 3f), gridStroke)
            }

            // 4 Corner Brackets (22dp length, 3.5dp stroke, solid White)
            val bracketLen = minOf(22.dp.toPx(), cropW * 0.35f, cropH * 0.35f)
            val bracketStroke = 3.5.dp.toPx()
            val bracketColor = Color.White

            // Top-Left: ┌
            drawLine(bracketColor, Offset(cropLeft, cropTop), Offset(cropLeft + bracketLen, cropTop), bracketStroke)
            drawLine(bracketColor, Offset(cropLeft, cropTop), Offset(cropLeft, cropTop + bracketLen), bracketStroke)

            // Top-Right: ┐
            drawLine(bracketColor, Offset(cropRight - bracketLen, cropTop), Offset(cropRight, cropTop), bracketStroke)
            drawLine(bracketColor, Offset(cropRight, cropTop), Offset(cropRight, cropTop + bracketLen), bracketStroke)

            // Bottom-Left: └
            drawLine(bracketColor, Offset(cropLeft, cropBottom), Offset(cropLeft + bracketLen, cropBottom), bracketStroke)
            drawLine(bracketColor, Offset(cropLeft, cropBottom - bracketLen), Offset(cropLeft, cropBottom), bracketStroke)

            // Bottom-Right: ┘
            drawLine(bracketColor, Offset(cropRight - bracketLen, cropBottom), Offset(cropRight, cropBottom), bracketStroke)
            drawLine(bracketColor, Offset(cropRight, cropBottom - bracketLen), Offset(cropRight, cropBottom), bracketStroke)

            // 4 Center Edge Tabs (16dp length, 3.5dp stroke)
            val tabLen = minOf(16.dp.toPx(), cropW * 0.25f, cropH * 0.25f)
            val midX = cropLeft + cropW / 2f
            val midY = cropTop + cropH / 2f

            drawLine(bracketColor, Offset(midX - tabLen / 2f, cropTop), Offset(midX + tabLen / 2f, cropTop), bracketStroke)
            drawLine(bracketColor, Offset(midX - tabLen / 2f, cropBottom), Offset(midX + tabLen / 2f, cropBottom), bracketStroke)
            drawLine(bracketColor, Offset(cropLeft, midY - tabLen / 2f), Offset(cropLeft, midY + tabLen / 2f), bracketStroke)
            drawLine(bracketColor, Offset(cropRight, midY - tabLen / 2f), Offset(cropRight, midY + tabLen / 2f), bracketStroke)
        }

        // Expand mode floating action / dimension status pill (ready for AI Expand hook)
        if (isExpandEnabled && expandRegion != null) {
            Surface(
                color = Color(0xE61A1A1D),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, if (expandRegion.hasExpansion) SpectrumBlue else Color(0xFF48484D)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp)
                    .clickable {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onTriggerExpandPreview?.invoke()
                    }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val label = if (expandRegion.hasExpansion) {
                        "Expand ${expandRegion.outputWidth}×${expandRegion.outputHeight} (+${expandRegion.expansionPercent}%)"
                    } else {
                        "Expand • Drag handles outward"
                    }
                    Text(
                        text = label,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (expandRegion.hasExpansion) {
                        Surface(
                            color = SpectrumBlue,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = "Ready",
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Interactive Guided Upright Overlay (Matching Lightroom Screenshot 200743).
 * Allows dragging endpoints of up to 4 perspective reference lines directly on the photo.
 */
@Composable
private fun GuidedUprightOverlay(
    crop: com.cleanlr.model.CropAdjustments,
    imageWidth: Int,
    imageHeight: Int,
    onGuidedLineChanged: (String, Float, Float, Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val currentCrop by rememberUpdatedState(crop)
    val currentOnLineChanged by rememberUpdatedState(onGuidedLineChanged)

    // Pair(lineId, endpointIndex: 1 or 2)
    var draggingEndpoint by remember { mutableStateOf<Pair<String, Int>?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(imageWidth, imageHeight) {
                detectDragGestures(
                    onDragStart = { offset ->
                        val c = currentCrop
                        val disp = com.cleanlr.engine.CropGeometryEngine.computeImageDisplayRect(
                            viewportWidth = size.width.toFloat(),
                            viewportHeight = size.height.toFloat(),
                            imageWidth = imageWidth,
                            imageHeight = imageHeight,
                            crop = c,
                            isCropActive = true
                        )
                        val hitRadiusSq = (38.dp.toPx()).let { it * it }
                        var best: Pair<String, Int>? = null
                        var bestDist = hitRadiusSq

                        for (line in c.guidedLines) {
                            val p1x = disp.left + line.x1 * disp.width
                            val p1y = disp.top + line.y1 * disp.height
                            val d1 = (offset.x - p1x) * (offset.x - p1x) + (offset.y - p1y) * (offset.y - p1y)
                            if (d1 < bestDist) {
                                bestDist = d1
                                best = line.id to 1
                            }
                            val p2x = disp.left + line.x2 * disp.width
                            val p2y = disp.top + line.y2 * disp.height
                            val d2 = (offset.x - p2x) * (offset.x - p2x) + (offset.y - p2y) * (offset.y - p2y)
                            if (d2 < bestDist) {
                                bestDist = d2
                                best = line.id to 2
                            }
                        }
                        draggingEndpoint = best
                        if (best != null) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                    },
                    onDrag = { change, _ ->
                        val active = draggingEndpoint ?: return@detectDragGestures
                        change.consume()
                        val c = currentCrop
                        val line = c.guidedLines.firstOrNull { it.id == active.first } ?: return@detectDragGestures
                        val disp = com.cleanlr.engine.CropGeometryEngine.computeImageDisplayRect(
                            viewportWidth = size.width.toFloat(),
                            viewportHeight = size.height.toFloat(),
                            imageWidth = imageWidth,
                            imageHeight = imageHeight,
                            crop = c,
                            isCropActive = true
                        )
                        val nx = ((change.position.x - disp.left) / disp.width.coerceAtLeast(1f)).coerceIn(0.02f, 0.98f)
                        val ny = ((change.position.y - disp.top) / disp.height.coerceAtLeast(1f)).coerceIn(0.02f, 0.98f)
                        if (active.second == 1) {
                            currentOnLineChanged(line.id, nx, ny, line.x2, line.y2)
                        } else {
                            currentOnLineChanged(line.id, line.x1, line.y1, nx, ny)
                        }
                    },
                    onDragEnd = { draggingEndpoint = null },
                    onDragCancel = { draggingEndpoint = null }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val disp = com.cleanlr.engine.CropGeometryEngine.computeImageDisplayRect(
                viewportWidth = size.width,
                viewportHeight = size.height,
                imageWidth = imageWidth,
                imageHeight = imageHeight,
                crop = crop,
                isCropActive = true
            )

            // Subtle alignment reference grid while dragging a guide line
            if (draggingEndpoint != null) {
                val gridColor = Color.White.copy(alpha = 0.28f)
                val stroke = 0.75.dp.toPx()
                for (i in 1..5) {
                    val f = i / 6f
                    drawLine(gridColor, Offset(disp.left + disp.width * f, disp.top), Offset(disp.left + disp.width * f, disp.bottom), stroke)
                    drawLine(gridColor, Offset(disp.left, disp.top + disp.height * f), Offset(disp.right, disp.top + disp.height * f), stroke)
                }
            }

            crop.guidedLines.forEach { line ->
                val p1 = Offset(disp.left + line.x1 * disp.width, disp.top + line.y1 * disp.height)
                val p2 = Offset(disp.left + line.x2 * disp.width, disp.top + line.y2 * disp.height)
                val isLineActive = draggingEndpoint?.first == line.id

                // Shadow under line for contrast
                drawLine(Color.Black.copy(alpha = 0.65f), p1, p2, strokeWidth = 4.dp.toPx())
                drawLine(if (isLineActive) SpectrumBlue else Color.White, p1, p2, strokeWidth = 2.dp.toPx())

                // Circular endpoint handles with crosshairs
                listOf(p1 to 1, p2 to 2).forEach { (pt, epIdx) ->
                    val isEpActive = draggingEndpoint == (line.id to epIdx)
                    val radius = if (isEpActive) 13.dp.toPx() else 10.dp.toPx()
                    drawCircle(Color.Black.copy(alpha = 0.55f), radius = radius + 2.dp.toPx(), center = pt)
                    drawCircle(if (isEpActive) SpectrumBlue else Color.White, radius = radius, center = pt, style = Stroke(2.dp.toPx()))
                    drawCircle(Color.White, radius = 3.dp.toPx(), center = pt)
                }
            }
        }

        Surface(
            color = Color(0xD91A1A1D),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, Color(0xFF3A3A3E)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 12.dp)
        ) {
            Text(
                text = "Guided Upright • ${crop.guidedLines.size}/4 Guides (Drag endpoints)",
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
            )
        }
    }
}

/**
 * Interactive Remove / FLUX.1 Fill Brush Overlay (Pixel-aligned to Stage 9 DisplayRect).
 * Paints translucent ruby-white mask strokes directly over objects to erase.
 */
@Composable
private fun RemoveBrushCanvasOverlay(
    crop: com.cleanlr.model.CropAdjustments,
    imageWidth: Int,
    imageHeight: Int,
    brushSize: Float,
    points: List<com.cleanlr.model.BrushStrokePoint>,
    strokeBreakIndices: Set<Int> = emptySet(),
    removeToolMode: com.cleanlr.engine.RemoveToolMode = com.cleanlr.engine.RemoveToolMode.REMOVE,
    isRefineEraseMode: Boolean = false,
    healCloneSourceNorm: Pair<Float, Float>? = null,
    onPointAdded: (Float, Float, Boolean) -> Unit,
    onSourcePinDragged: ((Float, Float) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val currentCrop by rememberUpdatedState(crop)
    val currentOnPointAdded by rememberUpdatedState(onPointAdded)
    val currentOnSourcePinDragged by rememberUpdatedState(onSourcePinDragged)
    val currentSourceNorm by rememberUpdatedState(healCloneSourceNorm)
    val currentMode by rememberUpdatedState(removeToolMode)
    var activeCursor by remember { mutableStateOf<Offset?>(null) }
    var draggingSourcePin by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(imageWidth, imageHeight) {
                detectTapGestures { offset ->
                    val disp = com.cleanlr.engine.CropGeometryEngine.computeImageDisplayRect(
                        viewportWidth = size.width.toFloat(),
                        viewportHeight = size.height.toFloat(),
                        imageWidth = imageWidth,
                        imageHeight = imageHeight,
                        crop = currentCrop,
                        isCropActive = false
                    )
                    if (disp.width > 1f && disp.height > 1f) {
                        val nx = ((offset.x - disp.left) / disp.width).coerceIn(0f, 1f)
                        val ny = ((offset.y - disp.top) / disp.height).coerceIn(0f, 1f)
                        currentOnPointAdded(nx, ny, true)
                    }
                }
            }
            .pointerInput(imageWidth, imageHeight) {
                detectDragGestures(
                    onDragStart = { start ->
                        val disp = com.cleanlr.engine.CropGeometryEngine.computeImageDisplayRect(
                            viewportWidth = size.width.toFloat(),
                            viewportHeight = size.height.toFloat(),
                            imageWidth = imageWidth,
                            imageHeight = imageHeight,
                            crop = currentCrop,
                            isCropActive = false
                        )
                        val src = currentSourceNorm
                        if (currentMode != com.cleanlr.engine.RemoveToolMode.REMOVE && src != null && disp.width > 1f && disp.height > 1f) {
                            val sx = disp.left + src.first * disp.width
                            val sy = disp.top + src.second * disp.height
                            if (kotlin.math.hypot(start.x - sx, start.y - sy) <= 56f) {
                                draggingSourcePin = true
                                activeCursor = null
                                return@detectDragGestures
                            }
                        }
                        draggingSourcePin = false
                        activeCursor = start
                        if (disp.width > 1f && disp.height > 1f) {
                            val nx = ((start.x - disp.left) / disp.width).coerceIn(0f, 1f)
                            val ny = ((start.y - disp.top) / disp.height).coerceIn(0f, 1f)
                            currentOnPointAdded(nx, ny, true)
                        }
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val pos = change.position
                        val disp = com.cleanlr.engine.CropGeometryEngine.computeImageDisplayRect(
                            viewportWidth = size.width.toFloat(),
                            viewportHeight = size.height.toFloat(),
                            imageWidth = imageWidth,
                            imageHeight = imageHeight,
                            crop = currentCrop,
                            isCropActive = false
                        )
                        if (disp.width > 1f && disp.height > 1f) {
                            val nx = ((pos.x - disp.left) / disp.width).coerceIn(0f, 1f)
                            val ny = ((pos.y - disp.top) / disp.height).coerceIn(0f, 1f)
                            if (draggingSourcePin) {
                                currentOnSourcePinDragged?.invoke(nx, ny)
                            } else {
                                activeCursor = pos
                                currentOnPointAdded(nx, ny, false)
                            }
                        }
                    },
                    onDragEnd = {
                        activeCursor = null
                        draggingSourcePin = false
                    },
                    onDragCancel = {
                        activeCursor = null
                        draggingSourcePin = false
                    }
                )
            }
    ) {
        // Offscreen composited stroke ribbon layer: uniform translucent ribbon with ZERO overlapping dot beads!
        val strokeBaseColor = when (removeToolMode) {
            com.cleanlr.engine.RemoveToolMode.REMOVE -> Color(0xFFF5F5FA)
            com.cleanlr.engine.RemoveToolMode.HEAL -> Color(0xFFFF3868)
            com.cleanlr.engine.RemoveToolMode.CLONE -> SpectrumBlue
        }
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                    alpha = 0.54f
                }
        ) {
            if (points.isEmpty()) return@Canvas
            val disp = com.cleanlr.engine.CropGeometryEngine.computeImageDisplayRect(
                viewportWidth = size.width,
                viewportHeight = size.height,
                imageWidth = imageWidth,
                imageHeight = imageHeight,
                crop = crop,
                isCropActive = false
            )
            val minDispDim = min(disp.width, disp.height).coerceAtLeast(1f)

            // Split points into continuous stroke chains and render smooth quadratic Bezier Paths
            var segStart = 0
            while (segStart < points.size) {
                var segEnd = segStart + 1
                while (segEnd < points.size) {
                    if (segEnd in strokeBreakIndices) break
                    val prev = points[segEnd - 1]
                    val cur = points[segEnd]
                    // Also auto-break if user erased middle points in Refine mode
                    if (kotlin.math.hypot(cur.x - prev.x, cur.y - prev.y) > 0.14f) break
                    segEnd++
                }

                val firstPt = points[segStart]
                val rad = ((firstPt.radius.coerceIn(2f, 120f) / 400f) * minDispDim).coerceAtLeast(8f)
                if (segEnd - segStart == 1) {
                    val px = disp.left + firstPt.x * disp.width
                    val py = disp.top + firstPt.y * disp.height
                    drawCircle(color = strokeBaseColor, radius = rad, center = Offset(px, py))
                } else {
                    val path = androidx.compose.ui.graphics.Path()
                    var prevX = disp.left + firstPt.x * disp.width
                    var prevY = disp.top + firstPt.y * disp.height
                    path.moveTo(prevX, prevY)
                    for (i in (segStart + 1) until segEnd) {
                        val curPt = points[i]
                        val cx = disp.left + curPt.x * disp.width
                        val cy = disp.top + curPt.y * disp.height
                        val midX = (prevX + cx) * 0.5f
                        val midY = (prevY + cy) * 0.5f
                        path.quadraticTo(prevX, prevY, midX, midY)
                        prevX = cx
                        prevY = cy
                    }
                    path.lineTo(prevX, prevY)
                    drawPath(
                        path = path,
                        color = strokeBaseColor,
                        style = Stroke(
                            width = rad * 2f,
                            cap = androidx.compose.ui.graphics.StrokeCap.Round,
                            join = androidx.compose.ui.graphics.StrokeJoin.Round
                        )
                    )
                }
                segStart = segEnd
            }
        }

        // Foreground HUD layer: Heal/Clone Draggable Source Ring + Live Brush Cursor Ring
        Canvas(modifier = Modifier.fillMaxSize()) {
            val disp = com.cleanlr.engine.CropGeometryEngine.computeImageDisplayRect(
                viewportWidth = size.width,
                viewportHeight = size.height,
                imageWidth = imageWidth,
                imageHeight = imageHeight,
                crop = crop,
                isCropActive = false
            )
            val minDispDim = min(disp.width, disp.height).coerceAtLeast(1f)
            val maskOutline = if (isRefineEraseMode) SpectrumBlue else Color(0xE6FFFFFF)

            if (removeToolMode != com.cleanlr.engine.RemoveToolMode.REMOVE && healCloneSourceNorm != null && points.isNotEmpty()) {
                val avgX = points.map { it.x }.average().toFloat()
                val avgY = points.map { it.y }.average().toFloat()
                val targetCenter = Offset(disp.left + avgX * disp.width, disp.top + avgY * disp.height)
                val sourceCenter = Offset(
                    disp.left + healCloneSourceNorm.first * disp.width,
                    disp.top + healCloneSourceNorm.second * disp.height
                )
                val pinRad = ((brushSize.coerceIn(4f, 100f) / 400f) * minDispDim).coerceIn(14f, 52f)

                drawLine(
                    color = Color.White.copy(alpha = 0.85f),
                    start = sourceCenter,
                    end = targetCenter,
                    strokeWidth = 1.6.dp.toPx()
                )
                drawCircle(
                    color = Color.Black.copy(alpha = 0.35f),
                    radius = pinRad + 1.dp.toPx(),
                    center = sourceCenter,
                    style = Stroke(3.dp.toPx())
                )
                drawCircle(
                    color = Color.White,
                    radius = pinRad,
                    center = sourceCenter,
                    style = Stroke(1.8.dp.toPx())
                )
                drawCircle(
                    color = spectrum_400_blue,
                    radius = 4.dp.toPx(),
                    center = sourceCenter
                )
            }

            activeCursor?.let { cur ->
                val rad = ((brushSize.coerceIn(2f, 120f) / 400f) * minDispDim).coerceAtLeast(10f)
                drawCircle(color = Color.Black.copy(alpha = 0.35f), radius = rad + 1.dp.toPx(), center = cur, style = Stroke(3.dp.toPx()))
                drawCircle(color = maskOutline, radius = rad, center = cur, style = Stroke(1.8.dp.toPx()))
            }
        }
    }
}

@Composable
private fun ToneCurveCanvasOverlay(
    curvePoints: List<CurvePoint>,
    fullCurves: ToneCurves = ToneCurves(),
    curveChannelColor: Color,
    isParametricMode: Boolean = false,
    histogramData: HistogramData? = null,
    sourceBitmap: Bitmap? = null,
    onCurvePointChanged: (List<CurvePoint>) -> Unit,
    onParametricCurvesChanged: (ToneCurves) -> Unit = {},
    onTouchStart: () -> Unit,
    onTouchEnd: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    var selectedIndex by remember { mutableStateOf(-1) }
    var isDragging by remember { mutableStateOf(false) }
    var isCurveTatActive by remember { mutableStateOf(false) }
    var dragInOutReadout by remember { mutableStateOf<String?>(null) }
    // Synchronous drag buffer so onDragStart -> onDrag -> Canvas never read stale points before Compose recomposes
    var liveDragPoints by remember(isParametricMode, curveChannelColor) { mutableStateOf<List<CurvePoint>?>(null) }

    // Parametric 3 split-point handles synced with ToneCurves splits (defaults 64/128/192 -> 0.25/0.50/0.75)
    var splitLow by remember(fullCurves.splitShadow) { mutableFloatStateOf((fullCurves.splitShadow / 255f).coerceIn(0.10f, 0.45f)) }
    var splitMid by remember(fullCurves.splitMid) { mutableFloatStateOf((fullCurves.splitMid / 255f).coerceIn(0.25f, 0.75f)) }
    var splitHigh by remember(fullCurves.splitHighlight) { mutableFloatStateOf((fullCurves.splitHighlight / 255f).coerceIn(0.55f, 0.90f)) }
    var activeSplitKnob by remember { mutableStateOf(-1) }
    var activeParamZone by remember { mutableStateOf(-1) }

    val currentCurvePoints by rememberUpdatedState(curvePoints)
    val currentFullCurves by rememberUpdatedState(fullCurves)
    val currentOnCurvePointChanged by rememberUpdatedState(onCurvePointChanged)
    val currentOnParametricCurvesChanged by rememberUpdatedState(onParametricCurvesChanged)
    val currentOnTouchStart by rememberUpdatedState(onTouchStart)
    val currentOnTouchEnd by rememberUpdatedState(onTouchEnd)

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .aspectRatio(1f)
                    .border(0.8.dp, Color(0x38FFFFFF))
                    .pointerInput(isParametricMode) {
                        if (!isParametricMode) {
                            detectTapGestures(
                                onTap = { offset ->
                                    val w = size.width
                                    val h = size.height
                                    val hitPx = 32.dp.toPx().toDouble()
                                    val pts = liveDragPoints ?: currentCurvePoints
                                    val hitIdx = pts.indices.minByOrNull { idx ->
                                        val pt = pts[idx]
                                        val px = (pt.x / 255f) * w
                                        val py = (1f - pt.y / 255f) * h
                                        kotlin.math.hypot((offset.x - px).toDouble(), (offset.y - py).toDouble())
                                    }?.takeIf { idx ->
                                        val pt = pts[idx]
                                        val px = (pt.x / 255f) * w
                                        val py = (1f - pt.y / 255f) * h
                                        kotlin.math.hypot((offset.x - px).toDouble(), (offset.y - py).toDouble()) < hitPx
                                    } ?: -1
                                    if (hitIdx != -1) {
                                        selectedIndex = hitIdx
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    } else if (pts.size < 16) {
                                        val normX = (offset.x / w * 255f).coerceIn(1f, 254f)
                                        val normY = ((1f - offset.y / h) * 255f).coerceIn(0f, 255f)
                                        if (pts.none { kotlin.math.abs(it.x - normX) < 3f }) {
                                            currentOnTouchStart()
                                            val newPoints = (pts + CurvePoint(normX, normY)).sortedBy { it.x }
                                            currentOnCurvePointChanged(newPoints)
                                            selectedIndex = newPoints.indexOfFirst { it.x == normX }
                                            currentOnTouchEnd("Add Curve Point")
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        }
                                    }
                                },
                                onDoubleTap = { offset ->
                                    val w = size.width
                                    val h = size.height
                                    val hitPx = 32.dp.toPx().toDouble()
                                    val pts = liveDragPoints ?: currentCurvePoints
                                    val hitIdx = pts.indices.minByOrNull { idx ->
                                        val pt = pts[idx]
                                        val px = (pt.x / 255f) * w
                                        val py = (1f - pt.y / 255f) * h
                                        kotlin.math.hypot((offset.x - px).toDouble(), (offset.y - py).toDouble())
                                    }?.takeIf { idx ->
                                        val pt = pts[idx]
                                        val px = (pt.x / 255f) * w
                                        val py = (1f - pt.y / 255f) * h
                                        kotlin.math.hypot((offset.x - px).toDouble(), (offset.y - py).toDouble()) < hitPx
                                    } ?: -1
                                    if (hitIdx > 0 && hitIdx < pts.lastIndex) {
                                        currentOnTouchStart()
                                        val updated = pts.toMutableList().apply { removeAt(hitIdx) }
                                        liveDragPoints = null
                                        currentOnCurvePointChanged(updated)
                                        selectedIndex = -1
                                        currentOnTouchEnd("Delete Curve Point")
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    } else if (hitIdx == 0 || hitIdx == pts.lastIndex) {
                                        currentOnTouchStart()
                                        val updated = pts.toMutableList()
                                        updated[hitIdx] = if (hitIdx == 0) CurvePoint(0f, 0f) else CurvePoint(255f, 255f)
                                        liveDragPoints = null
                                        currentOnCurvePointChanged(updated)
                                        selectedIndex = -1
                                        currentOnTouchEnd("Reset Curve Endpoint")
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                }
                            )
                        }
                    }
                    .pointerInput(isParametricMode) {
                        detectDragGestures(
                            onDragStart = { offset ->
                                val w = size.width
                                val h = size.height
                                val hitPx = 32.dp.toPx().toDouble()
                                val pts = liveDragPoints ?: currentCurvePoints
                                if (isParametricMode) {
                                    val nx = (offset.x / w).coerceIn(0f, 1f)
                                    activeParamZone = when {
                                        nx < splitLow -> 0
                                        nx < splitMid -> 1
                                        nx < splitHigh -> 2
                                        else -> 3
                                    }
                                    isDragging = true
                                    currentOnTouchStart()
                                } else {
                                    val existingIdx = pts.indices.minByOrNull { idx ->
                                        val pt = pts[idx]
                                        val ptPxX = (pt.x / 255f) * w
                                        val ptPxY = (1f - pt.y / 255f) * h
                                        kotlin.math.hypot((offset.x - ptPxX).toDouble(), (offset.y - ptPxY).toDouble())
                                    }?.takeIf { idx ->
                                        val pt = pts[idx]
                                        val ptPxX = (pt.x / 255f) * w
                                        val ptPxY = (1f - pt.y / 255f) * h
                                        kotlin.math.hypot((offset.x - ptPxX).toDouble(), (offset.y - ptPxY).toDouble()) < hitPx
                                    } ?: -1
                                    if (existingIdx != -1) {
                                        selectedIndex = existingIdx
                                        liveDragPoints = pts
                                        isDragging = true
                                        val pt = pts[existingIdx]
                                        dragInOutReadout = "${pt.x.toInt()} / ${pt.y.toInt()}"
                                        currentOnTouchStart()
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    } else if (pts.size < 16) {
                                        val normX = (offset.x / w * 255f).coerceIn(1f, 254f)
                                        val lut = SplineInterpolator.evaluateSpline(pts)
                                        val lutY = lut[normX.toInt().coerceIn(0, 255)]
                                        if (pts.none { kotlin.math.abs(it.x - normX) < 3f }) {
                                            val newPoints = (pts + CurvePoint(normX, lutY)).sortedBy { it.x }
                                            liveDragPoints = newPoints
                                            currentOnTouchStart()
                                            currentOnCurvePointChanged(newPoints)
                                            selectedIndex = newPoints.indexOfFirst { it.x == normX }
                                            isDragging = true
                                            dragInOutReadout = "${normX.toInt()} / ${lutY.toInt()}"
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        }
                                    }
                                }
                            },
                            onDragEnd = {
                                if (!isParametricMode) {
                                    liveDragPoints?.let { currentOnCurvePointChanged(it) }
                                }
                                liveDragPoints = null
                                isDragging = false
                                activeParamZone = -1
                                dragInOutReadout = null
                                currentOnTouchEnd(if (isParametricMode) "Parametric Curve" else "Curve Point")
                            },
                            onDragCancel = {
                                liveDragPoints = null
                                isDragging = false
                                activeParamZone = -1
                                dragInOutReadout = null
                                currentOnTouchEnd("Cancel")
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val w = size.width
                                val h = size.height
                                val pts = liveDragPoints ?: currentCurvePoints
                                if (isParametricMode && activeParamZone in 0..3) {
                                    val delta = (-dragAmount.y / h) * 140f
                                    val cur = currentFullCurves
                                    val updated = when (activeParamZone) {
                                        0 -> cur.copy(parametricShadows = (cur.parametricShadows + delta).coerceIn(-100f, 100f))
                                        1 -> cur.copy(parametricDarks = (cur.parametricDarks + delta).coerceIn(-100f, 100f))
                                        2 -> cur.copy(parametricLights = (cur.parametricLights + delta).coerceIn(-100f, 100f))
                                        else -> cur.copy(parametricHighlights = (cur.parametricHighlights + delta).coerceIn(-100f, 100f))
                                    }
                                    val zoneLabel = when (activeParamZone) {
                                        0 -> "Shadows" to updated.parametricShadows
                                        1 -> "Darks" to updated.parametricDarks
                                        2 -> "Lights" to updated.parametricLights
                                        else -> "Highlights" to updated.parametricHighlights
                                    }
                                    val valInt = zoneLabel.second.toInt()
                                    dragInOutReadout = "${zoneLabel.first} ${if (valInt >= 0) "+" else ""}$valInt"
                                    currentOnParametricCurvesChanged(updated)
                                } else if (selectedIndex != -1 && selectedIndex in pts.indices) {
                                    // Drag off top/bottom edge to smoothly delete an interior point
                                    if (selectedIndex > 0 && selectedIndex < pts.lastIndex &&
                                        (change.position.y < -28.dp.toPx() || change.position.y > h + 28.dp.toPx())
                                    ) {
                                        val updated = pts.toMutableList().apply { removeAt(selectedIndex) }
                                        liveDragPoints = null
                                        currentOnCurvePointChanged(updated)
                                        selectedIndex = -1
                                        isDragging = false
                                        dragInOutReadout = null
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        return@detectDragGestures
                                    }
                                    var newX = if (isCurveTatActive) pts[selectedIndex].x else (change.position.x / w * 255f).coerceIn(0f, 255f)
                                    var newY = if (isCurveTatActive) (pts[selectedIndex].y - (dragAmount.y / h) * 180f).coerceIn(0f, 255f) else ((1f - change.position.y / h) * 255f).coerceIn(0f, 255f)

                                    if (!isCurveTatActive) {
                                        if (selectedIndex == 0) {
                                            val maxBoundX = maxOf(0f, if (pts.size > 1) pts[1].x - 1.5f else 128f)
                                            newX = newX.coerceIn(0f, maxBoundX)
                                        } else if (selectedIndex == pts.lastIndex) {
                                            val minBoundX = minOf(255f, if (pts.size > 1) pts[pts.size - 2].x + 1.5f else 128f)
                                            newX = newX.coerceIn(minBoundX, 255f)
                                        } else {
                                            val minBoundX = pts[selectedIndex - 1].x + 1.5f
                                            val maxBoundX = maxOf(minBoundX, pts[selectedIndex + 1].x - 1.5f)
                                            newX = newX.coerceIn(minBoundX, maxBoundX)
                                        }
                                    }

                                    dragInOutReadout = "${newX.toInt()} / ${newY.toInt()}"
                                    val updated = pts.toMutableList()
                                    updated[selectedIndex] = CurvePoint(newX, newY)
                                    liveDragPoints = updated
                                    currentOnCurvePointChanged(updated)
                                }
                            }
                        )
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height

                    // 4x4 Grid directly over photo + faint diagonal baseline (exact match to 083439/083443/083447)
                    val gridColor = Color.White.copy(alpha = 0.24f)
                    val gridStroke = 0.8.dp.toPx()
                    for (i in 0..4) {
                        val x = (i / 4f) * w
                        val y = (i / 4f) * h
                        drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = gridStroke)
                        drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = gridStroke)
                    }
                    drawLine(Color.White.copy(alpha = 0.16f), Offset(0f, h), Offset(w, 0f), strokeWidth = 0.75.dp.toPx())

                    if (isParametricMode && activeParamZone in 0..3) {
                        val x0 = when (activeParamZone) { 0 -> 0f; 1 -> splitLow; 2 -> splitMid; else -> splitHigh } * w
                        val x1 = when (activeParamZone) { 0 -> splitLow; 1 -> splitMid; 2 -> splitHigh; else -> 1f } * w
                        drawRect(
                            color = Color.White.copy(alpha = 0.08f),
                            topLeft = Offset(x0, 0f),
                            size = Size(x1 - x0, h)
                        )
                    }

                    if (isParametricMode) {
                        val paramLut = SplineInterpolator.generateParametricLut256(fullCurves)
                        val curvePath = androidx.compose.ui.graphics.Path().apply {
                            val y0 = (paramLut[0].toInt() and 0xFF).toFloat()
                            moveTo(0f, h - (y0 / 255f) * h)
                            for (i in 1..255) {
                                val px = (i / 255f) * w
                                val py = h - ((paramLut[i].toInt() and 0xFF) / 255f) * h
                                lineTo(px, py)
                            }
                        }
                        drawPath(
                            path = curvePath,
                            color = Color.Black.copy(alpha = 0.55f),
                            style = Stroke(width = 3.0.dp.toPx())
                        )
                        drawPath(
                            path = curvePath,
                            color = Color.White,
                            style = Stroke(width = 1.8.dp.toPx())
                        )
                    } else {
                        val displayCurvePoints = liveDragPoints ?: curvePoints
                        if (displayCurvePoints.isNotEmpty()) {
                            val lut = SplineInterpolator.evaluateSpline(displayCurvePoints)
                            val curvePath = androidx.compose.ui.graphics.Path().apply {
                                moveTo(0f, h - (lut[0] / 255f) * h)
                                for (i in 1..255) {
                                    val px = (i / 255f) * w
                                    val py = h - (lut[i] / 255f) * h
                                    lineTo(px, py)
                                }
                            }
                            drawPath(
                                path = curvePath,
                                color = Color.Black.copy(alpha = 0.55f),
                                style = Stroke(width = 3.0.dp.toPx())
                            )
                            drawPath(
                                path = curvePath,
                                color = if (isParametricMode) Color.White else curveChannelColor,
                                style = Stroke(width = 1.6.dp.toPx())
                            )

                            if (!isParametricMode) {
                                displayCurvePoints.forEachIndexed { idx, pt ->
                                    val px = (pt.x / 255f) * w
                                    val py = h - (pt.y / 255f) * h
                                    val isSelected = idx == selectedIndex
                                    val radiusPx = if (isSelected) 6.5.dp.toPx() else 5.2.dp.toPx()

                                    drawCircle(
                                        color = Color.Black.copy(alpha = 0.45f),
                                        radius = radiusPx + 1.2.dp.toPx(),
                                        center = Offset(px, py)
                                    )
                                    drawCircle(
                                        color = Color(0xFFE6E6E6),
                                        radius = radiusPx,
                                        center = Offset(px, py)
                                    )
                                    if (isSelected) {
                                        drawCircle(
                                            color = curveChannelColor,
                                            radius = 2.6.dp.toPx(),
                                            center = Offset(px, py)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (isParametricMode) {
                Spacer(Modifier.height(18.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .height(28.dp)
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { offset ->
                                    currentOnTouchStart()
                                    val nx = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                                    val d0 = abs(nx - splitLow)
                                    val d1 = abs(nx - splitMid)
                                    val d2 = abs(nx - splitHigh)
                                    activeSplitKnob = when {
                                        d0 <= d1 && d0 <= d2 -> 0
                                        d1 <= d0 && d1 <= d2 -> 1
                                        else -> 2
                                    }
                                },
                                onDragEnd = {
                                    activeSplitKnob = -1
                                    currentOnTouchEnd("Curve Splits")
                                },
                                onDragCancel = { activeSplitKnob = -1 },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val nx = (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0.05f, 0.95f)
                                    when (activeSplitKnob) {
                                        0 -> splitLow = nx.coerceIn(0.10f, splitMid - 0.10f)
                                        1 -> splitMid = nx.coerceIn(splitLow + 0.10f, splitHigh - 0.10f)
                                        2 -> splitHigh = nx.coerceIn(splitMid + 0.10f, 0.90f)
                                    }
                                    currentOnParametricCurvesChanged(
                                        currentFullCurves.copy(
                                            splitShadow = (splitLow * 255f),
                                            splitMid = (splitMid * 255f),
                                            splitHighlight = (splitHigh * 255f)
                                        )
                                    )
                                }
                            )
                        }
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val cy = size.height / 2f
                        val trackH = 2.dp.toPx()
                        drawRoundRect(
                            brush = androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFF424244), Color(0xFF8A8A8E), Color(0xFFDCDCE0))),
                            topLeft = Offset(0f, cy - trackH / 2f),
                            size = Size(size.width, trackH),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackH / 2f)
                        )
                        val knobs = listOf(
                            splitLow to Color(0xFF222224),
                            splitMid to Color(0xFF5A5A5E),
                            splitHigh to Color(0xFF8E8E92)
                        )
                        val r = 8.5.dp.toPx()
                        knobs.forEach { (pos, fill) ->
                            val kx = pos * size.width
                            drawCircle(color = fill, radius = r, center = Offset(kx, cy))
                            drawCircle(color = Color.White, radius = r, center = Offset(kx, cy), style = Stroke(width = 1.8.dp.toPx()))
                        }
                    }
                }
            }
        }

        // Transient minimal In / Out pill ONLY while dragging a knot
        val activeReadout = dragInOutReadout
        if (isDragging && activeReadout != null) {
            Surface(
                color = Color(0xD9141418),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp)
            ) {
                Text(
                    text = activeReadout,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    }
}

private fun DrawScope.drawCompositionGrid(
    left: Float,
    top: Float,
    w: Float,
    h: Float,
    type: GridOverlayType
) {
    if (w <= 1f || h <= 1f) return
    val right = left + w
    val bottom = top + h
    val lineColor = Color.White.copy(alpha = 0.34f)
    val subColor = Color.White.copy(alpha = 0.16f)
    val stroke = 1.dp.toPx()
    val thinStroke = 0.75.dp.toPx()

    when (type) {
        GridOverlayType.RULE_OF_THIRDS -> {
            drawLine(lineColor, Offset(left + w / 3f, top), Offset(left + w / 3f, bottom), strokeWidth = stroke)
            drawLine(lineColor, Offset(left + 2f * w / 3f, top), Offset(left + 2f * w / 3f, bottom), strokeWidth = stroke)
            drawLine(lineColor, Offset(left, top + h / 3f), Offset(right, top + h / 3f), strokeWidth = stroke)
            drawLine(lineColor, Offset(left, top + 2f * h / 3f), Offset(right, top + 2f * h / 3f), strokeWidth = stroke)
            val r = 2.5.dp.toPx()
            listOf(1f / 3f, 2f / 3f).forEach { fx ->
                listOf(1f / 3f, 2f / 3f).forEach { fy ->
                    drawCircle(Color.White.copy(alpha = 0.45f), radius = r, center = Offset(left + w * fx, top + h * fy))
                }
            }
        }
        GridOverlayType.GOLDEN_RATIO -> {
            val phiInv = 0.381966f
            val phiComp = 0.618034f
            drawLine(lineColor, Offset(left + w * phiInv, top), Offset(left + w * phiInv, bottom), strokeWidth = stroke)
            drawLine(lineColor, Offset(left + w * phiComp, top), Offset(left + w * phiComp, bottom), strokeWidth = stroke)
            drawLine(lineColor, Offset(left, top + h * phiInv), Offset(right, top + h * phiInv), strokeWidth = stroke)
            drawLine(lineColor, Offset(left, top + h * phiComp), Offset(right, top + h * phiComp), strokeWidth = stroke)
        }
        GridOverlayType.DIAGONAL -> {
            drawLine(lineColor, Offset(left, top), Offset(right, bottom), strokeWidth = stroke)
            drawLine(lineColor, Offset(right, top), Offset(left, bottom), strokeWidth = stroke)
            val s = min(w, h)
            drawLine(subColor, Offset(left, top), Offset(left + s, top + s), strokeWidth = thinStroke)
            drawLine(subColor, Offset(right, top), Offset(right - s, top + s), strokeWidth = thinStroke)
            drawLine(subColor, Offset(left, bottom), Offset(left + s, bottom - s), strokeWidth = thinStroke)
            drawLine(subColor, Offset(right, bottom), Offset(right - s, bottom - s), strokeWidth = thinStroke)
        }
        GridOverlayType.TRIANGLE -> {
            // Main bottom-left to top-right diagonal + perpendicular altitudes from opposite corners
            val ax = left
            val ay = bottom
            val bx = right
            val by = top
            drawLine(lineColor, Offset(ax, ay), Offset(bx, by), strokeWidth = stroke)

            val dx = bx - ax
            val dy = by - ay
            val lenSq = (dx * dx + dy * dy).coerceAtLeast(1f)
            listOf(Offset(left, top), Offset(right, bottom)).forEach { p ->
                val u = ((p.x - ax) * dx + (p.y - ay) * dy) / lenSq
                val fx = ax + u * dx
                val fy = ay + u * dy
                drawLine(lineColor, p, Offset(fx, fy), strokeWidth = stroke)
            }
        }
        GridOverlayType.GOLDEN_SPIRAL -> {
            var rx = left
            var ry = top
            var rw = w
            var rh = h
            var step = if (rw >= rh) 0 else 1
            for (i in 0 until 8) {
                if (rw < 4f || rh < 4f) break
                val s = min(rw, rh)
                when (step % 4) {
                    0 -> {
                        drawLine(subColor, Offset(rx + s, ry), Offset(rx + s, ry + s), strokeWidth = thinStroke)
                        drawArc(
                            color = lineColor,
                            startAngle = 180f,
                            sweepAngle = 90f,
                            useCenter = false,
                            topLeft = Offset(rx, ry),
                            size = Size(2f * s, 2f * s),
                            style = Stroke(width = stroke)
                        )
                        rx += s
                        rw -= s
                    }
                    1 -> {
                        drawLine(subColor, Offset(rx, ry + s), Offset(rx + s, ry + s), strokeWidth = thinStroke)
                        drawArc(
                            color = lineColor,
                            startAngle = 270f,
                            sweepAngle = 90f,
                            useCenter = false,
                            topLeft = Offset(rx - s, ry),
                            size = Size(2f * s, 2f * s),
                            style = Stroke(width = stroke)
                        )
                        ry += s
                        rh -= s
                    }
                    2 -> {
                        val sx = rx + rw - s
                        drawLine(subColor, Offset(sx, ry), Offset(sx, ry + s), strokeWidth = thinStroke)
                        drawArc(
                            color = lineColor,
                            startAngle = 0f,
                            sweepAngle = 90f,
                            useCenter = false,
                            topLeft = Offset(rx + rw - 2f * s, ry),
                            size = Size(2f * s, 2f * s),
                            style = Stroke(width = stroke)
                        )
                        rw -= s
                    }
                    else -> {
                        val sy = ry + rh - s
                        drawLine(subColor, Offset(rx, sy), Offset(rx + s, sy), strokeWidth = thinStroke)
                        drawArc(
                            color = lineColor,
                            startAngle = 90f,
                            sweepAngle = 90f,
                            useCenter = false,
                            topLeft = Offset(rx, ry + rh - 2f * s),
                            size = Size(2f * s, 2f * s),
                            style = Stroke(width = stroke)
                        )
                        rh -= s
                    }
                }
                step++
            }
        }
        GridOverlayType.GRID_3X3 -> {
            drawRect(lineColor, topLeft = Offset(left, top), size = Size(w, h), style = Stroke(width = stroke))
            for (i in 1..2) {
                val fx = left + (i / 3f) * w
                val fy = top + (i / 3f) * h
                drawLine(lineColor, Offset(fx, top), Offset(fx, bottom), strokeWidth = stroke)
                drawLine(lineColor, Offset(left, fy), Offset(right, fy), strokeWidth = stroke)
            }
            val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()), 0f)
            listOf(1f / 6f, 0.5f, 5f / 6f).forEach { f ->
                drawLine(subColor, Offset(left + w * f, top), Offset(left + w * f, bottom), strokeWidth = thinStroke, pathEffect = dash)
                drawLine(subColor, Offset(left, top + h * f), Offset(right, top + h * f), strokeWidth = thinStroke, pathEffect = dash)
            }
        }
    }
}

@Composable
private fun CompactCanvasHistogramHud(
    histogramData: HistogramData?,
    modifier: Modifier = Modifier
) {
    Surface(
        color = Color(0xD9121214),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(0.8.dp, Color(0xFF3A3A3F)),
        modifier = modifier.size(width = 148.dp, height = 74.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(6.dp)) {
            val data = histogramData ?: HistogramData()
            val hasShadowClip = (data.lumaBins.isNotEmpty() && data.lumaBins[0] > 0) ||
                (data.redBins.isNotEmpty() && data.redBins[0] > 0)
            val hasHighClip = (data.lumaBins.size > 255 && data.lumaBins[255] > 0) ||
                (data.redBins.size > 255 && data.redBins[255] > 0)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (hasShadowClip) Color(0xFF0055FF) else Color(0xFF2D2D32))
                )
                Text(
                    text = "HISTOGRAM",
                    color = Color(0xFFB4B4BC),
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.6.sp
                )
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (hasHighClip) Color(0xFFFF3B30) else Color(0xFF2D2D32))
                )
            }
            Spacer(Modifier.height(3.dp))
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                var peak = 1
                for (i in 2..253) {
                    if (i < data.redBins.size) peak = max(peak, data.redBins[i])
                    if (i < data.greenBins.size) peak = max(peak, data.greenBins[i])
                    if (i < data.blueBins.size) peak = max(peak, data.blueBins[i])
                    if (i < data.lumaBins.size) peak = max(peak, data.lumaBins[i])
                }
                val maxVal = peak.toFloat()

                fun drawChannel(bins: IntArray, fill: Color, stroke: Color) {
                    if (bins.isEmpty()) return
                    val fp = androidx.compose.ui.graphics.Path()
                    val sp = androidx.compose.ui.graphics.Path()
                    fp.moveTo(0f, h)
                    for (i in 0..255 step 4) {
                        val x = (i / 255f) * w
                        val y = h - ((bins[i].toFloat() / maxVal).coerceIn(0f, 1f) * h * 0.92f)
                        if (i == 0) sp.moveTo(x, y) else sp.lineTo(x, y)
                        fp.lineTo(x, y)
                    }
                    fp.lineTo(w, h)
                    fp.close()
                    drawPath(fp, color = fill)
                    drawPath(sp, color = stroke, style = Stroke(width = 0.8.dp.toPx()))
                }

                drawChannel(data.redBins, Color(0x40E53935), Color(0xAAE53935))
                drawChannel(data.greenBins, Color(0x4043A047), Color(0xAA43A047))
                drawChannel(data.blueBins, Color(0x401E88E5), Color(0xAA1E88E5))
                drawChannel(data.lumaBins, Color(0x30FFFFFF), Color(0x99FFFFFF))
            }
        }
    }
}
