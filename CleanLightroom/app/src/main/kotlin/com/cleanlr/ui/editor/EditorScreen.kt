package com.cleanlr.ui.editor

import android.content.res.Configuration
import android.net.Uri
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import com.cleanlr.R
import com.cleanlr.model.*
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.scale
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleanlr.ui.components.*
import com.cleanlr.ui.theme.*
import com.cleanlr.profile.ProfileManager
import kotlinx.coroutines.launch
import kotlin.math.abs

// Tip 22: 12.dp fading edge on scrollable panels using CompositingStrategy.Offscreen
fun Modifier.fadingEdge(
    scrollState: ScrollState,
    topEdgeHeight: Dp = 12.dp,
    bottomEdgeHeight: Dp = 12.dp
): Modifier = this
    .graphicsLayer(compositingStrategy = CompositingStrategy.Auto)
    .drawWithContent {
        drawContent()
        val topFadingPx = topEdgeHeight.toPx()
        val bottomFadingPx = bottomEdgeHeight.toPx()

        if (scrollState.value > 0) {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color.Black),
                    startY = 0f,
                    endY = topFadingPx
                ),
                blendMode = BlendMode.DstIn
            )
        }

        if (scrollState.value < scrollState.maxValue) {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Black, Color.Transparent),
                    startY = size.height - bottomFadingPx,
                    endY = size.height
                ),
                blendMode = BlendMode.DstIn
            )
        }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    viewModel: EditorViewModel,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    onOpenCamera: (() -> Unit)? = null
) {
    val view = LocalView.current
    BackHandler(enabled = onBack != null) { onBack?.invoke() }
    val coroutineScope = rememberCoroutineScope()
    val toolScrollState = rememberScrollState()

    val recipe by viewModel.recipe.collectAsState()
    val bitmap by viewModel.bitmap.collectAsState()
    val histogramData by viewModel.histogramData.collectAsState()
    val canUndo by viewModel.canUndo.collectAsState()
    val canRedo by viewModel.canRedo.collectAsState()
    val altClippingMode by viewModel.altClippingMode.collectAsState()
    val isComparingOriginal by viewModel.isComparingOriginal.collectAsState()
    val activeTab by viewModel.activeTab.collectAsState()
    val exportStatus by viewModel.exportStatus.collectAsState()
    val transientToast by viewModel.transientToast.collectAsState()
    val isTatActive by viewModel.isTatActive.collectAsState()
    val tatMode by viewModel.tatMode.collectAsState()
    val activeTatTargetName by viewModel.activeTatTargetName.collectAsState()
    val activeTatWeights by viewModel.activeTatWeights.collectAsState()
    val activeTool by viewModel.activeTool.collectAsState()
    val brushSize by viewModel.brushSize.collectAsState()
    val brushFeather by viewModel.brushFeather.collectAsState()

    val versions by viewModel.versions.collectAsState()
    val activePreset by viewModel.activePreset.collectAsState()
    val presetAmount by viewModel.presetAmount.collectAsState()
    val selectedPresetGroup by viewModel.selectedPresetGroup.collectAsState()
    val isMaskOverlayVisible by viewModel.isMaskOverlayVisible.collectAsState()
    val activeMaskLayerIndex by viewModel.activeMaskLayerIndex.collectAsState()
    val activeMaskBitmap by viewModel.activeMaskBitmap.collectAsState()
    val maskPreviewBitmaps by viewModel.maskPreviewBitmaps.collectAsState()
    val depthHistogramBins by viewModel.depthHistogramBins.collectAsState()
    val pointColorVisualize by viewModel.pointColorVisualize.collectAsState()
    val isPointColorSampling by viewModel.isPointColorSampling.collectAsState()
    val clipboardRecipe by viewModel.clipboardRecipe.collectAsState()
    val clipboardSelection by viewModel.clipboardSelection.collectAsState()
    val isGeneratingReplay by viewModel.isGeneratingReplay.collectAsState()

    // Darkroom Ergonomics & Surface Hierarchy States (Tips 1–35)
    val canvasBackground by viewModel.canvasBackground.collectAsState()
    val isCanvasMattingActive by viewModel.isCanvasMattingActive.collectAsState()
    val canvasMattingWidthDp by viewModel.canvasMattingWidthDp.collectAsState()
    val isCleanScreenMode by viewModel.isCleanScreenMode.collectAsState()
    val isCropActive by viewModel.isCropActive.collectAsState()
    val cropSubPage by viewModel.cropSubPage.collectAsState()
    val genAiConfig by viewModel.genAiConfig.collectAsState()
    val isGenAiProcessing by viewModel.isGenAiProcessing.collectAsState()
    val showGenAiSettingsDialog by viewModel.showGenAiSettingsDialog.collectAsState()
    val removeBrushPoints by viewModel.removeBrushPoints.collectAsState()
    val removeStrokeBreakIndices by viewModel.removeStrokeBreakIndices.collectAsState()
    val removeToolMode by viewModel.removeToolMode.collectAsState()
    val isRefineEraseMode by viewModel.isRefineEraseMode.collectAsState()
    val healCloneSourceNorm by viewModel.healCloneSourceNorm.collectAsState()
    val modelStates by viewModel.modelStates.collectAsState()
    val showModelManagerSheet by viewModel.showModelManagerSheet.collectAsState()
    val discoveredLanServers by viewModel.discoveredLanServers.collectAsState()
    val isLanScanning by viewModel.isLanScanning.collectAsState()
    val opticalBlurPack by viewModel.opticalBlurPack.collectAsState()
    val opticalStageStatus by viewModel.opticalStageStatus.collectAsState()
    val panelSnapState by viewModel.panelSnapState.collectAsState()
    val isSliderDragging by viewModel.isSliderDragging.collectAsState()
    val bypassedTabs by viewModel.bypassedTabs.collectAsState()
    val showOnlyUsedTools by viewModel.showOnlyUsedTools.collectAsState()
    val isColorWbExpanded by viewModel.isColorWbExpanded.collectAsState()
    val isColorVibranceExpanded by viewModel.isColorVibranceExpanded.collectAsState()
    val isColorMixerExpanded by viewModel.isColorMixerExpanded.collectAsState()
    val isColorGradingExpanded by viewModel.isColorGradingExpanded.collectAsState()

    // Tips 81–125 (Loupe, Navigation, Overlays & History)
    val isSplitView by viewModel.isSplitView.collectAsState()
    val splitPosition by viewModel.splitPosition.collectAsState()
    val isSplitHorizontal by viewModel.isSplitHorizontal.collectAsState()
    val isInfoOverlayVisible by viewModel.isInfoOverlayVisible.collectAsState()
    val photoExif by viewModel.photoExif.collectAsState()
    val aspectRatioGuide by viewModel.aspectRatioGuide.collectAsState()

    var showHistoryMenu by remember { mutableStateOf(false) }
    var showViewOptionsMenu by remember { mutableStateOf(false) }
    var showEditorOverflowMenu by remember { mutableStateOf(false) }
    var showCopySettingsDialog by remember { mutableStateOf(false) }
    var showShareSheet by remember { mutableStateOf(false) }
    var showExportConfigSheet by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }
    var selectedMobileTool by rememberSaveable { mutableStateOf<String?>("Edit") }
    var showCreateMaskSheet by remember { mutableStateOf(false) }
    var selectedMaskCategory by remember { mutableStateOf(LocalAdjustmentCategory.LIGHT) }
    val isLensBlurDepthDetecting by viewModel.isLensBlurDetecting.collectAsState()
    var blurUi by remember { mutableStateOf(BlurUiState()) }
    var showPasteMasksDialog by remember { mutableStateOf(false) }
    var activeHelpTopic by remember { mutableStateOf<String?>(null) }
    var isParametricCurveMode by remember { mutableStateOf(false) }

    var activeQuickAction by remember { mutableStateOf<String?>(null) }
    var quickActionStyle by remember { mutableStateOf("None") }
    var quickActionExposure by remember { mutableFloatStateOf(0f) }
    var quickActionSaturation by remember { mutableFloatStateOf(0f) }

    // Build depth map automatically whenever blur amount > 0 (replays persisted depthRefinements on reopen) or Visualize Depth is active
    LaunchedEffect(bitmap, activeTab, recipe.blur.amount, blurUi.isVisualizeDepth) {
        val needsDepth = recipe.blur.amount > 0f || (activeTab == EditorToolTab.BLUR && blurUi.isVisualizeDepth)
        if (needsDepth) {
            if (opticalBlurPack == null && !isLensBlurDepthDetecting) {
                viewModel.buildOpticalCleanPlateAndDepth()
            }
        } else {
            viewModel.cancelLensBlurDepthDetection()
        }
        if (activeTab != EditorToolTab.BLUR) {
            blurUi = blurUi.copy(isFocusRangeMode = false, isRefineActive = false)
        }
    }

    var isHdrModeActive by remember { mutableStateOf(false) }
    var hdrLimitEv by remember { mutableFloatStateOf(1.0f) }
    var lensBlurAmount by remember { mutableFloatStateOf(0f) }
    var selectedBokehShape by remember { mutableStateOf("Circle") }
    var removeChromaticAberration by remember { mutableStateOf(false) }
    var enableLensCorrections by remember { mutableStateOf(false) }
    var selectedProfileGroup by remember { mutableStateOf("Basic") }
    var selectedProfile by remember { mutableStateOf("Artistic 01") }

    val allPresets by viewModel.allPresets.collectAsState()
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var newPresetName by remember { mutableStateOf("") }
    var colorSubTab by remember { mutableStateOf("WB") }
    var selectedCurveChannel by remember { mutableStateOf(com.cleanlr.ui.components.CurveChannel.RGB) }
    val isDedicatedSubMode = (activeTab == EditorToolTab.COLOR && colorSubTab in listOf("MIXER", "GRADING")) ||
        activeTab == EditorToolTab.CURVES ||
        activeTab == EditorToolTab.BLUR ||
        activeTab == EditorToolTab.PROFILES
    var effectsSubTab by remember { mutableStateOf("Effects") }
    var detailSubTab by remember { mutableStateOf("Sharpening") }

    val context = androidx.compose.ui.platform.LocalContext.current

    var pendingImportModelId by remember { mutableStateOf<String?>(null) }
    val localModelPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        val mid = pendingImportModelId
        if (uri != null && mid != null) {
            viewModel.importLocalByomModel(mid, uri)
        }
        pendingImportModelId = null
    }

    val activeBatchProgress by viewModel.activeBatchProgress.collectAsState()
    val isBatchExportDialogVisible by viewModel.isBatchExportDialogVisible.collectAsState()

    var pendingBatchConfig by remember { mutableStateOf<com.cleanlr.export.ExportConfig?>(null) }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let { viewModel.loadFromUri(it) }
    }

    val batchPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            val config = pendingBatchConfig ?: com.cleanlr.export.ExportConfig()
            val currentRecipe = viewModel.recipe.value
            val items = uris.mapIndexed { idx, uri ->
                com.cleanlr.export.BatchExportItem(
                    id = "batch_item_${System.currentTimeMillis()}_${idx + 1}",
                    sourceUriString = uri.toString(),
                    recipe = currentRecipe,
                    config = config
                )
            }
            viewModel.startBatchExport(items)
        }
    }

    val synchronizeSelectedTool: (String?) -> Unit = { tool ->
        if (selectedMobileTool == tool && tool == "Crop") {
            if (tool == "Crop" && viewModel.isCropActive.value) {
                viewModel.toggleCropActive()
            }
            selectedMobileTool = null
        } else {
            if (tool == "Crop") {
                if (!viewModel.isCropActive.value) viewModel.toggleCropActive()
                selectedMobileTool = "Crop"
                viewModel.setActiveTab(EditorToolTab.CROP)
            } else {
                if (viewModel.isCropActive.value) viewModel.toggleCropActive()
                selectedMobileTool = tool
                when (tool) {
                    "Actions" -> viewModel.setActiveTab(EditorToolTab.ACTIONS)
                    "Presets" -> viewModel.setActiveTab(EditorToolTab.PRESETS)
                    "Edit" -> {
                        val currentTab = viewModel.activeTab.value
                        val isEditSubTab = currentTab in listOf(
                            EditorToolTab.LIGHT,
                            EditorToolTab.COLOR,
                            EditorToolTab.BLUR,
                            EditorToolTab.EFFECTS,
                            EditorToolTab.DETAIL,
                            EditorToolTab.OPTICS,
                            EditorToolTab.PROFILES,
                            EditorToolTab.CURVES
                        )
                        if (!isEditSubTab) {
                            viewModel.setActiveTab(EditorToolTab.LIGHT)
                        }
                    }
                    "Masking" -> viewModel.setActiveTab(EditorToolTab.MASKS)
                    "Remove" -> viewModel.setActiveTab(EditorToolTab.REMOVE)
                    else -> viewModel.setActiveTab(EditorToolTab.LIGHT)
                }
            }
        }
    }

    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    if (isLandscape) {
        EditorScreenLandscape(
            viewModel = viewModel,
            modifier = modifier,
            selectedMobileTool = selectedMobileTool,
            onSelectMobileTool = synchronizeSelectedTool,
            onBack = onBack
        )
        return
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = canvasBackground.color,
        topBar = {
            if (!isCleanScreenMode) {
                if (selectedMobileTool == "Crop") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.Black)
                            .statusBarsPadding()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Spacer(modifier = Modifier.size(36.dp))
                            Surface(
                                color = Color(0xFF262628),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.pointerInput(Unit) {
                                    detectTapGestures(
                                        onPress = {
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                            viewModel.setComparingOriginal(true)
                                            tryAwaitRelease()
                                            viewModel.setComparingOriginal(false)
                                        }
                                    )
                                }
                            ) {
                                Text(
                                    text = "Original",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                )
                            }
                            IconButton(onClick = { activeHelpTopic = "Crop" }, modifier = Modifier.size(36.dp)) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_context_help),
                                    contentDescription = "Help",
                                    tint = Color.White.copy(alpha = 0.8f),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                } else if (activeTab == EditorToolTab.PROFILES) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.Transparent)
                            .statusBarsPadding()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { activeHelpTopic = "Profiles" }, modifier = Modifier.size(36.dp)) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_context_help),
                                    contentDescription = "Help",
                                    tint = Color.White.copy(alpha = 0.9f),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                } else if (activeTab == EditorToolTab.BLUR) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.Black)
                            .statusBarsPadding()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (canUndo || canRedo) {
                                Box {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .pointerInput(canUndo, canRedo) {
                                                detectTapGestures(
                                                    onTap = {
                                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                                        if (canUndo) viewModel.undo()
                                                    },
                                                    onLongPress = {
                                                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                                        showHistoryMenu = true
                                                    }
                                                )
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_lr_undo),
                                            contentDescription = "Undo / Redo",
                                            tint = Color.White,
                                            modifier = Modifier.size(23.dp)
                                        )
                                        Icon(
                                            painter = painterResource(R.drawable.ic_lr_corner_triangle),
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(end = 5.dp, bottom = 6.dp)
                                                .size(6.dp)
                                        )
                                    }
                                    AuthenticUndoRedoPopup(
                                        expanded = showHistoryMenu,
                                        onDismiss = { showHistoryMenu = false },
                                        canUndo = canUndo,
                                        canRedo = canRedo,
                                        resetLabel = "Reset Lens Blur",
                                        onUndo = { viewModel.undo() },
                                        onRedo = { viewModel.redo() },
                                        onReset = { viewModel.updateRecipe("Reset Lens Blur") { it.copy(blur = it.blur.copy(amount = 0f, focalRangeStart = 0.25f, focalRangeEnd = 0.75f, bokehShape = "Circle")) } },
                                        onOpenVersions = { viewModel.setActiveTab(EditorToolTab.VERSIONS) },
                                        historySteps = if (showHistoryMenu) viewModel.getHistorySteps() else emptyList(),
                                        onRestoreHistoryStep = { viewModel.restoreToHistoryStep(it) }
                                    )
                                }
                            }
                            IconButton(onClick = { activeHelpTopic = "Lens Blur" }, modifier = Modifier.size(40.dp)) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_context_help),
                                    contentDescription = "Help",
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            IconButton(
                                onClick = { blurUi = blurUi.copy(isVisualizeDepth = !blurUi.isVisualizeDepth) },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    painter = painterResource(
                                        if (blurUi.isVisualizeDepth) R.drawable.ic_lr_mask_overlay_on else R.drawable.ic_lr_mask_overlay_off
                                    ),
                                    contentDescription = "Visualize depth",
                                    tint = if (blurUi.isVisualizeDepth) SpectrumBlue else Color(0xFFB8B8BE),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                } else {
                    TopAppBar(
                        modifier = Modifier.statusBarsPadding().height(50.dp),
                        navigationIcon = {
                            IconButton(onClick = { onBack?.invoke() }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_back_chevron),
                                    contentDescription = "Back to library",
                                    tint = SpectrumTextPrimary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        },
                        title = { },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Black
                        ),
                    actions = {
                        val isPresetsOrActions = selectedMobileTool in listOf("Presets", "Actions")
                        val isMasking = selectedMobileTool == "Masking"
                        val isRemove = selectedMobileTool == "Remove"

                        // HDR Mode Pill Badge (Screenshot 14)
                        if (!isPresetsOrActions && (isHdrModeActive || recipe.isHdrEnabled)) {
                            Surface(
                                color = SpectrumBlue,
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.padding(horizontal = 4.dp)
                            ) {
                                Text(
                                    text = "HDR",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        // Authentic Lightroom v11.8.15 Undo/Redo Popup Button (res/ixC.xml)
                        if (!isPresetsOrActions) {
                            Box {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .pointerInput(canUndo, canRedo) {
                                            detectTapGestures(
                                                onTap = {
                                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                                    if (canUndo) viewModel.undo()
                                                },
                                                onLongPress = {
                                                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                                    showHistoryMenu = true
                                                }
                                            )
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_lr_undo),
                                        contentDescription = "Undo / Redo",
                                        tint = if (canUndo || canRedo) Color.White else Color(0xFF6E6E6E),
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Icon(
                                        painter = painterResource(R.drawable.ic_lr_corner_triangle),
                                        contentDescription = null,
                                        tint = if (canUndo || canRedo) Color.White else Color(0xFF6E6E6E),
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(end = 5.dp, bottom = 6.dp)
                                            .size(6.dp)
                                    )
                                }

                                AuthenticUndoRedoPopup(
                                    expanded = showHistoryMenu,
                                    onDismiss = { showHistoryMenu = false },
                                    canUndo = canUndo,
                                    canRedo = canRedo,
                                    resetLabel = when {
                                        isMasking -> "Reset Masking"
                                        isRemove -> "Reset Remove"
                                        else -> "Reset"
                                    },
                                    onUndo = { viewModel.undo() },
                                    onRedo = { viewModel.redo() },
                                    onReset = { showResetDialog = true },
                                    onOpenVersions = { viewModel.setActiveTab(EditorToolTab.VERSIONS) },
                                    historySteps = if (showHistoryMenu) viewModel.getHistorySteps() else emptyList(),
                                    onRestoreHistoryStep = { viewModel.restoreToHistoryStep(it) }
                                )
                            }
                        }

                        // Remove mode before/after overlay toggle (Screenshot 083752)
                        if (isRemove) {
                            IconButton(onClick = { viewModel.toggleComparingOriginal() }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_grid_segmentation),
                                    contentDescription = "Visualize spots",
                                    tint = if (isComparingOriginal) SpectrumBlue else Color.White,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }

                        // Share / Export Icon (Android 3-node share icon)
                        IconButton(onClick = { showShareSheet = true }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_lr_share_export),
                                contentDescription = "Share and Export",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        // Mask overlay toggle in Masking mode (Screenshot 083730 / 201028: slashed mask box icon)
                        if (isMasking) {
                            IconButton(onClick = { viewModel.toggleMaskOverlay() }) {
                                Icon(
                                    painter = painterResource(
                                        if (isMaskOverlayVisible) R.drawable.ic_lr_mask_overlay_on else R.drawable.ic_lr_mask_overlay_off
                                    ),
                                    contentDescription = "Toggle mask overlay",
                                    tint = if (recipe.masks.isEmpty()) Color(0xFF6E6E6E) else Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        // 3-dots Overflow Menu
                        Box {
                            IconButton(onClick = { showEditorOverflowMenu = true }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_more_vert),
                                    contentDescription = "More options",
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }

                            DropdownMenu(
                                expanded = showEditorOverflowMenu,
                                onDismissRequest = { showEditorOverflowMenu = false },
                                modifier = Modifier
                                    .background(Color(0xFF1E1E1E))
                                    .border(1.dp, Color(0xFF333333), RoundedCornerShape(8.dp))
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(painter = painterResource(R.drawable.ic_lr_save_to_device), contentDescription = null, tint = SpectrumTextPrimary, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(12.dp))
                                            Text("Save copy to device", color = SpectrumTextPrimary, fontSize = 14.sp)
                                        }
                                    },
                                    onClick = {
                                        showEditorOverflowMenu = false
                                        viewModel.exportImage(com.cleanlr.export.ExportConfig())
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(painter = painterResource(R.drawable.ic_lr_slider_exposure), contentDescription = null, tint = SpectrumTextPrimary, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(12.dp))
                                            Text("View options", color = SpectrumTextPrimary, fontSize = 14.sp)
                                        }
                                    },
                                    onClick = {
                                        showEditorOverflowMenu = false
                                        showViewOptionsMenu = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(painter = painterResource(R.drawable.ic_lr_create_preset), contentDescription = null, tint = SpectrumTextPrimary, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(12.dp))
                                            Text("Create Preset", color = SpectrumTextPrimary, fontSize = 14.sp)
                                        }
                                    },
                                    onClick = {
                                        showEditorOverflowMenu = false
                                        showSavePresetDialog = true
                                    }
                                )
                                if (onOpenCamera != null) {
                                    DropdownMenuItem(
                                        text = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(painter = painterResource(R.drawable.ic_lr_camera_pro), contentDescription = null, tint = SpectrumTextPrimary, modifier = Modifier.size(18.dp))
                                                Spacer(Modifier.width(12.dp))
                                                Text("Pro Camera", color = SpectrumTextPrimary, fontSize = 14.sp)
                                            }
                                        },
                                        onClick = {
                                            showEditorOverflowMenu = false
                                            onOpenCamera()
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(painter = painterResource(R.drawable.ic_lr_copy_settings), contentDescription = null, tint = SpectrumTextPrimary, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(12.dp))
                                            Text("Copy Settings", color = SpectrumTextPrimary, fontSize = 14.sp)
                                        }
                                    },
                                    onClick = {
                                        showEditorOverflowMenu = false
                                        showCopySettingsDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(painter = painterResource(R.drawable.ic_lr_paste_settings), contentDescription = null, tint = SpectrumTextPrimary, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(12.dp))
                                            Text("Paste Settings", color = SpectrumTextPrimary, fontSize = 14.sp)
                                        }
                                    },
                                    onClick = {
                                        showEditorOverflowMenu = false
                                        val shouldPromptMerge = clipboardSelection.masks &&
                                            (clipboardRecipe?.masks?.isNotEmpty() == true) &&
                                            recipe.masks.isNotEmpty()
                                        if (shouldPromptMerge) {
                                            showPasteMasksDialog = true
                                        } else {
                                            viewModel.pasteEditSettingsSelective(mergeMasks = false)
                                        }
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(painter = painterResource(R.drawable.ic_lr_versions), contentDescription = null, tint = SpectrumTextPrimary, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(12.dp))
                                            Text("Apply from previous", color = SpectrumTextPrimary, fontSize = 14.sp)
                                        }
                                    },
                                    onClick = {
                                        showEditorOverflowMenu = false
                                        viewModel.applyFromPrevious()
                                    }
                                )
                                HorizontalDivider(color = SpectrumInnerBorder)
                                DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(painter = painterResource(R.drawable.ic_lr_context_help), contentDescription = null, tint = SpectrumTextSecondary, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(12.dp))
                                            Text("Help", color = SpectrumTextSecondary, fontSize = 14.sp)
                                        }
                                    },
                                    onClick = {
                                        showEditorOverflowMenu = false
                                        activeHelpTopic = "Editor Help"
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(painter = painterResource(R.drawable.ic_lr_mask_people), contentDescription = null, tint = SpectrumTextSecondary, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(12.dp))
                                            Text("Your profile", color = SpectrumTextSecondary, fontSize = 14.sp)
                                        }
                                    },
                                    onClick = {
                                        showEditorOverflowMenu = false
                                        activeHelpTopic = "Your Profile"
                                    }
                                )
                            }
                        }
                    }
                )
                }
            }
        },
    bottomBar = {
        if (!isCleanScreenMode) {
            if (isDedicatedSubMode) {
                when (activeTab) {
                    EditorToolTab.BLUR -> if (!blurUi.isFocusRangeMode) {
                        DedicatedCommitBottomBar(
                            title = "Lens blur",
                            onCancel = {
                                viewModel.updateRecipe { it.copy(blur = it.blur.copy(amount = 0f)) }
                                viewModel.setActiveTab(EditorToolTab.LIGHT)
                            },
                            onConfirm = {
                                viewModel.setActiveTab(EditorToolTab.LIGHT)
                            }
                        )
                    }
                    EditorToolTab.PROFILES -> DedicatedCommitBottomBar(
                        title = "Profiles",
                        onCancel = { viewModel.setActiveTab(EditorToolTab.LIGHT) },
                        onConfirm = { viewModel.setActiveTab(EditorToolTab.LIGHT) }
                    )
                    else -> {}
                }
            } else {
                when (selectedMobileTool) {
                    "Crop" -> DedicatedCommitBottomBar(
                        title = "Crop and expand",
                        onCancel = {
                            viewModel.cancelCrop()
                            selectedMobileTool = null
                        },
                        onConfirm = {
                            viewModel.confirmCrop()
                            selectedMobileTool = null
                        }
                    )
                    "Actions" -> {
                        val actionName = activeQuickAction
                        if (actionName != null) {
                            DedicatedCommitBottomBar(
                                title = actionName,
                                onCancel = {
                                    activeQuickAction = null
                                    quickActionExposure = 0f
                                    quickActionSaturation = 0f
                                    quickActionStyle = "None"
                                },
                                onConfirm = {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    viewModel.applyQuickActionMask(
                                        actionName = actionName,
                                        exposure = quickActionExposure,
                                        saturation = quickActionSaturation,
                                        style = quickActionStyle
                                    )
                                    activeQuickAction = null
                                    quickActionExposure = 0f
                                    quickActionSaturation = 0f
                                    quickActionStyle = "None"
                                }
                            )
                        } else {
                            MobilePrimaryToolbar(
                                selectedTool = selectedMobileTool,
                                hasEdits = canUndo,
                                onToolSelected = synchronizeSelectedTool
                            )
                        }
                    }
                    else -> MobilePrimaryToolbar(
                        selectedTool = selectedMobileTool,
                        hasEdits = canUndo,
                        onToolSelected = synchronizeSelectedTool
                    )
                }
            }
        }
    }
) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Loupe Canvas (Preview Area) — pure #000000 seamless canvas (no grey box border!)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1.0f)
                    .background(canvasBackground.color)
                    .then(
                        if (isCanvasMattingActive) {
                            Modifier
                                .padding(canvasMattingWidthDp.dp)
                                .border(1.dp, Color(0xFF505050))
                        } else {
                            Modifier
                        }
                    )
            ) {
                PortraitLoupeCanvasHost(
                    viewModel = viewModel,
                    bitmap = bitmap,
                    recipe = recipe,
                    altClippingMode = altClippingMode,
                    isComparingOriginal = isComparingOriginal,
                    activeTab = activeTab,
                    selectedMobileTool = selectedMobileTool,
                    isCropActive = isCropActive,
                    cropSubPage = cropSubPage,
                    isSplitView = isSplitView,
                    splitPosition = splitPosition,
                    isSplitHorizontal = isSplitHorizontal,
                    isInfoOverlayVisible = isInfoOverlayVisible,
                    photoExif = photoExif,
                    aspectRatioGuide = aspectRatioGuide,
                    isTatActive = isTatActive,
                    activeTatTargetName = activeTatTargetName,
                    activeTool = activeTool,
                    brushSize = brushSize,
                    brushFeather = brushFeather,
                    removeBrushPoints = removeBrushPoints,
                    removeStrokeBreakIndices = removeStrokeBreakIndices,
                    removeToolMode = removeToolMode,
                    isRefineEraseMode = isRefineEraseMode,
                    healCloneSourceNorm = healCloneSourceNorm,
                    isGenAiProcessing = isGenAiProcessing,
                    opticalBlurPack = opticalBlurPack,
                    blurUi = blurUi,
                    activeMaskBitmap = activeMaskBitmap,
                    maskPreviewBitmaps = maskPreviewBitmaps,
                    pointColorVisualize = pointColorVisualize,
                    isPointColorSampling = isPointColorSampling,
                    isParametricCurveMode = isParametricCurveMode,
                    selectedCurveChannel = selectedCurveChannel,
                    histogramData = histogramData,
                    modifier = Modifier.fillMaxSize()
                )

                // Tip 35: Floating Pill Dark Toast (#2C2C2C, #3E3E3E border, 12.dp radius)
                val activeToast = transientToast ?: exportStatus
                activeToast?.let { status ->
                    val lastExportedUri by viewModel.lastExportedUri.collectAsState()
                    val context = androidx.compose.ui.platform.LocalContext.current
                    Surface(
                        color = SpectrumToastSurface,
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, SpectrumToastBorder),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 16.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = status,
                                color = SpectrumTextPrimary,
                                fontSize = 12.sp,
                                modifier = Modifier.clickable {
                                    viewModel.clearTransientToast()
                                    viewModel.clearExportStatus()
                                }
                            )

                            if (lastExportedUri != null && status.contains("Exported")) {
                                Spacer(modifier = Modifier.width(10.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(SpectrumBlue)
                                        .clickable { viewModel.shareLastExport(context) }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_lr_share_export),
                                        contentDescription = "Share",
                                        tint = Color.White,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Share",
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }

                // Full Adobe Lightroom Mobile Masking Canvas Overlay, Interactive Grids & Floating Docks
                // (Reference Screenshots 083730, 083741, 201028, 201040, 201104–201117)
                if (selectedMobileTool == "Masking" && !isCleanScreenMode) {
                    EditorMaskingOverlayHost(
                        viewModel = viewModel,
                        recipe = recipe,
                        bitmap = bitmap,
                        onAddNewMaskClick = { showCreateMaskSheet = true },
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Floating pill: "Remove extra people" (Reference Screenshot 083752 & 201127)
                if (selectedMobileTool == "Remove" && removeToolMode == com.cleanlr.engine.RemoveToolMode.REMOVE && !isCleanScreenMode) {
                    Surface(
                        color = Color(0xE62A2A2C),
                        shape = RoundedCornerShape(24.dp),
                        border = BorderStroke(1.dp, Color(0xFF4A4A4F)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 16.dp)
                            .clickable(enabled = !isGenAiProcessing) {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                viewModel.executeRemoveExtraPeople()
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_lr_distracting_people),
                                contentDescription = "Remove extra people",
                                tint = Color.White,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(Modifier.width(9.dp))
                            Text(
                                text = "Remove extra people",
                                color = Color(0xFFE8E8EA),
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Normal
                            )
                        }
                    }
                }

                // Floating blue depth detection banner for Lens Blur (Reference Screenshot 083626)
                if (activeTab == EditorToolTab.BLUR && isLensBlurDepthDetecting && !isCleanScreenMode) {
                    Surface(
                        color = Color(0xFF1473E6),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    trackColor = Color(0x55FFFFFF),
                                    strokeWidth = 3.dp,
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(Modifier.width(14.dp))
                                Text(
                                    text = "Detecting depth using AI...",
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Normal
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "Cancel",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .align(Alignment.End)
                                    .clickable { viewModel.cancelLensBlurDepthDetection() }
                            )
                        }
                    }
                }
            }

            if (!isCleanScreenMode) {
                // Interactive Live Histogram with 5 drag zones (Tips 126–160) — visible in Info Overlay mode
                if (isInfoOverlayVisible) {
                    InteractiveHistogram(
                        histogramData = histogramData,
                        basicAdjustments = recipe.basic,
                        exifInfo = photoExif,
                        onAdjustBlacks = { delta ->
                            viewModel.updateRecipe { it.copy(basic = it.basic.copy(blacks = (it.basic.blacks + delta).coerceIn(-100f, 100f))) }
                        },
                        onAdjustShadows = { delta ->
                            viewModel.updateRecipe { it.copy(basic = it.basic.copy(shadows = (it.basic.shadows + delta).coerceIn(-100f, 100f))) }
                        },
                        onAdjustExposure = { delta ->
                            viewModel.updateRecipe { it.copy(basic = it.basic.copy(exposure = (it.basic.exposure + delta).coerceIn(-5f, 5f))) }
                        },
                        onAdjustHighlights = { delta ->
                            viewModel.updateRecipe { it.copy(basic = it.basic.copy(highlights = (it.basic.highlights + delta).coerceIn(-100f, 100f))) }
                        },
                        onAdjustWhites = { delta ->
                            viewModel.updateRecipe { it.copy(basic = it.basic.copy(whites = (it.basic.whites + delta).coerceIn(-100f, 100f))) }
                        },
                        onResetZone = { zone ->
                            when (zone) {
                                com.cleanlr.ui.components.HistogramZone.BLACKS -> viewModel.updateRecipe("Reset Blacks") { it.copy(basic = it.basic.copy(blacks = 0f)) }
                                com.cleanlr.ui.components.HistogramZone.SHADOWS -> viewModel.updateRecipe("Reset Shadows") { it.copy(basic = it.basic.copy(shadows = 0f)) }
                                com.cleanlr.ui.components.HistogramZone.EXPOSURE -> viewModel.updateRecipe("Reset Exposure") { it.copy(basic = it.basic.copy(exposure = 0f)) }
                                com.cleanlr.ui.components.HistogramZone.HIGHLIGHTS -> viewModel.updateRecipe("Reset Highlights") { it.copy(basic = it.basic.copy(highlights = 0f)) }
                                com.cleanlr.ui.components.HistogramZone.WHITES -> viewModel.updateRecipe("Reset Whites") { it.copy(basic = it.basic.copy(whites = 0f)) }
                                else -> {}
                            }
                        },
                        onJumpToZone = {
                            viewModel.setActiveTab(EditorToolTab.LIGHT)
                        },
                        onDragStart = { viewModel.onSliderTouchStart() },
                        onDragEnd = { zoneName -> viewModel.onSliderTouchEnd("Histogram $zoneName") },
                        onToggleShadowClipping = {
                            viewModel.setAltClippingMode(if (altClippingMode == 2) 0 else 2)
                        },
                        onToggleHighlightClipping = {
                            viewModel.setAltClippingMode(if (altClippingMode == 1) 0 else 1)
                        },
                        isShadowClippingActive = altClippingMode == 2,
                        isHighlightClippingActive = altClippingMode == 1
                    )
                }
            }

                // Panel Height Animation (Clean seamless transition from #000000 canvas to #1A1A1A panel)
                val animatedPanelHeight by androidx.compose.animation.core.animateDpAsState(
                    targetValue = if (selectedMobileTool != null) {
                        if (selectedMobileTool == "Actions") {
                            if (activeQuickAction != null) 230.dp else 0.dp
                        } else if (isDedicatedSubMode) {
                            if (activeTab == EditorToolTab.CURVES) 128.dp
                            else if (activeTab == EditorToolTab.BLUR) (if (blurUi.isFocusRangeMode) 256.dp else if (blurUi.isRefineActive) 304.dp else 224.dp)
                            else if (activeTab == EditorToolTab.PROFILES) 172.dp
                            else 360.dp
                        } else if (selectedMobileTool == "Masking" && recipe.masks.isEmpty()) {
                            0.dp
                        } else {
                            when (panelSnapState) {
                                PanelSnapState.COLLAPSED -> 0.dp
                                PanelSnapState.COMPACT -> if (selectedMobileTool == "Crop") (if (cropSubPage == "Geometry") 336.dp else 284.dp) else if (selectedMobileTool == "Presets") 300.dp else if (selectedMobileTool == "Remove") 224.dp else 232.dp
                                PanelSnapState.EXPANDED -> 380.dp
                            }
                        }
                    } else 0.dp,
                    animationSpec = androidx.compose.animation.core.spring(
                        dampingRatio = 0.8f,
                        stiffness = 400f
                    )
                )

                // Tips 8 & 9: 150ms subtle opacity transition on slider drag without hiding controls
                val animatedPanelAlpha by androidx.compose.animation.core.animateFloatAsState(
                    targetValue = if (isSliderDragging) 0.90f else 1.0f,
                    animationSpec = if (isSliderDragging) {
                        androidx.compose.animation.core.tween(150)
                    } else {
                        androidx.compose.animation.core.tween(200, easing = androidx.compose.animation.core.FastOutSlowInEasing)
                    }
                )

                if (!isCleanScreenMode && animatedPanelHeight > 0.dp && selectedMobileTool != null) {
                    // Active Panel Controls (Scrollable)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(animatedPanelHeight)
                            .background(if (isCropActive || selectedMobileTool == "Crop") Color.Black else SpectrumSurface)
                            .graphicsLayer {
                                alpha = animatedPanelAlpha
                                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Auto
                            }
                    ) {
                        if (isCropActive || selectedMobileTool == "Crop") {
                            EditorCropPanelHost(
                                viewModel = viewModel,
                                recipe = recipe,
                                cropSubPage = cropSubPage,
                                aspectRatioGuide = aspectRatioGuide
                            )
                        } else if (selectedMobileTool == "Presets" || activeTab == EditorToolTab.PRESETS) {
                            // Mounted directly without outer verticalScroll to eliminate nested scroll conflict
                            EditorPresetsHost(
                                viewModel = viewModel,
                                selectedPresetGroup = selectedPresetGroup,
                                allPresets = allPresets,
                                activePreset = activePreset,
                                presetAmount = presetAmount,
                                previewBitmap = bitmap,
                                onSaveCurrentAsPreset = {
                                    newPresetName = ""
                                    showSavePresetDialog = true
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(toolScrollState)
                                    .padding(bottom = 16.dp)
                            ) {
                                when {
                                    selectedMobileTool == "Actions" -> {
                                        val actionName = activeQuickAction
                                        if (actionName != null) {
                                            QuickActionSubPanel(
                                                actionName = actionName,
                                                style = quickActionStyle,
                                                onStyleSelected = { style ->
                                                    quickActionStyle = style
                                                    when (style) {
                                                        "None" -> { quickActionExposure = 0f; quickActionSaturation = 0f }
                                                        "Pop" -> { quickActionExposure = 0.35f; quickActionSaturation = 15f }
                                                        "Warm Pop" -> { quickActionExposure = 0.25f; quickActionSaturation = 12f }
                                                        "Cool Light" -> { quickActionExposure = 0.15f; quickActionSaturation = -8f }
                                                        "Dramatic" -> { quickActionExposure = -0.2f; quickActionSaturation = 25f }
                                                        "Soft" -> { quickActionExposure = 0.1f; quickActionSaturation = -15f }
                                                        "Muted" -> { quickActionExposure = -0.15f; quickActionSaturation = -20f }
                                                        "Warm" -> { quickActionExposure = 0.10f; quickActionSaturation = 10f }
                                                        "Cool" -> { quickActionExposure = 0.05f; quickActionSaturation = -10f }
                                                        "Darken" -> { quickActionExposure = -0.40f; quickActionSaturation = -5f }
                                                        "Deep Blue" -> { quickActionExposure = -0.30f; quickActionSaturation = 30f }
                                                        "Sunset" -> { quickActionExposure = 0.15f; quickActionSaturation = 20f }
                                                        "Stormy" -> { quickActionExposure = -0.50f; quickActionSaturation = 45f }
                                                        "Vivid" -> { quickActionExposure = 0f; quickActionSaturation = 15f }
                                                    }
                                                },
                                                exposure = quickActionExposure,
                                                onExposureChange = { quickActionExposure = it },
                                                saturation = quickActionSaturation,
                                                onSaturationChange = { quickActionSaturation = it },
                                                previewBitmap = bitmap
                                            )
                                        }
                                    }
                                    selectedMobileTool == "Remove" -> EditorRemoveSection(viewModel = viewModel)
                        else -> when (activeTab) {
                        EditorToolTab.CROP -> {
                            EditorCropPanelHost(
                                viewModel = viewModel,
                                recipe = recipe,
                                cropSubPage = cropSubPage,
                                aspectRatioGuide = aspectRatioGuide
                            )
                        }

                        EditorToolTab.LIGHT -> {
                            // Curve Navigation Button (Exact Lightroom v11.8.15 outlined button: Screenshot 083341)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    color = Color(0xFF141414),
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(1.dp, SpectrumButtonBorder),
                                    modifier = Modifier.clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        viewModel.setActiveTab(EditorToolTab.CURVES)
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_lr_curve),
                                            contentDescription = "Tone Curve",
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "Curve",
                                            color = Color.White,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Normal
                                        )
                                    }
                                }
                            }

                            RampedSlider(
                                label = "Exposure",
                                value = recipe.basic.exposure,
                                minVal = -5.0f,
                                maxVal = 5.0f,
                                formatPattern = "%.2f",
                                onValueChangeStart = { viewModel.onSliderTouchStart() },
                                onValueChange = { viewModel.updateRecipe { r -> r.copy(basic = r.basic.copy(exposure = it)) } },
                                onValueChangeEnd = { viewModel.onSliderTouchEnd("Exposure") }
                            )
                            RampedSlider(
                                label = "Contrast",
                                value = recipe.basic.contrast,
                                minVal = -100f,
                                maxVal = 100f,
                                onValueChangeStart = { viewModel.onSliderTouchStart() },
                                onValueChange = { viewModel.updateRecipe { r -> r.copy(basic = r.basic.copy(contrast = it)) } },
                                onValueChangeEnd = { viewModel.onSliderTouchEnd("Contrast") }
                            )
                            RampedSlider(
                                label = "Highlights",
                                value = recipe.basic.highlights,
                                minVal = -100f,
                                maxVal = 100f,
                                onValueChangeStart = { viewModel.onSliderTouchStart() },
                                onValueChange = { viewModel.updateRecipe { r -> r.copy(basic = r.basic.copy(highlights = it)) } },
                                onValueChangeEnd = { viewModel.onSliderTouchEnd("Highlights") }
                            )
                            RampedSlider(
                                label = "Shadows",
                                value = recipe.basic.shadows,
                                minVal = -100f,
                                maxVal = 100f,
                                onValueChangeStart = { viewModel.onSliderTouchStart() },
                                onValueChange = { viewModel.updateRecipe { r -> r.copy(basic = r.basic.copy(shadows = it)) } },
                                onValueChangeEnd = { viewModel.onSliderTouchEnd("Shadows") }
                            )
                            RampedSlider(
                                label = "Whites",
                                value = recipe.basic.whites,
                                minVal = -100f,
                                maxVal = 100f,
                                onValueChangeStart = {
                                    viewModel.onSliderTouchStart()
                                    viewModel.setAltClippingMode(1)
                                },
                                onValueChange = { viewModel.updateRecipe { r -> r.copy(basic = r.basic.copy(whites = it)) } },
                                onValueChangeEnd = {
                                    viewModel.setAltClippingMode(0)
                                    viewModel.onSliderTouchEnd("Whites")
                                }
                            )
                            RampedSlider(
                                label = "Blacks",
                                value = recipe.basic.blacks,
                                minVal = -100f,
                                maxVal = 100f,
                                onValueChangeStart = {
                                    viewModel.onSliderTouchStart()
                                    viewModel.setAltClippingMode(2)
                                },
                                onValueChange = { viewModel.updateRecipe { r -> r.copy(basic = r.basic.copy(blacks = it)) } },
                                onValueChangeEnd = {
                                    viewModel.setAltClippingMode(0)
                                    viewModel.onSliderTouchEnd("Blacks")
                                }
                            )

                            // Edit in HDR Mode Card (Screenshot 14)
                            Spacer(modifier = Modifier.height(12.dp))
                            HorizontalDivider(color = SpectrumGroupDivider, thickness = 1.dp)
                            Spacer(modifier = Modifier.height(8.dp))

                            Surface(
                                color = Color(0xFF1E1E1E),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, if (isHdrModeActive) SpectrumBlue else SpectrumInnerBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Surface(
                                                color = if (isHdrModeActive) SpectrumBlue else Color(0xFF333333),
                                                shape = RoundedCornerShape(4.dp)
                                            ) {
                                                Text(
                                                    text = "HDR",
                                                    color = Color.White,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                            Spacer(Modifier.width(10.dp))
                                            Column {
                                                Text(
                                                    text = "Edit in HDR Mode",
                                                    color = SpectrumTextPrimary,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                Text(
                                                    text = "Visualize and edit high dynamic range photos",
                                                    color = SpectrumTextSecondary,
                                                    fontSize = 11.sp
                                                )
                                            }
                                        }
                                        Switch(
                                            checked = isHdrModeActive,
                                            onCheckedChange = {
                                                isHdrModeActive = it
                                                viewModel.updateRecipe("Toggle HDR Mode") { r -> r.copy(isHdrEnabled = it) }
                                            },
                                            colors = SwitchDefaults.colors(
                                                checkedThumbColor = Color.White,
                                                checkedTrackColor = SpectrumBlue
                                            )
                                        )
                                    }

                                    if (isHdrModeActive) {
                                        Spacer(Modifier.height(10.dp))
                                        RampedSlider(
                                            label = "HDR Limit",
                                            value = hdrLimitEv,
                                            minVal = 1.0f,
                                            maxVal = 4.0f,
                                            defaultValue = 1.0f,
                                            isBipolar = false,
                                            formatPattern = "+%.1f",
                                            unitSuffix = "EV",
                                            onValueChangeStart = { viewModel.onSliderTouchStart() },
                                            onValueChange = { hdrLimitEv = it },
                                            onValueChangeEnd = { viewModel.onSliderTouchEnd("HDR Limit") }
                                        )
                                    }
                                }
                            }
                        }

                        EditorToolTab.COLOR -> {
                            val tempTrackBrush = remember {
                                Brush.horizontalGradient(listOf(Color(0xFF2B70E0), Color(0xFFE8E8E8), Color(0xFFFF9800)))
                            }
                            val tintTrackBrush = remember {
                                Brush.horizontalGradient(listOf(Color(0xFF2EBD59), Color(0xFFE8E8E8), Color(0xFFE040FB)))
                            }
                            val vibranceSatTrackBrush = remember {
                                Brush.horizontalGradient(listOf(
                                    Color(0xFF757575), Color(0xFFE53935), Color(0xFFFF9800),
                                    Color(0xFFFFEB3B), Color(0xFF4CAF50), Color(0xFF2196F3), Color(0xFF9C27B0)
                                ))
                            }

                            val isWbModified = recipe.basic.temperature != 5500f || recipe.basic.tint != 0f || recipe.presence.vibrance != 0f || recipe.presence.saturation != 0f
                            val isMixerModified = recipe.hsl != com.cleanlr.model.HslAdjustments()
                            val isGradingModified = recipe.colorGrading != com.cleanlr.model.ColorGrading()

                            // Authentic Adobe Lightroom v11.8.15 Header (Screenshot 083509: outlined dark buttons)
                            if (colorSubTab == "WB") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val isBw = recipe.presence.saturation <= -99f
                                    Surface(
                                        color = if (isBw) SpectrumBlue else Color(0xFF141414),
                                        shape = RoundedCornerShape(6.dp),
                                        border = BorderStroke(1.dp, if (isBw) SpectrumBlue else SpectrumButtonBorder),
                                        modifier = Modifier.clickable {
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                            viewModel.updateRecipe(if (isBw) "Exit B&W" else "Enter B&W") {
                                                val nextSat = if (isBw) 0f else -100f
                                                it.copy(
                                                    basic = it.basic.copy(saturation = nextSat),
                                                    presence = it.presence.copy(saturation = nextSat)
                                                ).syncLegacyFields()
                                            }
                                        }
                                    ) {
                                        Text(
                                            text = "B & W",
                                            color = Color.White,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Normal,
                                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp)
                                        )
                                    }

                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        // Grading Button (Screenshot 083509: 3 hollow circles)
                                        Surface(
                                            color = Color(0xFF141414),
                                            shape = RoundedCornerShape(6.dp),
                                            border = BorderStroke(1.dp, SpectrumButtonBorder),
                                            modifier = Modifier.clickable {
                                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                                colorSubTab = "GRADING"
                                            }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    painter = painterResource(R.drawable.ic_lr_color_grading),
                                                    contentDescription = "Color Grading",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = "Grading",
                                                    color = Color.White,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.Normal
                                                )
                                                if (isGradingModified) {
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Box(
                                                        modifier = Modifier
                                                            .size(4.dp)
                                                            .clip(CircleShape)
                                                            .background(Color.White)
                                                    )
                                                }
                                            }
                                        }

                                        // Mix Button (Screenshot 083509)
                                        Surface(
                                            color = Color(0xFF141414),
                                            shape = RoundedCornerShape(6.dp),
                                            border = BorderStroke(1.dp, SpectrumButtonBorder),
                                            modifier = Modifier.clickable {
                                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                                colorSubTab = "MIXER"
                                            }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Canvas(modifier = Modifier.size(16.dp)) {
                                                    drawCircle(
                                                        brush = Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)),
                                                        style = Stroke(width = 2.2.dp.toPx())
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(7.dp))
                                                Text(
                                                    text = "Mix",
                                                    color = Color.White,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.Normal
                                                )
                                                if (isMixerModified) {
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Box(
                                                        modifier = Modifier
                                                            .size(4.dp)
                                                            .clip(CircleShape)
                                                            .background(Color.White)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            when (colorSubTab) {
                                "WB" -> {
                                    WhiteBalancePresetHeaderRow(
                                        temperature = recipe.basic.temperature,
                                        tint = recipe.basic.tint,
                                        onSelectPreset = { label, temp, tint ->
                                            viewModel.updateRecipe("WB: $label") {
                                                it.copy(basic = it.basic.copy(temperature = temp, tint = tint)).syncLegacyFields()
                                            }
                                        },
                                        onEyedropperNeutral = {
                                            viewModel.updateRecipe("Auto Neutral WB") {
                                                it.copy(basic = it.basic.copy(temperature = 5500f, tint = 0f)).syncLegacyFields()
                                            }
                                        }
                                    )

                                    RampedSlider(
                                        label = "Temp",
                                        value = ((recipe.basic.temperature - 5500f) / 45f).coerceIn(-100f, 100f),
                                        minVal = -100f,
                                        maxVal = 100f,
                                        defaultValue = 0f,
                                        isBipolar = true,
                                        formatPattern = "%.0f",
                                        trackBrush = tempTrackBrush,
                                        onValueChangeStart = {
                                            viewModel.onSliderTouchStart()
                                            viewModel.setSliderDragging(true)
                                        },
                                        onValueChange = { rel ->
                                            viewModel.updateRecipe { r ->
                                                r.copy(
                                                    basic = r.basic.copy(temperature = (5500f + rel * 45f).coerceIn(2000f, 10000f))
                                                ).syncLegacyFields()
                                            }
                                        },
                                        onValueChangeEnd = {
                                            viewModel.setSliderDragging(false)
                                            viewModel.onSliderTouchEnd("White Balance Temp")
                                        }
                                    )
                                    RampedSlider(
                                        label = "Tint",
                                        value = recipe.basic.tint,
                                        minVal = -150f,
                                        maxVal = 150f,
                                        defaultValue = 0f,
                                        isBipolar = true,
                                        trackBrush = tintTrackBrush,
                                        onValueChangeStart = {
                                            viewModel.onSliderTouchStart()
                                            viewModel.setSliderDragging(true)
                                        },
                                        onValueChange = { viewModel.updateRecipe { r -> r.copy(basic = r.basic.copy(tint = it)).syncLegacyFields() } },
                                        onValueChangeEnd = {
                                            viewModel.setSliderDragging(false)
                                            viewModel.onSliderTouchEnd("Tint")
                                        }
                                    )

                                    // Vibrance & Saturation
                                    RampedSlider(
                                        label = "Vibrance",
                                        value = recipe.basic.vibrance,
                                        minVal = -100f,
                                        maxVal = 100f,
                                        trackBrush = vibranceSatTrackBrush,
                                        onValueChangeStart = {
                                            viewModel.onSliderTouchStart()
                                            viewModel.setSliderDragging(true)
                                        },
                                        onValueChange = {
                                            viewModel.updateRecipe { r ->
                                                r.copy(
                                                    basic = r.basic.copy(vibrance = it)
                                                ).syncLegacyFields()
                                            }
                                        },
                                        onValueChangeEnd = {
                                            viewModel.setSliderDragging(false)
                                            viewModel.onSliderTouchEnd("Vibrance")
                                        }
                                    )
                                    RampedSlider(
                                        label = "Saturation",
                                        value = recipe.basic.saturation,
                                        minVal = -100f,
                                        maxVal = 100f,
                                        trackBrush = vibranceSatTrackBrush,
                                        onValueChangeStart = {
                                            viewModel.onSliderTouchStart()
                                            viewModel.setSliderDragging(true)
                                        },
                                        onValueChange = {
                                            viewModel.updateRecipe { r ->
                                                r.copy(
                                                    basic = r.basic.copy(saturation = it)
                                                ).syncLegacyFields()
                                            }
                                        },
                                        onValueChangeEnd = {
                                            viewModel.setSliderDragging(false)
                                            viewModel.onSliderTouchEnd("Saturation")
                                        }
                                    )
                                }
                                "MIXER" -> {
                                    HslMixerPanel(
                                        hsl = recipe.hsl,
                                        onHslChanged = { updated ->
                                            viewModel.updateRecipe("Color Mixer") { it.copy(hsl = updated) }
                                        },
                                        activeTatWeights = activeTatWeights,
                                        activeTatTargetName = activeTatTargetName,
                                        isMonochrome = recipe.presence.saturation <= -99f,
                                        onTouchStart = { viewModel.onSliderTouchStart() },
                                        onTouchEnd = { viewModel.onSliderTouchEnd(it) },
                                        isTatActive = isTatActive,
                                        onToggleTat = { viewModel.toggleTat() },
                                        onDone = { colorSubTab = "WB" },
                                        onSwitchToGrading = { colorSubTab = "GRADING" },
                                        isBlackAndWhite = recipe.isBlackAndWhite,
                                        onToggleBlackAndWhite = { viewModel.toggleBlackAndWhite() },
                                        grayMixer = recipe.grayMixer,
                                        onGrayMixerChanged = { viewModel.updateGrayMixer(it) },
                                        pointColor = recipe.pointColor,
                                        onPointColorChanged = { viewModel.updatePointColor(it) },
                                        pointColorVisualize = pointColorVisualize,
                                        onPointColorVisualizeChanged = { viewModel.setPointColorVisualize(it) },
                                        isPointColorSampling = isPointColorSampling,
                                        onPointColorSamplingChanged = { viewModel.setPointColorSampling(it) }
                                    )
                                }
                                "GRADING" -> {
                                    ColorGradingWheelWidget(
                                        colorGrading = recipe.colorGrading,
                                        onColorGradingChanged = { updated ->
                                            viewModel.updateRecipe("Color Grading") { it.copy(colorGrading = updated) }
                                        },
                                        onTouchStart = { viewModel.onSliderTouchStart() },
                                        onTouchEnd = { viewModel.onSliderTouchEnd(it) },
                                        onDone = { colorSubTab = "WB" },
                                        onSwitchToMixer = { colorSubTab = "MIXER" },
                                        isTatActive = isTatActive,
                                        onToggleTat = { viewModel.toggleTat() }
                                    )
                                }
                            }
                        }

                        EditorToolTab.EFFECTS -> {
                            EditorEffectsSection(
                                recipe = recipe,
                                effectsSubTab = effectsSubTab,
                                onSelectSubTab = { effectsSubTab = it },
                                viewModel = viewModel
                            )
                        }

                        EditorToolTab.DETAIL -> {
                            val isSharpeningModified = recipe.detail.sharpening != 40f && recipe.detail.sharpening != 0f
                            val isNoiseModified = recipe.detail.luminanceNoise != 0f || recipe.detail.colorNoise != 25f

                            // Authentic Lightroom Sub-Tabs (Sharpening | Noise | Color noise - Screenshot 083710)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                listOf(
                                    "Sharpening" to "Sharpening",
                                    "Noise" to "Noise",
                                    "Color noise" to "Color noise"
                                ).forEach { (id, label) ->
                                    val isSelected = detailSubTab == id
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier
                                            .width(IntrinsicSize.Max)
                                            .clickable {
                                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                detailSubTab = id
                                            }
                                            .padding(horizontal = 14.dp, vertical = 6.dp)
                                    ) {
                                        Text(
                                            text = label,
                                            color = if (isSelected) Color.White else SpectrumTextSecondary,
                                            fontSize = 13.sp,
                                            fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(2.dp)
                                                .background(if (isSelected) Color.White else Color.Transparent)
                                        )
                                    }
                                }
                            }

                            when (detailSubTab) {
                                "Sharpening" -> {
                                    RampedSlider(
                                        label = "Amount",
                                        value = recipe.detail.sharpening,
                                        minVal = 0f,
                                        maxVal = 150f,
                                        defaultValue = 40f,
                                        isBipolar = false,
                                        onValueChangeStart = {
                                            viewModel.onSliderTouchStart()
                                            viewModel.setAltClippingMode(4)
                                        },
                                        onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(sharpening = it)).syncLegacyFields() } },
                                        onValueChangeEnd = {
                                            viewModel.setAltClippingMode(0)
                                            viewModel.onSliderTouchEnd("Sharpening Amount")
                                        }
                                    )
                                    RampedSlider(
                                        label = "Radius",
                                        value = recipe.detail.sharpenRadius,
                                        minVal = 0.5f,
                                        maxVal = 3.0f,
                                        defaultValue = 1.0f,
                                        isBipolar = false,
                                        formatPattern = "%.2f",
                                        onValueChangeStart = {
                                            viewModel.onSliderTouchStart()
                                            viewModel.setAltClippingMode(5)
                                        },
                                        onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(sharpenRadius = it)).syncLegacyFields() } },
                                        onValueChangeEnd = {
                                            viewModel.setAltClippingMode(0)
                                            viewModel.onSliderTouchEnd("Sharpen Radius")
                                        }
                                    )
                                    RampedSlider(
                                        label = "Detail",
                                        value = recipe.detail.sharpenDetail,
                                        minVal = 0f,
                                        maxVal = 100f,
                                        defaultValue = 25f,
                                        isBipolar = false,
                                        onValueChangeStart = {
                                            viewModel.onSliderTouchStart()
                                            viewModel.setAltClippingMode(6)
                                        },
                                        onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(sharpenDetail = it)).syncLegacyFields() } },
                                        onValueChangeEnd = {
                                            viewModel.setAltClippingMode(0)
                                            viewModel.onSliderTouchEnd("Sharpen Detail")
                                        }
                                    )
                                    RampedSlider(
                                        label = "Masking",
                                        value = recipe.detail.sharpenMasking,
                                        minVal = 0f,
                                        maxVal = 100f,
                                        defaultValue = 0f,
                                        isBipolar = false,
                                        onValueChangeStart = {
                                            viewModel.onSliderTouchStart()
                                            viewModel.setAltClippingMode(3)
                                        },
                                        onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(sharpenMasking = it)).syncLegacyFields() } },
                                        onValueChangeEnd = {
                                            viewModel.setAltClippingMode(0)
                                            viewModel.onSliderTouchEnd("Masking")
                                        }
                                    )
                                }
                                "Noise" -> {
                                    RampedSlider(
                                        label = "Noise reduction",
                                        value = recipe.detail.luminanceNoise,
                                        minVal = 0f,
                                        maxVal = 100f,
                                        defaultValue = 0f,
                                        isBipolar = false,
                                        onValueChangeStart = { viewModel.onSliderTouchStart() },
                                        onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(luminanceNoise = it)).syncLegacyFields() } },
                                        onValueChangeEnd = { viewModel.onSliderTouchEnd("Noise Reduction") }
                                    )
                                    RampedSlider(
                                        label = "Detail",
                                        value = recipe.detail.luminanceDetail,
                                        minVal = 0f,
                                        maxVal = 100f,
                                        defaultValue = 50f,
                                        isBipolar = false,
                                        onValueChangeStart = { viewModel.onSliderTouchStart() },
                                        onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(luminanceDetail = it)).syncLegacyFields() } },
                                        onValueChangeEnd = { viewModel.onSliderTouchEnd("Noise Detail") }
                                    )
                                    RampedSlider(
                                        label = "Contrast",
                                        value = recipe.detail.luminanceContrast,
                                        minVal = 0f,
                                        maxVal = 100f,
                                        defaultValue = 0f,
                                        isBipolar = false,
                                        onValueChangeStart = { viewModel.onSliderTouchStart() },
                                        onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(luminanceContrast = it)).syncLegacyFields() } },
                                        onValueChangeEnd = { viewModel.onSliderTouchEnd("Noise Contrast") }
                                    )
                                }
                                "Color noise" -> {
                                    RampedSlider(
                                        label = "Color noise reduction",
                                        value = recipe.detail.colorNoise,
                                        minVal = 0f,
                                        maxVal = 100f,
                                        defaultValue = 25f,
                                        isBipolar = false,
                                        onValueChangeStart = { viewModel.onSliderTouchStart() },
                                        onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(colorNoise = it)).syncLegacyFields() } },
                                        onValueChangeEnd = { viewModel.onSliderTouchEnd("Color Noise Reduction") }
                                    )
                                    RampedSlider(
                                        label = "Detail",
                                        value = recipe.detail.colorDetail,
                                        minVal = 0f,
                                        maxVal = 100f,
                                        defaultValue = 50f,
                                        isBipolar = false,
                                        onValueChangeStart = { viewModel.onSliderTouchStart() },
                                        onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(colorDetail = it)).syncLegacyFields() } },
                                        onValueChangeEnd = { viewModel.onSliderTouchEnd("Color Noise Detail") }
                                    )
                                    RampedSlider(
                                        label = "Smoothness",
                                        value = recipe.detail.colorSmoothness,
                                        minVal = 0f,
                                        maxVal = 100f,
                                        defaultValue = 50f,
                                        isBipolar = false,
                                        onValueChangeStart = { viewModel.onSliderTouchStart() },
                                        onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(colorSmoothness = it)).syncLegacyFields() } },
                                        onValueChangeEnd = { viewModel.onSliderTouchEnd("Color Noise Smoothness") }
                                    )
                                }
                            }
                        }

                        EditorToolTab.CURVES -> {
                            AuthenticToneCurveControls(
                                selectedChannel = selectedCurveChannel,
                                isParametricMode = isParametricCurveMode,
                                onSelectChannel = { ch ->
                                    isParametricCurveMode = false
                                    selectedCurveChannel = ch
                                },
                                onSelectParametric = {
                                    isParametricCurveMode = true
                                },
                                onDone = {
                                    isParametricCurveMode = false
                                    viewModel.setActiveTab(EditorToolTab.LIGHT)
                                },
                                parametricHighlights = recipe.curves.parametricHighlights,
                                parametricLights = recipe.curves.parametricLights,
                                parametricDarks = recipe.curves.parametricDarks,
                                parametricShadows = recipe.curves.parametricShadows,
                                onParametricChange = { h, l, d, s ->
                                    viewModel.updateRecipe("Parametric Curve") { r ->
                                        r.copy(curves = r.curves.copy(
                                            parametricHighlights = h,
                                            parametricLights = l,
                                            parametricDarks = d,
                                            parametricShadows = s
                                        ))
                                    }
                                }
                            )
                        }

                        EditorToolTab.BLUR -> {
                            EditorBlurSection(
                                recipe = recipe,
                                viewModel = viewModel,
                                blurUi = blurUi,
                                onBlurUiChange = { blurUi = it },
                                depthHistogramBins = depthHistogramBins
                            )
                        }

                        EditorToolTab.OPTICS -> {
                            OpticsPanel(
                                removeChromaticAberration = recipe.optics.removeChromaticAberration,
                                onRemoveChromaticAberrationChange = { rca ->
                                    viewModel.updateRecipe("Chromatic Aberration") { it.copy(optics = it.optics.copy(removeChromaticAberration = rca)) }
                                },
                                enableLensCorrections = recipe.optics.enableLensCorrections,
                                onEnableLensCorrectionsChange = { elc ->
                                    viewModel.updateRecipe("Lens Profile Correction") { it.copy(optics = it.optics.copy(enableLensCorrections = elc)) }
                                },
                                distortion = recipe.optics.distortion,
                                onDistortionChange = { d ->
                                    viewModel.updateRecipe { it.copy(optics = it.optics.copy(distortion = d)) }
                                },
                                vignetteAmount = recipe.optics.vignetteAmount,
                                onVignetteAmountChange = { v ->
                                    viewModel.updateRecipe { it.copy(optics = it.optics.copy(vignetteAmount = v)) }
                                },
                                defringePurpleAmount = recipe.optics.defringePurpleAmount,
                                onDefringePurpleChange = { p ->
                                    viewModel.updateRecipe { it.copy(optics = it.optics.copy(defringePurpleAmount = p)) }
                                },
                                defringeGreenAmount = recipe.optics.defringeGreenAmount,
                                onDefringeGreenChange = { g ->
                                    viewModel.updateRecipe { it.copy(optics = it.optics.copy(defringeGreenAmount = g)) }
                                },
                                lensMake = photoExif?.cameraModel?.ifBlank { null } ?: recipe.optics.lensMake,
                                lensModel = photoExif?.lensModel?.ifBlank { null } ?: recipe.optics.lensModel,
                                onTouchStart = { viewModel.onSliderTouchStart() },
                                onTouchEnd = { label -> viewModel.onSliderTouchEnd(label) }
                            )
                        }

                        EditorToolTab.PROFILES -> {
                            EditorProfilesHost(
                                viewModel = viewModel,
                                bitmap = bitmap,
                                recipe = recipe,
                                selectedProfileGroup = selectedProfileGroup,
                                onGroupSelected = { selectedProfileGroup = it }
                            )
                        }

                        EditorToolTab.PRESETS -> {
                            EditorPresetsHost(
                                viewModel = viewModel,
                                selectedPresetGroup = selectedPresetGroup,
                                allPresets = allPresets,
                                activePreset = activePreset,
                                presetAmount = presetAmount,
                                previewBitmap = bitmap,
                                onSaveCurrentAsPreset = {
                                    newPresetName = ""
                                    showSavePresetDialog = true
                                }
                            )
                        }

                        EditorToolTab.VERSIONS -> {
                            VersionsPanel(
                                versions = versions,
                                onCreateVersion = { viewModel.createVersion(it) },
                                onApplyVersion = { viewModel.applyVersion(it) },
                                onDeleteVersion = { viewModel.deleteVersion(it) }
                            )
                        }

                        EditorToolTab.MASKS -> {
                            MaskingSlidersPanel(
                                layers = recipe.masks,
                                activeLayerIndex = activeMaskLayerIndex,
                                selectedCategory = selectedMaskCategory,
                                onCategorySelected = { selectedMaskCategory = it },
                                onUpdateLayerAdjustments = { layer -> viewModel.updateMaskLayer(layer) },
                                onDeleteActiveLayer = { viewModel.deleteActiveMaskLayer() },
                                onAddSubMaskToActive = { subMask -> viewModel.addSubMaskToActive(subMask) },
                                showCategoryTabs = true
                            )
                        }

                        EditorToolTab.ACTIONS -> {
                            val actionName = activeQuickAction
                            if (actionName != null) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(spectrum_surface_dark)
                                        .padding(horizontal = 16.dp, vertical = 6.dp)
                                ) {
                                    // Header: [✕] ... Action Name ... [✓]
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        IconButton(onClick = { activeQuickAction = null }) {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_lr_close),
                                                contentDescription = "Cancel",
                                                tint = Color.White,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                        Text(
                                            text = actionName,
                                            color = Color.White,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        IconButton(onClick = {
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                            viewModel.applyQuickActionMask(
                                                actionName = actionName,
                                                exposure = quickActionExposure,
                                                saturation = quickActionSaturation,
                                                style = quickActionStyle
                                            )
                                            activeQuickAction = null
                                            quickActionExposure = 0f
                                            quickActionSaturation = 0f
                                            quickActionStyle = "None"
                                        }) {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_lr_select_checkmark),
                                                contentDescription = "Apply",
                                                tint = SpectrumBlue,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                    }

                                    // Styles row
                                    val styles = listOf("None", "Pop", "Warm Pop", "Cool Light", "Dramatic", "Matte")
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                                    ) {
                                        items(styles) { style ->
                                            val isSelected = style == quickActionStyle
                                            Surface(
                                                color = if (isSelected) SpectrumBlue else Color(0xFF262628),
                                                shape = RoundedCornerShape(16.dp),
                                                border = androidx.compose.foundation.BorderStroke(0.5.dp, if (isSelected) SpectrumBlue else Color(0xFF404040)),
                                                modifier = Modifier.clickable {
                                                    quickActionStyle = style
                                                    when (style) {
                                                        "None" -> { quickActionExposure = 0f; quickActionSaturation = 0f }
                                                        "Pop" -> { quickActionExposure = 0.35f; quickActionSaturation = 15f }
                                                        "Warm Pop" -> { quickActionExposure = 0.25f; quickActionSaturation = 12f }
                                                        "Cool Light" -> { quickActionExposure = 0.15f; quickActionSaturation = -8f }
                                                        "Dramatic" -> { quickActionExposure = -0.2f; quickActionSaturation = 25f }
                                                        "Matte" -> { quickActionExposure = 0.1f; quickActionSaturation = -15f }
                                                    }
                                                }
                                            ) {
                                                Text(
                                                    text = style,
                                                    color = Color.White,
                                                    fontSize = 12.sp,
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp)
                                                )
                                            }
                                        }
                                    }

                                    // Sliders
                                    RampedSlider(
                                        label = if (actionName == "Sky") "Sky Exposure" else "Exposure",
                                        value = quickActionExposure,
                                        minVal = -3.0f,
                                        maxVal = 3.0f,
                                        defaultValue = 0f,
                                        isBipolar = true,
                                        formatPattern = "%.2f",
                                        onValueChange = { quickActionExposure = it }
                                    )
                                    RampedSlider(
                                        label = if (actionName == "Sky") "Dehaze" else "Saturation",
                                        value = quickActionSaturation,
                                        minVal = -100f,
                                        maxVal = 100f,
                                        defaultValue = 0f,
                                        isBipolar = true,
                                        onValueChange = { quickActionSaturation = it }
                                    )
                                }
                            }
                        }
                        EditorToolTab.REMOVE -> {}
                        }
                    }
                    }
                }
            }
        }

            // Category Tool Tabs Bar — Exact Adobe Lightroom v11.8.15 Style (Screenshots 083341, 083509, 083640, 083710)
            if (!isCleanScreenMode && !isDedicatedSubMode && selectedMobileTool in listOf("Edit", "Actions", "Masking") && !(selectedMobileTool == "Actions" && activeQuickAction != null)) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(spectrum_surface_dark)
                        .padding(top = 4.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (selectedMobileTool == "Actions") {
                        // Action items: Auto, Enhance, Divider, Subject, Background, Sky, Animate (Screenshot 7 / Screenshot_20261019-083243)
                        item {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        viewModel.autoTone()
                                        viewModel.showTransientToast("Auto applied")
                                    }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_auto),
                                    contentDescription = "Auto",
                                    tint = SpectrumIconNormal,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "Auto",
                                    color = SpectrumTextPrimary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                            }
                        }
                        item {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        activeQuickAction = "Enhance"
                                        quickActionExposure = 0f
                                        quickActionSaturation = 0f
                                        quickActionStyle = "None"
                                    }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_quick_actions),
                                    contentDescription = "Enhance",
                                    tint = SpectrumIconNormal,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "Enhance",
                                    color = SpectrumTextPrimary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                            }
                        }
                        item {
                            // Vertical separator line between Enhance and Mask quick-actions
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 4.dp)
                                    .width(1.dp)
                                    .height(24.dp)
                                    .background(Color(0xFF383838))
                            )
                        }
                        val maskActionItems = listOf(
                            "Subject" to R.drawable.ic_lr_mask_subject,
                            "Background" to R.drawable.ic_lr_mask_background,
                            "Sky" to R.drawable.ic_lr_mask_sky,
                            "Portrait" to R.drawable.ic_lr_mask_people,
                            "Skin Smooth" to R.drawable.ic_lr_mask_brush,
                            "Eyes" to R.drawable.ic_lr_mask_radial_gradient,
                            "Teeth" to R.drawable.ic_lr_auto,
                            "Animate" to R.drawable.ic_lr_edit_replay_video
                        )
                        items(maskActionItems) { (label, iconRes) ->
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        if (label == "Animate") {
                                            if (!isGeneratingReplay) viewModel.createEditReplayVideo(context)
                                        } else {
                                            activeQuickAction = label
                                            quickActionExposure = when (label) {
                                                "Portrait" -> 0.20f; "Skin Smooth" -> 0.15f; "Eyes" -> 0.35f; "Teeth" -> 0.40f; else -> 0f
                                            }
                                            quickActionSaturation = when (label) {
                                                "Portrait" -> 5f; "Eyes" -> 12f; "Teeth" -> -25f; else -> 0f
                                            }
                                            quickActionStyle = when (label) {
                                                "Portrait", "Eyes" -> "Pop"; "Skin Smooth" -> "Soft"; "Teeth" -> "Clean"; else -> "None"
                                            }
                                        }
                                    }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    painter = painterResource(iconRes),
                                    contentDescription = label,
                                    tint = SpectrumIconNormal,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = label,
                                    color = SpectrumTextPrimary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                            }
                        }
                    } else if (selectedMobileTool == "Masking") {
                        // Resting & Active state for Masking tool (Reference Screenshot 083741)
                        // Shows sub-category tabs: Light, Color, Effects, Detail, Optics
                        val maskTabs = listOf(
                            "Light" to (R.drawable.ic_lr_light to LocalAdjustmentCategory.LIGHT),
                            "Color" to (R.drawable.ic_lr_color to LocalAdjustmentCategory.COLOR),
                            "Effects" to (R.drawable.ic_lr_effects to LocalAdjustmentCategory.EFFECTS),
                            "Detail" to (R.drawable.ic_lr_detail to LocalAdjustmentCategory.DETAIL),
                            "Optics" to (R.drawable.ic_lr_optics to LocalAdjustmentCategory.OPTICS)
                        )
                        val isDimmed = recipe.masks.isEmpty()
                        items(maskTabs) { (title, tabData) ->
                            val (iconRes, category) = tabData
                            val isSelected = !isDimmed && selectedMaskCategory == category
                            Surface(
                                color = if (isSelected) Color(0xFF2C2C2C) else Color.Transparent,
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier
                                    .padding(horizontal = 4.dp)
                                    .width(58.dp)
                                    .clickable(enabled = !isDimmed) {
                                        selectedMaskCategory = category
                                    }
                                    .graphicsLayer { alpha = if (isDimmed) 0.35f else 1.0f }
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.padding(vertical = 6.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(iconRes),
                                        contentDescription = title,
                                        tint = if (isSelected) Color.White else Color(0xFFA2A2A2),
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.height(5.dp))
                                    Text(
                                        text = title,
                                        color = if (isSelected) Color.White else Color(0xFFA2A2A2),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Normal,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    } else {
                        // Adobe Signature "Auto" One-Touch Button + Vertical Divider (Screenshot 083341)
                        item {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .width(46.dp)
                                    .clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        viewModel.autoTone()
                                    }
                                    .padding(vertical = 6.dp)
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_auto),
                                    contentDescription = "Auto Tone",
                                    tint = Color(0xFFA2A2A2),
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.height(5.dp))
                                Text(
                                    text = "Auto",
                                    color = Color(0xFFA2A2A2),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Normal,
                                    maxLines = 1
                                )
                            }
                        }

                        // Crisp 1dp vertical divider between Auto and Light (exact match to Lightroom v11.8.15)
                        item {
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 2.dp)
                                    .width(1.dp)
                                    .height(28.dp)
                                    .background(Color(0xFF393939))
                            )
                        }

                        val baseTabs = listOf(
                            EditorToolTab.LIGHT,
                            EditorToolTab.COLOR,
                            EditorToolTab.BLUR,
                            EditorToolTab.EFFECTS,
                            EditorToolTab.DETAIL,
                            EditorToolTab.OPTICS,
                            EditorToolTab.PROFILES
                        )
                        val visibleTabs = if (!showOnlyUsedTools) {
                            baseTabs
                        } else {
                            baseTabs.filter { it == activeTab || viewModel.isTabModified(it) }
                        }

                        items(visibleTabs) { tab ->
                            val isSelected = tab == activeTab
                            val isModified = remember(recipe, tab) { viewModel.isTabModified(tab) }
                            val isBypassed = bypassedTabs.contains(tab)
                            val tabIconRes = when (tab) {
                                EditorToolTab.CROP -> R.drawable.ic_lr_crop
                                EditorToolTab.LIGHT -> R.drawable.ic_lr_light
                                EditorToolTab.COLOR -> R.drawable.ic_lr_color
                                EditorToolTab.BLUR -> R.drawable.ic_lr_blur
                                EditorToolTab.EFFECTS -> R.drawable.ic_lr_effects
                                EditorToolTab.DETAIL -> R.drawable.ic_lr_detail
                                EditorToolTab.OPTICS -> R.drawable.ic_lr_optics
                                EditorToolTab.PROFILES -> R.drawable.ic_lr_profiles
                                EditorToolTab.CURVES -> R.drawable.ic_lr_curve
                                EditorToolTab.PRESETS -> R.drawable.ic_lr_presets
                                EditorToolTab.VERSIONS -> R.drawable.ic_lr_versions
                                EditorToolTab.MASKS -> R.drawable.ic_lr_masking
                                EditorToolTab.ACTIONS -> R.drawable.ic_lr_quick_actions
                                EditorToolTab.REMOVE -> R.drawable.ic_lr_eraser
                            }
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.width(48.dp)
                            ) {
                                Surface(
                                    color = if (isSelected) Color(0xFF2C2C2C) else Color.Transparent,
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .pointerInput(tab) {
                                            detectTapGestures(
                                                onTap = {
                                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                                    viewModel.setActiveTab(tab)
                                                },
                                                onLongPress = {
                                                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                                    viewModel.resetTab(tab)
                                                },
                                                onDoubleTap = {
                                                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                                                    viewModel.toggleBypassTab(tab)
                                                }
                                            )
                                        }
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.padding(vertical = 6.dp)
                                    ) {
                                        Icon(
                                            painter = painterResource(id = tabIconRes),
                                            contentDescription = tab.title,
                                            tint = if (isSelected) Color.White else if (isBypassed) SpectrumIconDisabled else Color(0xFFA2A2A2),
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.height(5.dp))
                                        Text(
                                            text = tab.title,
                                            color = if (isSelected) Color.White else if (isBypassed) SpectrumIconDisabled else Color(0xFFA2A2A2),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Normal,
                                            maxLines = 1
                                        )
                                    }
                                }
                                // Subtle 3dp white modified indicator dot at bottom edge (matching Screenshot 083509)
                                Box(
                                    modifier = Modifier
                                        .padding(top = 2.dp)
                                        .size(width = 4.dp, height = 2.dp)
                                        .clip(CircleShape)
                                        .background(if (isModified) Color.White else Color.Transparent)
                                )
                            }
                        }

                        // Reset Action Button
                        item {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .width(46.dp)
                                    .clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        showResetDialog = true
                                    }
                                    .padding(vertical = 6.dp)
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_reset_all),
                                    contentDescription = "Reset All",
                                    tint = Color(0xFFA2A2A2),
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.height(5.dp))
                                Text(
                                    text = "Reset",
                                    color = Color(0xFFA2A2A2),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Normal,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = {
                Text(
                    text = "Reset Adjustments",
                    color = SpectrumTextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Choose reset level for this image:",
                        color = SpectrumTextSecondary,
                        fontSize = 13.sp
                    )
                    Surface(
                        color = SpectrumElevated,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                viewModel.resetSlidersOnly()
                                showResetDialog = false
                            }
                    ) {
                        Text(
                            text = "Reset Sliders Only (Keep Masks & Crop)",
                            color = SpectrumTextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                    Surface(
                        color = Color(0x22E02B2B),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                viewModel.resetAll()
                                showResetDialog = false
                            }
                    ) {
                        Text(
                            text = "Reset All (Everything)",
                            color = Color(0xFFFF6B6B),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("Cancel", color = SpectrumTextSecondary)
                }
            },
            containerColor = SpectrumSurface
        )
    }

        if (showCreateMaskSheet) {
            CreateNewMaskBottomSheet(
                onDismissRequest = { showCreateMaskSheet = false },
                onSelectSubMask = { subMask ->
                    showCreateMaskSheet = false
                    viewModel.addMaskLayer(subMask)
                }
            )
        }

        if (showCopySettingsDialog) {
            val currentSel by viewModel.clipboardSelection.collectAsState()
            CopySettingsDialog(
                initialSelection = currentSel,
                onDismissRequest = { showCopySettingsDialog = false },
                onConfirmCopy = { selection ->
                    showCopySettingsDialog = false
                    viewModel.copyEditSettingsSelective(selection)
                }
            )
        }

        PasteMasksConflictDialog(
            show = showPasteMasksDialog,
            onDismiss = { showPasteMasksDialog = false },
            onMerge = {
                showPasteMasksDialog = false
                viewModel.pasteEditSettingsSelective(mergeMasks = true)
            },
            onReplace = {
                showPasteMasksDialog = false
                viewModel.pasteEditSettingsSelective(mergeMasks = false)
            }
        )

        EditorHelpDialog(
            topic = activeHelpTopic,
            versionCount = versions.size,
            photoExif = photoExif,
            onDismiss = { activeHelpTopic = null }
        )

        // Cleanroom: zero external model selector / LAN AI popups
        // Device AI runs natively without intrusive sheets

    if (showSavePresetDialog) {
        AlertDialog(
            onDismissRequest = { showSavePresetDialog = false },
            title = {
                Text(
                    text = "Save as Custom Preset",
                    color = SpectrumTextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Enter a name for your custom preset:",
                        color = SpectrumTextSecondary,
                        fontSize = 13.sp
                    )
                    OutlinedTextField(
                        value = newPresetName,
                        onValueChange = { newPresetName = it },
                        placeholder = { Text("e.g. Cinematic Warm", color = SpectrumTextSecondary) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = SpectrumTextPrimary,
                            unfocusedTextColor = SpectrumTextPrimary,
                            focusedBorderColor = SpectrumBlue,
                            unfocusedBorderColor = SpectrumBorder
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newPresetName.isNotBlank()) {
                            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                            viewModel.saveCustomPreset(newPresetName.trim())
                            showSavePresetDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SpectrumBlue)
                ) {
                    Text("Save", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSavePresetDialog = false }) {
                    Text("Cancel", color = SpectrumTextSecondary)
                }
            },
            containerColor = SpectrumSurface
        )
    }

        if (showShareSheet) {
            val shareSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showShareSheet = false },
                sheetState = shareSheetState,
                containerColor = Color(0xFF1E1E1E),
                dragHandle = null
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 28.dp)
                ) {
                    // Header Row (Screenshot 083231: [←] Share 1 Photo ... [Select All])
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { showShareSheet = false },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_lr_back_chevron),
                                contentDescription = "Back",
                                tint = Color.White
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "Share 1 Photo",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            color = Color(0xFF2C2C2E),
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, Color(0xFF444444)),
                            modifier = Modifier.clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            }
                        ) {
                            Text(
                                text = "Select All",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                            )
                        }
                    }

                    // Photo Carousel with blue selection border & checkbox (Screenshot 083231)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.55f)
                                .aspectRatio(16f / 10f)
                                .clip(RoundedCornerShape(4.dp))
                                .border(2.5.dp, Color(0xFF1473E6), RoundedCornerShape(4.dp))
                                .background(Color.Black),
                            contentAlignment = Alignment.Center
                        ) {
                            if (bitmap != null) {
                                Image(
                                    bitmap = bitmap!!.asImageBitmap(),
                                    contentDescription = "Selected photo",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            color = Color(0xFF1473E6),
                            shape = RoundedCornerShape(2.dp),
                            modifier = Modifier.size(18.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_lr_select_checkmark),
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.padding(2.dp)
                            )
                        }
                    }

                    HorizontalDivider(color = Color(0xFF282828), thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))

                    // Quick Actions: Circular Buttons [Share | Export as...] (Screenshot 083231)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clickable {
                                    showShareSheet = false
                                    viewModel.shareLastExport(context)
                                }
                                .padding(horizontal = 32.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF262628))
                                    .border(0.5.dp, Color(0xFF242424), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(painter = painterResource(R.drawable.ic_lr_share_export), contentDescription = "Share", tint = Color.White, modifier = Modifier.size(24.dp))
                            }
                            Spacer(Modifier.height(8.dp))
                            Text("Share", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Normal)
                        }

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clickable {
                                    showShareSheet = false
                                    showExportConfigSheet = true
                                }
                                .padding(horizontal = 32.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF262628))
                                    .border(0.5.dp, Color(0xFF242424), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(painter = painterResource(R.drawable.ic_lr_share_export), contentDescription = "Export as...", tint = Color.White, modifier = Modifier.size(24.dp))
                            }
                            Spacer(Modifier.height(8.dp))
                            Text("Export as...", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Normal)
                        }
                    }

                    HorizontalDivider(color = Color(0xFF282828), thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))

                    // Options List (Screenshot 083231)
                    Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showShareSheet = false
                                    viewModel.exportImage(com.cleanlr.export.ExportConfig())
                                }
                                .padding(vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(painter = painterResource(R.drawable.ic_lr_save_to_device), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(18.dp))
                            Text("Save copy to device", color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            IconButton(
                                onClick = {
                                    showShareSheet = false
                                    showExportConfigSheet = true
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(painter = painterResource(R.drawable.ic_lr_more_options), contentDescription = "Export settings", tint = Color(0xFF888888), modifier = Modifier.size(20.dp))
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showShareSheet = false
                                    viewModel.exportImage(com.cleanlr.export.ExportConfig())
                                    viewModel.showTransientToast("Exporting copy to share...")
                                }
                                .padding(vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(painter = painterResource(R.drawable.ic_lr_aspect_ratio), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(18.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Get shareable link", color = Color.White, fontSize = 15.sp)
                                Text("Create and share customized albums", color = Color(0xFF8E8E93), fontSize = 12.sp)
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showShareSheet = false
                                    viewModel.createEditReplayVideo(context)
                                }
                                .padding(vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(painter = painterResource(R.drawable.ic_lr_edit_replay_video), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(18.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Create edit replay", color = Color.White, fontSize = 15.sp)
                                Text("Save and share a video of your edits", color = Color(0xFF8E8E93), fontSize = 12.sp)
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showShareSheet = false
                                    viewModel.showTransientToast("Published to Discover Community")
                                }
                                .padding(vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(painter = painterResource(R.drawable.ic_lr_community_tab), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(18.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Post to Community", color = Color.White, fontSize = 15.sp)
                                Text("Share your edits and get remixes", color = Color(0xFF8E8E93), fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        if (showViewOptionsMenu) {
            EditorViewOptionsDialog(
                viewModel = viewModel,
                onDismiss = { showViewOptionsMenu = false }
            )
        }

        if (showExportConfigSheet) {
            com.cleanlr.ui.export.ExportConfigBottomSheet(
                onDismiss = { showExportConfigSheet = false },
                onExportConfirmed = { config ->
                    viewModel.exportImage(config)
                },
                onBatchExportRequested = { config ->
                    pendingBatchConfig = config
                    batchPickerLauncher.launch("image/*")
                }
            )
        }

        if (isBatchExportDialogVisible && activeBatchProgress != null) {
            com.cleanlr.ui.export.BatchExportProgressDialog(
                progress = activeBatchProgress!!,
                onCancel = { viewModel.cancelActiveBatch() },
                onDismiss = { viewModel.dismissBatchExportDialog() }
            )
        }
    }
}
}

@Composable
private fun DedicatedCommitBottomBar(
    title: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(spectrum_surface_dark)
            .navigationBarsPadding()
    ) {
        HorizontalDivider(color = Color(0xFF2E2E2E), thickness = 0.8.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onCancel) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_close),
                    contentDescription = "Cancel",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
            Text(
                text = title,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium
            )
            IconButton(onClick = onConfirm) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_select_checkmark),
                    contentDescription = "Apply",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
private fun QuickActionSubPanel(
    actionName: String,
    style: String,
    onStyleSelected: (String) -> Unit,
    exposure: Float,
    onExposureChange: (Float) -> Unit,
    saturation: Float,
    onSaturationChange: (Float) -> Unit,
    previewBitmap: android.graphics.Bitmap?
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(spectrum_surface_dark)
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        if (actionName in listOf("Subject", "Background", "Sky", "Portrait", "Skin Smooth", "Eyes", "Teeth")) {
            val presets = when (actionName) {
                "Subject" -> listOf("None", "Pop", "Warm Pop", "Cool Light", "Dramatic", "Soft")
                "Background" -> listOf("None", "Muted", "Warm", "Cool", "Darken")
                "Portrait" -> listOf("None", "Pop", "Warm Pop", "Soft", "Clean")
                "Skin Smooth" -> listOf("None", "Soft", "Clean", "Warm Pop")
                "Eyes" -> listOf("None", "Pop", "Vivid", "Warm Pop")
                "Teeth" -> listOf("None", "Clean", "Soft", "Pop")
                else -> listOf("None", "Deep Blue", "Sunset", "Stormy", "Vivid")
            }

            // Thumbnail look cards (Exact Lightroom v11.8.15: Screenshot_20261024-200624)
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            ) {
                items(presets) { presetName ->
                    val isSelected = presetName == style
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.clickable { onStyleSelected(presetName) }
                    ) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF262628))
                                .border(
                                    width = if (isSelected) 2.dp else 0.8.dp,
                                    color = if (isSelected) Color.White else Color(0xFF383838),
                                    shape = RoundedCornerShape(8.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (previewBitmap != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = previewBitmap.asImageBitmap(),
                                    contentDescription = presetName,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop
                                )
                            } else {
                                Icon(
                                    painter = painterResource(
                                        when (actionName) {
                                            "Subject" -> R.drawable.ic_lr_mask_subject
                                            "Background" -> R.drawable.ic_lr_mask_background
                                            else -> R.drawable.ic_lr_mask_sky
                                        }
                                    ),
                                    contentDescription = null,
                                    tint = if (isSelected) Color.White else Color(0xFF888888),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = presetName,
                            color = if (isSelected) Color.White else Color(0xFFB0B0B0),
                            fontSize = 11.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1
                        )
                    }
                }
            }

            // Sliders (Screenshot_20261024-200624: Exposure + Saturation / Dehaze)
            RampedSlider(
                label = if (actionName == "Sky") "Sky Exposure" else "Exposure",
                value = exposure,
                minVal = -3.0f,
                maxVal = 3.0f,
                defaultValue = 0f,
                isBipolar = true,
                formatPattern = "%.2f",
                onValueChange = onExposureChange
            )
            Spacer(modifier = Modifier.height(6.dp))
            RampedSlider(
                label = if (actionName == "Sky") "Dehaze" else "Saturation",
                value = saturation,
                minVal = -100f,
                maxVal = 100f,
                defaultValue = 0f,
                isBipolar = true,
                onValueChange = onSaturationChange
            )
        } else if (actionName == "Enhance") {
            // Enhance sub-panel (Exact Lightroom v11.8.15: Screenshot_20261024-200617)
            RampedSlider(
                label = "Subject",
                value = exposure * 33.3f,
                minVal = 0f,
                maxVal = 100f,
                defaultValue = 0f,
                isBipolar = false,
                formatPattern = "%.0f",
                onValueChange = { onExposureChange(it / 33.3f) }
            )
            Spacer(modifier = Modifier.height(6.dp))
            RampedSlider(
                label = "Background",
                value = saturation,
                minVal = 0f,
                maxVal = 100f,
                defaultValue = 0f,
                isBipolar = false,
                formatPattern = "%.0f",
                onValueChange = onSaturationChange
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "AI scene detail optimization",
                    color = Color(0xFF909090),
                    fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
private fun MobilePrimaryToolbar(
    selectedTool: String?,
    hasEdits: Boolean = false,
    onToolSelected: (String) -> Unit
) {
    val tools = listOf(
        "Actions" to R.drawable.ic_lr_quick_actions,
        "Presets" to R.drawable.ic_lr_presets,
        "Crop" to R.drawable.ic_lr_crop,
        "Edit" to R.drawable.ic_lr_edit_sliders,
        "Masking" to R.drawable.ic_lr_masking,
        "Remove" to R.drawable.ic_lr_eraser
    )

    if (selectedTool == null) {
        // Resting Loupe Floating Pill (Reference Screenshot 083216)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Black)
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                color = spectrum_surface_dark,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(0.8.dp, Color(0xFF2B2B2D)),
                shadowElevation = 6.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(62.dp)
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    tools.forEach { (label, iconRes) ->
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onToolSelected(label) }
                                .padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                painter = painterResource(iconRes),
                                contentDescription = label,
                                tint = Color(0xFFB8B8B8),
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.height(5.dp))
                            Text(
                                text = label,
                                color = Color(0xFFD0D0D0),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Normal,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    } else {
        // Active Editing Docked Toolbar (Exact Lightroom v11.8.15: Screenshots 083341, 083509, 083752)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(spectrum_surface_dark)
                .navigationBarsPadding()
        ) {
            HorizontalDivider(color = Color(0xFF2E2E2E), thickness = 0.8.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                tools.forEach { (label, iconRes) ->
                    val active = selectedTool == label
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        if (active) {
                            Box(
                                modifier = Modifier
                                    .size(width = 48.dp, height = 42.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF2680EB))
                                    .clickable { onToolSelected(label) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painter = painterResource(iconRes),
                                    contentDescription = label,
                                    tint = Color.White,
                                    modifier = Modifier.size(23.dp)
                                )
                            }
                            if (hasEdits && label == "Edit") {
                                Spacer(modifier = Modifier.height(3.dp))
                                Box(
                                    modifier = Modifier
                                        .size(width = 4.dp, height = 2.dp)
                                        .clip(CircleShape)
                                        .background(Color.White)
                                )
                            }
                        } else {
                            IconButton(
                                onClick = { onToolSelected(label) },
                                modifier = Modifier.size(42.dp)
                            ) {
                                Icon(
                                    painter = painterResource(iconRes),
                                    contentDescription = label,
                                    tint = Color(0xFFA2A2A2),
                                    modifier = Modifier.size(23.dp)
                                )
                            }
                            if (hasEdits && label == "Edit") {
                                Box(
                                    modifier = Modifier
                                        .size(width = 4.dp, height = 2.dp)
                                        .clip(CircleShape)
                                        .background(Color.White)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Curved Straighten Dial Arc matching Reference Screenshot 11
 */
@Composable
internal fun CurvedStraightenDial(
    angle: Float,
    onAngleChange: (Float) -> Unit,
    onTouchStart: () -> Unit = {},
    onTouchEnd: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val currentAngle by rememberUpdatedState(angle)
    val currentOnAngleChange by rememberUpdatedState(onAngleChange)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { onTouchStart() },
                    onDragEnd = { onTouchEnd("Straighten") },
                    onDragCancel = { onTouchEnd("Straighten") },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        val delta = -dragAmount.x / 10f
                        var newAngle = (currentAngle + delta).coerceIn(-45f, 45f)
                        // Magnetic snap to 0.00° when crossing zero slowly
                        if (abs(newAngle) < 0.25f && abs(delta) < 0.6f) {
                            if (abs(currentAngle) >= 0.25f) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                            newAngle = 0f
                        }
                        currentOnAngleChange(newAngle)
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
            val width = size.width
            val height = size.height
            val centerX = width / 2f
            val arcTopY = height * 0.14f
            val arcDip = 25.dp.toPx()
            val arcSpan = width * 0.40f

            // Visible tick window shifts smoothly with angle (-45°..+45°, 1 tick = 1°)
            val halfWindowDeg = 22
            val centerDegInt = angle.toInt()
            for (deg in (centerDegInt - halfWindowDeg)..(centerDegInt + halfWindowDeg)) {
                if (deg < -45 || deg > 45) continue
                val relDeg = (deg - angle) / halfWindowDeg.toFloat() // -1.0 to +1.0
                if (abs(relDeg) > 1.0f) continue

                val tickX = centerX + relDeg * arcSpan
                val curveNorm = relDeg * relDeg
                val currentY = arcTopY + (1f - curveNorm) * arcDip
                val fadeAlpha = (1f - curveNorm * 0.65f).coerceIn(0.15f, 1f)

                val isZeroTick = deg == 0
                val isMajor = deg % 5 == 0
                val isBetweenZeroAndCurrent = (angle > 0f && deg in 0..angle.toInt()) || (angle < 0f && deg in angle.toInt()..0)

                val tickColor = when {
                    isZeroTick -> Color.White.copy(alpha = fadeAlpha)
                    isBetweenZeroAndCurrent -> Color(0xFF38A9FF).copy(alpha = fadeAlpha)
                    isMajor -> Color(0xFFDDDDDD).copy(alpha = fadeAlpha)
                    else -> Color(0xFF888888).copy(alpha = fadeAlpha)
                }

                if (isZeroTick || isMajor) {
                    val tickLen = if (isZeroTick) 9.dp.toPx() else 6.dp.toPx()
                    drawLine(
                        color = tickColor,
                        start = androidx.compose.ui.geometry.Offset(tickX, currentY),
                        end = androidx.compose.ui.geometry.Offset(tickX, currentY + tickLen),
                        strokeWidth = if (isZeroTick) 1.8.dp.toPx() else 1.2.dp.toPx()
                    )
                } else {
                    drawCircle(
                        color = tickColor,
                        radius = 1.25.dp.toPx(),
                        center = androidx.compose.ui.geometry.Offset(tickX, currentY + 2.dp.toPx())
                    )
                }
            }

            // Fixed center needle indicator pointing up
            val needleTopY = arcTopY + arcDip + 5.dp.toPx()
            drawLine(
                color = if (abs(angle) > 0.01f) Color(0xFF38A9FF) else Color.White,
                start = androidx.compose.ui.geometry.Offset(centerX, needleTopY),
                end = androidx.compose.ui.geometry.Offset(centerX, needleTopY + 11.dp.toPx()),
                strokeWidth = 2.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
        }

        // Center degree readout pill (tap to reset to 0.00°)
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp)
                .clickable {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onAngleChange(0f)
                }
        ) {
            Text(
                text = String.format(java.util.Locale.US, "%.2f°", angle),
                color = if (abs(angle) > 0.01f) Color(0xFF38A9FF) else Color(0xFF8E8E8E),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                style = TextStyle(
                    fontFeatureSettings = "tnum",
                    textAlign = TextAlign.Center
                ),
                modifier = Modifier.widthIn(min = 52.dp)
            )
        }
    }
}

@Composable
private fun CropAndExpandPanel(
    crop: com.cleanlr.model.CropAdjustments,
    page: String = "Aspect",
    onPageChanged: (String) -> Unit = {},
    onRotate: (Boolean) -> Unit,
    onFlip: (Boolean) -> Unit,
    onStraighten: (Float) -> Unit,
    onAutoStraighten: () -> Unit = {},
    aspectRatioGuide: String?,
    onAspectRatioSelected: (String?) -> Unit,
    onToggleAspectLock: () -> Unit = {},
    onSwapAspectOrientation: () -> Unit = {},
    onResetCrop: () -> Unit = {},
    onResetGeometry: () -> Unit = {},
    isExpandEnabled: Boolean = false,
    onExpandToggled: (Boolean) -> Unit = {},
    onTriggerExpandPreview: () -> Unit = {},
    constrainCrop: Boolean = false,
    onConstrainCropToggled: (Boolean) -> Unit = {},
    uprightMode: String = "Off",
    onUprightModeSelected: (String) -> Unit = {},
    onAddGuidedLine: () -> Unit = {},
    onClearGuidedLines: () -> Unit = {},
    distortion: Float = 0f,
    onDistortionChanged: (Float) -> Unit = {},
    vertical: Float = 0f,
    onVerticalChanged: (Float) -> Unit = {},
    horizontal: Float = 0f,
    onHorizontalChanged: (Float) -> Unit = {},
    rotate: Float = 0f,
    onRotateChanged: (Float) -> Unit = {},
    aspect: Float = 0f,
    onAspectChanged: (Float) -> Unit = {},
    scale: Float = 100f,
    onScaleChanged: (Float) -> Unit = {},
    xOffset: Float = 0f,
    onXOffsetChanged: (Float) -> Unit = {},
    yOffset: Float = 0f,
    onYOffsetChanged: (Float) -> Unit = {},
    onTouchStart: () -> Unit = {},
    onTouchEnd: (String) -> Unit = {}
) {
    val view = LocalView.current
    var selectedAspectCategory by remember { mutableStateOf(if (aspectRatioGuide == null || aspectRatioGuide == "Original") "Original" else "Ratios") }
    var activeRatioDropdown by remember { mutableStateOf<String?>(null) }
    var showCustomRatioDialog by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showManualTransforms by remember { mutableStateOf(false) }

    // Authentic Ratios matching Screenshot_20261024-200720_Lightroom.png + 4x6, 5x4, 11x14
    val standardRatios = listOf(
        "Free" to "Free",
        "1 × 1" to "1:1",
        "1 × 2" to "1:2",
        "2 × 3" to "2:3",
        "3 × 4" to "3:4",
        "4 × 5" to "4:5",
        "4 × 6" to "4:6",
        "5 × 4" to "5:4",
        "5 × 7" to "5:7",
        "8.5 × 11" to "8.5:11",
        "9 × 16" to "9:16",
        "10 × 16" to "10:16",
        "11 × 14" to "11:14",
        "16 × 9" to "16:9"
    )

    // Authentic Instagram Ratios matching Screenshot_20261024-200728_Lightroom.png
    val instagramRatios = listOf(
        "Square" to "1:1",
        "Story" to "9:16",
        "Portrait" to "4:5",
        "Landscape" to "1.91:1",
        "Profile Photo" to "1:1"
    )

    val tiktokRatios = listOf(
        "Video (9:16)" to "9:16",
        "Profile Photo" to "1:1"
    )

    val uprightModes = listOf(
        Triple("Auto", R.drawable.ic_lr_upright_auto, "Auto"),
        Triple("Level", R.drawable.ic_lr_upright_level, "Level"),
        Triple("Vertical", R.drawable.ic_lr_upright_vertical, "Vertical"),
        Triple("Full", R.drawable.ic_lr_upright_full, "Full"),
        Triple("Guided", R.drawable.ic_lr_upright_guided, "Guided")
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (page == "Aspect") {
            // ═════════════════════════════════════════════════════════════════
            // CURVED SMILE DIAL ARC on Pure Black Canvas (Screenshot 083306)
            // ═════════════════════════════════════════════════════════════════
            CurvedStraightenDial(
                angle = crop.straightenAngle,
                onAngleChange = onStraighten,
                onTouchStart = onTouchStart,
                onTouchEnd = onTouchEnd
            )

            // ═════════════════════════════════════════════════════════════════
            // 4 FLOATING CIRCULAR ACTION BUTTONS on Pure Black (Screenshot 083306)
            // ═════════════════════════════════════════════════════════════════
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black)
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Left 2 buttons: Swap Aspect Orientation, Aspect Lock
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xFF1E1E20),
                        border = BorderStroke(1.dp, Color(0xFF3E3E42)),
                        modifier = Modifier
                            .size(44.dp)
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                onSwapAspectOrientation()
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(R.drawable.ic_lr_crop_swap_orient),
                                contentDescription = "Swap aspect orientation",
                                tint = if (crop.aspectRatio != "Free" && crop.aspectRatio != "Original") SpectrumBlue else Color(0xFFE0E0E0),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    Surface(
                        shape = CircleShape,
                        color = Color(0xFF1E1E20),
                        border = BorderStroke(1.dp, Color(0xFF3E3E42)),
                        modifier = Modifier
                            .size(44.dp)
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                onToggleAspectLock()
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(if (crop.aspectLocked) R.drawable.ic_lr_crop_lock_closed else R.drawable.ic_lr_crop_lock_open),
                                contentDescription = "Aspect lock",
                                tint = if (crop.aspectLocked) SpectrumBlue else Color(0xFFE0E0E0),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Right 2 buttons: Rotate 90 deg clockwise, Overflow Menu
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xFF1E1E20),
                        border = BorderStroke(1.dp, Color(0xFF3E3E42)),
                        modifier = Modifier
                            .size(44.dp)
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                onRotate(true)
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(R.drawable.ic_lr_crop_rotate_circle),
                                contentDescription = "Rotate 90 degrees",
                                tint = if (crop.rotationDegrees != 0f) SpectrumBlue else Color(0xFFE0E0E0),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    Box {
                        Surface(
                            shape = CircleShape,
                            color = Color(0xFF1E1E20),
                            border = BorderStroke(1.dp, Color(0xFF3E3E42)),
                            modifier = Modifier
                                .size(44.dp)
                                .clickable {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    showOverflowMenu = true
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_crop_overflow),
                                    contentDescription = "More crop tools",
                                    tint = if (crop.flipHorizontal || crop.flipVertical) SpectrumBlue else Color(0xFFE0E0E0),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false },
                            modifier = Modifier.background(SpectrumElevated)
                        ) {
                            DropdownMenuItem(
                                text = { Text("Auto Straighten", color = Color.White) },
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onAutoStraighten()
                                    showOverflowMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Rotate 90° Left", color = Color.White) },
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onRotate(false)
                                    showOverflowMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (crop.flipHorizontal) "Flip Horizontal ✓" else "Flip Horizontal",
                                        color = if (crop.flipHorizontal) Color(0xFF38A9FF) else Color.White
                                    )
                                },
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onFlip(true)
                                    showOverflowMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (crop.flipVertical) "Flip Vertical ✓" else "Flip Vertical",
                                        color = if (crop.flipVertical) Color(0xFF38A9FF) else Color.White
                                    )
                                },
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onFlip(false)
                                    showOverflowMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Reset Crop", color = Color(0xFFFF6B6B)) },
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onResetCrop()
                                    showOverflowMenu = false
                                }
                            )
                        }
                    }
                }
            }
        }

        // ═════════════════════════════════════════════════════════════════
        // SUB-TABS & CONTENT ON #1A1A1A SURFACE (Screenshot 083306 & 083314)
        // ═════════════════════════════════════════════════════════════════
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(SpectrumSurface)
        ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            listOf("Aspect", "Geometry").forEach { tabName ->
                val isSelected = page == tabName
                Column(
                    modifier = Modifier
                        .clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onPageChanged(tabName)
                        }
                        .padding(horizontal = 28.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = tabName,
                        color = if (isSelected) Color.White else Color(0xFFA2A2A2),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Normal
                    )
                    Spacer(Modifier.height(6.dp))
                    Box(
                        Modifier
                            .width(68.dp)
                            .height(2.dp)
                            .background(if (isSelected) Color.White else Color.Transparent)
                    )
                }
            }
        }

        // ═════════════════════════════════════════════════════════════════
        // ASPECT TAB CONTENT: Pinned Aspect Lock + Expand, Original | Anchored Dropdowns (Ratios, Instagram, Tiktok)
        // ═════════════════════════════════════════════════════════════════
        if (page == "Aspect") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Pinned explicit Aspect Lock toggle on Aspect controls row
                Surface(
                    color = if (crop.aspectLocked) SpectrumBlue.copy(alpha = 0.22f) else Color(0xFF242426),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, if (crop.aspectLocked) SpectrumBlue else SpectrumInnerBorder),
                    modifier = Modifier
                        .width(58.dp)
                        .height(72.dp)
                        .clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onToggleAspectLock()
                        }
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            painter = painterResource(
                                if (crop.aspectLocked) R.drawable.ic_lr_crop_lock_closed else R.drawable.ic_lr_crop_lock_open
                            ),
                            contentDescription = "Aspect Lock",
                            tint = if (crop.aspectLocked) SpectrumBlue else Color(0xFFE0E0E0),
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (crop.aspectLocked) "Locked" else "Lock",
                            color = if (crop.aspectLocked) SpectrumBlue else Color(0xFFA2A2A2),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }

                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(42.dp)
                        .background(Color(0xFF393939))
                )
                Spacer(Modifier.width(6.dp))

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 1. Expand Card with Adobe Spectrum Toggle Switch
                    Surface(
                        color = Color.Transparent,
                        modifier = Modifier
                            .width(64.dp)
                            .height(72.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            SpectrumToggleSwitch(
                                checked = isExpandEnabled,
                                onCheckedChange = {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onExpandToggled(it)
                                }
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Expand",
                                color = if (isExpandEnabled) Color(0xFF38A9FF) else Color(0xFFD0D0D0),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Normal
                            )
                        }
                    }

                    // 2. Original Card
                    val isOriginalSelected = selectedAspectCategory == "Original"
                    Surface(
                        color = if (isOriginalSelected) Color(0xFF2C2C2C) else Color.Transparent,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .width(64.dp)
                            .height(72.dp)
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                activeRatioDropdown = null
                                selectedAspectCategory = "Original"
                                onAspectRatioSelected("Original")
                            }
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_lr_crop_original),
                                contentDescription = "Original",
                                tint = if (isOriginalSelected) Color.White else Color(0xFFA2A2A2),
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Original",
                                color = if (isOriginalSelected) Color.White else Color(0xFFA2A2A2),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Normal
                            )
                        }
                    }

                    // Divider line sits between Original and Ratios
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(42.dp)
                            .background(Color(0xFF393939))
                    )

                    // 3. Ratios Card + Floating Anchored Popup Above Bar
                    val isRatiosSelected = selectedAspectCategory == "Ratios"
                    Box {
                        Surface(
                            color = if (isRatiosSelected) Color(0xFF2C2C2E) else Color.Transparent,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .widthIn(min = 64.dp)
                                .height(72.dp)
                                .clickable {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    activeRatioDropdown = if (activeRatioDropdown == "Ratios") null else "Ratios"
                                }
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_crop_ratios),
                                    contentDescription = "Ratios",
                                    tint = if (isRatiosSelected) Color.White else Color(0xFFA0A0A0),
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(Modifier.height(5.dp))
                                Text(
                                    text = if (isRatiosSelected && crop.aspectRatio.isNotBlank() &&
                                        !crop.aspectRatio.equals("Original", ignoreCase = true)
                                    ) {
                                        crop.aspectRatio.replace(":", "×")
                                    } else "Ratios",
                                    color = if (isRatiosSelected) Color.White else Color(0xFFA0A0A0),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Normal,
                                    maxLines = 1
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = activeRatioDropdown == "Ratios",
                            onDismissRequest = { activeRatioDropdown = null },
                            offset = DpOffset(0.dp, (-8).dp),
                            modifier = Modifier
                                .background(SpectrumElevated)
                                .heightIn(max = 300.dp)
                        ) {
                            standardRatios.forEach { (label, ratioVal) ->
                                val isChosen = crop.aspectRatio.equals(ratioVal, ignoreCase = true)
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = label,
                                            color = if (isChosen) SpectrumBlue else Color.White,
                                            fontWeight = if (isChosen) FontWeight.SemiBold else FontWeight.Normal
                                        )
                                    },
                                    trailingIcon = if (isChosen) {
                                        {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_lr_select_checkmark),
                                                contentDescription = null,
                                                tint = SpectrumBlue,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        selectedAspectCategory = "Ratios"
                                        activeRatioDropdown = null
                                        onAspectRatioSelected(ratioVal)
                                    }
                                )
                            }
                            HorizontalDivider(color = SpectrumInnerBorder)
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "Custom Ratio...",
                                        color = SpectrumBlue,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                },
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    activeRatioDropdown = null
                                    showCustomRatioDialog = true
                                }
                            )
                        }
                    }

                    // 4. Instagram Card + Floating Anchored Popup Above Bar
                    val isInstagramSelected = selectedAspectCategory == "Instagram"
                    Box {
                        Surface(
                            color = if (isInstagramSelected) Color(0xFF2C2C2E) else Color.Transparent,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .width(64.dp)
                                .height(72.dp)
                                .clickable {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    activeRatioDropdown = if (activeRatioDropdown == "Instagram") null else "Instagram"
                                }
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_crop_instagram),
                                    contentDescription = "Instagram",
                                    tint = if (isInstagramSelected) Color.White else Color(0xFFA0A0A0),
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(Modifier.height(5.dp))
                                Text(
                                    text = "Instagram",
                                    color = if (isInstagramSelected) Color.White else Color(0xFFA0A0A0),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Normal
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = activeRatioDropdown == "Instagram",
                            onDismissRequest = { activeRatioDropdown = null },
                            offset = DpOffset(0.dp, (-8).dp),
                            modifier = Modifier.background(SpectrumElevated)
                        ) {
                            instagramRatios.forEach { (label, ratioVal) ->
                                val isChosen = isInstagramSelected && crop.aspectRatio.equals(ratioVal, ignoreCase = true)
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "$label (${ratioVal.replace(":", "×")})",
                                            color = if (isChosen) SpectrumBlue else Color.White,
                                            fontWeight = if (isChosen) FontWeight.SemiBold else FontWeight.Normal
                                        )
                                    },
                                    onClick = {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        selectedAspectCategory = "Instagram"
                                        activeRatioDropdown = null
                                        onAspectRatioSelected(ratioVal)
                                    }
                                )
                            }
                        }
                    }

                    // 5. Tiktok Card + Floating Anchored Popup Above Bar
                    val isTiktokSelected = selectedAspectCategory == "Tiktok"
                    Box {
                        Surface(
                            color = if (isTiktokSelected) Color(0xFF2C2C2E) else Color.Transparent,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .width(64.dp)
                                .height(72.dp)
                                .clickable {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    activeRatioDropdown = if (activeRatioDropdown == "Tiktok") null else "Tiktok"
                                }
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_crop_tiktok),
                                    contentDescription = "Tiktok",
                                    tint = if (isTiktokSelected) Color.White else Color(0xFFA0A0A0),
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(Modifier.height(5.dp))
                                Text(
                                    text = "Tiktok",
                                    color = if (isTiktokSelected) Color.White else Color(0xFFA0A0A0),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Normal
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = activeRatioDropdown == "Tiktok",
                            onDismissRequest = { activeRatioDropdown = null },
                            offset = DpOffset(0.dp, (-8).dp),
                            modifier = Modifier.background(SpectrumElevated)
                        ) {
                            tiktokRatios.forEach { (label, ratioVal) ->
                                val isChosen = isTiktokSelected && crop.aspectRatio.equals(ratioVal, ignoreCase = true)
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = label,
                                            color = if (isChosen) SpectrumBlue else Color.White,
                                            fontWeight = if (isChosen) FontWeight.SemiBold else FontWeight.Normal
                                        )
                                    },
                                    onClick = {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        selectedAspectCategory = "Tiktok"
                                        activeRatioDropdown = null
                                        onAspectRatioSelected(ratioVal)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            if (showCustomRatioDialog) {
                CustomAspectRatioDialog(
                    onDismiss = { showCustomRatioDialog = false },
                    onConfirm = { customRatio ->
                        selectedAspectCategory = "Ratios"
                        onAspectRatioSelected(customRatio)
                        showCustomRatioDialog = false
                    }
                )
            }
        }

        // ═════════════════════════════════════════════════════════════════
        // GEOMETRY TAB CONTENT (Screenshots 083314, 200437, 200504, 200743)
        // ═════════════════════════════════════════════════════════════════
        if (page == "Geometry") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 5 Upright Mode Cards: Auto, Level, Vertical, Full, Guided
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    uprightModes.forEach { (title, iconRes, modeKey) ->
                        val isSelected = uprightMode.equals(modeKey, ignoreCase = true)
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                onUprightModeSelected(modeKey)
                            }
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isSelected) Color(0xFF2C2C2E) else Color(0xFF1E1E1E),
                                border = if (isSelected) BorderStroke(1.5.dp, SpectrumBlue) else BorderStroke(0.5.dp, Color(0xFF333333)),
                                modifier = Modifier.size(54.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        painter = painterResource(iconRes),
                                        contentDescription = title,
                                        tint = if (isSelected) Color.White else Color(0xFF999999),
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = title,
                                color = if (isSelected) Color.White else Color(0xFF8E8E93),
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }

                // Guided Upright (+) and Clear controls (Matching Screenshot 200743)
                if (uprightMode.equals("Guided", ignoreCase = true)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color.White,
                            modifier = Modifier
                                .size(30.dp)
                                .clickable {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onAddGuidedLine()
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("+", color = Color.Black, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Spacer(Modifier.width(24.dp))
                        Surface(
                            shape = CircleShape,
                            color = Color(0xFF2A2A2D),
                            modifier = Modifier
                                .size(30.dp)
                                .clickable {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onClearGuidedLines()
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_reset_all),
                                    contentDescription = "Clear guided lines",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                // Constrain Crop Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Constrain Crop",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Switch(
                        checked = constrainCrop,
                        onCheckedChange = {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onConstrainCropToggled(it)
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = Color(0xFF1686FF),
                            uncheckedThumbColor = Color(0xFFAAAAAA),
                            uncheckedTrackColor = Color(0xFF333333)
                        )
                    )
                }

                // Manual Transforms Accordion Header + Reset Geometry pill
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showManualTransforms = !showManualTransforms }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Manual Transforms",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        val hasGeometryEdits = distortion != 0f || vertical != 0f || horizontal != 0f ||
                            rotate != 0f || aspect != 0f || scale != 100f || xOffset != 0f || yOffset != 0f
                        if (hasGeometryEdits) {
                            Text(
                                text = "Reset",
                                color = Color(0xFF38A9FF),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        onResetGeometry()
                                    }
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_chevron_down),
                        contentDescription = null,
                        tint = Color(0xFF8E8E93),
                        modifier = Modifier.size(20.dp).rotate(if (showManualTransforms) 180f else 0f)
                    )
                }

                if (showManualTransforms) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        RampedSlider(
                            label = "Distortion",
                            value = distortion,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            isBipolar = true,
                            onValueChangeStart = onTouchStart,
                            onValueChange = onDistortionChanged,
                            onValueChangeEnd = { onTouchEnd("Geometry Distortion") }
                        )
                        RampedSlider(
                            label = "Vertical",
                            value = vertical,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            isBipolar = true,
                            onValueChangeStart = onTouchStart,
                            onValueChange = onVerticalChanged,
                            onValueChangeEnd = { onTouchEnd("Geometry Vertical") }
                        )
                        RampedSlider(
                            label = "Horizontal",
                            value = horizontal,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            isBipolar = true,
                            onValueChangeStart = onTouchStart,
                            onValueChange = onHorizontalChanged,
                            onValueChangeEnd = { onTouchEnd("Geometry Horizontal") }
                        )
                        RampedSlider(
                            label = "Rotate",
                            value = rotate,
                            minVal = -45f,
                            maxVal = 45f,
                            defaultValue = 0f,
                            isBipolar = true,
                            formatPattern = "%.1f",
                            unitSuffix = "°",
                            onValueChangeStart = onTouchStart,
                            onValueChange = onRotateChanged,
                            onValueChangeEnd = { onTouchEnd("Geometry Rotate") }
                        )
                        RampedSlider(
                            label = "Aspect",
                            value = aspect,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            isBipolar = true,
                            onValueChangeStart = onTouchStart,
                            onValueChange = onAspectChanged,
                            onValueChangeEnd = { onTouchEnd("Geometry Aspect") }
                        )
                        RampedSlider(
                            label = "Scale",
                            value = scale,
                            minVal = 50f,
                            maxVal = 200f,
                            defaultValue = 100f,
                            isBipolar = false,
                            onValueChangeStart = onTouchStart,
                            onValueChange = onScaleChanged,
                            onValueChangeEnd = { onTouchEnd("Geometry Scale") }
                        )
                        RampedSlider(
                            label = "X Offset",
                            value = xOffset,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            isBipolar = true,
                            onValueChangeStart = onTouchStart,
                            onValueChange = onXOffsetChanged,
                            onValueChangeEnd = { onTouchEnd("Geometry X Offset") }
                        )
                        RampedSlider(
                            label = "Y Offset",
                            value = yOffset,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            isBipolar = true,
                            onValueChangeStart = onTouchStart,
                            onValueChange = onYOffsetChanged,
                            onValueChangeEnd = { onTouchEnd("Geometry Y Offset") }
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }
        }
    }
}


