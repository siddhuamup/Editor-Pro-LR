package com.cleanlr.ui.editor.state

import android.content.SharedPreferences
import com.cleanlr.catalog.MediaAsset
import com.cleanlr.engine.HistogramData
import com.cleanlr.model.GridOverlayType
import com.cleanlr.model.InfoOverlayMode
import com.cleanlr.ui.editor.ActiveTool
import com.cleanlr.ui.editor.ColorLabel
import com.cleanlr.ui.editor.EditorToolTab
import com.cleanlr.ui.editor.FlagState
import com.cleanlr.ui.editor.MaskOverlayColor
import com.cleanlr.ui.editor.PhotoExifInfo
import com.cleanlr.ui.editor.ViewMode
import com.cleanlr.ui.theme.CanvasBackground
import com.cleanlr.ui.theme.PanelSnapState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Modular State Holder for Editor Viewport, Chrome, Overlays, Filmstrip, Rating/Flags, and Brush/Mask UI chrome.
 */
class EditorViewportChromeStateHolder(private val editorPrefs: SharedPreferences) {
    internal val _transientToast = MutableStateFlow<String?>(null)
    val transientToast: StateFlow<String?> = _transientToast.asStateFlow()

    internal val _photoExif = MutableStateFlow<PhotoExifInfo?>(null)
    val photoExif: StateFlow<PhotoExifInfo?> = _photoExif.asStateFlow()

    internal val _splitPosition = MutableStateFlow(0.5f)
    val splitPosition: StateFlow<Float> = _splitPosition.asStateFlow()

    internal val _isSplitHorizontal = MutableStateFlow(false)
    val isSplitHorizontal: StateFlow<Boolean> = _isSplitHorizontal.asStateFlow()

    internal val _showGrid = MutableStateFlow(false)
    val showGrid: StateFlow<Boolean> = _showGrid.asStateFlow()

    internal val _gridOverlayType = MutableStateFlow(GridOverlayType.RULE_OF_THIRDS)
    val gridOverlayType: StateFlow<GridOverlayType> = _gridOverlayType.asStateFlow()

    internal val _isHistogramVisible = MutableStateFlow(false)
    val isHistogramVisible: StateFlow<Boolean> = _isHistogramVisible.asStateFlow()

    internal val _showOnlyUsedTools = MutableStateFlow(false)
    val showOnlyUsedTools: StateFlow<Boolean> = _showOnlyUsedTools.asStateFlow()

    internal val _doubleTapZoomMode = MutableStateFlow(
        editorPrefs.getString("double_tap_zoom_mode", "100%") ?: "100%"
    )
    val doubleTapZoomMode: StateFlow<String> = _doubleTapZoomMode.asStateFlow()

    fun refreshLibraryPrefs() {
        _doubleTapZoomMode.value = editorPrefs.getString("double_tap_zoom_mode", "100%") ?: "100%"
    }

    internal val _aspectRatioGuide = MutableStateFlow<String?>(null)
    val aspectRatioGuide: StateFlow<String?> = _aspectRatioGuide.asStateFlow()

    internal val _isZoomLocked = MutableStateFlow(false)
    val isZoomLocked: StateFlow<Boolean> = _isZoomLocked.asStateFlow()

    internal val _histogramData = MutableStateFlow(HistogramData())
    val histogramData: StateFlow<HistogramData> = _histogramData.asStateFlow()

    internal val _altClippingMode = MutableStateFlow(0)
    val altClippingMode: StateFlow<Int> = _altClippingMode.asStateFlow()

    internal val _isComparingOriginal = MutableStateFlow(false)
    val isComparingOriginal: StateFlow<Boolean> = _isComparingOriginal.asStateFlow()

    internal val _activeTab = MutableStateFlow(EditorToolTab.LIGHT)
    val activeTab: StateFlow<EditorToolTab> = _activeTab.asStateFlow()

    internal val _isSplitView = MutableStateFlow(false)
    val isSplitView: StateFlow<Boolean> = _isSplitView.asStateFlow()

    internal val _isCleanScreenMode = MutableStateFlow(false)
    val isCleanScreenMode: StateFlow<Boolean> = _isCleanScreenMode.asStateFlow()

    internal val _canvasBackground = MutableStateFlow(CanvasBackground.PURE_BLACK)
    val canvasBackground: StateFlow<CanvasBackground> = _canvasBackground.asStateFlow()

    internal val _isCanvasMattingActive = MutableStateFlow(false)
    val isCanvasMattingActive: StateFlow<Boolean> = _isCanvasMattingActive.asStateFlow()