/**
 * SOTA FLUX.1 Fill Cloud / Self-Hosted GPU Server Configuration Dialog (Zero APK Bloat)
 */
@Composable
private fun FluxFillServerConfigDialog(
    currentConfig: com.cleanlr.engine.GenerativeAiConfig,
    onDismiss: () -> Unit,
    onSave: (com.cleanlr.engine.GenerativeAiConfig) -> Unit
) {
    var selectedBackend by remember(currentConfig) { mutableStateOf(currentConfig.backend) }
    var apiKey by remember(currentConfig) { mutableStateOf(currentConfig.apiKey) }
    var endpointUrl by remember(currentConfig) { mutableStateOf(currentConfig.endpointUrl) }
    var modelId by remember(currentConfig) { mutableStateOf(currentConfig.modelId) }
    var usePoisson by remember(currentConfig) { mutableStateOf(currentConfig.usePoissonBlending) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1B1B1E),
        title = {
            Column {
                Text(
                    text = "FLUX.1 Fill • AI Server Setup",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Zero APK Bloat: sends only Crop+Mask ROI → Poisson Blend on-device",
                    color = Color(0xFF9A9AA2),
                    fontSize = 11.sp
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Select GPU Provider", color = Color(0xFFB8B8C0), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    com.cleanlr.engine.GenerativeAiBackend.entries.forEach { backend ->
                        val isSelected = selectedBackend == backend
                        Surface(
                            color = if (isSelected) Color(0xFF1F3654) else Color(0xFF252529),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, if (isSelected) SpectrumBlue else Color(0xFF38383E)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedBackend = backend
                                    endpointUrl = backend.defaultEndpoint
                                    modelId = backend.defaultModel
                                }
                        ) {
                            Text(
                                text = backend.displayName,
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = endpointUrl,
                    onValueChange = { endpointUrl = it },
                    label = { Text("Endpoint URL", color = Color(0xFF9A9AA2), fontSize = 11.sp) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = SpectrumBlue,
                        unfocusedBorderColor = Color(0xFF44444A)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = modelId,
                    onValueChange = { modelId = it },
                    label = { Text("Model (FLUX.1-Fill-dev / BrushNet)", color = Color(0xFF9A9AA2), fontSize = 11.sp) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = SpectrumBlue,
                        unfocusedBorderColor = Color(0xFF44444A)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = {
                        Text(
                            if (selectedBackend == com.cleanlr.engine.GenerativeAiBackend.CUSTOM_GPU_SERVER) "Bearer Token (Optional)" else "API Key",
                            color = Color(0xFF9A9AA2),
                            fontSize = 11.sp
                        )
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = SpectrumBlue,
                        unfocusedBorderColor = Color(0xFF44444A)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Seamless Poisson Blending", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text("Preserves 100% original pixels outside mask", color = Color(0xFF9A9AA2), fontSize = 10.sp)
                    }
                    Switch(
                        checked = usePoisson,
                        onCheckedChange = { usePoisson = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = SpectrumBlue)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        currentConfig.copy(
                            backend = selectedBackend,
                            apiKey = apiKey,
                            endpointUrl = endpointUrl,
                            modelId = modelId,
                            usePoissonBlending = usePoisson
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = SpectrumBlue)
            ) {
                Text("Save & Connect", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = Color(0xFF9A9AA2))
            }
        }
    )
}

/**
 * Optics Panel matching Reference Screenshot 31
 */
@Composable
private fun OpticsPanel(
    removeChromaticAberration: Boolean,
    onRemoveChromaticAberrationChange: (Boolean) -> Unit,
    enableLensCorrections: Boolean,
    onEnableLensCorrectionsChange: (Boolean) -> Unit,
    distortion: Float = 0f,
    onDistortionChange: (Float) -> Unit = {},
    vignetteAmount: Float = 0f,
    onVignetteAmountChange: (Float) -> Unit = {},
    defringePurpleAmount: Float = 0f,
    onDefringePurpleChange: (Float) -> Unit = {},
    defringeGreenAmount: Float = 0f,
    onDefringeGreenChange: (Float) -> Unit = {},
    lensMake: String = "Auto",
    lensModel: String = "Default Lens Profile",
    onTouchStart: () -> Unit = {},
    onTouchEnd: (String) -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onRemoveChromaticAberrationChange(!removeChromaticAberration) },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_lr_chromatic_aberration),
                contentDescription = null,
                tint = SpectrumIconNormal,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = "Remove Chromatic Aberration",
                color = SpectrumSliderLabel,
                fontSize = 14.sp,
                fontWeight = FontWeight.Normal,
                modifier = Modifier.weight(1f)
            )
            SpectrumToggleSwitch(
                checked = removeChromaticAberration,
                onCheckedChange = onRemoveChromaticAberrationChange
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onEnableLensCorrectionsChange(!enableLensCorrections) },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_lr_lens_profile_correction),
                contentDescription = null,
                tint = SpectrumIconNormal,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Enable Lens Corrections",
                    color = SpectrumSliderLabel,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Normal
                )
                if (enableLensCorrections) {
                    val matchedProfile = com.cleanlr.engine.OpticsProfileDatabase.matchProfile(
                        cameraModel = lensMake,
                        lensMake = lensMake,
                        lensModel = lensModel
                    )
                    Text(
                        text = matchedProfile.displayName,
                        color = SpectrumBlue,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            SpectrumToggleSwitch(
                checked = enableLensCorrections,
                onCheckedChange = onEnableLensCorrectionsChange
            )
        }

        RampedSlider(
            label = "Distortion",
            value = distortion,
            minVal = -100f,
            maxVal = 100f,
            defaultValue = 0f,
            isBipolar = true,
            onValueChangeStart = onTouchStart,
            onValueChange = onDistortionChange,
            onValueChangeEnd = { onTouchEnd("Optics Distortion") }
        )

        RampedSlider(
            label = "Lens Vignette",
            value = vignetteAmount,
            minVal = -100f,
            maxVal = 100f,
            defaultValue = 0f,
            isBipolar = true,
            onValueChangeStart = onTouchStart,
            onValueChange = onVignetteAmountChange,
            onValueChangeEnd = { onTouchEnd("Optics Vignette") }
        )

        RampedSlider(
            label = "Defringe Purple",
            value = defringePurpleAmount,
            minVal = 0f,
            maxVal = 100f,
            defaultValue = 0f,
            isBipolar = false,
            onValueChangeStart = onTouchStart,
            onValueChange = onDefringePurpleChange,
            onValueChangeEnd = { onTouchEnd("Defringe Purple") }
        )

        RampedSlider(
            label = "Defringe Green",
            value = defringeGreenAmount,
            minVal = 0f,
            maxVal = 100f,
            defaultValue = 0f,
            isBipolar = false,
            onValueChangeStart = onTouchStart,
            onValueChange = onDefringeGreenChange,
            onValueChangeEnd = { onTouchEnd("Defringe Green") }
        )
    }
}

@Composable
internal fun PasteMasksConflictDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onMerge: () -> Unit,
    onReplace: () -> Unit
) {
    if (!show) return
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SpectrumSurface,
        title = {
            Text(
                text = "Paste Masks",
                color = SpectrumTextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = "This photo already has masks. Do you want to replace existing masks or merge copied masks?",
                color = SpectrumTextSecondary,
                fontSize = 13.sp
            )
        },
        confirmButton = {
            TextButton(onClick = onMerge) {
                Text("Merge", color = SpectrumBlue, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = SpectrumTextSecondary)
                }
                TextButton(onClick = onReplace) {
                    Text("Replace", color = Color(0xFFFF6B6B), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    )
}

@Composable
internal fun EditorHelpDialog(
    topic: String?,
    versionCount: Int,
    photoExif: PhotoExifInfo?,
    onDismiss: () -> Unit
) {
    if (topic == null) return
    val message = when (topic) {
        "Crop" -> "Drag corner or edge handles to reframe. Slide the protractor wheel for manual straightening, tap Auto for horizon leveling, or switch to Geometry for Upright vertical/horizontal perspective transforms and Guided lines."
        "Profiles" -> "Profiles define the base tone and color rendering before your sliders. Tap any group and profile card to preview; use Compare (Original) to verify against unedited RAW/sRGB tones."
        "Lens Blur" -> "Adjust Blur Amount and Bokeh Boost, pick Subject or Point focus (tap photo in Point mode), refine the focal depth range slab, or brush Focus/Blur areas with Refine and Visualize Depth."
        "Your Profile" -> "Local Non-Destructive Darkroom\nActive Photo: ${photoExif?.fileName ?: "Photo"}\nDimensions: ${photoExif?.width ?: 0} × ${photoExif?.height ?: 0}\nSaved Versions: $versionCount\nAll recipes, masks, and exports stay on-device."
        else -> "Gestures:\n• Tap photo: toggle Clean Screen\n• Long-press photo: Before / After Original\n• Double-tap photo: cycle Fit / 100% / Detail zoom\n• Long-press Undo: open interactive History steps\n• Drag with 2 fingers in Detail: preview Sharpening Mask"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SpectrumSurface,
        title = { Text(topic, color = SpectrumTextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = { Text(message, color = SpectrumTextSecondary, fontSize = 13.sp, lineHeight = 19.sp) },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Got it", color = SpectrumBlue, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}

@Composable
private fun PortraitLoupeCanvasHost(
    viewModel: EditorViewModel,
    bitmap: android.graphics.Bitmap?,
    recipe: EditRecipe,
    altClippingMode: Int,
    isComparingOriginal: Boolean,
    activeTab: EditorToolTab,
    selectedMobileTool: String?,
    isCropActive: Boolean,
    cropSubPage: String,
    isSplitView: Boolean,
    splitPosition: Float,
    isSplitHorizontal: Boolean,
    isInfoOverlayVisible: Boolean,
    photoExif: PhotoExifInfo?,
    aspectRatioGuide: String?,
    isTatActive: Boolean,
    activeTatTargetName: String?,
    activeTool: ActiveTool?,
    brushSize: Float,
    brushFeather: Float,
    removeBrushPoints: List<BrushStrokePoint>,
    removeStrokeBreakIndices: Set<Int>,
    removeToolMode: com.cleanlr.engine.RemoveToolMode,
    isRefineEraseMode: Boolean,
    healCloneSourceNorm: Pair<Float, Float>?,
    isGenAiProcessing: Boolean,
    opticalBlurPack: com.cleanlr.ai.AiVisionPipeline.OpticalBlurPack?,
    blurUi: BlurUiState,
    activeMaskBitmap: android.graphics.Bitmap?,
    maskPreviewBitmaps: Map<String, android.graphics.Bitmap>,
    pointColorVisualize: Boolean,
    isPointColorSampling: Boolean,
    isParametricCurveMode: Boolean,
    selectedCurveChannel: CurveChannel,
    histogramData: com.cleanlr.engine.HistogramData,
    modifier: Modifier = Modifier
) {
    val showGrid by viewModel.showGrid.collectAsState()
    val gridOverlayType by viewModel.gridOverlayType.collectAsState()
    val infoOverlayMode by viewModel.infoOverlayMode.collectAsState()
    val isHistogramVisible by viewModel.isHistogramVisible.collectAsState()
    val isZoomLocked by viewModel.isZoomLocked.collectAsState()

    LoupeCanvas(
        bitmap = bitmap,
        recipe = recipe,
        altClippingMode = altClippingMode,
        isComparingOriginal = isComparingOriginal,
        onComparingOriginalChanged = { viewModel.setComparingOriginal(it) },
        onDoubleTapZoom = { viewModel.toggleZoom100Percent() },
        onUndo = { viewModel.undo() },
        onRedo = { viewModel.redo() },
        onHistogramUpdated = { viewModel.updateHistogram(it) },
        isTatActive = isTatActive,
        tatTargetName = activeTatTargetName,
        onTatSample = { x, y -> viewModel.sampleTatPixel(x, y) },
        onTatDrag = { dy -> viewModel.dragTat(dy) },
        onTatDismiss = { viewModel.toggleTat() },
        activeTool = activeTool,
        onToolDismiss = { viewModel.setActiveTool(null) },
        brushSize = brushSize,
        brushFeather = brushFeather,
        onSingleTap = { viewModel.toggleCleanScreenMode() },
        onTwoFingerLongPress = { viewModel.toggleCanvasMatting() },
        isSplitView = isSplitView,
        splitPosition = splitPosition,
        onSplitPositionChanged = { viewModel.setSplitPosition(it) },
        isSplitHorizontal = isSplitHorizontal,
        onToggleSplitOrientation = { viewModel.toggleSplitOrientation() },
        isInfoOverlayVisible = isInfoOverlayVisible,
        infoOverlayMode = infoOverlayMode,
        onCycleInfoOverlayMode = {
            val modes = InfoOverlayMode.values()
            val next = modes[(modes.indexOf(infoOverlayMode) + 1) % modes.size]
            viewModel.setInfoOverlayMode(next)
        },
        photoExif = photoExif,
        showGrid = showGrid,
        gridOverlayType = gridOverlayType,
        isHistogramVisible = isHistogramVisible,
        onHistogramHudClick = { viewModel.toggleInfoOverlay() },
        isZoomLocked = isZoomLocked,
        aspectRatioGuide = aspectRatioGuide,
        isCropActive = (selectedMobileTool == "Crop" || isCropActive),
        isExpandEnabled = recipe.crop.isExpandEnabled,
        isGuidedUprightActive = (cropSubPage == "Geometry" && recipe.crop.uprightMode == "Guided"),
        isRemoveBrushActive = (selectedMobileTool == "Remove"),
        removeBrushPoints = removeBrushPoints,
        removeStrokeBreakIndices = removeStrokeBreakIndices,
        removeToolMode = removeToolMode,
        isRefineEraseMode = isRefineEraseMode,
        healCloneSourceNorm = healCloneSourceNorm,
        onHealCloneSourceChanged = { nx, ny -> viewModel.setHealCloneSourceNorm(nx, ny) },
        isGenAiProcessing = isGenAiProcessing,
        opticalBlurPack = opticalBlurPack,
        isLensBlurVisualizeDepth = blurUi.isVisualizeDepth,
        activeMaskBitmap = activeMaskBitmap,
        onRemoveBrushPoint = { nx, ny, isNew -> viewModel.addRemoveBrushPoint(nx, ny, isNew) },
        onCropRectChanged = { l, t, r, b -> viewModel.setCropRect(l, t, r, b) },
        onGuidedLineChanged = { id, x1, y1, x2, y2 -> viewModel.updateGuidedLine(id, x1, y1, x2, y2) },
        onTriggerExpandPreview = { viewModel.triggerGenerativeExpandPreview() },
        isCurveActive = (activeTab == EditorToolTab.CURVES),
        isParametricCurveMode = isParametricCurveMode,
        curvePoints = when (if (isParametricCurveMode) CurveChannel.RGB else selectedCurveChannel) {
            CurveChannel.RGB -> recipe.curves.composite
            CurveChannel.RED -> recipe.curves.red
            CurveChannel.GREEN -> recipe.curves.green
            CurveChannel.BLUE -> recipe.curves.blue
        },
        curveChannelColor = if (isParametricCurveMode) Color.White else selectedCurveChannel.color,
        onCurvePointChanged = { updated ->
            val effectiveCh = if (isParametricCurveMode) CurveChannel.RGB else selectedCurveChannel
            val updatedCurves = when (effectiveCh) {
                CurveChannel.RGB -> recipe.curves.copy(composite = updated, pointCurve = updated)
                CurveChannel.RED -> recipe.curves.copy(red = updated)
                CurveChannel.GREEN -> recipe.curves.copy(green = updated)
                CurveChannel.BLUE -> recipe.curves.copy(blue = updated)
            }
            viewModel.updateRecipe("Tone Curve") { it.copy(curves = updatedCurves) }
        },
        onCurveTouchStart = { viewModel.onSliderTouchStart() },
        onCurveTouchEnd = { viewModel.onSliderTouchEnd(it) },
        isDetailTabActive = (activeTab == EditorToolTab.DETAIL),
        onSetAltClippingMode = { viewModel.setAltClippingMode(it) },
        maskPreviewBitmaps = maskPreviewBitmaps,
        isPointColorVisualize = pointColorVisualize,
        isPointColorSampling = isPointColorSampling,
        onPointColorSample = { nx, ny -> viewModel.samplePointColorAt(nx, ny) },
        isBlurPointFocusActive = (activeTab == EditorToolTab.BLUR && recipe.blur.focusMode == "Point"),
        onBlurPointFocusTap = { nx, ny -> viewModel.sampleFocusPointAt(nx, ny) },
        isBlurRefineBrushActive = (activeTab == EditorToolTab.BLUR && blurUi.isRefineActive),
        isBlurRefineFocusBrush = blurUi.isRefineFocus,
        onBlurRefineStroke = { nx, ny ->
            viewModel.applyDepthRefineStroke(
                normX = nx,
                normY = ny,
                radius = blurUi.refineBrushSize,
                feather = blurUi.refineBrushFeather,
                flow = blurUi.refineBrushFlow,
                isFocusBrush = blurUi.isRefineFocus,
                targetDepthOverride = if (blurUi.isRefineFocus) null else blurUi.refineBrushDepth,
                autoMask = blurUi.isRefineAutoMask
            )
        },
        histogramData = histogramData,
        modifier = modifier
    )
}

@Composable
private fun EditorCropPanelHost(
    viewModel: EditorViewModel,
    recipe: EditRecipe,
    cropSubPage: String,
    aspectRatioGuide: String?
) {
    CropAndExpandPanel(
        crop = recipe.crop,
        page = cropSubPage,
        onPageChanged = { viewModel.setCropSubPage(it) },
        onRotate = { viewModel.rotateCrop(it) },
        onFlip = { viewModel.flipCrop(it) },
        onStraighten = { viewModel.setStraightenAngle(it) },
        onAutoStraighten = { viewModel.autoStraighten() },
        aspectRatioGuide = aspectRatioGuide,
        onAspectRatioSelected = { viewModel.applyAspectRatio(it) },
        onToggleAspectLock = { viewModel.toggleAspectLock() },
        onSwapAspectOrientation = { viewModel.swapAspectRatioOrientation() },
        onResetCrop = { viewModel.resetCrop() },
        onResetGeometry = { viewModel.resetGeometryOnly() },
        isExpandEnabled = recipe.crop.isExpandEnabled,
        onExpandToggled = { viewModel.setExpandEnabled(it) },
        onTriggerExpandPreview = { viewModel.triggerGenerativeExpandPreview() },
        constrainCrop = recipe.crop.constrainCrop,
        onConstrainCropToggled = { viewModel.setConstrainCrop(it) },
        uprightMode = recipe.crop.uprightMode,
        onUprightModeSelected = { viewModel.setUprightMode(it) },
        onAddGuidedLine = { viewModel.addGuidedLine() },
        onClearGuidedLines = { viewModel.clearGuidedLines() },
        distortion = recipe.crop.distortion,
        onDistortionChanged = { viewModel.setDistortion(it) },
        vertical = recipe.crop.verticalPerspective,
        onVerticalChanged = { viewModel.setVerticalPerspective(it) },
        horizontal = recipe.crop.horizontalPerspective,
        onHorizontalChanged = { viewModel.setHorizontalPerspective(it) },
        rotate = recipe.crop.geometryRotate,
        onRotateChanged = { viewModel.setGeometryRotate(it) },
        aspect = recipe.crop.geometryAspect,
        onAspectChanged = { viewModel.setGeometryAspect(it) },
        scale = recipe.crop.geometryScale,
        onScaleChanged = { viewModel.setGeometryScale(it) },
        xOffset = recipe.crop.geometryXOffset,
        onXOffsetChanged = { viewModel.setGeometryXOffset(it) },
        yOffset = recipe.crop.geometryYOffset,
        onYOffsetChanged = { viewModel.setGeometryYOffset(it) },
        onTouchStart = { viewModel.onSliderTouchStart() },
        onTouchEnd = { viewModel.onSliderTouchEnd(it) }
    )
}

@Composable
private fun EditorPresetsHost(
    viewModel: EditorViewModel,
    selectedPresetGroup: String,
    allPresets: List<com.cleanlr.preset.Preset>,
    activePreset: com.cleanlr.preset.Preset?,
    presetAmount: Float,
    previewBitmap: android.graphics.Bitmap?,
    onSaveCurrentAsPreset: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val hiddenGroups by viewModel.hiddenPresetGroups.collectAsState()
    val userGroups by viewModel.userPresetGroups.collectAsState()
    val archivePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let { viewModel.importPresetArchiveOrFile(it, context) }
    }
    var saveToGroupTarget by remember { mutableStateOf<String?>(null) }
    var saveToGroupPresetName by remember { mutableStateOf("") }

    PresetsPanel(
        groups = viewModel.presetGroups,
        selectedGroup = selectedPresetGroup,
        onSelectGroup = { viewModel.selectPresetGroup(it) },
        presets = allPresets,
        activePreset = activePreset,
        presetAmount = presetAmount,
        onSelectPreset = { viewModel.applyPreset(it) },
        onAmountChange = { viewModel.adjustPresetAmount(it) },
        onAmountChangeEnd = { viewModel.commitPresetAmount() },
        onResetToOriginal = { viewModel.resetPreset() },
        onSaveCurrentAsPreset = onSaveCurrentAsPreset,
        onImportXmpPreset = { archivePickerLauncher.launch("*/*") },
        previewBitmap = previewBitmap,
        modifier = modifier,
        hiddenGroups = hiddenGroups,
        userGroups = userGroups,
        onCreatePresetGroup = { viewModel.createPresetGroup(it) },
        onRenamePresetGroup = { oldName, newName -> viewModel.renamePresetGroup(oldName, newName) },
        onDeletePresetGroup = { viewModel.deletePresetGroup(it) },
        onTogglePackVisibility = { viewModel.togglePresetPackVisibility(it) },
        onImportArchiveOrFile = { archivePickerLauncher.launch("*/*") },
        onSavePresetToGroup = { groupName ->
            saveToGroupPresetName = ""
            saveToGroupTarget = groupName
        }
    )

    saveToGroupTarget?.let { targetGroup ->
        AlertDialog(
            onDismissRequest = { saveToGroupTarget = null },
            title = {
                Text("Save Preset to \"$targetGroup\"", color = SpectrumTextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            },
            text = {
                OutlinedTextField(
                    value = saveToGroupPresetName,
                    onValueChange = { saveToGroupPresetName = it },
                    placeholder = { Text("Preset name", color = SpectrumTextSecondary) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = SpectrumTextPrimary,
                        unfocusedTextColor = SpectrumTextPrimary,
                        focusedBorderColor = SpectrumBlue,
                        unfocusedBorderColor = SpectrumBorder
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (saveToGroupPresetName.isNotBlank()) {
                            viewModel.saveCustomPreset(saveToGroupPresetName.trim(), targetGroup)
                            saveToGroupTarget = null
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SpectrumBlue)
                ) {
                    Text("Save", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { saveToGroupTarget = null }) {
                    Text("Cancel", color = SpectrumTextSecondary)
                }
            },
            containerColor = SpectrumSurface
        )
    }
}

@Composable
private fun EditorProfilesHost(
    viewModel: EditorViewModel,
    bitmap: android.graphics.Bitmap?,
    recipe: EditRecipe,
    selectedProfileGroup: String,
    onGroupSelected: (String) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val favoriteProfileIds by viewModel.favoriteProfileIds.collectAsState()
    val customProfiles by viewModel.customProfiles.collectAsState()
    val xmpProfileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let { viewModel.importXmpProfile(it, context) }
    }

    AuthenticProfilesPanel(
        sourceBitmap = bitmap,
        selectedGroup = selectedProfileGroup,
        onGroupSelected = onGroupSelected,
        selectedProfile = recipe.profile,
        onProfileSelected = { prof ->
            viewModel.updateRecipe("Profile: $prof") { current ->
                ProfilePreviewEngine.applyProfileLookToRecipe(prof, current, customProfiles)
            }
        },
        favoriteProfileIds = favoriteProfileIds,
        onToggleFavorite = { viewModel.toggleFavoriteProfile(it) },
        customProfiles = customProfiles,
        onImportXmpProfile = { xmpProfileLauncher.launch("*/*") }
    )
}

@Composable
internal fun EditorViewOptionsDialog(
    viewModel: EditorViewModel,
    onDismiss: () -> Unit
) {
    val isInfoOverlayVisible by viewModel.isInfoOverlayVisible.collectAsState()
    val infoOverlayMode by viewModel.infoOverlayMode.collectAsState()
    val showGrid by viewModel.showGrid.collectAsState()
    val gridOverlayType by viewModel.gridOverlayType.collectAsState()
    val isHistogramVisible by viewModel.isHistogramVisible.collectAsState()
    val canvasBackground by viewModel.canvasBackground.collectAsState()
    val showOnlyUsedTools by viewModel.showOnlyUsedTools.collectAsState()
    val isZoomLocked by viewModel.isZoomLocked.collectAsState()
    val isSplitView by viewModel.isSplitView.collectAsState()
    val isSplitHorizontal by viewModel.isSplitHorizontal.collectAsState()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("View Options", color = SpectrumTextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Info Overlay toggle + Mode selector (None, Info 1, Info 2)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Show Info Overlay", color = SpectrumTextPrimary, fontSize = 14.sp)
                    Switch(
                        checked = isInfoOverlayVisible || infoOverlayMode != InfoOverlayMode.NONE,
                        onCheckedChange = { viewModel.toggleInfoOverlay() },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = SpectrumBlue)
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Info Overlay Mode", color = SpectrumTextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    InfoOverlayMode.values().forEach { mode ->
                        val selected = infoOverlayMode == mode
                        Surface(
                            color = if (selected) SpectrumBlue.copy(alpha = 0.22f) else SpectrumElevated,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, if (selected) SpectrumBlue else SpectrumInnerBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.setInfoOverlayMode(mode) }
                        ) {
                            Text(
                                text = mode.displayName,
                                color = if (selected) Color.White else SpectrumTextSecondary,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                HorizontalDivider(color = SpectrumGroupDivider)

                // Independent Permanent Histogram HUD switch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Show Histogram", color = SpectrumTextPrimary, fontSize = 14.sp)
                        Text("Permanent corner HUD on canvas", color = SpectrumTextSecondary, fontSize = 11.sp)
                    }
                    Switch(
                        checked = isHistogramVisible,
                        onCheckedChange = { viewModel.toggleHistogram() },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = SpectrumBlue)
                    )
                }

                HorizontalDivider(color = SpectrumGroupDivider)

                // Grid & Composition Guide switch + 6 GridOverlayType pills
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Grid & Composition Guide", color = SpectrumTextPrimary, fontSize = 14.sp)
                    Switch(
                        checked = showGrid,
                        onCheckedChange = { viewModel.toggleGrid() },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = SpectrumBlue)
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Grid Overlay Type", color = SpectrumTextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    GridOverlayType.values().toList().chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            pair.forEach { gridType ->
                                val selected = gridOverlayType == gridType
                                Surface(
                                    color = if (selected) SpectrumBlue.copy(alpha = 0.24f) else SpectrumElevated,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, if (selected) SpectrumBlue else SpectrumInnerBorder),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            viewModel.setGridOverlayType(gridType)
                                            if (!showGrid) viewModel.toggleGrid()
                                        }
                                ) {
                                    Text(
                                        text = gridType.displayName,
                                        color = if (selected) Color.White else SpectrumTextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                                    )
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }

                HorizontalDivider(color = SpectrumGroupDivider)

                // Canvas Background color swatches
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Canvas Background", color = SpectrumTextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CanvasBackground.values().forEach { bg ->
                            val selected = canvasBackground == bg
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { viewModel.setCanvasBackground(bg) }
                                    .padding(vertical = 4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(bg.color)
                                        .border(
                                            width = if (selected) 2.dp else 1.dp,
                                            color = if (selected) SpectrumBlue else Color(0xFF666666),
                                            shape = CircleShape
                                        )
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = bg.label,
                                    color = if (selected) Color.White else SpectrumTextSecondary,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = SpectrumGroupDivider)

                // Show Only Used Tools
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Show Only Used Tools", color = SpectrumTextPrimary, fontSize = 14.sp)
                    Switch(
                        checked = showOnlyUsedTools,
                        onCheckedChange = { viewModel.toggleShowOnlyUsedTools() },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = SpectrumBlue)
                    )
                }

                // Lock 100% Zoom
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Lock 100% Zoom", color = SpectrumTextPrimary, fontSize = 14.sp)
                    Switch(
                        checked = isZoomLocked,
                        onCheckedChange = { viewModel.toggleZoomLock() },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = SpectrumBlue)
                    )
                }

                // Split Screen Before/After + Orientation
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Split Screen Before/After", color = SpectrumTextPrimary, fontSize = 14.sp)
                    Switch(
                        checked = isSplitView,
                        onCheckedChange = { viewModel.toggleSplitView() },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = SpectrumBlue)
                    )
                }
                if (isSplitView) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.toggleSplitOrientation() }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Split Orientation", color = SpectrumTextPrimary, fontSize = 14.sp)
                        Text(
                            text = if (isSplitHorizontal) "Horizontal" else "Vertical",
                            color = SpectrumBlue,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                HorizontalDivider(color = SpectrumGroupDivider)

                OutlinedButton(
                    onClick = { viewModel.resetViewOptions() },
                    border = BorderStroke(1.dp, SpectrumInnerBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Reset View Options", color = SpectrumTextPrimary, fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", color = SpectrumBlue, fontWeight = FontWeight.SemiBold)
            }
        },
        containerColor = SpectrumSurface
    )
}