    internal val _canvasMattingWidthDp = MutableStateFlow(16)
    val canvasMattingWidthDp: StateFlow<Int> = _canvasMattingWidthDp.asStateFlow()

    internal val _panelSnapState = MutableStateFlow(PanelSnapState.COMPACT)
    val panelSnapState: StateFlow<PanelSnapState> = _panelSnapState.asStateFlow()

    internal val _isSliderDragging = MutableStateFlow(false)
    val isSliderDragging: StateFlow<Boolean> = _isSliderDragging.asStateFlow()

    internal val _bypassedTabs = MutableStateFlow<Set<EditorToolTab>>(emptySet())
    val bypassedTabs: StateFlow<Set<EditorToolTab>> = _bypassedTabs.asStateFlow()

    internal val _isColorWbExpanded = MutableStateFlow(true)
    val isColorWbExpanded: StateFlow<Boolean> = _isColorWbExpanded.asStateFlow()

    internal val _isColorVibranceExpanded = MutableStateFlow(true)
    val isColorVibranceExpanded: StateFlow<Boolean> = _isColorVibranceExpanded.asStateFlow()

    internal val _isColorMixerExpanded = MutableStateFlow(false)
    val isColorMixerExpanded: StateFlow<Boolean> = _isColorMixerExpanded.asStateFlow()

    internal val _isColorGradingExpanded = MutableStateFlow(false)
    val isColorGradingExpanded: StateFlow<Boolean> = _isColorGradingExpanded.asStateFlow()

    internal val _isFullScreen = MutableStateFlow(false)
    val isFullScreen: StateFlow<Boolean> = _isFullScreen.asStateFlow()

    internal val _isZoom100Percent = MutableStateFlow(false)
    val isZoom100Percent: StateFlow<Boolean> = _isZoom100Percent.asStateFlow()

    internal val _isInfoOverlayVisible = MutableStateFlow(false)
    val isInfoOverlayVisible: StateFlow<Boolean> = _isInfoOverlayVisible.asStateFlow()

    internal val _infoOverlayMode = MutableStateFlow(InfoOverlayMode.NONE)
    val infoOverlayMode: StateFlow<InfoOverlayMode> = _infoOverlayMode.asStateFlow()

    internal val _starRating = MutableStateFlow(0)
    val starRating: StateFlow<Int> = _starRating.asStateFlow()

    internal val _flagState = MutableStateFlow(FlagState.NONE)
    val flagState: StateFlow<FlagState> = _flagState.asStateFlow()

    internal val _colorLabel = MutableStateFlow(ColorLabel.NONE)
    val colorLabel: StateFlow<ColorLabel> = _colorLabel.asStateFlow()

    internal val _showFilmstrip = MutableStateFlow(editorPrefs.getBoolean("editor_show_filmstrip", false))
    val showFilmstrip: StateFlow<Boolean> = _showFilmstrip.asStateFlow()

    internal val _filmstripAssets = MutableStateFlow<List<MediaAsset>>(emptyList())
    val filmstripAssets: StateFlow<List<MediaAsset>> = _filmstripAssets.asStateFlow()

    internal val _isFilmstripLoading = MutableStateFlow(false)
    val isFilmstripLoading: StateFlow<Boolean> = _isFilmstripLoading.asStateFlow()

    internal val _showReviewBar = MutableStateFlow(editorPrefs.getBoolean("editor_show_review_bar", false))
    val showReviewBar: StateFlow<Boolean> = _showReviewBar.asStateFlow()

    internal val _viewMode = MutableStateFlow(ViewMode.LOUPE)
    val viewMode: StateFlow<ViewMode> = _viewMode.asStateFlow()

    internal val _isCropActive = MutableStateFlow(false)
    val isCropActive: StateFlow<Boolean> = _isCropActive.asStateFlow()

    internal val _activeTool = MutableStateFlow<ActiveTool?>(null)
    val activeTool: StateFlow<ActiveTool?> = _activeTool.asStateFlow()

    internal val _isMaskOverlayVisible = MutableStateFlow(true)
    val isMaskOverlayVisible: StateFlow<Boolean> = _isMaskOverlayVisible.asStateFlow()

    internal val _maskOverlayColor = MutableStateFlow(MaskOverlayColor.RED)
    val maskOverlayColor: StateFlow<MaskOverlayColor> = _maskOverlayColor.asStateFlow()

    internal val _brushSize = MutableStateFlow(10.0f)
    val brushSize: StateFlow<Float> = _brushSize.asStateFlow()

    internal val _brushFeather = MutableStateFlow(50.0f)
    val brushFeather: StateFlow<Float> = _brushFeather.asStateFlow()
}