@Composable
internal fun CustomAspectRatioDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var widthInput by remember { mutableStateOf("2.39") }
    var heightInput by remember { mutableStateOf("1") }
    val wVal = widthInput.trim().toFloatOrNull()
    val hVal = heightInput.trim().toFloatOrNull()
    val isValid = wVal != null && hVal != null && wVal > 0f && hVal > 0f

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("Custom Aspect Ratio", color = SpectrumTextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Enter Width : Height (e.g. 2.39:1 or 16:10)", color = SpectrumTextSecondary, fontSize = 12.sp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = widthInput,
                        onValueChange = { widthInput = it },
                        label = { Text("Width", fontSize = 11.sp) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = SpectrumTextPrimary,
                            unfocusedTextColor = SpectrumTextPrimary,
                            focusedBorderColor = SpectrumBlue,
                            unfocusedBorderColor = SpectrumBorder
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    Text(":", color = SpectrumTextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = heightInput,
                        onValueChange = { heightInput = it },
                        label = { Text("Height", fontSize = 11.sp) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = SpectrumTextPrimary,
                            unfocusedTextColor = SpectrumTextPrimary,
                            focusedBorderColor = SpectrumBlue,
                            unfocusedBorderColor = SpectrumBorder
                        ),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("2.39" to "1", "16" to "10", "21" to "9", "2" to "1").forEach { (w, h) ->
                        Surface(
                            color = SpectrumElevated,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, SpectrumInnerBorder),
                            modifier = Modifier.clickable {
                                widthInput = w
                                heightInput = h
                            }
                        ) {
                            Text(
                                text = "$w:$h",
                                color = SpectrumTextPrimary,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isValid) {
                        onConfirm("${widthInput.trim()}:${heightInput.trim()}")
                    }
                },
                enabled = isValid,
                colors = ButtonDefaults.buttonColors(containerColor = SpectrumBlue)
            ) {
                Text("Apply", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = SpectrumTextSecondary)
            }
        },
        containerColor = SpectrumSurface
    )
}

@Composable
internal fun WhiteBalancePresetHeaderRow(
    temperature: Float,
    tint: Float,
    onSelectPreset: (String, Float, Float) -> Unit,
    onEyedropperNeutral: () -> Unit
) {
    val view = LocalView.current
    var showWbMenu by remember { mutableStateOf(false) }
    val currentWbPreset = remember(temperature, tint) {
        when {
            abs(temperature - 5500f) < 50f && abs(tint - 0f) < 2f -> "As Shot"
            abs(temperature - 5500f) < 50f && abs(tint - 2f) < 2f -> "Auto"
            abs(temperature - 5500f) < 50f && abs(tint - 10f) < 2f -> "Daylight"
            abs(temperature - 6500f) < 50f && abs(tint - 10f) < 2f -> "Cloudy"
            abs(temperature - 7500f) < 50f && abs(tint - 10f) < 2f -> "Shade"
            abs(temperature - 3200f) < 50f && abs(tint - 0f) < 2f -> "Tungsten"
            abs(temperature - 4000f) < 50f && abs(tint - (-10f)) < 2f -> "Fluorescent"
            abs(temperature - 6000f) < 50f && abs(tint - 0f) < 2f -> "Flash"
            else -> "Custom"
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "White balance",
            color = SpectrumSliderLabel,
            fontSize = 14.sp,
            fontWeight = FontWeight.Normal
        )

        Box {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { showWbMenu = true }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = currentWbPreset,
                    color = SpectrumSliderLabel,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Normal
                )
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_lr_chevron_down),
                    contentDescription = "Select White Balance Preset",
                    tint = SpectrumSliderLabel,
                    modifier = Modifier.size(14.dp)
                )
            }

            DropdownMenu(
                expanded = showWbMenu,
                onDismissRequest = { showWbMenu = false },
                modifier = Modifier.background(SpectrumElevated)
            ) {
                listOf(
                    Triple("As Shot", 5500f, 0f),
                    Triple("Auto", 5500f, 2f),
                    Triple("Daylight", 5500f, 10f),
                    Triple("Cloudy", 6500f, 10f),
                    Triple("Shade", 7500f, 10f),
                    Triple("Tungsten", 3200f, 0f),
                    Triple("Fluorescent", 4000f, -10f),
                    Triple("Flash", 6000f, 0f),
                    Triple("Custom", temperature, tint)
                ).forEach { (label, targetTemp, targetTint) ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = label,
                                color = if (label == currentWbPreset) SpectrumBlue else Color.White,
                                fontWeight = if (label == currentWbPreset) FontWeight.SemiBold else FontWeight.Normal
                            )
                        },
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            showWbMenu = false
                            onSelectPreset(label, targetTemp, targetTint)
                        }
                    )
                }
            }
        }

        IconButton(
            onClick = {
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onEyedropperNeutral()
            },
            modifier = Modifier.size(32.dp)
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_lr_wb_eyedropper),
                contentDescription = "White Balance Eyedropper",
                tint = Color.White,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
