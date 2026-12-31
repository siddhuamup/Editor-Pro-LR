package com.cleanlr.ui.editor

import android.app.Application
import android.content.Context
import android.graphics.*
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.cleanlr.engine.HistogramData
import com.cleanlr.export.ExportImageWorker
import com.cleanlr.history.HistoryManager
import com.cleanlr.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.cleanlr.export.BatchExportItem
import com.cleanlr.export.BatchExportManager
import com.cleanlr.export.BatchExportProgress

import com.cleanlr.preset.Preset
import com.cleanlr.preset.PresetManager
import com.cleanlr.storage.DebouncedAutoSaver
import com.cleanlr.storage.LocalDocumentStore
import com.cleanlr.version.NamedVersion
import com.cleanlr.version.VersionManager

enum class EditorToolTab(val title: String) {
    CROP("Crop"),
    LIGHT("Light"),
    COLOR("Color"),
    BLUR("Blur"),
    EFFECTS("Effects"),
    DETAIL("Detail"),
    OPTICS("Optics"),
    PROFILES("Profiles"),
    CURVES("Curves"),
    PRESETS("Presets"),
    VERSIONS("Versions"),
    MASKS("Masks"),
    ACTIONS("Actions"),
    REMOVE("Remove")
}

enum class FlagState { NONE, PICK, REJECT }
enum class ViewMode { LOUPE, GRID }
enum class ActiveTool { BRUSH, LINEAR_GRADIENT, RADIAL_GRADIENT }
enum class MaskOverlayColor(val hexArgb: Long, val label: String) {
    RED(0x80E02B2BL, "Ruby Red"),
    GREEN(0x802BE040L, "Emerald Green"),
    BLUE(0x802B70E0L, "Cobalt Blue"),
    WHITE(0x80FFFFFFL, "White")
}

/**
 * Per-photo Lightroom Color Label tag persisted in catalog metadata.
 */
enum class ColorLabel(val displayName: String, val argbHex: Long) {
    NONE("None", 0xFF6E6E74L),
    RED("Red", 0xFFE53935L),
    YELLOW("Yellow", 0xFFFBC02DL),
    GREEN("Green", 0xFF43A047L),
    BLUE("Blue", 0xFF1E88E5L),
    PURPLE("Purple", 0xFF8E24AAL)
}

/**
 * Tip 98: Photo EXIF Information for Info Overlay HUD
 */
data class PhotoExifInfo(
    val fileName: String = "Photo",
    val width: Int = 0,
    val height: Int = 0,
    val megaPixels: String = "",
    val cameraModel: String = "",
    val lensModel: String = "",
    val iso: String = "",
    val focalLength: String = "",
    val aperture: String = "",
    val shutterSpeed: String = "",
    val isP3Gamut: Boolean = false,
    val hasGainMap: Boolean = false
)

class EditorViewModel(application: Application) : AndroidViewModel(application), com.cleanlr.ui.shortcuts.EditorShortcutsDispatcher {

    val historyManager = HistoryManager(EditRecipe())

    private val versionManager = VersionManager(EditRecipe())
    val versions: StateFlow<List<NamedVersion>> = versionManager.versions

    private val documentStore = LocalDocumentStore(application.applicationContext)
    private val autoSaver = DebouncedAutoSaver(documentStore, viewModelScope, 300L)
    private val editorPrefs =
        application.applicationContext.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE)
    private val prefsJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    // Modular State Holders (delegated below for 100% UI & unit-test API compatibility)
    val viewportChromeState = com.cleanlr.ui.editor.state.EditorViewportChromeStateHolder(editorPrefs)
    val presetProfileState = com.cleanlr.ui.editor.state.EditorPresetProfileStateHolder(editorPrefs, prefsJson)
    val removeAiState = com.cleanlr.ui.editor.state.EditorRemoveAiStateHolder(application.applicationContext)
    val exportState = com.cleanlr.ui.editor.state.EditorExportStateHolder()

    private val _transientToast get() = viewportChromeState._transientToast
    val transientToast: StateFlow<String?> get() = viewportChromeState.transientToast
    private var transientToastJob: kotlinx.coroutines.Job? = null

    fun showTransientToast(msg: String) {
        transientToastJob?.cancel()
        _transientToast.value = msg
        transientToastJob = viewModelScope.launch {
            kotlinx.coroutines.delay(2500)
            if (_transientToast.value == msg) {
                _transientToast.value = null
            }
        }
    }

    fun clearTransientToast() {
        transientToastJob?.cancel()
        transientToastJob = null
        _transientToast.value = null
    }

    // Delegated Preset, Profile & Film 3D LUT State
    private val _userPresetGroups get() = presetProfileState._userPresetGroups
    val userPresetGroups: StateFlow<List<String>> get() = presetProfileState.userPresetGroups
    private val _hiddenPresetGroups get() = presetProfileState._hiddenPresetGroups
    val hiddenPresetGroups: StateFlow<Set<String>> get() = presetProfileState.hiddenPresetGroups
    val presetGroups: List<String> get() = presetProfileState.presetGroups
    private val _selectedPresetGroup get() = presetProfileState._selectedPresetGroup
    val selectedPresetGroup: StateFlow<String> get() = presetProfileState.selectedPresetGroup
    private val _customPresets get() = presetProfileState._customPresets
    val customPresets: StateFlow<List<Preset>> get() = presetProfileState.customPresets
    private val _allPresets get() = presetProfileState._allPresets
    val allPresets: StateFlow<List<Preset>> get() = presetProfileState.allPresets
    private val _favoriteProfileIds get() = presetProfileState._favoriteProfileIds
    val favoriteProfileIds: StateFlow<Set<String>> get() = presetProfileState.favoriteProfileIds
    private val _customProfiles get() = presetProfileState._customProfiles
    val customProfiles: StateFlow<List<com.cleanlr.profile.ProfileItem>> get() = presetProfileState.customProfiles
    private val _activePreset get() = presetProfileState._activePreset
    val activePreset: StateFlow<Preset?> get() = presetProfileState.activePreset
    private val _presetAmount get() = presetProfileState._presetAmount
    val presetAmount: StateFlow<Float> get() = presetProfileState.presetAmount
    private val _activeFilm3dLut get() = presetProfileState._activeFilm3dLut
    val activeFilm3dLut: StateFlow<com.cleanlr.engine.stage.Film3dLut> get() = presetProfileState.activeFilm3dLut
    private val _film3dLutIntensity get() = presetProfileState._film3dLutIntensity
    val film3dLutIntensity: StateFlow<Float> get() = presetProfileState.film3dLutIntensity

    private var recipeBeforePreset: EditRecipe? = null

    private val _recipe = MutableStateFlow(EditRecipe())
    val recipe: StateFlow<EditRecipe> = _recipe.asStateFlow()

    private val _bitmap = MutableStateFlow<Bitmap?>(null)
    val bitmap: StateFlow<Bitmap?> = _bitmap.asStateFlow()

    private val _sourceUri = MutableStateFlow<Uri?>(null)
    val sourceUri: StateFlow<Uri?> = _sourceUri.asStateFlow()

    fun currentPhotoKey(): String = getRecipeKey(_sourceUri?.value)

    fun getRecipeKey(uri: Uri?): String {
        if (uri == null) return "current_photo"
        val uriStr = uri.toString()
        return try {
            val md = java.security.MessageDigest.getInstance("MD5")
            val bytes = md.digest(uriStr.toByteArray())
            "photo_" + bytes.joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            "photo_" + uriStr.hashCode().toUInt().toString(16)
        }
    }

    init {
        com.cleanlr.preset.MinedPresetLibrary.init(application.applicationContext)
        presetProfileState.loadPersistedMetadata()
        val initialKey = currentPhotoKey()
        val saved = documentStore.loadRecipe(initialKey) ?: documentStore.loadRecipe("current_photo")
        if (saved != null) {
            _recipe.value = saved
        }
    }

    private fun persistUserPresetGroups() = presetProfileState.persistUserPresetGroups()
    private fun persistHiddenPresetGroups() = presetProfileState.persistHiddenPresetGroups()
    private fun persistCustomPresets() = presetProfileState.persistCustomPresets()
    private fun persistFavoriteProfiles() = presetProfileState.persistFavoriteProfiles()
    private fun persistCustomProfiles() = presetProfileState.persistCustomProfiles()

    // Delegated Viewport, Overlay, Filmstrip & Chrome State
    private val _photoExif get() = viewportChromeState._photoExif
    val photoExif: StateFlow<PhotoExifInfo?> get() = viewportChromeState.photoExif
    private val _splitPosition get() = viewportChromeState._splitPosition
    val splitPosition: StateFlow<Float> get() = viewportChromeState.splitPosition
    private val _isSplitHorizontal get() = viewportChromeState._isSplitHorizontal
    val isSplitHorizontal: StateFlow<Boolean> get() = viewportChromeState.isSplitHorizontal
    private val _showGrid get() = viewportChromeState._showGrid
    val showGrid: StateFlow<Boolean> get() = viewportChromeState.showGrid
    private val _gridOverlayType get() = viewportChromeState._gridOverlayType
    val gridOverlayType: StateFlow<GridOverlayType> get() = viewportChromeState.gridOverlayType
    private val _isHistogramVisible get() = viewportChromeState._isHistogramVisible
    val isHistogramVisible: StateFlow<Boolean> get() = viewportChromeState.isHistogramVisible
    private val _showOnlyUsedTools get() = viewportChromeState._showOnlyUsedTools
    val showOnlyUsedTools: StateFlow<Boolean> get() = viewportChromeState.showOnlyUsedTools
    private val _doubleTapZoomMode get() = viewportChromeState._doubleTapZoomMode
    val doubleTapZoomMode: StateFlow<String> get() = viewportChromeState.doubleTapZoomMode
    fun refreshLibraryPrefs() = viewportChromeState.refreshLibraryPrefs()
    private val _aspectRatioGuide get() = viewportChromeState._aspectRatioGuide
    val aspectRatioGuide: StateFlow<String?> get() = viewportChromeState.aspectRatioGuide
    private val _isZoomLocked get() = viewportChromeState._isZoomLocked
    val isZoomLocked: StateFlow<Boolean> get() = viewportChromeState.isZoomLocked
    private val _histogramData get() = viewportChromeState._histogramData
    val histogramData: StateFlow<HistogramData> get() = viewportChromeState.histogramData
    private val _altClippingMode get() = viewportChromeState._altClippingMode
    val altClippingMode: StateFlow<Int> get() = viewportChromeState.altClippingMode
    private val _isComparingOriginal get() = viewportChromeState._isComparingOriginal
    val isComparingOriginal: StateFlow<Boolean> get() = viewportChromeState.isComparingOriginal
    private val _activeTab get() = viewportChromeState._activeTab
    val activeTab: StateFlow<EditorToolTab> get() = viewportChromeState.activeTab
    private val _isSplitView get() = viewportChromeState._isSplitView
    val isSplitView: StateFlow<Boolean> get() = viewportChromeState.isSplitView
    private val _isCleanScreenMode get() = viewportChromeState._isCleanScreenMode
    val isCleanScreenMode: StateFlow<Boolean> get() = viewportChromeState.isCleanScreenMode
    private val _canvasBackground get() = viewportChromeState._canvasBackground
    val canvasBackground: StateFlow<com.cleanlr.ui.theme.CanvasBackground> get() = viewportChromeState.canvasBackground
    private val _isCanvasMattingActive get() = viewportChromeState._isCanvasMattingActive
    val isCanvasMattingActive: StateFlow<Boolean> get() = viewportChromeState.isCanvasMattingActive
    private val _canvasMattingWidthDp get() = viewportChromeState._canvasMattingWidthDp
    val canvasMattingWidthDp: StateFlow<Int> get() = viewportChromeState.canvasMattingWidthDp
    private val _panelSnapState get() = viewportChromeState._panelSnapState
    val panelSnapState: StateFlow<com.cleanlr.ui.theme.PanelSnapState> get() = viewportChromeState.panelSnapState
    private val _isSliderDragging get() = viewportChromeState._isSliderDragging
    val isSliderDragging: StateFlow<Boolean> get() = viewportChromeState.isSliderDragging
    private val _bypassedTabs get() = viewportChromeState._bypassedTabs
    val bypassedTabs: StateFlow<Set<EditorToolTab>> get() = viewportChromeState.bypassedTabs
    private val _isColorWbExpanded get() = viewportChromeState._isColorWbExpanded
    val isColorWbExpanded: StateFlow<Boolean> get() = viewportChromeState.isColorWbExpanded
    private val _isColorVibranceExpanded get() = viewportChromeState._isColorVibranceExpanded
    val isColorVibranceExpanded: StateFlow<Boolean> get() = viewportChromeState.isColorVibranceExpanded
    private val _isColorMixerExpanded get() = viewportChromeState._isColorMixerExpanded
    val isColorMixerExpanded: StateFlow<Boolean> get() = viewportChromeState.isColorMixerExpanded
    private val _isColorGradingExpanded get() = viewportChromeState._isColorGradingExpanded
    val isColorGradingExpanded: StateFlow<Boolean> get() = viewportChromeState.isColorGradingExpanded
    private val _isFullScreen get() = viewportChromeState._isFullScreen
    val isFullScreen: StateFlow<Boolean> get() = viewportChromeState.isFullScreen
    private val _isZoom100Percent get() = viewportChromeState._isZoom100Percent
    val isZoom100Percent: StateFlow<Boolean> get() = viewportChromeState.isZoom100Percent
    private val _isInfoOverlayVisible get() = viewportChromeState._isInfoOverlayVisible
    val isInfoOverlayVisible: StateFlow<Boolean> get() = viewportChromeState.isInfoOverlayVisible
    private val _infoOverlayMode get() = viewportChromeState._infoOverlayMode
    val infoOverlayMode: StateFlow<InfoOverlayMode> get() = viewportChromeState.infoOverlayMode
    private var lastActiveInfoMode: InfoOverlayMode = InfoOverlayMode.INFO_1
    private val _starRating get() = viewportChromeState._starRating
    val starRating: StateFlow<Int> get() = viewportChromeState.starRating
    private val _flagState get() = viewportChromeState._flagState
    val flagState: StateFlow<FlagState> get() = viewportChromeState.flagState
    private val _colorLabel get() = viewportChromeState._colorLabel
    val colorLabel: StateFlow<ColorLabel> get() = viewportChromeState.colorLabel
    private val _showFilmstrip get() = viewportChromeState._showFilmstrip
    val showFilmstrip: StateFlow<Boolean> get() = viewportChromeState.showFilmstrip
    private val _filmstripAssets get() = viewportChromeState._filmstripAssets
    val filmstripAssets: StateFlow<List<com.cleanlr.catalog.MediaAsset>> get() = viewportChromeState.filmstripAssets
    private val _isFilmstripLoading get() = viewportChromeState._isFilmstripLoading
    val isFilmstripLoading: StateFlow<Boolean> get() = viewportChromeState.isFilmstripLoading
    private val _showReviewBar get() = viewportChromeState._showReviewBar
    val showReviewBar: StateFlow<Boolean> get() = viewportChromeState.showReviewBar
    private val _viewMode get() = viewportChromeState._viewMode
    val viewMode: StateFlow<ViewMode> get() = viewportChromeState.viewMode
    private val _isCropActive get() = viewportChromeState._isCropActive
    val isCropActive: StateFlow<Boolean> get() = viewportChromeState.isCropActive
    private val _activeTool get() = viewportChromeState._activeTool
    val activeTool: StateFlow<ActiveTool?> get() = viewportChromeState.activeTool
    private val _isMaskOverlayVisible get() = viewportChromeState._isMaskOverlayVisible
    val isMaskOverlayVisible: StateFlow<Boolean> get() = viewportChromeState.isMaskOverlayVisible
    private val _maskOverlayColor get() = viewportChromeState._maskOverlayColor
    val maskOverlayColor: StateFlow<MaskOverlayColor> get() = viewportChromeState.maskOverlayColor
    private val _brushSize get() = viewportChromeState._brushSize
    val brushSize: StateFlow<Float> get() = viewportChromeState.brushSize
    private val _brushFeather get() = viewportChromeState._brushFeather
    val brushFeather: StateFlow<Float> get() = viewportChromeState.brushFeather

    // Delegated Export, Batch & TAT State
    private val _exportStatus get() = exportState._exportStatus
    val exportStatus: StateFlow<String?> get() = exportState.exportStatus
    private val _lastExportedUri get() = exportState._lastExportedUri
    val lastExportedUri: StateFlow<android.net.Uri?> get() = exportState.lastExportedUri
    private val _lastExportedFormat get() = exportState._lastExportedFormat
    val lastExportedFormat: StateFlow<com.cleanlr.export.ExportFormat> get() = exportState.lastExportedFormat
    private val _activeBatchProgress get() = exportState._activeBatchProgress
    val activeBatchProgress: StateFlow<BatchExportProgress?> get() = exportState.activeBatchProgress
    private val _isBatchExportDialogVisible get() = exportState._isBatchExportDialogVisible
    val isBatchExportDialogVisible: StateFlow<Boolean> get() = exportState.isBatchExportDialogVisible
    private var currentBatchId: String? = null
    private val _isTatActive get() = exportState._isTatActive
    val isTatActive: StateFlow<Boolean> get() = exportState.isTatActive
    private val _tatMode get() = exportState._tatMode
    val tatMode: StateFlow<com.cleanlr.engine.TatTargetMode> get() = exportState.tatMode
    private val _activeTatWeights get() = exportState._activeTatWeights
    val activeTatWeights: StateFlow<com.cleanlr.engine.TatChannelWeights?> get() = exportState.activeTatWeights
    private val _activeTatTargetName get() = exportState._activeTatTargetName
    val activeTatTargetName: StateFlow<String?> get() = exportState.activeTatTargetName
    private val _clipboardRecipe get() = exportState._clipboardRecipe
    val clipboardRecipe: StateFlow<EditRecipe?> get() = exportState.clipboardRecipe

    // Delegated Generative Remove, Optical Blur & Sampler State
    private val _genAiConfig get() = removeAiState._genAiConfig
    val genAiConfig: StateFlow<com.cleanlr.engine.GenerativeAiConfig> get() = removeAiState.genAiConfig
    private val _isGenAiProcessing get() = removeAiState._isGenAiProcessing
    val isGenAiProcessing: StateFlow<Boolean> get() = removeAiState.isGenAiProcessing
    private val _isLensBlurDetecting get() = removeAiState._isLensBlurDetecting
    val isLensBlurDetecting: StateFlow<Boolean> get() = removeAiState.isLensBlurDetecting
    private var lensBlurDepthJob: kotlinx.coroutines.Job? = null
    // Monotonic token incremented on every photo switch to discard stale async mask/depth/decode emissions
    private val photoGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private val _showGenAiSettingsDialog get() = removeAiState._showGenAiSettingsDialog
    val showGenAiSettingsDialog: StateFlow<Boolean> get() = removeAiState.showGenAiSettingsDialog
    private val _removeBrushPoints get() = removeAiState._removeBrushPoints
    val removeBrushPoints: StateFlow<List<BrushStrokePoint>> get() = removeAiState.removeBrushPoints
    private val _removeStrokeBreakIndices get() = removeAiState._removeStrokeBreakIndices
    val removeStrokeBreakIndices: StateFlow<Set<Int>> get() = removeAiState.removeStrokeBreakIndices
    private val _useGenerativeAiRemove get() = removeAiState._useGenerativeAiRemove
    val useGenerativeAiRemove: StateFlow<Boolean> get() = removeAiState.useGenerativeAiRemove
    private val _removeToolMode get() = removeAiState._removeToolMode
    val removeToolMode: StateFlow<com.cleanlr.engine.RemoveToolMode> get() = removeAiState.removeToolMode
    private val _healFeather get() = removeAiState._healFeather
    val healFeather: StateFlow<Float> get() = removeAiState.healFeather
    private val _healOpacity get() = removeAiState._healOpacity
    val healOpacity: StateFlow<Float> get() = removeAiState.healOpacity
    private val _detectObjectsRemove get() = removeAiState._detectObjectsRemove
    val detectObjectsRemove: StateFlow<Boolean> get() = removeAiState.detectObjectsRemove
    private val _removeShadows get() = removeAiState._removeShadows
    val removeShadows: StateFlow<Boolean> get() = removeAiState.removeShadows
    private val _isRefineEraseMode get() = removeAiState._isRefineEraseMode
    val isRefineEraseMode: StateFlow<Boolean> get() = removeAiState.isRefineEraseMode
    private val _healCloneSourceNorm get() = removeAiState._healCloneSourceNorm
    val healCloneSourceNorm: StateFlow<Pair<Float, Float>?> get() = removeAiState.healCloneSourceNorm

    // Phase 1-4: Bundled ModelManager, LAN Wi-Fi Bridge & 5-Stage Optical Blur Pack
    val modelManager = com.cleanlr.ai.ModelManager(application.applicationContext)
    val modelStates: StateFlow<Map<String, com.cleanlr.ai.ModelRuntimeState>> = modelManager.states
    val modelDownloadProgress: StateFlow<com.cleanlr.ai.DownloadProgressState> = modelManager.downloadProgress

    private val lanBridge = com.cleanlr.ai.LanBridgeDiscovery(application.applicationContext)
    val discoveredLanServers: StateFlow<List<com.cleanlr.ai.DiscoveredLanServer>> = lanBridge.discoveredServers
    val isLanScanning: StateFlow<Boolean> = lanBridge.isScanning

    private val _showModelManagerSheet get() = removeAiState._showModelManagerSheet
    val showModelManagerSheet: StateFlow<Boolean> get() = removeAiState.showModelManagerSheet
    private val _opticalBlurPack get() = removeAiState._opticalBlurPack
    val opticalBlurPack: StateFlow<com.cleanlr.ai.AiVisionPipeline.OpticalBlurPack?> get() = removeAiState.opticalBlurPack
    private val _depthHistogramBins get() = removeAiState._depthHistogramBins
    val depthHistogramBins: StateFlow<FloatArray?> get() = removeAiState.depthHistogramBins
    private val _pointColorVisualize get() = removeAiState._pointColorVisualize
    val pointColorVisualize: StateFlow<Boolean> get() = removeAiState.pointColorVisualize
    private val _isPointColorSampling get() = removeAiState._isPointColorSampling
    val isPointColorSampling: StateFlow<Boolean> get() = removeAiState.isPointColorSampling
    private val _isWbSampling get() = removeAiState._isWbSampling
    val isWbSampling: StateFlow<Boolean> get() = removeAiState.isWbSampling
    private val _isAiDenoiseProcessing get() = removeAiState._isAiDenoiseProcessing
    val isAiDenoiseProcessing: StateFlow<Boolean> get() = removeAiState.isAiDenoiseProcessing
    private val _removeVariations get() = removeAiState._removeVariations
    val removeVariations: StateFlow<List<Bitmap>> get() = removeAiState.removeVariations
    private val _selectedVariationIndex get() = removeAiState._selectedVariationIndex
    val selectedVariationIndex: StateFlow<Int> get() = removeAiState.selectedVariationIndex

    private val _lastEditedRecipe = MutableStateFlow<EditRecipe?>(documentStore.loadLastEditedRecipe(""))
    val lastEditedRecipe: StateFlow<EditRecipe?> = _lastEditedRecipe.asStateFlow()

    private val _isGeneratingReplay get() = removeAiState._isGeneratingReplay
    val isGeneratingReplay: StateFlow<Boolean> get() = removeAiState.isGeneratingReplay
    private val _opticalStageStatus get() = removeAiState._opticalStageStatus
    val opticalStageStatus: StateFlow<String?> get() = removeAiState.opticalStageStatus

    private val bitmapUndoStack = com.cleanlr.ui.editor.state.BitmapUndoDiskStack(application.applicationContext, maxInMemory = 2, maxTotal = 5)
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val bitmapUndoDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val _canUndoGenerativeEdit = MutableStateFlow(false)
    val canUndoGenerativeEditFlow: StateFlow<Boolean> = _canUndoGenerativeEdit.asStateFlow()
    private var imageLoadJob: kotlinx.coroutines.Job? = null
    private var filmstripLoadJob: kotlinx.coroutines.Job? = null

    val canUndo = historyManager.canUndo
    val canRedo = historyManager.canRedo

    init {
        val savedClipboard = documentStore.loadRecipe("clipboard_recipe")
        if (savedClipboard != null) {
            _clipboardRecipe.value = savedClipboard
        }
        // Register FLUX.1 Fill provider if configured, else default to 100% offline LaMa FP16 outpainting
        val savedCfg = _genAiConfig.value
        com.cleanlr.engine.GenerativeExpandEngine.activeProvider =
            if (savedCfg.isReady) com.cleanlr.engine.FluxFillExpandProvider(savedCfg)
            else com.cleanlr.engine.GenerativeExpandEngine.OfflineLamaExpandProvider(getApplication<Application>())
        restorePersistedAssetMeta("current_photo")
    }

    /**
     * Refreshes filmstrip catalog assets if enabled, without synthesizing an unrequested demo photo.
     */
    fun ensureEditorImageLoaded(allowDemoFallback: Boolean = false) {
        if (allowDemoFallback && _sourceUri.value == null && _bitmap.value == null && imageLoadJob?.isActive != true) {
            loadSampleImage()
        }
        refreshFilmstripIfNeeded()
    }

    fun refreshFilmstripIfNeeded() {
        if (_showFilmstrip.value && _filmstripAssets.value.isEmpty()) {
            refreshFilmstrip()
        }
    }

    /**
     * Explicit user action to load the built-in practice RAW sample scene.
     */
    fun loadDemoSampleExplicitly() {
        if (imageLoadJob?.isActive != true) {
            loadSampleImage()
        }
    }

    private fun activeAssetMetaKey(): String = _sourceUri.value?.toString() ?: currentPhotoKey()

    private fun restorePersistedAssetMeta(assetKey: String) {
        val (rating, flagName) = documentStore.loadAssetMeta(assetKey)
        _starRating.value = rating.coerceIn(0, 5)
        _flagState.value = runCatching { FlagState.valueOf(flagName) }.getOrDefault(FlagState.NONE)
        val labelName = documentStore.loadAssetColorLabel(assetKey)
        _colorLabel.value = runCatching { ColorLabel.valueOf(labelName) }.getOrDefault(ColorLabel.NONE)
    }

    private fun loadSampleImage() {
        imageLoadJob?.cancel()
        imageLoadJob = viewModelScope.launch(Dispatchers.Default) {
            val width = 1200
            val height = 800
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)

            // Sky gradient (Sunset / Golden hour)
            val skyPaint = Paint().apply {
                shader = LinearGradient(
                    0f, 0f, 0f, height * 0.65f,
                    intArrayOf(
                        Color.rgb(20, 45, 90),     // Deep blue sky
                        Color.rgb(180, 85, 45),    // Orange golden horizon
                        Color.rgb(240, 160, 60)    // Sunset glow
                    ),
                    floatArrayOf(0.0f, 0.7f, 1.0f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, width.toFloat(), height * 0.65f, skyPaint)

            // Sun disk
            val sunPaint = Paint().apply {
                color = Color.rgb(255, 245, 200)
                isAntiAlias = true
            }
            canvas.drawCircle(width * 0.55f, height * 0.52f, 48f, sunPaint)

            // Distant Mountains
            val mountainPaint = Paint().apply {
                color = Color.rgb(45, 30, 45)
                isAntiAlias = true
            }
            val mountainPath = Path().apply {
                moveTo(0f, height * 0.65f)
                lineTo(width * 0.25f, height * 0.42f)
                lineTo(width * 0.5f, height * 0.55f)
                lineTo(width * 0.75f, height * 0.38f)
                lineTo(width.toFloat(), height * 0.65f)
                close()
            }
            canvas.drawPath(mountainPath, mountainPaint)

            // Foreground lake / water reflection
            val waterPaint = Paint().apply {
                shader = LinearGradient(
                    0f, height * 0.65f, 0f, height.toFloat(),
                    intArrayOf(
                        Color.rgb(90, 45, 30),
                        Color.rgb(20, 25, 40)
                    ),
                    null,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, height * 0.65f, width.toFloat(), height.toFloat(), waterPaint)

            withContext(Dispatchers.Main) {
                if (_sourceUri.value != null) return@withContext
                _bitmap.value = bmp
                if (_recipe.value.masks.any { it.enabled }) {
                    evaluateAllEnabledMasksAsync()
                }
                if (_recipe.value.blur.amount > 0f) {
                    buildOpticalCleanPlateAndDepth()
                }
            }
        }
    }

    fun loadFromUri(uri: Uri) {
        val loadGen = photoGeneration.incrementAndGet()
        _sourceUri.value = uri
        _isCleanScreenMode.value = false
        _canUndoGenerativeEdit.value = false
        viewModelScope.launch(bitmapUndoDispatcher) {
            bitmapUndoStack.clear()
            _canUndoGenerativeEdit.value = false
        }
        isAutoToneActive = false
        preAutoToneRecipe = null
        imageLoadJob?.cancel()
        lensBlurDepthJob?.cancel()
        lensBlurDepthJob = null
        maskEvalJobs.values.forEach { it.cancel() }
        maskEvalJobs.clear()
        _isLensBlurDetecting.value = false
        imageLoadJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val context = getApplication<Application>()
                val mimeType = context.contentResolver.getType(uri).orEmpty().lowercase()
                val pathLower = uri.toString().lowercase()
                val isRawLike = mimeType.contains("dng") || mimeType.contains("raw") ||
                    mimeType.contains("heic") || mimeType.contains("heif") ||
                    listOf(".dng", ".arw", ".cr2", ".cr3", ".nef", ".raf", ".orf", ".rw2", ".raw", ".heic", ".heif").any { pathLower.endsWith(it) }

                // Tip 84: Smart Preview Downsampling (inJustDecodeBounds)
                val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { inStream ->
                    BitmapFactory.decodeStream(inStream, null, boundsOptions)
                }

                val origW = boundsOptions.outWidth
                val origH = boundsOptions.outHeight
                val maxDim = maxOf(origW, origH)
                var sampleSize = 1
                val targetMaxEdge = 2560
                while (maxDim / (sampleSize * 2) >= targetMaxEdge) {
                    sampleSize *= 2
                }

                // Route RAW/DNG through Display P3 wide-gamut ImageDecoder path first, with safe BitmapFactory fallback
                val rawPathBitmap = if (isRawLike) {
                    com.cleanlr.raw.RawDecoder.decodeHighBitDepthRaw(context, uri, maxEdgePx = targetMaxEdge)
                } else null
                val alreadyOrientedByRawDecoder = rawPathBitmap != null
                val rawDecoded = rawPathBitmap ?: run {
                    val decodeOptions = BitmapFactory.Options().apply {
                        inSampleSize = sampleSize
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    context.contentResolver.openInputStream(uri)?.use { inStream ->
                        BitmapFactory.decodeStream(inStream, null, decodeOptions)
                    }
                }

                if (rawDecoded != null) {
                    // Tip 83: EXIF Auto-Rotate & Tip 98: Metadata Extraction
                    val effW = if (origW > 0) origW else rawDecoded.width
                    val effH = if (origH > 0) origH else rawDecoded.height
                    var rotationDegrees = 0f
                    var flipHorizontal = false
                    val fileName = uri.lastPathSegment?.substringAfterLast('/') ?: "Photo"
                    var exifInfo = PhotoExifInfo(
                        fileName = fileName,
                        width = effW,
                        height = effH,
                        megaPixels = if (effW > 0 && effH > 0) String.format(java.util.Locale.US, "%.1f", (effW * effH) / 1_000_000f) else ""
                    )

                    try {
                        context.contentResolver.openInputStream(uri)?.use { inStream ->
                            val exif = androidx.exifinterface.media.ExifInterface(inStream)
                            val orientation = exif.getAttributeInt(
                                androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
                                androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL
                            )
                            when (orientation) {
                                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90 -> rotationDegrees = 90f
                                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180 -> rotationDegrees = 180f
                                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270 -> rotationDegrees = 270f
                                androidx.exifinterface.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> flipHorizontal = true
                                else -> {}
                            }

                            val make = exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_MAKE) ?: ""
                            val model = exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_MODEL) ?: ""
                            val cameraModel = if (model.startsWith(make)) model else "$make $model".trim()
                            val lens = exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_LENS_MODEL) ?: ""
                            val iso = exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY) ?: ""
                            val focal = exif.getAttributeDouble(androidx.exifinterface.media.ExifInterface.TAG_FOCAL_LENGTH, 0.0)
                            val fNumber = exif.getAttributeDouble(androidx.exifinterface.media.ExifInterface.TAG_F_NUMBER, 0.0)
                            val expTime = exif.getAttributeDouble(androidx.exifinterface.media.ExifInterface.TAG_EXPOSURE_TIME, 0.0)
                            val shutterStr = if (expTime > 0) {
                                if (expTime < 1.0) "1/${(1.0 / expTime).toInt()}s" else "${String.format(java.util.Locale.US, "%.1f", expTime)}s"
                            } else ""

                            exifInfo = exifInfo.copy(
                                cameraModel = cameraModel,
                                lensModel = lens,
                                iso = if (iso.isNotEmpty()) "ISO $iso" else "",
                                focalLength = if (focal > 0) "${focal.toInt()}mm" else "",
                                aperture = if (fNumber > 0) "f/${String.format(java.util.Locale.US, "%.1f", fNumber)}" else "",
                                shutterSpeed = shutterStr
                            )
                        }
                    } catch (e: Exception) {
                        Log.w("EditorViewModel", "Failed to extract EXIF", e)
                    }

                    _photoExif.value = exifInfo

                    // Apply rotation matrix only when not already oriented by ImageDecoder/RawDecoder
                    val matrix = Matrix()
                    if (!alreadyOrientedByRawDecoder) {
                        if (rotationDegrees != 0f) matrix.postRotate(rotationDegrees)
                        if (flipHorizontal) matrix.postScale(-1f, 1f)
                    }

                    val finalBitmap = if (!matrix.isIdentity) {
                        Bitmap.createBitmap(rawDecoded, 0, 0, rawDecoded.width, rawDecoded.height, matrix, true)
                    } else rawDecoded

                    if (photoGeneration.get() != loadGen) {
                        if (!finalBitmap.isRecycled) finalBitmap.recycle()
                        return@launch
                    }

                    val photoKey = getRecipeKey(uri)
                    val persistedRetouch = documentStore.loadRetouchedBitmap(photoKey)
                    if (photoGeneration.get() != loadGen) {
                        if (!finalBitmap.isRecycled) finalBitmap.recycle()
                        if (persistedRetouch != null && persistedRetouch !== finalBitmap && !persistedRetouch.isRecycled) {
                            persistedRetouch.recycle()
                        }
                        return@launch
                    }
                    _bitmap.value = persistedRetouch ?: finalBitmap
                    if (persistedRetouch != null && persistedRetouch !== finalBitmap && !finalBitmap.isRecycled) {
                        finalBitmap.recycle()
                    }
                    _opticalBlurPack.value = null
                    _depthHistogramBins.value = null
                    _removeVariations.value = emptyList()
                    _selectedVariationIndex.value = 0
                    _maskPreviewBitmaps.value = emptyMap()
                    restorePersistedAssetMeta(uri.toString())

                    // Catalog Auto-Save & Persistence: Check disk storage first
                    val diskSaved = documentStore.loadRecipe(photoKey)
                    if (diskSaved != null) {
                        _recipe.value = diskSaved
                        historyManager.commitState(diskSaved, "Restored from Catalog")
                    } else {
                        // XMP / Metadata Round-Trip
                        val restoredRecipe = context.contentResolver.openInputStream(uri)?.use { inStream ->
                            com.cleanlr.export.ExportMetadataWriter.extractRecipe(inStream)
                        }
                        if (restoredRecipe != null) {
                            _recipe.value = restoredRecipe
                            historyManager.commitState(restoredRecipe, "Restore Embedded Recipe")
                            autoSaver.scheduleSave(photoKey, restoredRecipe)
                        } else {
                            resetAll()
                            refreshLibraryPrefs()
                            val autoTonePref = editorPrefs.getBoolean("auto_tone_import", false)
                            val importPresetName = editorPrefs.getString("auto_import_preset", "None") ?: "None"
                            if (autoTonePref || importPresetName.equals("Auto", ignoreCase = true)) {
                                autoTone()
                            } else if (!importPresetName.equals("None", ignoreCase = true)) {
                                val targetPreset = _allPresets.value.find { it.name.equals(importPresetName, ignoreCase = true) }
                                if (targetPreset != null) {
                                    applyPreset(targetPreset)
                                }
                            }
                        }
                    }

                    var activeRec = _recipe.value
                    if (activeRec.optics.lensModel == "Default Lens Profile" &&
                        (exifInfo.lensModel.isNotBlank() || exifInfo.focalLength.isNotBlank() || exifInfo.cameraModel.isNotBlank())
                    ) {
                        val resolvedLens = listOfNotNull(
                            exifInfo.lensModel.ifBlank { null },
                            exifInfo.focalLength.ifBlank { null }
                        ).joinToString(" ").ifBlank { activeRec.optics.lensModel }
                        activeRec = activeRec.copy(
                            optics = activeRec.optics.copy(
                                lensMake = exifInfo.cameraModel.ifBlank { activeRec.optics.lensMake },
                                lensModel = resolvedLens
                            )
                        )
                        _recipe.value = activeRec
                    }
                    val persistedVersions = documentStore.loadVersions(photoKey)
                    versionManager.loadVersions(persistedVersions, activeRec)
                    if (activeRec.masks.any { it.enabled }) {
                        evaluateAllEnabledMasksAsync()
                    }
                    if (activeRec.blur.amount > 0f) {
                        withContext(Dispatchers.Main) {
                            buildOpticalCleanPlateAndDepth()
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("EditorViewModel", "Failed to load image from URI", e)
            }
        }
    }

    fun setSplitPosition(pos: Float) {
        _splitPosition.value = pos.coerceIn(0.05f, 0.95f)
    }

    fun toggleSplitOrientation() {
        _isSplitHorizontal.value = !_isSplitHorizontal.value
    }

    fun toggleGrid() {
        _showGrid.value = !_showGrid.value
    }

    fun setGridOverlayType(type: GridOverlayType) {
        _gridOverlayType.value = type
    }

    fun toggleHistogram() {
        _isHistogramVisible.value = !_isHistogramVisible.value
    }

    /**
     * Toggles the in-editor collapsible thumbnail filmstrip bar and lazily loads catalog photos.
     */
    fun toggleFilmstrip() {
        val next = !_showFilmstrip.value
        _showFilmstrip.value = next
        editorPrefs.edit().putBoolean("editor_show_filmstrip", next).apply()
        if (next) {
            refreshFilmstrip()
        }
    }

    /**
     * Toggles the in-editor Rate & Review bar (stars, flags, and color labels).
     */
    fun toggleReviewBar() {
        val next = !_showReviewBar.value
        _showReviewBar.value = next
        editorPrefs.edit().putBoolean("editor_show_review_bar", next).apply()
    }

    /**
     * Refreshes the recent photo list shown in the in-editor filmstrip.
     */
    fun refreshFilmstrip(force: Boolean = false) {
        if (!force && _filmstripAssets.value.isNotEmpty()) return
        if (filmstripLoadJob?.isActive == true) return
        filmstripLoadJob = viewModelScope.launch(Dispatchers.IO) {
            _isFilmstripLoading.value = true
            try {
                val repo = com.cleanlr.catalog.CatalogRepository()
                com.cleanlr.catalog.MediaStoreScanner.scanMediaStore(getApplication(), repo)
                _filmstripAssets.value = repo.getPagedAssets(pageIndex = 0, pageSize = 200).items
            } finally {
                _isFilmstripLoading.value = false
            }
        }
    }

    fun setInfoOverlayMode(mode: InfoOverlayMode) {
        _infoOverlayMode.value = mode
        _isInfoOverlayVisible.value = (mode != InfoOverlayMode.NONE)
        if (mode != InfoOverlayMode.NONE) {
            lastActiveInfoMode = mode
        }
    }

    fun toggleShowOnlyUsedTools() {
        _showOnlyUsedTools.value = !_showOnlyUsedTools.value
    }

    fun resetViewOptions() {
        _isInfoOverlayVisible.value = false
        _infoOverlayMode.value = InfoOverlayMode.NONE
        lastActiveInfoMode = InfoOverlayMode.INFO_1
        _showGrid.value = false
        _gridOverlayType.value = GridOverlayType.RULE_OF_THIRDS
        _isHistogramVisible.value = false
        _showOnlyUsedTools.value = false
        _isZoomLocked.value = false
        _isSplitView.value = false
        _isSplitHorizontal.value = false
        _splitPosition.value = 0.5f
        _canvasBackground.value = com.cleanlr.ui.theme.CanvasBackground.PURE_BLACK
        _isCanvasMattingActive.value = false
        _aspectRatioGuide.value = null
        _showFilmstrip.value = false
        _showReviewBar.value = false
        editorPrefs.edit()
            .putBoolean("editor_show_filmstrip", false)
            .putBoolean("editor_show_review_bar", false)
            .apply()
    }

    fun setAspectRatioGuide(guide: String?) {
        _aspectRatioGuide.value = guide
    }

    fun toggleZoomLock() {
        _isZoomLocked.value = !_isZoomLocked.value
    }

    fun getHistorySteps(): List<String> {
        return historyManager.getHistoryDescriptions()
    }

    fun restoreToHistoryStep(index: Int) {
        val restored = historyManager.restoreToStep(index)
        if (restored != null) {
            _recipe.value = restored
            autoSaver.scheduleSave(currentPhotoKey(), restored)
        }
    }

    fun cycleAspectRatioGuide() {
        _aspectRatioGuide.value = when (_aspectRatioGuide.value) {
            null -> "4:5"
            "4:5" -> "9:16"
            "9:16" -> "1:1"
            else -> null
        }
    }

    fun onSliderTouchStart() {
        _isSliderDragging.value = true
        historyManager.onTouchDown(_recipe.value)
    }

    fun onSliderTouchEnd(actionName: String) {
        _isSliderDragging.value = false
        val committed = _recipe.value
        historyManager.onTouchUp(committed, actionName)
        val key = currentPhotoKey()
        viewModelScope.launch(Dispatchers.IO) {
            documentStore.saveLastEditedRecipe(key, committed)
        }
    }

    fun updateRecipe(actionName: String? = null, transform: (EditRecipe) -> EditRecipe) {
        val prev = _recipe.value
        val raw = transform(prev)
        // Two-way sync between basic/effects and legacy presence fields so NO slider can ever be overwritten to 0
        val vib = when {
            raw.presence.vibrance != prev.presence.vibrance -> raw.presence.vibrance
            raw.basic.vibrance != prev.basic.vibrance -> raw.basic.vibrance
            else -> raw.basic.vibrance
        }
        val sat = when {
            raw.presence.saturation != prev.presence.saturation -> raw.presence.saturation
            raw.basic.saturation != prev.basic.saturation -> raw.basic.saturation
            else -> raw.basic.saturation
        }
        val tex = when {
            raw.presence.texture != prev.presence.texture -> raw.presence.texture
            raw.effects.texture != prev.effects.texture -> raw.effects.texture
            else -> raw.effects.texture
        }
        val cla = when {
            raw.presence.clarity != prev.presence.clarity -> raw.presence.clarity
            raw.effects.clarity != prev.effects.clarity -> raw.effects.clarity
            else -> raw.effects.clarity
        }
        val deh = when {
            raw.presence.dehaze != prev.presence.dehaze -> raw.presence.dehaze
            raw.effects.dehaze != prev.effects.dehaze -> raw.effects.dehaze
            else -> raw.effects.dehaze
        }
        val updated = raw.copy(
            basic = raw.basic.copy(vibrance = vib, saturation = sat),
            effects = raw.effects.copy(texture = tex, clarity = cla, dehaze = deh),
            presence = raw.presence.copy(
                texture = tex,
                clarity = cla,
                dehaze = deh,
                vibrance = vib,
                saturation = sat
            )
        )
        _recipe.value = updated
        val key = currentPhotoKey()
        autoSaver.scheduleSave(key, updated)
        _lastEditedRecipe.value = updated
        if (actionName != null) {
            historyManager.commitState(updated, actionName)
            viewModelScope.launch(Dispatchers.IO) {
                documentStore.saveLastEditedRecipe(key, updated)
            }
        }
    }

    fun selectPresetGroup(group: String) {
        _selectedPresetGroup.value = group
    }

    fun createPresetGroup(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        val existing = _userPresetGroups.value
        if (existing.any { it.equals(trimmed, ignoreCase = true) } ||
            trimmed.equals("All", ignoreCase = true) ||
            trimmed.equals("User Presets", ignoreCase = true)
        ) {
            return
        }
        _userPresetGroups.value = existing + trimmed
        persistUserPresetGroups()
    }

    fun renamePresetGroup(oldName: String, newName: String) {
        val trimmedNew = newName.trim()
        if (trimmedNew.isBlank() || oldName.equals(trimmedNew, ignoreCase = true)) return
        val updatedGroups = _userPresetGroups.value.map { g ->
            if (g.equals(oldName, ignoreCase = true)) trimmedNew else g
        }.distinct()
        _userPresetGroups.value = updatedGroups
        persistUserPresetGroups()

        val updatedPresets = _customPresets.value.map { p ->
            if (p.group.equals(oldName, ignoreCase = true)) p.copy(group = trimmedNew) else p
        }
        _customPresets.value = updatedPresets
        _allPresets.value = PresetManager.ALL_PRESETS + updatedPresets
        persistCustomPresets()

        val curHidden = _hiddenPresetGroups.value
        if (curHidden.any { it.equals(oldName, ignoreCase = true) }) {
            _hiddenPresetGroups.value = curHidden.filterNot { it.equals(oldName, ignoreCase = true) }.toSet() + trimmedNew
            persistHiddenPresetGroups()
        }
        if (_selectedPresetGroup.value.equals(oldName, ignoreCase = true)) {
            _selectedPresetGroup.value = trimmedNew
        }
    }

    fun deletePresetGroup(name: String) {
        _userPresetGroups.value = _userPresetGroups.value.filterNot { it.equals(name, ignoreCase = true) }
        persistUserPresetGroups()

        val updatedPresets = _customPresets.value.filterNot { it.group.equals(name, ignoreCase = true) }
        _customPresets.value = updatedPresets
        _allPresets.value = PresetManager.ALL_PRESETS + updatedPresets
        persistCustomPresets()

        _hiddenPresetGroups.value = _hiddenPresetGroups.value.filterNot { it.equals(name, ignoreCase = true) }.toSet()
        persistHiddenPresetGroups()

        if (_selectedPresetGroup.value.equals(name, ignoreCase = true)) {
            _selectedPresetGroup.value = "All"
        }
    }

    fun togglePresetPackVisibility(groupName: String) {
        val current = _hiddenPresetGroups.value
        _hiddenPresetGroups.value = if (current.contains(groupName)) {
            current - groupName
        } else {
            current + groupName
        }
        persistHiddenPresetGroups()
    }

    fun toggleFavoriteProfile(profileId: String) {
        val current = _favoriteProfileIds.value
        _favoriteProfileIds.value = if (current.contains(profileId)) {
            current - profileId
        } else {
            current + profileId
        }
        persistFavoriteProfiles()
    }

    fun applyPreset(preset: Preset) {
        val base = _recipe.value
        recipeBeforePreset = base
        _activePreset.value = preset
        _presetAmount.value = 100.0f
        val updated = PresetManager.applyPresetWithAmount(base, preset, 100.0f)
        _recipe.value = updated
        historyManager.commitState(updated, "Preset: ${preset.name}")
        autoSaver.scheduleSave(currentPhotoKey(), updated)

        if (PresetManager.isAdaptiveMaskPreset(preset)) {
            val adaptiveLayer = updated.masks.lastOrNull { it.id == "adaptive_preset_${preset.id}" }
            if (adaptiveLayer != null) {
                _activeMaskLayerIndex.value = updated.masks.lastIndex
                _activeSubMaskIndex.value = 0
                evaluateMaskPreviewAsync(adaptiveLayer)
            }
        }
        if (updated.blur.amount > 0f && _opticalBlurPack.value == null && !_isLensBlurDetecting.value) {
            buildOpticalCleanPlateAndDepth()
        }
    }

    fun adjustPresetAmount(amount: Float) {
        val base = recipeBeforePreset ?: return
        val preset = _activePreset.value ?: return
        _presetAmount.value = amount
        val updated = PresetManager.applyPresetWithAmount(base, preset, amount)
        _recipe.value = updated
        historyManager.updateLive(updated)
        if (PresetManager.isAdaptiveMaskPreset(preset)) {
            val adaptiveLayer = updated.masks.find { it.id == "adaptive_preset_${preset.id}" }
            if (adaptiveLayer != null && !_maskPreviewBitmaps.value.containsKey(adaptiveLayer.id)) {
                evaluateMaskPreviewAsync(adaptiveLayer)
            }
        }
        if (updated.blur.amount > 0f && _opticalBlurPack.value == null && !_isLensBlurDetecting.value) {
            buildOpticalCleanPlateAndDepth()
        }
    }

    fun commitPresetAmount() {
        val preset = _activePreset.value ?: return
        historyManager.commitState(_recipe.value, "Preset: ${preset.name} (${_presetAmount.value.toInt()}%)")
        autoSaver.scheduleSave(currentPhotoKey(), _recipe.value)
    }

    // Tip 400: Revert to original before preset application
    fun resetPreset() {
        val base = recipeBeforePreset
        if (base != null) {
            _recipe.value = base
            historyManager.commitState(base, "Reset Preset")
            autoSaver.scheduleSave(currentPhotoKey(), base)
            val validIds = base.masks.map { it.id }.toSet()
            _maskPreviewBitmaps.value = _maskPreviewBitmaps.value.filterKeys { it in validIds }
            if (base.masks.any { it.enabled }) {
                evaluateAllEnabledMasksAsync()
            }
        }
        _activePreset.value = null
        _presetAmount.value = 100.0f
    }

    // Tip 383: Save current edit as custom user preset
    fun saveCustomPreset(name: String, group: String = "User Presets") {
        val trimmedGroup = group.trim().ifBlank { "User Presets" }
        val newPreset = Preset(
            id = "user_preset_${System.currentTimeMillis()}",
            name = name,
            group = trimmedGroup,
            recipe = _recipe.value,
            description = "Custom preset saved from current edit",
            isCustom = true
        )
        if (!trimmedGroup.equals("User Presets", ignoreCase = true) &&
            PresetManager.getGroups().none { it.equals(trimmedGroup, ignoreCase = true) }
        ) {
            createPresetGroup(trimmedGroup)
        }
        val updated = _customPresets.value + newPreset
        _customPresets.value = updated
        _allPresets.value = PresetManager.ALL_PRESETS + updated
        persistCustomPresets()
        _activePreset.value = newPreset
        _presetAmount.value = 100f
        _exportStatus.value = "Preset \"$name\" saved!"
    }

    private fun resolveDisplayName(uri: Uri, context: Context): String {
        try {
            context.contentResolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("EditorViewModel", "Failed to resolve display name for $uri: ${e.message}")
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "Imported"
    }

    private fun extractXmpDisplayName(xmp: String, fallback: String): String {
        val patterns = listOf(
            Regex("<crs:Name>\\s*<rdf:Alt>\\s*<rdf:li[^>]*>([^<]+)</rdf:li>", RegexOption.IGNORE_CASE),
            Regex("<crs:Name>([^<]+)</crs:Name>", RegexOption.IGNORE_CASE),
            Regex("crs:Name\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
        )
        for (p in patterns) {
            val m = p.find(xmp)
            val candidate = m?.groupValues?.getOrNull(1)?.trim()
            if (!candidate.isNullOrBlank()) return candidate
        }
        return fallback.ifBlank { "Imported" }
    }

    private fun extractRecipeFromDngBytes(bytes: ByteArray): EditRecipe? {
        runCatching {
            java.io.ByteArrayInputStream(bytes).use { stream ->
                com.cleanlr.export.ExportMetadataWriter.extractRecipe(stream)?.let { return it }
            }
        }
        val latin = String(bytes, Charsets.ISO_8859_1)
        val xmpStart = latin.indexOf("<x:xmpmeta", ignoreCase = true).let {
            if (it >= 0) it else latin.indexOf("<rdf:RDF", ignoreCase = true)
        }
        if (xmpStart >= 0) {
            val endTag = if (latin.indexOf("</x:xmpmeta>", xmpStart, ignoreCase = true) >= 0) "</x:xmpmeta>" else "</rdf:RDF>"
            val xmpEnd = latin.indexOf(endTag, xmpStart, ignoreCase = true)
            val slice = if (xmpEnd > xmpStart) latin.substring(xmpStart, xmpEnd + endTag.length) else latin.substring(xmpStart)
            if (slice.contains("crs:", ignoreCase = true)) {
                runCatching { return com.cleanlr.storage.AcrXmpConverter.fromXmp(slice) }
            }
        }
        val markerIdx = latin.indexOf(com.cleanlr.export.ExportMetadataWriter.RECIPE_COMMENT_PREFIX)
        if (markerIdx >= 0) {
            val jsonStart = latin.indexOf('{', markerIdx)
            if (jsonStart >= 0) {
                var depth = 0
                var end = -1
                for (i in jsonStart until latin.length) {
                    val ch = latin[i]
                    if (ch == '{') depth++
                    else if (ch == '}') {
                        depth--
                        if (depth == 0) {
                            end = i
                            break
                        }
                    }
                }
                if (end > jsonStart) {
                    runCatching {
                        return prefsJson.decodeFromString<EditRecipe>(latin.substring(jsonStart, end + 1))
                    }
                }
            }
        }
        return null
    }

    private fun readZipEntryBytes(zis: java.util.zip.ZipInputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = zis.read(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    fun importPresetArchiveOrFile(uri: Uri, context: Context) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (rawBytes == null || rawBytes.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        _exportStatus.value = "Failed to read preset file"
                    }
                    return@launch
                }

                val displayName = resolveDisplayName(uri, context)
                val lowerName = displayName.lowercase(java.util.Locale.US)
                val isZip = lowerName.endsWith(".zip") ||
                    (rawBytes.size >= 4 && rawBytes[0] == 0x50.toByte() && rawBytes[1] == 0x4B.toByte())

                val importedPresets = mutableListOf<Preset>()
                val discoveredGroups = mutableListOf<String>()
                val now = System.currentTimeMillis()
                var counter = 0

                if (isZip) {
                    val zipPackName = displayName.substringBeforeLast('.').ifBlank { "Imported Pack" }
                    java.util.zip.ZipInputStream(java.io.BufferedInputStream(java.io.ByteArrayInputStream(rawBytes))).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            val entryName = entry.name
                            val baseFileName = entryName.substringAfterLast('/')
                            val isHiddenMeta = entry.isDirectory ||
                                entryName.startsWith("__MACOSX/", ignoreCase = true) ||
                                baseFileName.startsWith("._")
                            if (!isHiddenMeta) {
                                val entryLower = baseFileName.lowercase(java.util.Locale.US)
                                val parentDir = entryName.substringBeforeLast('/', "").substringAfterLast('/').trim()
                                val targetGroup = parentDir.ifBlank { zipPackName }
                                if (entryLower.endsWith(".xmp")) {
                                    val xml = String(readZipEntryBytes(zis), Charsets.UTF_8)
                                    if (xml.contains("crs:", ignoreCase = true)) {
                                        val recipeParsed = com.cleanlr.storage.AcrXmpConverter.fromXmp(xml)
                                        val presetTitle = extractXmpDisplayName(xml, baseFileName.removeSuffix(".xmp").removeSuffix(".XMP"))
                                        counter++
                                        importedPresets += Preset(
                                            id = "zip_xmp_${now}_$counter",
                                            name = presetTitle,
                                            group = targetGroup,
                                            recipe = recipeParsed,
                                            description = "Imported from $displayName",
                                            isCustom = true
                                        )
                                        discoveredGroups += targetGroup
                                    }
                                } else if (entryLower.endsWith(".dng")) {
                                    val dngBytes = readZipEntryBytes(zis)
                                    val recipeParsed = extractRecipeFromDngBytes(dngBytes)
                                    if (recipeParsed != null) {
                                        val presetTitle = baseFileName.substringBeforeLast('.').ifBlank { "DNG Preset $counter" }
                                        counter++
                                        importedPresets += Preset(
                                            id = "zip_dng_${now}_$counter",
                                            name = presetTitle,
                                            group = targetGroup,
                                            recipe = recipeParsed,
                                            description = "Imported DNG recipe from $displayName",
                                            isCustom = true
                                        )
                                        discoveredGroups += targetGroup
                                    }
                                }
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                    }
                } else if (lowerName.endsWith(".dng")) {
                    val recipeParsed = extractRecipeFromDngBytes(rawBytes)
                    if (recipeParsed != null) {
                        val presetTitle = displayName.substringBeforeLast('.').ifBlank { "Imported DNG" }
                        importedPresets += Preset(
                            id = "dng_$now",
                            name = presetTitle,
                            group = "User Presets",
                            recipe = recipeParsed,
                            description = "Imported from .dng file",
                            isCustom = true
                        )
                    }
                } else {
                    val xml = String(rawBytes, Charsets.UTF_8)
                    val recipeParsed = com.cleanlr.storage.AcrXmpConverter.fromXmp(xml)
                    val presetTitle = extractXmpDisplayName(xml, displayName.substringBeforeLast('.'))
                    importedPresets += Preset(
                        id = "xmp_$now",
                        name = presetTitle,
                        group = "User Presets",
                        recipe = recipeParsed,
                        description = "Imported from .xmp file",
                        isCustom = true
                    )
                }

                if (importedPresets.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        _exportStatus.value = "No valid .xmp or .dng presets found in $displayName"
                        showTransientToast("No valid presets found")
                    }
                    return@launch
                }

                val existingGroups = _userPresetGroups.value.toMutableList()
                for (grp in discoveredGroups.distinct()) {
                    if (!grp.equals("User Presets", ignoreCase = true) &&
                        !grp.equals("All", ignoreCase = true) &&
                        PresetManager.getGroups().none { it.equals(grp, ignoreCase = true) } &&
                        existingGroups.none { it.equals(grp, ignoreCase = true) }
                    ) {
                        existingGroups += grp
                    }
                }

                val updatedCustom = _customPresets.value + importedPresets
                withContext(Dispatchers.Main) {
                    _userPresetGroups.value = existingGroups
                    persistUserPresetGroups()
                    _customPresets.value = updatedCustom
                    _allPresets.value = PresetManager.ALL_PRESETS + updatedCustom
                    persistCustomPresets()

                    if (importedPresets.size == 1) {
                        applyPreset(importedPresets.first())
                        _exportStatus.value = "Imported \"${importedPresets.first().name}\""
                        showTransientToast("Imported \"${importedPresets.first().name}\"")
                    } else {
                        _selectedPresetGroup.value = importedPresets.first().group
                        _exportStatus.value = "Imported ${importedPresets.size} presets"
                        showTransientToast("Imported ${importedPresets.size} presets")
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _exportStatus.value = "Failed to import preset: ${e.message}"
                }
            }
        }
    }

    // Tip 384: Import Adobe Lightroom .xmp / .dng / .zip preset file
    fun importXmpPreset(uri: Uri, context: Context) {
        importPresetArchiveOrFile(uri, context)
    }

    fun importXmpProfile(uri: Uri, context: Context) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                if (content.isNullOrBlank()) {
                    withContext(Dispatchers.Main) {
                        showTransientToast("Empty profile file")
                    }
                    return@launch
                }
                val displayName = resolveDisplayName(uri, context)
                val fallbackName = displayName.substringBeforeLast('.').ifBlank { "Custom Profile" }
                val profileName = extractXmpDisplayName(content, fallbackName)
                val parsedRecipe = com.cleanlr.storage.AcrXmpConverter.fromXmp(content)
                val isMono = content.contains("ConvertToGrayscale=\"True\"", ignoreCase = true) ||
                    content.contains("Treatment=\"Black & White\"", ignoreCase = true) ||
                    content.contains("Treatment=\"Black &amp; White\"", ignoreCase = true) ||
                    parsedRecipe.basic.saturation <= -99f

                val newItem = com.cleanlr.profile.ProfileItem(
                    id = "custom_profile_${System.currentTimeMillis()}",
                    name = profileName,
                    group = "Custom",
                    isMonochrome = isMono
                )

                withContext(Dispatchers.Main) {
                    val filtered = _customProfiles.value.filterNot { it.name.equals(profileName, ignoreCase = true) }
                    _customProfiles.value = filtered + newItem
                    persistCustomProfiles()
                    updateRecipe("Import Profile: $profileName") { r ->
                        if (isMono) {
                            r.copy(
                                profile = profileName,
                                isBlackAndWhite = true,
                                basic = r.basic.copy(saturation = -100f)
                            ).syncLegacyFields()
                        } else {
                            r.copy(profile = profileName).syncLegacyFields()
                        }
                    }
                    _exportStatus.value = "Imported profile \"$profileName\""
                    showTransientToast("Imported profile \"$profileName\"")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _exportStatus.value = "Failed to import profile: ${e.message}"
                }
            }
        }
    }

    fun createVersion(name: String) {
        versionManager.createVersion(name, _recipe.value)
        documentStore.saveVersions(currentPhotoKey(), versionManager.versions.value)
    }

    fun applyVersion(id: String) {
        val prevBlurRefinements = _recipe.value.blur.depthRefinements
        val versionRecipe = versionManager.applyVersion(id)
        if (versionRecipe != null) {
            _recipe.value = versionRecipe
            historyManager.commitState(versionRecipe, "Apply Version")
            autoSaver.scheduleSave(currentPhotoKey(), versionRecipe)
            evaluateAllEnabledMasksAsync()
            if (versionRecipe.blur.amount > 0f &&
                (_opticalBlurPack.value == null || versionRecipe.blur.depthRefinements != prevBlurRefinements)
            ) {
                lensBlurDepthJob?.cancel()
                _isLensBlurDetecting.value = false
                _opticalBlurPack.value = null
                buildOpticalCleanPlateAndDepth()
            }
        }
    }

    fun deleteVersion(id: String) {
        versionManager.deleteVersion(id)
        documentStore.saveVersions(currentPhotoKey(), versionManager.versions.value)
    }

    private var preAutoToneRecipe: EditRecipe? = null
    private var isAutoToneActive: Boolean = false

    fun autoTone() {
        val current = _recipe.value
        if (isAutoToneActive) {
            val restored = preAutoToneRecipe?.let { prev ->
                current.copy(
                    basic = prev.basic,
                    presence = current.presence.copy(vibrance = prev.basic.vibrance)
                )
            } ?: current.copy(
                basic = current.basic.copy(
                    exposure = 0f,
                    contrast = 0f,
                    highlights = 0f,
                    shadows = 0f,
                    whites = 0f,
                    blacks = 0f,
                    vibrance = 0f
                ),
                presence = current.presence.copy(vibrance = 0f)
            )
            isAutoToneActive = false
            preAutoToneRecipe = null
            _recipe.value = restored
            historyManager.commitState(restored, "Reset Auto Tone")
            autoSaver.scheduleSave(currentPhotoKey(), restored)
            showTransientToast("Auto Tone Reset")
            return
        }
        preAutoToneRecipe = current
        isAutoToneActive = true
        val auto = current.copy(
            basic = current.basic.copy(
                exposure = 0.20f,
                contrast = 18.0f,
                highlights = -25.0f,
                shadows = 20.0f,
                whites = 12.0f,
                blacks = -8.0f,
                vibrance = 15.0f
            ),
            presence = current.presence.copy(vibrance = 15.0f)
        )
        _recipe.value = auto
        historyManager.commitState(auto, "Auto Tone")
        autoSaver.scheduleSave(currentPhotoKey(), auto)
        showTransientToast("Auto Tone Applied (tap again to reset)")
    }

    override fun undo() {
        val cur = _recipe.value
        val prev = historyManager.undo()
        if (prev != null) {
            _recipe.value = prev
            autoSaver.scheduleSave(currentPhotoKey(), prev)
            if (prev.masks != cur.masks) {
                val validIds = prev.masks.map { it.id }.toSet()
                _maskPreviewBitmaps.value = _maskPreviewBitmaps.value.filterKeys { it in validIds }
                if (prev.masks.any { it.enabled }) evaluateAllEnabledMasksAsync()
            }
            if (prev.blur.amount > 0f && (_opticalBlurPack.value == null || prev.blur.depthRefinements != cur.blur.depthRefinements)) {
                lensBlurDepthJob?.cancel()
                _isLensBlurDetecting.value = false
                _opticalBlurPack.value = null
                buildOpticalCleanPlateAndDepth()
            }
        }
    }

    override fun redo() {
        val cur = _recipe.value
        val next = historyManager.redo()
        if (next != null) {
            _recipe.value = next
            autoSaver.scheduleSave(currentPhotoKey(), next)
            if (next.masks != cur.masks) {
                val validIds = next.masks.map { it.id }.toSet()
                _maskPreviewBitmaps.value = _maskPreviewBitmaps.value.filterKeys { it in validIds }
                if (next.masks.any { it.enabled }) evaluateAllEnabledMasksAsync()
            }
            if (next.blur.amount > 0f && (_opticalBlurPack.value == null || next.blur.depthRefinements != cur.blur.depthRefinements)) {
                lensBlurDepthJob?.cancel()
                _isLensBlurDetecting.value = false
                _opticalBlurPack.value = null
                buildOpticalCleanPlateAndDepth()
            }
        }
    }

    override fun resetAll() {
        val reset = EditRecipe()
        isAutoToneActive = false
        preAutoToneRecipe = null
        historyManager.commitState(reset, "Reset All")
        _recipe.value = reset
        _maskPreviewBitmaps.value = emptyMap()
        _activePreset.value = null
        _presetAmount.value = 100f
        lensBlurDepthJob?.cancel()
        _isLensBlurDetecting.value = false
        _opticalBlurPack.value = null
        _depthHistogramBins.value = null
        autoSaver.scheduleSave(currentPhotoKey(), reset)
    }

    // Tip 512: Reset sliders only (preserves masks and crop adjustments)
    fun resetSlidersOnly() {
        val current = _recipe.value
        isAutoToneActive = false
        preAutoToneRecipe = null
        val reset = EditRecipe(
            crop = current.crop,
            masks = current.masks
        ).syncLegacyFields()
        historyManager.commitState(reset, "Reset Sliders Only")
        _recipe.value = reset
        autoSaver.scheduleSave(currentPhotoKey(), reset)
    }

    // Tip 525: Built-in 4 Demo Scenes
    enum class DemoScene(val title: String) {
        SUNSET_LANDSCAPE("Sunset Landscape"),
        STUDIO_PORTRAIT("Studio Portrait"),
        NEON_NIGHT("Neon Night City"),
        ARCHITECTURE("High-Dynamic Architecture")
    }

    fun loadDemoScene(scene: DemoScene) {
        viewModelScope.launch(Dispatchers.Default) {
            val width = 1200
            val height = 800
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            when (scene) {
                DemoScene.SUNSET_LANDSCAPE -> {
                    val skyPaint = Paint().apply {
                        shader = LinearGradient(0f, 0f, 0f, height * 0.65f,
                            intArrayOf(Color.rgb(20, 45, 90), Color.rgb(180, 85, 45), Color.rgb(240, 160, 60)),
                            floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
                    }
                    canvas.drawRect(0f, 0f, width.toFloat(), height * 0.65f, skyPaint)
                    val sunPaint = Paint().apply { color = Color.rgb(255, 245, 200); isAntiAlias = true }
                    canvas.drawCircle(width * 0.55f, height * 0.52f, 48f, sunPaint)
                    val mountainPaint = Paint().apply { color = Color.rgb(45, 30, 45); isAntiAlias = true }
                    val path = Path().apply {
                        moveTo(0f, height * 0.65f)
                        lineTo(width * 0.25f, height * 0.42f)
                        lineTo(width * 0.5f, height * 0.55f)
                        lineTo(width * 0.75f, height * 0.38f)
                        lineTo(width.toFloat(), height * 0.65f)
                        close()
                    }
                    canvas.drawPath(path, mountainPaint)
                    val waterPaint = Paint().apply {
                        shader = LinearGradient(0f, height * 0.65f, 0f, height.toFloat(),
                            intArrayOf(Color.rgb(90, 45, 30), Color.rgb(20, 25, 40)), null, Shader.TileMode.CLAMP)
                    }
                    canvas.drawRect(0f, height * 0.65f, width.toFloat(), height.toFloat(), waterPaint)
                }
                DemoScene.STUDIO_PORTRAIT -> {
                    val bgPaint = Paint().apply {
                        shader = RadialGradient(width * 0.5f, height * 0.4f, width * 0.6f,
                            intArrayOf(Color.rgb(110, 105, 100), Color.rgb(35, 30, 30)), null, Shader.TileMode.CLAMP)
                    }
                    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
                    val hairPaint = Paint().apply { color = Color.rgb(40, 25, 15); isAntiAlias = true }
                    canvas.drawCircle(width * 0.5f, height * 0.35f, 160f, hairPaint)
                    val skinPaint = Paint().apply { color = Color.rgb(228, 175, 140); isAntiAlias = true }
                    canvas.drawOval(RectF(width * 0.38f, height * 0.22f, width * 0.62f, height * 0.58f), skinPaint)
                }
                DemoScene.NEON_NIGHT -> {
                    val nightPaint = Paint().apply {
                        shader = LinearGradient(0f, 0f, 0f, height.toFloat(),
                            intArrayOf(Color.rgb(8, 10, 24), Color.rgb(22, 12, 35)), null, Shader.TileMode.CLAMP)
                    }
                    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), nightPaint)
                    val neonCyan = Paint().apply { color = Color.rgb(0, 230, 255); strokeWidth = 14f; isAntiAlias = true }
                    val neonMagenta = Paint().apply { color = Color.rgb(255, 30, 150); strokeWidth = 14f; isAntiAlias = true }
                    canvas.drawLine(width * 0.2f, height * 0.8f, width * 0.2f, height * 0.2f, neonCyan)
                    canvas.drawLine(width * 0.8f, height * 0.8f, width * 0.8f, height * 0.2f, neonMagenta)
                }
                DemoScene.ARCHITECTURE -> {
                    val skyPaint = Paint().apply { color = Color.rgb(140, 180, 220) }
                    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), skyPaint)
                    val bldgPaint = Paint().apply {
                        shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(),
                            intArrayOf(Color.rgb(240, 240, 245), Color.rgb(60, 65, 75)), null, Shader.TileMode.CLAMP)
                    }
                    val path = Path().apply {
                        moveTo(width * 0.15f, height.toFloat())
                        lineTo(width * 0.35f, height * 0.15f)
                        lineTo(width * 0.75f, height * 0.18f)
                        lineTo(width * 0.9f, height.toFloat())
                        close()
                    }
                    canvas.drawPath(path, bldgPaint)
                }
            }
            withContext(Dispatchers.Main) {
                if (_sourceUri.value != null) return@withContext
                _bitmap.value = bmp
                val metadata = PhotoExifInfo(
                    fileName = "Demo: ${scene.title}",
                    cameraModel = "StudioRAW Virtual Cam",
                    lensModel = "50mm f/1.4",
                    shutterSpeed = "1/250s",
                    aperture = "f/2.8",
                    iso = "100",
                    focalLength = "50mm"
                )
                _photoExif.value = metadata
                _exportStatus.value = "Loaded: ${scene.title}"
            }
        }
    }

    override fun setAltClippingMode(mode: Int) {
        _altClippingMode.value = mode
    }

    override fun setComparingOriginal(comparing: Boolean) {
        _isComparingOriginal.value = comparing
    }

    override fun toggleComparingOriginal() {
        _isComparingOriginal.value = !_isComparingOriginal.value
    }

    override fun toggleSplitView() {
        _isSplitView.value = !_isSplitView.value
    }

    override fun toggleCleanScreenMode() {
        _isCleanScreenMode.value = !_isCleanScreenMode.value
    }

    override fun toggleFullScreen() {
        _isFullScreen.value = !_isFullScreen.value
    }

    override fun toggleZoom100Percent() {
        _isZoom100Percent.value = !_isZoom100Percent.value
    }

    override fun toggleInfoOverlay() {
        val nextVisible = !_isInfoOverlayVisible.value
        _isInfoOverlayVisible.value = nextVisible
        _infoOverlayMode.value = if (nextVisible) lastActiveInfoMode else InfoOverlayMode.NONE
    }

    override fun setStarRating(rating: Int) {
        val next = rating.coerceIn(0, 5)
        _starRating.value = next
        documentStore.saveAssetMeta(activeAssetMetaKey(), next, _flagState.value.name)
    }

    fun setFlagState(state: FlagState) {
        _flagState.value = state
        documentStore.saveAssetMeta(activeAssetMetaKey(), _starRating.value, state.name)
    }

    /**
     * Persists a color label (Red, Yellow, Green, Blue, Purple, None) for the active photo.
     */
    fun setColorLabel(label: ColorLabel) {
        _colorLabel.value = label
        documentStore.saveAssetColorLabel(activeAssetMetaKey(), label.name)
    }

    /**
     * Cycles through catalog color labels on the active photo.
     */
    fun cycleColorLabel() {
        val all = ColorLabel.values()
        val next = all[(_colorLabel.value.ordinal + 1) % all.size]
        setColorLabel(next)
    }

    override fun pickPhoto() = setFlagState(FlagState.PICK)
    override fun unflagPhoto() = setFlagState(FlagState.NONE)
    override fun rejectPhoto() = setFlagState(FlagState.REJECT)

    override fun setViewMode(mode: ViewMode) {
        _viewMode.value = mode
    }

    private var cropSnapshotBeforeEdit: CropAdjustments = CropAdjustments()

    private val _cropSubPage = MutableStateFlow("Aspect")
    val cropSubPage: StateFlow<String> = _cropSubPage.asStateFlow()

    fun setCropSubPage(page: String) {
        _cropSubPage.value = page
    }

    override fun toggleCropActive() {
        val willBeActive = !_isCropActive.value
        if (willBeActive) {
            cropSnapshotBeforeEdit = _recipe.value.crop
        }
        _isCropActive.value = willBeActive
    }

    fun cancelCrop() {
        _aspectRatioGuide.value = null
        updateRecipe("Cancel Crop") {
            it.copy(crop = cropSnapshotBeforeEdit)
        }
        _isCropActive.value = false
    }

    fun confirmCrop() {
        _isCropActive.value = false
        historyManager.commitState(_recipe.value, "Crop and Expand")
    }

    private fun currentEffectiveImageAspect(): Float {
        val bmp = _bitmap.value
        val w = bmp?.width ?: 1200
        val h = bmp?.height ?: 800
        val (effW, effH) = com.cleanlr.engine.CropGeometryEngine.effectiveImageDimensions(
            w, h, _recipe.value.crop.rotationDegrees
        )
        return (effW / effH).coerceAtLeast(0.05f)
    }

    fun setCropRect(left: Float, top: Float, right: Float, bottom: Float) {
        updateRecipe { current ->
            val minB = if (current.crop.isExpandEnabled) com.cleanlr.engine.CropGeometryEngine.EXPAND_MIN_BOUND else 0f
            val maxB = if (current.crop.isExpandEnabled) com.cleanlr.engine.CropGeometryEngine.EXPAND_MAX_BOUND else 1f
            val minSpan = com.cleanlr.engine.CropGeometryEngine.MIN_CROP_SPAN
            val cl = left.coerceIn(minB, maxB - minSpan)
            val ct = top.coerceIn(minB, maxB - minSpan)
            val cr = right.coerceIn(cl + minSpan, maxB)
            val cb = bottom.coerceIn(ct + minSpan, maxB)
            current.copy(crop = current.crop.copy(left = cl, top = ct, right = cr, bottom = cb))
        }
    }

    fun autoStraighten() {
        val bmp = _bitmap.value
        val currentAngle = _recipe.value.crop.straightenAngle
        if (kotlin.math.abs(currentAngle) >= 0.1f) {
            updateRecipe("Reset Straighten") {
                it.copy(crop = it.crop.copy(straightenAngle = 0.0f))
            }
            return
        }
        if (bmp == null) return
        viewModelScope.launch(Dispatchers.Default) {
            val detected = com.cleanlr.engine.CropGeometryEngine.analyzeStraightenAngle(bmp)
            withContext(Dispatchers.Main) {
                if (kotlin.math.abs(detected) < 0.05f) {
                    _exportStatus.value = "Horizon already level (0.00°)"
                } else {
                    updateRecipe("Auto Straighten") {
                        it.copy(crop = it.crop.copy(straightenAngle = detected))
                    }
                    _exportStatus.value = String.format(java.util.Locale.US, "Auto Straightened: %+.2f°", detected)
                }
            }
        }
    }

    fun toggleAspectLock() {
        updateRecipe("Toggle Aspect Lock") { current ->
            current.copy(crop = current.crop.copy(aspectLocked = !current.crop.aspectLocked))
        }
    }

    fun swapAspectRatioOrientation() {
        val crop = _recipe.value.crop
        val effAspect = currentEffectiveImageAspect()
        val currentRatioStr = crop.aspectRatio
        val currentNumeric = com.cleanlr.engine.CropGeometryEngine.parseAspectRatio(currentRatioStr, effAspect)
        if (currentNumeric != null && kotlin.math.abs(currentNumeric - 1f) > 0.01f) {
            val swappedLabel = if (currentRatioStr.equals("Original", ignoreCase = true)) {
                "Swapped"
            } else {
                com.cleanlr.engine.CropGeometryEngine.swapAspectLabel(currentRatioStr)
            }
            val swappedNumeric = 1f / currentNumeric
            val rect = com.cleanlr.engine.CropGeometryEngine.computeAspectCropRect(
                targetAspect = swappedNumeric,
                effectiveImageAspect = effAspect,
                isExpandEnabled = crop.isExpandEnabled
            )
            _aspectRatioGuide.value = swappedLabel
            updateRecipe("Swap Aspect Orientation") { current ->
                current.copy(
                    crop = current.crop.copy(
                        aspectRatio = swappedLabel,
                        aspectLocked = true,
                        left = rect.left,
                        top = rect.top,
                        right = rect.right,
                        bottom = rect.bottom
                    )
                )
            }
        } else {
            // Swap current free box's pixel aspect ratio
            val curW = (crop.right - crop.left).coerceAtLeast(0.08f)
            val curH = (crop.bottom - crop.top).coerceAtLeast(0.08f)
            val curPixAspect = (curW / curH) * effAspect
            val rect = com.cleanlr.engine.CropGeometryEngine.computeAspectCropRect(
                targetAspect = 1f / curPixAspect,
                effectiveImageAspect = effAspect,
                isExpandEnabled = crop.isExpandEnabled
            )
            updateRecipe("Swap Crop Orientation") { current ->
                current.copy(crop = current.crop.copy(left = rect.left, top = rect.top, right = rect.right, bottom = rect.bottom))
            }
        }
    }

    fun applyAspectRatio(ratioStr: String?) {
        val effAspect = currentEffectiveImageAspect()
        _aspectRatioGuide.value = ratioStr
        updateRecipe("Aspect Ratio: " + (ratioStr ?: "Free")) { current ->
            val targetAspect = com.cleanlr.engine.CropGeometryEngine.parseAspectRatio(ratioStr, effAspect)
            val newCrop = if (ratioStr == null || ratioStr.equals("Free", ignoreCase = true)) {
                current.crop.copy(aspectRatio = "Free", aspectLocked = false)
            } else if (ratioStr.equals("Original", ignoreCase = true)) {
                current.crop.copy(
                    aspectRatio = "Original",
                    aspectLocked = true,
                    left = 0f,
                    top = 0f,
                    right = 1f,
                    bottom = 1f
                )
            } else if (targetAspect != null) {
                val rect = com.cleanlr.engine.CropGeometryEngine.computeAspectCropRect(
                    targetAspect = targetAspect,
                    effectiveImageAspect = effAspect,
                    isExpandEnabled = current.crop.isExpandEnabled
                )
                current.crop.copy(
                    aspectRatio = ratioStr,
                    aspectLocked = true,
                    left = rect.left,
                    top = rect.top,
                    right = rect.right,
                    bottom = rect.bottom
                )
            } else {
                current.crop.copy(aspectRatio = ratioStr)
            }
            current.copy(crop = newCrop)
        }
    }

    fun rotateCrop(clockwise: Boolean) {
        val current = _recipe.value.crop.rotationDegrees
        val delta = if (clockwise) 90f else -90f
        val next = (current + delta + 360f) % 360f
        updateRecipe("Rotate ${if (clockwise) "CW" else "CCW"}") {
            it.copy(crop = it.crop.copy(rotationDegrees = next))
        }
    }

    fun flipCrop(horizontal: Boolean) {
        updateRecipe(if (horizontal) "Flip Horizontal" else "Flip Vertical") {
            if (horizontal) {
                it.copy(crop = it.crop.copy(flipHorizontal = !it.crop.flipHorizontal))
            } else {
                it.copy(crop = it.crop.copy(flipVertical = !it.crop.flipVertical))
            }
        }
    }

    fun setStraightenAngle(angle: Float) {
        updateRecipe {
            it.copy(crop = it.crop.copy(straightenAngle = angle.coerceIn(-45f, 45f)))
        }
    }

    fun setCropAspectRatio(aspectRatio: String) {
        applyAspectRatio(aspectRatio)
    }

    fun resetCrop() {
        _aspectRatioGuide.value = null
        updateRecipe("Reset Crop") {
            it.copy(crop = CropAdjustments())
        }
    }

    fun resetGeometryOnly() {
        updateRecipe("Reset Geometry") {
            it.copy(
                crop = it.crop.copy(
                    uprightMode = "Off",
                    constrainCrop = false,
                    distortion = 0f,
                    verticalPerspective = 0f,
                    horizontalPerspective = 0f,
                    geometryRotate = 0f,
                    geometryAspect = 0f,
                    geometryScale = 100f,
                    geometryXOffset = 0f,
                    geometryYOffset = 0f,
                    guidedLines = emptyList()
                )
            )
        }
    }

    fun setExpandEnabled(enabled: Boolean) {
        updateRecipe(if (enabled) "Enable Expand" else "Disable Expand") { current ->
            val c = current.crop
            val updatedCrop = if (!enabled) {
                // Clamp crop boundaries cleanly back inside [0..1] when disabling Expand
                val l = c.left.coerceIn(0f, 0.92f)
                val t = c.top.coerceIn(0f, 0.92f)
                val r = c.right.coerceIn(l + 0.08f, 1f)
                val b = c.bottom.coerceIn(t + 0.08f, 1f)
                c.copy(isExpandEnabled = false, left = l, top = t, right = r, bottom = b)
            } else {
                c.copy(isExpandEnabled = true)
            }
            current.copy(crop = updatedCrop)
        }
    }

    fun setExpandAiMode(modeId: String) {
        updateRecipe("Expand Mode") { r -> r.copy(crop = r.crop.copy(expandAiMode = modeId)) }
    }

    fun triggerGenerativeExpandPreview() {
        val bmp = _bitmap.value ?: return
        val region = com.cleanlr.engine.GenerativeExpandEngine.computeExpandRegion(
            _recipe.value.crop, bmp.width, bmp.height
        )
        if (!region.hasExpansion) {
            _exportStatus.value = "Drag crop handles outward onto checkerboard to expand"
            return
        }
        val expandMode = com.cleanlr.engine.GenerativeExpandEngine.ExpandAiMode.fromId(_recipe.value.crop.expandAiMode)
        val cfg = _genAiConfig.value
        val hasConnectedLanBridge = discoveredLanServers.value.isNotEmpty() &&
            cfg.backend == com.cleanlr.engine.GenerativeAiBackend.LOCAL_LAN_BRIDGE &&
            cfg.isReady
        val hasCloudKey = cfg.backend != com.cleanlr.engine.GenerativeAiBackend.LOCAL_LAN_BRIDGE && cfg.isReady
        val useRemoteServer = hasConnectedLanBridge || hasCloudKey

        _isGenAiProcessing.value = true
        _exportStatus.value = if (useRemoteServer) {
            "Desktop LAN / FLUX generating expansion (${region.outputWidth}×${region.outputHeight})..."
        } else {
            "${expandMode.label} outpainting (${region.outputWidth}×${region.outputHeight})..."
        }

        viewModelScope.launch(Dispatchers.Default) {
            try {
                var expandedResultBmp: Bitmap? = null
                var statusMsg = ""

                if (useRemoteServer) {
                    val provider = com.cleanlr.engine.FluxFillExpandProvider(cfg)
                    com.cleanlr.engine.GenerativeExpandEngine.activeProvider = provider
                    val (padded, mask) = com.cleanlr.engine.GenerativeExpandEngine.buildOutpaintInputs(bmp, region)
                    val remoteRes = provider.generateExpansion(padded, mask, region)
                    if (remoteRes.isSuccess) {
                        expandedResultBmp = remoteRes.getOrNull()
                        statusMsg = if (cfg.usePoissonBlending) {
                            "LAN / FLUX Expand applied with Poisson Blending!"
                        } else {
                            "LAN / FLUX Expand applied!"
                        }
                    }
                }

                // On-Demand Mobile AI Expand: Fast Mode (LaMa FP16) vs Generative Mode (SD-Turbo Inpaint INT8)
                if (expandedResultBmp == null) {
                    val requiredExpandModels = if (expandMode == com.cleanlr.engine.GenerativeExpandEngine.ExpandAiMode.FAST_LAMA) {
                        listOf(com.cleanlr.ai.ModelRegistry.ID_LAMA)
                    } else {
                        listOf(
                            com.cleanlr.ai.ModelRegistry.ID_SD_VAE_ENCODER,
                            com.cleanlr.ai.ModelRegistry.ID_SD_TURBO_INPAINT,
                            com.cleanlr.ai.ModelRegistry.ID_SD_VAE_DECODER
                        )
                    }
                    modelManager.ensureModelsReady(requiredExpandModels)

                    val offlineOut = com.cleanlr.ai.AiVisionPipeline.runOfflineMobileExpand(
                        originalBitmap = bmp,
                        region = region,
                        modelManager = modelManager,
                        expandMode = expandMode,
                        onProgress = { msg -> _exportStatus.value = msg }
                    )
                    expandedResultBmp = offlineOut.bitmap
                    val modeTag = if (offlineOut.usedNativeOnnx) "${expandMode.label} (${offlineOut.delegateName})" else "${expandMode.label} Multi-Band"
                    statusMsg = "$modeTag Expand applied (${offlineOut.tilesProcessed} tiles, multi-band seam blend)!"
                }

                withContext(Dispatchers.Main) {
                    _isGenAiProcessing.value = false
                    pushBitmapUndoSnapshot(bmp)
                    _bitmap.value = expandedResultBmp
                    updateRecipe("Apply Generative Expand") {
                        it.copy(crop = it.crop.copy(left = 0f, top = 0f, right = 1f, bottom = 1f, isExpandEnabled = false))
                    }
                    _exportStatus.value = statusMsg
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _isGenAiProcessing.value = false
                    _exportStatus.value = "Expand failed: ${e.message}"
                }
            }
        }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // SOTA FLUX.1 FILL + POISSON BLENDING (GENERATIVE REMOVE & SERVER CONFIG)
    // ═════════════════════════════════════════════════════════════════════════

    fun openGenAiSettingsDialog() {
        _showGenAiSettingsDialog.value = true
    }

    fun dismissGenAiSettingsDialog() {
        _showGenAiSettingsDialog.value = false
    }

    fun openModelManagerSheet() {
        modelManager.refreshAllStates()
        _showModelManagerSheet.value = true
    }

    fun dismissModelManagerSheet() {
        lanBridge.stopDiscovery()
        _showModelManagerSheet.value = false
    }

    fun downloadByomModel(modelId: String) {
        viewModelScope.launch {
            val res = modelManager.downloadModel(modelId)
            res.onSuccess {
                _exportStatus.value = "Downloaded & verified ${modelId} (SHA-256 OK)"
            }.onFailure { err ->
                if (err.message != "Download paused") {
                    _exportStatus.value = "Download error: ${err.message}"
                }
            }
        }
    }

    fun pauseByomModelDownload(modelId: String) {
        modelManager.pauseDownload(modelId)
    }

    fun clearDownloadProgressBanner() {
        modelManager.clearDownloadBanner()
    }

    fun importLocalByomModel(modelId: String, uri: Uri) {
        viewModelScope.launch {
            val res = modelManager.importLocalModel(modelId, uri)
            res.onSuccess {
                _exportStatus.value = "Imported local model: ${it.name}"
            }.onFailure { err ->
                _exportStatus.value = "Import failed: ${err.message}"
            }
        }
    }

    fun deleteByomModel(modelId: String) {
        modelManager.deleteModel(modelId)
        _exportStatus.value = "Removed model $modelId from storage"
    }

    /**
     * Persists a custom HTTPS base URL folder so missing ONNX models can download cleanly on demand.
     */
    fun saveCustomModelBaseUrl(baseUrl: String) {
        modelManager.setCustomBaseUrl(baseUrl)
        val clean = modelManager.getCustomBaseUrl()
        _exportStatus.value = if (clean.isNotEmpty()) {
            "Saved AI model base URL"
        } else {
            "Cleared custom AI model base URL"
        }
    }

    /**
     * Copies the local ADB sideload command for `hosted_ai_models/` to device clipboard.
     */
    fun copyModelSideloadCommand(context: Context) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
        clipboard?.setPrimaryClip(
            android.content.ClipData.newPlainText(
                "StudioRAW ADB Sideload",
                com.cleanlr.ai.ModelRegistry.SIDELOAD_ADB_COMMAND
            )
        )
        showTransientToast("Copied ADB push command for /sdcard/Download/cleanlr_ai_models/")
    }

    fun startLanBridgeScan() {
        lanBridge.startDiscovery()
        _exportStatus.value = "Scanning Wi-Fi LAN for StudioRAW Desktop (mDNS)..."
    }

    fun connectLanServer(server: com.cleanlr.ai.DiscoveredLanServer) {
        val cfg = _genAiConfig.value.copy(
            backend = com.cleanlr.engine.GenerativeAiBackend.LOCAL_LAN_BRIDGE,
            endpointUrl = server.endpointUrl,
            modelId = server.modelName,
            apiKey = ""
        )
        saveGenAiConfig(cfg)
        _exportStatus.value = "Connected to LAN Desktop: ${server.serviceName}"
    }

    fun cancelLensBlurDepthDetection() {
        lensBlurDepthJob?.cancel()
        lensBlurDepthJob = null
        _isLensBlurDetecting.value = false
    }

    /**
     * Phase 3: Builds the complete 5-Stage Optical Lens Blur Pack sequentially:
     * BiRefNet AlphaMatte -> DepthAnythingV2 16-bit Depth -> LaMa Clean-Plate -> Noise Sigma.
     * Runs non-blocking on its own cancellable job (never blocks UI touches with GenAI modal).
     */
    fun buildOpticalCleanPlateAndDepth() {
        val bmp = _bitmap.value ?: return
        if (_isLensBlurDetecting.value || _opticalBlurPack.value != null) return
        val gen = photoGeneration.get()
        _isLensBlurDetecting.value = true
        lensBlurDepthJob?.cancel()
        lensBlurDepthJob = viewModelScope.launch(Dispatchers.Default) {
            try {
                modelManager.ensureModelsReady(
                    listOf(
                        com.cleanlr.ai.ModelRegistry.ID_BIREFNET_LITE,
                        com.cleanlr.ai.ModelRegistry.ID_DEPTH_ANYTHING_V2,
                        com.cleanlr.ai.ModelRegistry.ID_LAMA
                    )
                )
                var pack = com.cleanlr.ai.AiVisionPipeline.buildOpticalBlurPack(
                    bitmap = bmp,
                    modelManager = modelManager,
                    onProgress = { msg -> _opticalStageStatus.value = msg }
                )
                val origDepth = pack.depthMap16Bit
                val savedStrokes = _recipe.value.blur.depthRefinements
                if (savedStrokes.isNotEmpty()) {
                    for (s in savedStrokes) {
                        val prevDepth = pack.depthMap16Bit
                        pack = com.cleanlr.ai.AiVisionPipeline.paintDepthRefinement(
                            pack = pack,
                            normX = s.normX,
                            normY = s.normY,
                            radiusNorm = (s.radius / 250f).coerceIn(0.02f, 0.25f),
                            feather = s.feather,
                            flow = s.flow,
                            targetDepthZ = s.targetDepth,
                            isFocusBrush = kotlin.math.abs(s.targetDepth - ((_recipe.value.blur.focalRangeStart + _recipe.value.blur.focalRangeEnd) * 0.5f)) < 0.25f,
                            sourceBitmap = bmp,
                            autoMask = s.autoMask
                        )
                        if (prevDepth !== origDepth && prevDepth !== pack.depthMap16Bit && !prevDepth.isRecycled) {
                            prevDepth.recycle()
                        }
                    }
                    if (origDepth !== pack.depthMap16Bit && !origDepth.isRecycled) {
                        origDepth.recycle()
                    }
                }
                withContext(Dispatchers.Main) {
                    if (photoGeneration.get() != gen) {
                        _isLensBlurDetecting.value = false
                        return@withContext
                    }
                    _opticalBlurPack.value = pack
                    _depthHistogramBins.value = com.cleanlr.ai.AiVisionPipeline.computeDepthHistogramBins(pack.depthMap16Bit)
                    _opticalStageStatus.value = "Depth ready"
                    _isLensBlurDetecting.value = false
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                withContext(Dispatchers.Main) {
                    _isLensBlurDetecting.value = false
                }
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _isLensBlurDetecting.value = false
                    _opticalStageStatus.value = "Depth unavailable: ${e.message}"
                }
            }
        }
    }

    /**
     * Beat-Lightroom Feature: Exports the current EditRecipe as a 33x33x33 Adobe / DaVinci Resolve .cube 3D LUT.
     */
    fun exportCube3dLut(title: String = "StudioRAW Look") {
        val current = _recipe.value
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val context = getApplication<Application>()
                val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
                val fileName = "StudioRAW_LUT_$stamp.cube"
                val lutText = com.cleanlr.engine.stage.CubeLutExporter.generateCubeString(current, title, size = 33)

                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Downloads.DISPLAY_NAME, fileName)
                        put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                        put(android.provider.MediaStore.Downloads.RELATIVE_PATH, "${android.os.Environment.DIRECTORY_DOWNLOADS}/StudioRAW_LUTs")
                    }
                    val resolver = context.contentResolver
                    val outUri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    if (outUri != null) {
                        resolver.openOutputStream(outUri)?.use { os ->
                            os.write(lutText.toByteArray(Charsets.UTF_8))
                        }
                    }
                } else {
                    val dir = java.io.File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS), "StudioRAW_LUTs")
                    com.cleanlr.engine.stage.CubeLutExporter.exportToCubeFile(current, java.io.File(dir, fileName), title, size = 33)
                }
                withContext(Dispatchers.Main) {
                    showTransientToast("Exported 3D LUT: $fileName")
                }
            } catch (e: Throwable) {
                withContext(Dispatchers.Main) {
                    showTransientToast("LUT export failed: ${e.message ?: "Unknown error"}")
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        imageLoadJob?.cancel()
        lensBlurDepthJob?.cancel()
        maskEvalJobs.values.forEach { it.cancel() }
        maskEvalJobs.clear()
        transientToastJob?.cancel()
        bitmapUndoStack.clear()
        lanBridge.stopDiscovery()
        com.cleanlr.ai.OnnxSessionManager.releaseInactiveSessions()
    }

    fun saveGenAiConfig(config: com.cleanlr.engine.GenerativeAiConfig) {
        _genAiConfig.value = config
        com.cleanlr.engine.GenerativeAiConfigStore.save(getApplication<Application>(), config)
        com.cleanlr.engine.GenerativeExpandEngine.activeProvider =
            if (config.isReady) com.cleanlr.engine.FluxFillExpandProvider(config)
            else com.cleanlr.engine.GenerativeExpandEngine.OfflineLamaExpandProvider(getApplication<Application>())
        _showGenAiSettingsDialog.value = false
        _exportStatus.value = "Saved AI Engine: ${config.backend.displayName}"
    }

    fun setUseGenerativeAiRemove(enabled: Boolean) {
        _useGenerativeAiRemove.value = enabled
    }

    fun setRemoveToolMode(mode: com.cleanlr.engine.RemoveToolMode) {
        _removeToolMode.value = mode
        _isRefineEraseMode.value = false
        if (mode == com.cleanlr.engine.RemoveToolMode.REMOVE) {
            _healCloneSourceNorm.value = null
        } else if (_removeBrushPoints.value.isNotEmpty() && _healCloneSourceNorm.value == null) {
            val avgX = _removeBrushPoints.value.map { it.x }.average().toFloat()
            val avgY = _removeBrushPoints.value.map { it.y }.average().toFloat()
            val sx = if (avgX < 0.72f) (avgX + 0.16f).coerceIn(0.05f, 0.95f) else (avgX - 0.16f).coerceIn(0.05f, 0.95f)
            _healCloneSourceNorm.value = Pair(sx, avgY.coerceIn(0.05f, 0.95f))
        }
    }

    fun setHealFeather(value: Float) {
        _healFeather.value = value.coerceIn(0f, 100f)
    }

    fun setHealOpacity(value: Float) {
        _healOpacity.value = value.coerceIn(0f, 100f)
    }

    fun setDetectObjectsRemove(enabled: Boolean) {
        _detectObjectsRemove.value = enabled
    }

    fun setRemoveShadows(enabled: Boolean) {
        _removeShadows.value = enabled
    }

    fun toggleRefineEraseMode() {
        _isRefineEraseMode.value = !_isRefineEraseMode.value
    }

    fun setHealCloneSourceNorm(nx: Float, ny: Float) {
        _healCloneSourceNorm.value = Pair(nx.coerceIn(0.02f, 0.98f), ny.coerceIn(0.02f, 0.98f))
    }

    fun addRemoveBrushPoint(normX: Float, normY: Float, isNewStroke: Boolean = false) {
        val cx = normX.coerceIn(0f, 1f)
        val cy = normY.coerceIn(0f, 1f)
        val curRadius = _brushSize.value.coerceIn(4f, 100f)

        if (_isRefineEraseMode.value) {
            val eraseRadiusNorm = (curRadius / 360f).coerceIn(0.015f, 0.25f)
            _removeBrushPoints.value = _removeBrushPoints.value.filter { pt ->
                kotlin.math.hypot(pt.x - cx, pt.y - cy) > eraseRadiusNorm
            }
            if (_removeBrushPoints.value.isEmpty()) {
                _isRefineEraseMode.value = false
                _healCloneSourceNorm.value = null
                _removeStrokeBreakIndices.value = emptySet()
            }
            return
        }

        val existing = _removeBrushPoints.value
        val added = ArrayList<BrushStrokePoint>()
        if (isNewStroke || existing.isEmpty()) {
            _removeStrokeBreakIndices.value = _removeStrokeBreakIndices.value + existing.size
            added.add(BrushStrokePoint(x = cx, y = cy, radius = curRadius))
        } else {
            val prev = existing.last()
            val dx = cx - prev.x
            val dy = cy - prev.y
            val dist = kotlin.math.hypot(dx, dy)
            // Dense sub-radius interpolation prevents dot-dot gaps during fast finger swipes
            val stepNorm = ((curRadius / 400f) * 0.22f).coerceIn(0.0035f, 0.018f)
            val steps = kotlin.math.ceil(dist / stepNorm).toInt().coerceIn(1, 36)
            for (s in 1..steps) {
                val t = s.toFloat() / steps.toFloat()
                added.add(
                    BrushStrokePoint(
                        x = (prev.x + dx * t).coerceIn(0f, 1f),
                        y = (prev.y + dy * t).coerceIn(0f, 1f),
                        radius = curRadius
                    )
                )
            }
        }
        _removeBrushPoints.value = existing + added

        // Auto-place draggable Lightroom source pin for Heal & Clone on first painted stroke
        if (_removeToolMode.value != com.cleanlr.engine.RemoveToolMode.REMOVE && _healCloneSourceNorm.value == null) {
            val sx = if (cx < 0.72f) (cx + 0.16f).coerceIn(0.05f, 0.95f) else (cx - 0.16f).coerceIn(0.05f, 0.95f)
            _healCloneSourceNorm.value = Pair(sx, cy.coerceIn(0.05f, 0.95f))
        }
    }

    fun clearRemoveBrushPoints() {
        _removeBrushPoints.value = emptyList()
        _removeStrokeBreakIndices.value = emptySet()
        _isRefineEraseMode.value = false
        _healCloneSourceNorm.value = null
    }

    /**
     * Floating "Remove extra people" pill action:
     * Uses bundled BiRefNet-Lite + LaMa FP16 to clean peripheral background clutter/bystanders
     * while preserving the primary centered portrait subject.
     */
    fun executeRemoveExtraPeople() {
        val bmp = _bitmap.value ?: return
        if (_isGenAiProcessing.value) return
        _isGenAiProcessing.value = true
        _exportStatus.value = "Detecting & removing background bystanders (Offline AI)..."

        viewModelScope.launch(Dispatchers.Default) {
            try {
                // Sample edge peripheral bystanders while protecting center subject
                val pack = com.cleanlr.ai.AiVisionPipeline.buildOpticalBlurPack(
                    bitmap = bmp,
                    modelManager = modelManager,
                    onProgress = { msg -> _exportStatus.value = "Remove extra people: $msg" }
                )
                // Synthesize peripheral distraction mask along outer left/right margins (keeping main subject untouched)
                val w = bmp.width
                val h = bmp.height
                val alphaScaled = Bitmap.createScaledBitmap(pack.alphaMatte, w, h, true)
                val cleanScaled = Bitmap.createScaledBitmap(pack.cleanBackgroundPlate, w, h, true)
                val origPx = IntArray(w * h)
                val alphaPx = IntArray(w * h)
                val cleanPx = IntArray(w * h)
                bmp.getPixels(origPx, 0, w, 0, 0, w, h)
                alphaScaled.getPixels(alphaPx, 0, w, 0, 0, w, h)
                cleanScaled.getPixels(cleanPx, 0, w, 0, 0, w, h)

                val outPx = origPx.copyOf()
                var modified = 0
                for (y in 0 until h) {
                    val ny = y.toFloat() / h
                    val row = y * w
                    for (x in 0 until w) {
                        val nx = x.toFloat() / w
                        val inPeriphery = (nx < 0.22f || nx > 0.78f) && ny in 0.25f..0.92f
                        if (!inPeriphery) continue
                        val a = android.graphics.Color.red(alphaPx[row + x]) / 255f
                        if (a > 0.45f) {
                            // Secondary foreground figure detected in outer margin -> replace cleanly with LaMa plate
                            outPx[row + x] = cleanPx[row + x]
                            modified++
                        }
                    }
                }
                alphaScaled.recycle()
                cleanScaled.recycle()
                pack.decontaminatedForeground.recycle()
                pack.cleanBackgroundPlate.recycle()
                pack.alphaMatte.recycle()
                pack.depthMap16Bit.recycle()

                withContext(Dispatchers.Main) {
                    _isGenAiProcessing.value = false
                    if (modified > 32) {
                        val updated = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                            setPixels(outPx, 0, w, 0, 0, w, h)
                        }
                        pushBitmapUndoSnapshot(bmp)
                        _bitmap.value = updated
                        _exportStatus.value = "Removed peripheral extra people (Offline LaMa FP16)!"
                    } else {
                        _exportStatus.value = "No extra background people detected — brush over any object to remove"
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _isGenAiProcessing.value = false
                    _exportStatus.value = "Remove extra people failed: ${e.message}"
                }
            }
        }
    }

    /**
     * Extended Distraction Removal & Smart Crop:
     * "wires" (overhead powerlines), "dust" (sensor spots), "reflections" (glass glare), or "smart_crop".
     */
    fun executeDistractionOrSmartAction(kind: String) {
        val bmp = _bitmap.value ?: return
        if (_isGenAiProcessing.value) return
        if (kind == "smart_crop") {
            val suggestion = com.cleanlr.ai.AiExtendedPipelines.computeAutoSmartCropRect(bmp)
            setCropRect(suggestion.left, suggestion.top, suggestion.right, suggestion.bottom)
            _exportStatus.value = "Auto Smart Crop: ${suggestion.reason}"
            return
        }
        _isGenAiProcessing.value = true
        _exportStatus.value = "Detecting & removing $kind (Offline AI)..."
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val w = bmp.width
                val h = bmp.height
                val outBmp = when (kind) {
                    "reflections" -> com.cleanlr.ai.AiExtendedPipelines.reduceWindowReflections(bmp, 0.7f)
                    "wires", "dust" -> {
                        val mask = if (kind == "wires") {
                            com.cleanlr.ai.AiExtendedPipelines.detectPowerlinesMaskNeural(
                                getApplication<android.app.Application>().applicationContext,
                                bmp,
                                modelManager
                            )
                        } else {
                            com.cleanlr.ai.AiExtendedPipelines.detectSensorDustMask(bmp)
                        }
                        // Sample detected distraction pixels into thinned BrushStrokePoints for true LaMa + Poisson inpaint
                        val strokes = ArrayList<com.cleanlr.model.BrushStrokePoint>()
                        val stride = if (kind == "wires") 6 else 4
                        val strokeRadius = if (kind == "wires") 14f else 18f
                        for (y in 2 until h - 2 step stride) {
                            val row = y * w
                            for (x in 2 until w - 2 step stride) {
                                if (mask[row + x] > 0.25f) {
                                    strokes.add(
                                        com.cleanlr.model.BrushStrokePoint(
                                            x = x.toFloat() / w.coerceAtLeast(1),
                                            y = y.toFloat() / h.coerceAtLeast(1),
                                            radius = strokeRadius,
                                            feather = 45f,
                                            flow = 100f
                                        )
                                    )
                                    if (strokes.size >= 450) break
                                }
                            }
                            if (strokes.size >= 450) break
                        }
                        if (strokes.isEmpty()) {
                            bmp.copy(Bitmap.Config.ARGB_8888, false)
                        } else {
                            com.cleanlr.ai.AiVisionPipeline.runOfflineLamaRemove(
                                originalBitmap = bmp,
                                strokes = strokes,
                                modelManager = modelManager,
                                variationSeed = 0,
                                dilateShadows = (kind == "dust")
                            )
                        }
                    }
                    else -> bmp.copy(Bitmap.Config.ARGB_8888, false)
                }
                withContext(Dispatchers.Main) {
                    _isGenAiProcessing.value = false
                    pushBitmapUndoSnapshot(bmp)
                    _bitmap.value = outBmp
                    _exportStatus.value = "Applied offline $kind removal!"
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _isGenAiProcessing.value = false
                    _exportStatus.value = "Distraction removal failed: ${e.message}"
                }
            }
        }
    }

    private fun pushBitmapUndoSnapshot(bmp: Bitmap) {
        val gen = photoGeneration.get()
        viewModelScope.launch(bitmapUndoDispatcher) {
            if (photoGeneration.get() != gen) return@launch
            bitmapUndoStack.push(bmp)
            _canUndoGenerativeEdit.value = bitmapUndoStack.isNotEmpty()
        }
    }

    fun undoLastGenerativeEdit() {
        val gen = photoGeneration.get()
        val key = currentPhotoKey()
        viewModelScope.launch(bitmapUndoDispatcher) {
            if (photoGeneration.get() != gen) return@launch
            val prev = bitmapUndoStack.pop() ?: return@launch
            val stackEmptyNow = bitmapUndoStack.isEmpty()
            _canUndoGenerativeEdit.value = !stackEmptyNow
            withContext(Dispatchers.Main) {
                if (photoGeneration.get() != gen) return@withContext
                _bitmap.value = prev
                _removeVariations.value = emptyList()
                _selectedVariationIndex.value = 0
                _exportStatus.value = "Restored photo before Generative edit"
            }
            if (stackEmptyNow) {
                documentStore.deleteRetouchedBitmap(key)
            } else {
                documentStore.saveRetouchedBitmap(key, prev)
            }
        }
    }

    /**
     * Runs on-device edge-preserving AI Denoise on the active photo bitmap and stores
     * an undo snapshot + persisted retouched plate.
     */
    fun applyAiDenoise(amount: Float = 50f) {
        val bmp = _bitmap.value ?: return
        val clamped = amount.coerceIn(0f, 100f)
        if (clamped <= 0.5f) {
            showTransientToast("Increase AI Denoise amount above 0")
            return
        }
        if (_isAiDenoiseProcessing.value) return
        _isAiDenoiseProcessing.value = true
        _exportStatus.value = "Running AI Denoise (${clamped.toInt()}%)..."
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val updated = com.cleanlr.engine.AiDenoiseEngine.denoiseBitmapWithOnnxFallback(getApplication(), bmp, clamped)
                withContext(Dispatchers.Main) {
                    pushBitmapUndoSnapshot(bmp)
                    _bitmap.value = updated
                    _isAiDenoiseProcessing.value = false
                    _exportStatus.value = "AI Denoise (${clamped.toInt()}%) applied"
                }
                val key = currentPhotoKey()
                withContext(Dispatchers.IO) {
                    documentStore.saveRetouchedBitmap(key, updated)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _isAiDenoiseProcessing.value = false
                    _exportStatus.value = "AI Denoise failed: ${e.message}"
                }
            }
        }
    }

    fun selectRemoveVariation(index: Int) {
        val vars = _removeVariations.value
        if (index !in vars.indices) return
        _selectedVariationIndex.value = index
        val selectedBmp = vars[index]
        _bitmap.value = selectedBmp
        val key = currentPhotoKey()
        viewModelScope.launch(Dispatchers.IO) {
            documentStore.saveRetouchedBitmap(key, selectedBmp)
        }
        showTransientToast("Variation ${index + 1} of ${vars.size}")
    }

    fun canUndoGenerativeEdit(): Boolean = _canUndoGenerativeEdit.value || bitmapUndoStack.isNotEmpty()

    fun executeRemoveStrokes(customPrompt: String? = null) {
        val bmp = _bitmap.value ?: return
        val strokes = _removeBrushPoints.value
        if (strokes.isEmpty()) {
            _exportStatus.value = "Paint over an area on the photo first"
            return
        }

        val activeMode = _removeToolMode.value
        val featherVal = _healFeather.value
        val opacityVal = _healOpacity.value
        val sourcePin = _healCloneSourceNorm.value
        val detectObj = _detectObjectsRemove.value

        // ── MODE: HEAL or CLONE (Instant On-Device Spot Heal / Clone Stamp) ──
        if (activeMode == com.cleanlr.engine.RemoveToolMode.HEAL || activeMode == com.cleanlr.engine.RemoveToolMode.CLONE) {
            _isGenAiProcessing.value = true
            _exportStatus.value = if (activeMode == com.cleanlr.engine.RemoveToolMode.HEAL) {
                "Applying Content-Aware Heal (Feather ${featherVal.toInt()}%, Opacity ${opacityVal.toInt()}%)..."
            } else {
                "Applying Clone Stamp (Feather ${featherVal.toInt()}%, Opacity ${opacityVal.toInt()}%)..."
            }
            viewModelScope.launch(Dispatchers.Default) {
                try {
                    val updated = if (activeMode == com.cleanlr.engine.RemoveToolMode.HEAL) {
                        com.cleanlr.engine.HealCloneEngine.applyHeal(
                            originalBitmap = bmp,
                            strokes = strokes,
                            feather = featherVal,
                            opacity = opacityVal,
                            sourceNorm = sourcePin
                        )
                    } else {
                        com.cleanlr.engine.HealCloneEngine.applyClone(
                            originalBitmap = bmp,
                            strokes = strokes,
                            feather = featherVal,
                            opacity = opacityVal,
                            sourceNorm = sourcePin
                        )
                    }
                    withContext(Dispatchers.Main) {
                        pushBitmapUndoSnapshot(bmp)
                        _bitmap.value = updated
                        _removeVariations.value = emptyList()
                        _selectedVariationIndex.value = 0
                        _removeBrushPoints.value = emptyList()
                        _healCloneSourceNorm.value = null
                        _isRefineEraseMode.value = false
                        _isGenAiProcessing.value = false
                        _exportStatus.value = "${activeMode.label} applied!"
                    }
                    val key = currentPhotoKey()
                    withContext(Dispatchers.IO) {
                        documentStore.saveRetouchedBitmap(key, updated)
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        _isGenAiProcessing.value = false
                        _exportStatus.value = "${activeMode.label} failed: ${e.message}"
                    }
                }
            }
            return
        }

        // ── MODE: REMOVE (Generative AI LaMa FP16 / Optional LAN FLUX / Local Poisson + Optional MobileSAM Detect Objects) ──
        val cfg = _genAiConfig.value
        val hasConnectedLanBridge = discoveredLanServers.value.isNotEmpty() &&
            cfg.backend == com.cleanlr.engine.GenerativeAiBackend.LOCAL_LAN_BRIDGE &&
            cfg.isReady
        val hasCloudKey = cfg.backend != com.cleanlr.engine.GenerativeAiBackend.LOCAL_LAN_BRIDGE && cfg.isReady
        val useGenAi = _useGenerativeAiRemove.value
        val includeShadows = _removeShadows.value
        val useRemoteFlux = useGenAi && (hasConnectedLanBridge || hasCloudKey)

        _isGenAiProcessing.value = true
        _exportStatus.value = when {
            useRemoteFlux -> "Extracting Crop+Mask ROI & calling Desktop LAN / FLUX..."
            useGenAi && detectObj -> "Detecting object (MobileSAM INT8) & removing via LaMa FP16..."
            useGenAi -> "Running Bundled Offline LaMa FP16 + Poisson Blending..."
            else -> "Running instant Content-Aware Poisson Remove..."
        }

        viewModelScope.launch(Dispatchers.Default) {
            val extracted = com.cleanlr.engine.RoiPatchExtractor.extractRemoveRoi(bmp, strokes)
            if (extracted == null) {
                withContext(Dispatchers.Main) {
                    _isGenAiProcessing.value = false
                    _exportStatus.value = "Invalid mask region"
                }
                return@launch
            }

            try {
                if (useGenAi) {
                    val req = buildList {
                        if (detectObj) add(com.cleanlr.ai.ModelRegistry.ID_MOBILESAM)
                        add(com.cleanlr.ai.ModelRegistry.ID_LAMA)
                    }
                    modelManager.ensureModelsReady(req)
                }
                // If Detect Objects is ON, snap mask to object silhouette via MobileSAM INT8
                val baseMask: Bitmap = if (detectObj) {
                    val avgX = strokes.map { it.x }.average().toFloat()
                    val avgY = strokes.map { it.y }.average().toFloat()
                    val samMask = com.cleanlr.ai.AiVisionPipeline.segmentInteractive(
                        bitmap = bmp,
                        modelManager = modelManager,
                        tapNormX = avgX,
                        tapNormY = avgY
                    )
                    val croppedSam = Bitmap.createScaledBitmap(samMask, bmp.width, bmp.height, true)
                    samMask.recycle()
                    val roiSam = Bitmap.createBitmap(
                        croppedSam,
                        extracted.roiBounds.left,
                        extracted.roiBounds.top,
                        extracted.roiBounds.width,
                        extracted.roiBounds.height
                    )
                    croppedSam.recycle()
                    val rw = extracted.binaryMask.width
                    val rh = extracted.binaryMask.height
                    val merged = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888)
                    val bPx = IntArray(rw * rh)
                    val sPx = IntArray(rw * rh)
                    extracted.binaryMask.getPixels(bPx, 0, rw, 0, 0, rw, rh)
                    val scaledRoiSam = Bitmap.createScaledBitmap(roiSam, rw, rh, true)
                    roiSam.recycle()
                    scaledRoiSam.getPixels(sPx, 0, rw, 0, 0, rw, rh)
                    scaledRoiSam.recycle()
                    for (i in bPx.indices) {
                        if (android.graphics.Color.red(sPx[i]) > 140) bPx[i] = android.graphics.Color.WHITE
                    }
                    merged.setPixels(bPx, 0, rw, 0, 0, rw, rh)
                    merged
                } else {
                    extracted.binaryMask
                }

                val effectiveMask: Bitmap = if (includeShadows) {
                    com.cleanlr.ai.AiVisionPipeline.dilateMaskWithShadows(extracted.croppedImage, baseMask).also {
                        if (baseMask !== extracted.binaryMask && !baseMask.isRecycled) baseMask.recycle()
                    }
                } else {
                    baseMask
                }

                var usedRemote = false
                var precomputedGenAiVariations: List<Bitmap>? = null
                val updatedBitmap: Bitmap = when {
                    useRemoteFlux -> {
                        val client = com.cleanlr.engine.FluxFillClient(cfg)
                        val patchResult = client.generatePatch(
                            croppedImage = extracted.croppedImage,
                            binaryMask = effectiveMask,
                            prompt = customPrompt?.takeIf { it.isNotBlank() }
                                ?: com.cleanlr.engine.FluxFillClient.DEFAULT_REMOVE_PROMPT,
                            mode = "remove",
                            uploadWidth = extracted.uploadWidth,
                            uploadHeight = extracted.uploadHeight
                        )
                        if (patchResult.isSuccess) {
                            usedRemote = true
                            val patch = patchResult.getOrThrow()
                            val blended = com.cleanlr.engine.PoissonBlender.blendPatchIntoOriginal(
                                originalBitmap = bmp,
                                sourcePatch = patch,
                                maskBitmap = effectiveMask,
                                offsetX = extracted.roiBounds.left,
                                offsetY = extracted.roiBounds.top,
                                iterations = if (cfg.usePoissonBlending) 120 else 1,
                                mixedGradients = false
                            )
                            patch.recycle()
                            blended
                        } else {
                            val vars = com.cleanlr.ai.AiVisionPipeline.runOfflineLamaRemoveVariations(
                                originalBitmap = bmp,
                                strokes = strokes,
                                modelManager = modelManager,
                                dilateShadows = includeShadows
                            )
                            precomputedGenAiVariations = vars
                            vars.firstOrNull() ?: bmp
                        }
                    }
                    useGenAi -> {
                        val vars = com.cleanlr.ai.AiVisionPipeline.runOfflineLamaRemoveVariations(
                            originalBitmap = bmp,
                            strokes = strokes,
                            modelManager = modelManager,
                            dilateShadows = includeShadows
                        )
                        precomputedGenAiVariations = vars
                        vars.firstOrNull() ?: bmp
                    }
                    else -> {
                        val localPatch = com.cleanlr.engine.PoissonBlender.localContentAwareRemove(
                            originalBitmap = extracted.croppedImage,
                            maskBitmap = effectiveMask,
                            offsetX = 0,
                            offsetY = 0,
                            iterations = 180
                        )
                        com.cleanlr.engine.PoissonBlender.blendPatchIntoOriginal(
                            originalBitmap = bmp,
                            sourcePatch = localPatch,
                            maskBitmap = effectiveMask,
                            offsetX = extracted.roiBounds.left,
                            offsetY = extracted.roiBounds.top,
                            iterations = 100
                        ).also { localPatch.recycle() }
                    }
                }

                if (effectiveMask !== extracted.binaryMask && !effectiveMask.isRecycled) effectiveMask.recycle()
                extracted.croppedImage.recycle()
                extracted.binaryMask.recycle()

                val readyVars = precomputedGenAiVariations
                withContext(Dispatchers.Main) {
                    pushBitmapUndoSnapshot(bmp)
                    _bitmap.value = updatedBitmap
                    _removeVariations.value = readyVars ?: listOf(updatedBitmap)
                    _selectedVariationIndex.value = 0
                    _removeBrushPoints.value = emptyList()
                    _isRefineEraseMode.value = false
                    _isGenAiProcessing.value = false
                    _exportStatus.value = when {
                        usedRemote -> "FLUX LAN + Poisson Blend complete!"
                        readyVars != null -> "Generative AI Remove • ${readyVars.size} variations ready in Refine"
                        useGenAi -> "Generative AI Remove: preparing 3 variations..."
                        else -> "Content-Aware Remove applied!"
                    }
                }
                val key = currentPhotoKey()
                withContext(Dispatchers.IO) {
                    documentStore.saveRetouchedBitmap(key, updatedBitmap)
                }
                if (readyVars == null) {
                    val v1 = if (useGenAi) {
                        com.cleanlr.ai.AiVisionPipeline.runOfflineLamaRemove(bmp, strokes, modelManager, variationSeed = 1, dilateShadows = includeShadows)
                    } else {
                        val altEx = com.cleanlr.engine.RoiPatchExtractor.extractRemoveRoi(bmp, strokes)
                        if (altEx != null) {
                            val altMask = if (includeShadows) com.cleanlr.ai.AiVisionPipeline.dilateMaskWithShadows(altEx.croppedImage, altEx.binaryMask) else altEx.binaryMask
                            val altPatch = com.cleanlr.engine.PoissonBlender.localContentAwareRemove(altEx.croppedImage, altMask, 4, -3, iterations = 260)
                            val altRes = com.cleanlr.engine.PoissonBlender.blendPatchIntoOriginal(bmp, altPatch, altMask, altEx.roiBounds.left, altEx.roiBounds.top, iterations = 140)
                            altPatch.recycle(); if (altMask !== altEx.binaryMask && !altMask.isRecycled) altMask.recycle()
                            altEx.croppedImage.recycle(); altEx.binaryMask.recycle()
                            altRes
                        } else updatedBitmap
                    }
                    val v2 = if (useGenAi) {
                        com.cleanlr.ai.AiVisionPipeline.runOfflineLamaRemove(bmp, strokes, modelManager, variationSeed = 2, dilateShadows = includeShadows)
                    } else {
                        val altEx = com.cleanlr.engine.RoiPatchExtractor.extractRemoveRoi(bmp, strokes)
                        if (altEx != null) {
                            val altMask = if (includeShadows) com.cleanlr.ai.AiVisionPipeline.dilateMaskWithShadows(altEx.croppedImage, altEx.binaryMask) else altEx.binaryMask
                            val altPatch = com.cleanlr.engine.PoissonBlender.localContentAwareRemove(altEx.croppedImage, altMask, -4, 4, iterations = 140)
                            val altRes = com.cleanlr.engine.PoissonBlender.blendPatchIntoOriginal(bmp, altPatch, altMask, altEx.roiBounds.left, altEx.roiBounds.top, iterations = 80)
                            altPatch.recycle(); if (altMask !== altEx.binaryMask && !altMask.isRecycled) altMask.recycle()
                            altEx.croppedImage.recycle(); altEx.binaryMask.recycle()
                            altRes
                        } else updatedBitmap
                    }
                    withContext(Dispatchers.Main) {
                        if (_bitmap.value === updatedBitmap) {
                            _removeVariations.value = listOf(updatedBitmap, v1, v2)
                            if (useGenAi) {
                                _exportStatus.value = "Generative AI Remove • 3 variations ready in Refine"
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                extracted.croppedImage.recycle()
                extracted.binaryMask.recycle()
                withContext(Dispatchers.Main) {
                    _isGenAiProcessing.value = false
                    _exportStatus.value = "Remove failed: ${e.message}"
                }
            }
        }
    }

    fun setConstrainCrop(constrain: Boolean) {
        updateRecipe("Constrain Crop: $constrain") {
            it.copy(crop = it.crop.copy(constrainCrop = constrain))
        }
    }

    fun setUprightMode(mode: String) {
        val currentMode = _recipe.value.crop.uprightMode
        // Tapping active mode turns Upright Off
        if (currentMode.equals(mode, ignoreCase = true) && !mode.equals("Off", ignoreCase = true)) {
            updateRecipe("Upright: Off") {
                it.copy(
                    crop = it.crop.copy(
                        uprightMode = "Off",
                        verticalPerspective = 0f,
                        horizontalPerspective = 0f,
                        geometryRotate = 0f,
                        geometryAspect = 0f
                    )
                )
            }
            return
        }

        if (mode.equals("Guided", ignoreCase = true)) {
            val existing = _recipe.value.crop.guidedLines
            val guides = if (existing.isEmpty()) {
                listOf(
                    GuidedLine("g1", 0.25f, 0.18f, 0.22f, 0.82f),
                    GuidedLine("g2", 0.75f, 0.18f, 0.78f, 0.82f)
                )
            } else existing
            val solved = com.cleanlr.engine.CropGeometryEngine.solveGuidedUpright(guides, currentEffectiveImageAspect())
            updateRecipe("Upright: Guided") {
                it.copy(
                    crop = it.crop.copy(
                        uprightMode = "Guided",
                        guidedLines = guides,
                        verticalPerspective = solved.verticalPerspective,
                        horizontalPerspective = solved.horizontalPerspective,
                        geometryRotate = solved.geometryRotate
                    )
                )
            }
            return
        }

        if (mode.equals("Off", ignoreCase = true)) {
            updateRecipe("Upright: Off") {
                it.copy(
                    crop = it.crop.copy(
                        uprightMode = "Off",
                        verticalPerspective = 0f,
                        horizontalPerspective = 0f,
                        geometryRotate = 0f,
                        geometryAspect = 0f
                    )
                )
            }
            return
        }

        val bmp = _bitmap.value
        if (bmp == null) {
            updateRecipe("Upright: $mode") { it.copy(crop = it.crop.copy(uprightMode = mode)) }
            return
        }

        viewModelScope.launch(Dispatchers.Default) {
            val result = com.cleanlr.engine.CropGeometryEngine.analyzeUpright(bmp, mode)
            withContext(Dispatchers.Main) {
                updateRecipe("Upright: $mode") {
                    it.copy(
                        crop = it.crop.copy(
                            uprightMode = mode,
                            verticalPerspective = result.verticalPerspective,
                            horizontalPerspective = result.horizontalPerspective,
                            geometryRotate = result.geometryRotate,
                            geometryAspect = result.geometryAspect
                        )
                    )
                }
                _exportStatus.value = "Upright ($mode): V=${result.verticalPerspective.toInt()}, H=${result.horizontalPerspective.toInt()}, R=${String.format(java.util.Locale.US, "%.1f°", result.geometryRotate)}"
            }
        }
    }

    fun addGuidedLine() {
        val current = _recipe.value.crop.guidedLines
        if (current.size >= 4) {
            _exportStatus.value = "Maximum 4 Guided Upright lines reached"
            return
        }
        val newLine = when (current.size) {
            0 -> GuidedLine("g1", 0.25f, 0.18f, 0.25f, 0.82f)
            1 -> GuidedLine("g2", 0.75f, 0.18f, 0.75f, 0.82f)
            2 -> GuidedLine("g3", 0.18f, 0.30f, 0.82f, 0.30f)
            else -> GuidedLine("g4", 0.18f, 0.70f, 0.82f, 0.70f)
        }
        val updated = current + newLine
        val solved = com.cleanlr.engine.CropGeometryEngine.solveGuidedUpright(updated, currentEffectiveImageAspect())
        updateRecipe("Add Guided Line") {
            it.copy(
                crop = it.crop.copy(
                    uprightMode = "Guided",
                    guidedLines = updated,
                    verticalPerspective = solved.verticalPerspective,
                    horizontalPerspective = solved.horizontalPerspective,
                    geometryRotate = solved.geometryRotate
                )
            )
        }
    }

    fun updateGuidedLine(id: String, x1: Float, y1: Float, x2: Float, y2: Float) {
        val updated = _recipe.value.crop.guidedLines.map { line ->
            if (line.id == id) {
                line.copy(
                    x1 = x1.coerceIn(0.02f, 0.98f),
                    y1 = y1.coerceIn(0.02f, 0.98f),
                    x2 = x2.coerceIn(0.02f, 0.98f),
                    y2 = y2.coerceIn(0.02f, 0.98f)
                )
            } else line
        }
        val solved = com.cleanlr.engine.CropGeometryEngine.solveGuidedUpright(updated, currentEffectiveImageAspect())
        updateRecipe {
            it.copy(
                crop = it.crop.copy(
                    guidedLines = updated,
                    verticalPerspective = solved.verticalPerspective,
                    horizontalPerspective = solved.horizontalPerspective,
                    geometryRotate = solved.geometryRotate
                )
            )
        }
    }

    fun clearGuidedLines() {
        updateRecipe("Clear Guided Lines") {
            it.copy(
                crop = it.crop.copy(
                    guidedLines = emptyList(),
                    verticalPerspective = 0f,
                    horizontalPerspective = 0f,
                    geometryRotate = 0f
                )
            )
        }
    }

    fun setDistortion(distortion: Float) {
        updateRecipe {
            it.copy(crop = it.crop.copy(distortion = distortion.coerceIn(-100f, 100f)))
        }
    }

    fun setVerticalPerspective(vert: Float) {
        updateRecipe { it.copy(crop = it.crop.copy(verticalPerspective = vert.coerceIn(-100f, 100f))) }
    }

    fun setHorizontalPerspective(horiz: Float) {
        updateRecipe { it.copy(crop = it.crop.copy(horizontalPerspective = horiz.coerceIn(-100f, 100f))) }
    }

    fun setGeometryRotate(rot: Float) {
        updateRecipe { it.copy(crop = it.crop.copy(geometryRotate = rot.coerceIn(-45f, 45f))) }
    }

    fun setGeometryAspect(aspect: Float) {
        updateRecipe { it.copy(crop = it.crop.copy(geometryAspect = aspect.coerceIn(-100f, 100f))) }
    }

    fun setGeometryScale(scale: Float) {
        updateRecipe { it.copy(crop = it.crop.copy(geometryScale = scale.coerceIn(50f, 200f))) }
    }

    fun setGeometryXOffset(xOff: Float) {
        updateRecipe { it.copy(crop = it.crop.copy(geometryXOffset = xOff.coerceIn(-100f, 100f))) }
    }

    fun setGeometryYOffset(yOff: Float) {
        updateRecipe { it.copy(crop = it.crop.copy(geometryYOffset = yOff.coerceIn(-100f, 100f))) }
    }

    override fun setActiveTool(tool: ActiveTool?) {
        _activeTool.value = tool
    }

    override fun selectBrushTool() = setActiveTool(ActiveTool.BRUSH)
    override fun selectLinearGradientMask() = setActiveTool(ActiveTool.LINEAR_GRADIENT)
    override fun selectRadialGradientMask() = setActiveTool(ActiveTool.RADIAL_GRADIENT)

    override fun toggleMaskOverlay() {
        val next = !_showMaskOverlay.value
        _showMaskOverlay.value = next
        _isMaskOverlayVisible.value = next
    }

    override fun cycleMaskOverlayColor() {
        val values = MaskOverlayColor.values()
        val nextIdx = (_maskOverlayColor.value.ordinal + 1) % values.size
        _maskOverlayColor.value = values[nextIdx]
    }

    override fun adjustBrushSize(delta: Float) {
        _brushSize.value = (_brushSize.value + delta).coerceIn(5.0f, 200.0f)
    }

    override fun adjustBrushFeather(delta: Float) {
        _brushFeather.value = (_brushFeather.value + delta).coerceIn(0.0f, 100.0f)
    }

    private val _clipboardSelection = MutableStateFlow(CopySettingsSelection())
    val clipboardSelection: StateFlow<CopySettingsSelection> = _clipboardSelection.asStateFlow()

    override fun copyEditSettings() {
        _clipboardRecipe.value = _recipe.value
        documentStore.saveRecipe("clipboard_recipe", _recipe.value)
        showTransientToast("Settings copied")
    }

    fun copyEditSettingsSelective(selection: CopySettingsSelection) {
        _clipboardRecipe.value = _recipe.value
        _clipboardSelection.value = selection
        documentStore.saveRecipe("clipboard_recipe", _recipe.value)
        showTransientToast("Settings copied")
    }

    override fun pasteEditSettings() {
        pasteEditSettingsSelective(mergeMasks = false)
    }

    fun pasteEditSettingsSelective(mergeMasks: Boolean = false) {
        val copied = _clipboardRecipe.value ?: return
        val sel = _clipboardSelection.value
        val cur = _recipe.value
        var next = cur
        if (sel.tools) {
            next = next.copy(crop = copied.crop)
        }
        if (sel.profile) {
            next = next.copy(profile = copied.profile)
        }
        if (sel.light) {
            next = next.copy(
                basic = next.basic.copy(
                    exposure = copied.basic.exposure,
                    contrast = copied.basic.contrast,
                    highlights = copied.basic.highlights,
                    shadows = copied.basic.shadows,
                    whites = copied.basic.whites,
                    blacks = copied.basic.blacks
                ),
                curves = copied.curves
            )
        }
        if (sel.color) {
            next = next.copy(
                basic = next.basic.copy(
                    temperature = copied.basic.temperature,
                    tint = copied.basic.tint,
                    vibrance = copied.basic.vibrance,
                    saturation = copied.basic.saturation
                ),
                hsl = copied.hsl,
                grayMixer = copied.grayMixer,
                isBlackAndWhite = copied.isBlackAndWhite,
                pointColor = copied.pointColor,
                colorGrading = copied.colorGrading
            )
        }
        if (sel.effects) {
            next = next.copy(effects = copied.effects)
        }
        if (sel.detail) {
            next = next.copy(detail = copied.detail)
        }
        if (sel.optics) {
            next = next.copy(optics = copied.optics)
        }
        if (sel.geometry) {
            next = next.copy(
                crop = next.crop.copy(
                    distortion = copied.crop.distortion,
                    verticalPerspective = copied.crop.verticalPerspective,
                    horizontalPerspective = copied.crop.horizontalPerspective,
                    uprightMode = copied.crop.uprightMode,
                    geometryRotate = copied.crop.geometryRotate,
                    geometryAspect = copied.crop.geometryAspect,
                    geometryScale = copied.crop.geometryScale,
                    geometryXOffset = copied.crop.geometryXOffset,
                    geometryYOffset = copied.crop.geometryYOffset,
                    guidedLines = copied.crop.guidedLines
                )
            )
        }
        if (sel.blur) {
            next = next.copy(blur = copied.blur)
        }
        if (sel.masks) {
            val reIdCopied = copied.masks.map { layer ->
                layer.copy(id = java.util.UUID.randomUUID().toString())
            }
            next = next.copy(masks = if (mergeMasks) cur.masks + reIdCopied else reIdCopied)
        }
        next = next.syncLegacyFields()
        historyManager.commitState(next, "Paste Settings")
        _recipe.value = next
        autoSaver.scheduleSave(currentPhotoKey(), next)
        if (sel.masks) {
            evaluateAllEnabledMasksAsync()
        }
        if (sel.blur && next.blur.amount > 0f) {
            lensBlurDepthJob?.cancel()
            _isLensBlurDetecting.value = false
            _opticalBlurPack.value = null
            buildOpticalCleanPlateAndDepth()
        }
        showTransientToast(if (sel.healing) "Settings + Healing synced" else "Settings applied")
    }

    fun applyFromPrevious() {
        val prev = _lastEditedRecipe.value ?: documentStore.loadLastEditedRecipe(currentPhotoKey())
        if (prev == null) {
            showTransientToast("No previous photo edits found")
            return
        }
        val next = prev.copy(masks = _recipe.value.masks).syncLegacyFields()
        _recipe.value = next
        historyManager.commitState(next, "Previous Settings")
        autoSaver.scheduleSave(currentPhotoKey(), next)
        showTransientToast("Previous settings applied")
    }

    /**
     * Copies masks from the previous edited photo (or copied clipboard masks) onto the active photo.
     */
    fun pasteMasksFromPrevious() {
        val prev = _lastEditedRecipe.value ?: documentStore.loadLastEditedRecipe(currentPhotoKey())
        val sourceMasks = prev?.masks?.takeIf { it.isNotEmpty() }
            ?: _clipboardRecipe.value?.masks?.takeIf { it.isNotEmpty() }
        if (sourceMasks == null) {
            showTransientToast("No previous masks found to paste")
            return
        }
        val stampedMasks = sourceMasks.mapIndexed { idx, layer ->
            layer.copy(id = "prev_mask_${System.currentTimeMillis()}_$idx")
        }
        val merged = (_recipe.value.masks + stampedMasks)
        val next = _recipe.value.copy(masks = merged).syncLegacyFields()
        _recipe.value = next
        if (merged.isNotEmpty()) {
            _activeMaskLayerIndex.value = (merged.size - stampedMasks.size).coerceIn(0, merged.lastIndex)
        }
        historyManager.commitState(next, "Paste Masking from Previous")
        autoSaver.scheduleSave(currentPhotoKey(), next)
        evaluateAllEnabledMasksAsync()
        showTransientToast("Pasted ${stampedMasks.size} mask(s) from previous")
    }

    /**
     * Returns all user-created Lightroom albums stored on device.
     */
    fun loadAvailableAlbums(): List<com.cleanlr.storage.LibraryAlbum> = documentStore.loadAlbums()

    /**
     * Adds the active photo URI (or recipe key for demo) to an existing album.
     */
    fun addCurrentPhotoToAlbum(albumId: String) {
        val uriKey = _sourceUri.value?.toString()
        if (uriKey.isNullOrBlank()) {
            showTransientToast("Open a library photo before adding to an album")
            return
        }
        val updated = documentStore.addPhotosToAlbum(albumId, listOf(uriKey))
        if (updated != null) {
            showTransientToast("Added to \"${updated.name}\"")
        } else {
            showTransientToast("Album not found")
        }
    }

    /**
     * Creates a new album and immediately adds the active photo to it.
     */
    fun createAlbumAndAddCurrentPhoto(albumName: String) {
        val created = documentStore.createAlbum(albumName)
        addCurrentPhotoToAlbum(created.id)
    }

    /**
     * Returns real on-device catalog statistics for the Your Profile summary sheet.
     */
    fun getCatalogStatsSummary(): LocalDocumentStore.CatalogStatsSummary =
        documentStore.getCatalogStats()

    fun applyQuickActionMask(actionName: String, exposure: Float, saturation: Float, style: String) {
        val subMask: SubMask? = when (actionName) {
            "Subject" -> SubMask.AISubject(id = "qa_sub_${System.currentTimeMillis()}")
            "Background" -> SubMask.AIBackground(id = "qa_bg_${System.currentTimeMillis()}")
            "Sky" -> SubMask.AISky(id = "qa_sky_${System.currentTimeMillis()}")
            else -> null
        }

        val styleContrast = when (style) {
            "Pop" -> 18f
            "Warm Pop" -> 14f
            "Cool Light" -> 6f
            "Dramatic" -> 28f
            "Matte" -> -12f
            else -> 0f
        }
        val styleTemp = when (style) {
            "Warm Pop" -> 5950f
            "Cool Light" -> 5050f
            else -> 5500f
        }
        val styleDehaze = when (style) {
            "Dramatic" -> 22f
            "Pop" -> 10f
            else -> 0f
        }

        if (actionName == "Enhance") {
            val subjLayer = MaskLayer(
                id = java.util.UUID.randomUUID().toString(),
                name = "Quick: Enhance Subject",
                subMasks = listOf(SubMask.AISubject(id = "qa_enh_sub")),
                localAdjustments = com.cleanlr.model.BasicAdjustments(
                    exposure = (exposure * 0.65f + 0.12f).coerceIn(-5f, 5f),
                    contrast = (styleContrast * 0.7f + 10f).coerceIn(-100f, 100f),
                    vibrance = (saturation + 12f).coerceIn(-100f, 100f),
                    temperature = styleTemp
                ),
                effectsAdjustments = com.cleanlr.model.EffectsAdjustments(clarity = 12f, dehaze = styleDehaze)
            )
            val bgLayer = MaskLayer(
                id = java.util.UUID.randomUUID().toString(),
                name = "Quick: Enhance Background",
                subMasks = listOf(SubMask.AIBackground(id = "qa_enh_bg")),
                localAdjustments = com.cleanlr.model.BasicAdjustments(
                    exposure = (-0.12f + exposure * 0.2f).coerceIn(-5f, 5f),
                    saturation = (saturation * 0.4f).coerceIn(-100f, 100f)
                ),
                effectsAdjustments = com.cleanlr.model.EffectsAdjustments(dehaze = styleDehaze)
            )
            val filtered = _recipe.value.masks.filterNot { it.name.startsWith("Quick: Enhance") }
            val updated = filtered + subjLayer + bgLayer
            updateRecipe("Quick Action: Enhance") { it.copy(masks = updated) }
            _activeMaskLayerIndex.value = updated.size - 2
            evaluateAllEnabledMasksAsync()
            showTransientToast("Enhance AI masks applied")
            return
        }

        if (actionName == "Skin Smooth" || actionName == "Eyes" || actionName == "Teeth" || actionName == "Portrait") {
            val baseTime = System.currentTimeMillis()
            val newLayers = when (actionName) {
                "Skin Smooth" -> listOf(
                    MaskLayer(
                        id = java.util.UUID.randomUUID().toString(),
                        name = "Quick: Skin Smooth",
                        subMasks = listOf(
                            SubMask.SelectPeople(
                                id = "qa_skin_ppl_$baseTime",
                                personPart = "Face Skin"
                            )
                        ),
                        localAdjustments = com.cleanlr.model.BasicAdjustments(shadows = 10f),
                        effectsAdjustments = com.cleanlr.model.EffectsAdjustments(
                            texture = (-38f + exposure * 12f).coerceIn(-100f, 100f),
                            clarity = -16f
                        )
                    )
                )
                "Eyes" -> listOf(
                    MaskLayer(
                        id = java.util.UUID.randomUUID().toString(),
                        name = "Quick: Enhance Eyes",
                        subMasks = listOf(
                            SubMask.SelectPeople(
                                id = "qa_eye_iris_$baseTime",
                                personPart = "Iris & Pupil"
                            ),
                            SubMask.SelectPeople(
                                id = "qa_eye_sclera_$baseTime",
                                combineMode = MaskCombineMode.ADD,
                                personPart = "Eye Sclera"
                            )
                        ),
                        localAdjustments = com.cleanlr.model.BasicAdjustments(
                            exposure = (0.20f + exposure).coerceIn(-5f, 5f),
                            whites = 14f,
                            saturation = (12f + saturation).coerceIn(-100f, 100f)
                        ),
                        effectsAdjustments = com.cleanlr.model.EffectsAdjustments(clarity = 28f, texture = 18f),
                        detailAdjustments = com.cleanlr.model.DetailAdjustments(sharpening = 45f)
                    )
                )
                "Teeth" -> listOf(
                    MaskLayer(
                        id = java.util.UUID.randomUUID().toString(),
                        name = "Quick: Whiten Teeth",
                        subMasks = listOf(
                            SubMask.SelectPeople(
                                id = "qa_teeth_ppl_$baseTime",
                                personPart = "Teeth"
                            )
                        ),
                        localAdjustments = com.cleanlr.model.BasicAdjustments(
                            exposure = (0.22f + exposure).coerceIn(-5f, 5f),
                            whites = 16f
                        ),
                        hslAdjustments = com.cleanlr.model.HslAdjustments(
                            yellow = com.cleanlr.model.HslChannel(saturation = -65f, luminance = 20f)
                        )
                    )
                )
                else -> listOf(
                    MaskLayer(
                        id = java.util.UUID.randomUUID().toString(),
                        name = "Quick: Portrait Skin",
                        subMasks = listOf(
                            SubMask.SelectPeople(
                                id = "qa_port_skin_$baseTime",
                                personPart = "Face Skin"
                            )
                        ),
                        localAdjustments = com.cleanlr.model.BasicAdjustments(exposure = 0.14f, shadows = 12f),
                        effectsAdjustments = com.cleanlr.model.EffectsAdjustments(texture = -30f, clarity = -10f)
                    ),
                    MaskLayer(
                        id = java.util.UUID.randomUUID().toString(),
                        name = "Quick: Portrait Eyes & Detail",
                        subMasks = listOf(
                            SubMask.SelectPeople(
                                id = "qa_port_eyes_$baseTime",
                                personPart = "Iris & Pupil"
                            )
                        ),
                        localAdjustments = com.cleanlr.model.BasicAdjustments(contrast = 10f, saturation = 8f),
                        effectsAdjustments = com.cleanlr.model.EffectsAdjustments(clarity = 14f),
                        detailAdjustments = com.cleanlr.model.DetailAdjustments(sharpening = 30f)
                    )
                )
            }
            val names = newLayers.map { it.name }.toSet()
            val updated = _recipe.value.masks.filterNot { it.name in names } + newLayers
            updateRecipe("Quick Action: $actionName") { it.copy(masks = updated) }
            _activeMaskLayerIndex.value = updated.lastIndex
            evaluateAllEnabledMasksAsync()
            showTransientToast("$actionName AI retouch applied")
            return
        }

        if (subMask != null) {
            val layerName = "Quick: $actionName"
            val newLayer = MaskLayer(
                id = java.util.UUID.randomUUID().toString(),
                name = layerName,
                subMasks = listOf(subMask),
                localAdjustments = com.cleanlr.model.BasicAdjustments(
                    exposure = exposure.coerceIn(-5f, 5f),
                    saturation = saturation.coerceIn(-100f, 100f),
                    contrast = styleContrast,
                    temperature = styleTemp
                ),
                effectsAdjustments = com.cleanlr.model.EffectsAdjustments(
                    dehaze = if (actionName == "Sky") (styleDehaze + saturation * 0.25f).coerceIn(-100f, 100f) else styleDehaze
                )
            )
            val filtered = _recipe.value.masks.filterNot { it.name == layerName }
            val updated = filtered + newLayer
            updateRecipe("Quick Action: $actionName") { it.copy(masks = updated) }
            _activeMaskLayerIndex.value = updated.lastIndex
            evaluateMaskPreviewAsync(newLayer)
            showTransientToast("$actionName AI mask applied")
        }
    }

    fun toggleBlackAndWhite() {
        val nextBw = !_recipe.value.isBlackAndWhite
        updateRecipe(if (nextBw) "Convert to B&W" else "Restore Color") { r ->
            r.copy(isBlackAndWhite = nextBw).syncLegacyFields()
        }
    }

    fun updateGrayMixer(updated: com.cleanlr.model.HslAdjustments) {
        updateRecipe { it.copy(grayMixer = updated) }
    }

    fun updatePointColor(updated: com.cleanlr.model.PointColorAdjustments) {
        updateRecipe { it.copy(pointColor = updated) }
    }

    fun setPointColorVisualize(active: Boolean) {
        _pointColorVisualize.value = active
    }

    fun setPointColorSampling(active: Boolean) {
        if (active) _isWbSampling.value = false
        _isPointColorSampling.value = active
    }

    /**
     * Enables or disables interactive canvas White Balance Eyedropper mode.
     */
    fun setWbSampling(active: Boolean) {
        if (active) _isPointColorSampling.value = false
        _isWbSampling.value = active
    }

    /**
     * Samples a 5x5 region around normalized canvas coordinates `[normX, normY]` and solves
     * the Bradford CAT temperature and tint needed to neutralize that region.
     */
    fun sampleWhiteBalanceAt(normX: Float, normY: Float) {
        val bmp = _bitmap.value ?: return
        val cx = (normX.coerceIn(0f, 1f) * (bmp.width - 1)).toInt()
        val cy = (normY.coerceIn(0f, 1f) * (bmp.height - 1)).toInt()
        var sumR = 0f
        var sumG = 0f
        var sumB = 0f
        var count = 0
        for (dy in -2..2) {
            val y = (cy + dy).coerceIn(0, bmp.height - 1)
            for (dx in -2..2) {
                val x = (cx + dx).coerceIn(0, bmp.width - 1)
                val px = bmp.getPixel(x, y)
                sumR += android.graphics.Color.red(px) / 255f
                sumG += android.graphics.Color.green(px) / 255f
                sumB += android.graphics.Color.blue(px) / 255f
                count++
            }
        }
        val n = count.coerceAtLeast(1).toFloat()
        val (solvedTemp, solvedTint) = com.cleanlr.engine.ColorScience.solveWhiteBalanceFromSampleRgb(
            r = sumR / n,
            g = sumG / n,
            b = sumB / n
        )
        updateRecipe("WB Eyedropper") {
            it.copy(basic = it.basic.copy(temperature = solvedTemp, tint = solvedTint)).syncLegacyFields()
        }
        _isWbSampling.value = false
        showTransientToast("WB: ${solvedTemp.toInt()}K • Tint ${solvedTint.toInt()}")
    }

    /**
     * Selects a creative or Adaptive AI profile, automatically provisioning adaptive AI masks
     * when Adaptive Portrait / Subject / Sky profiles are chosen.
     */
    fun selectProfile(profileName: String) {
        var adaptiveLayerToEval: MaskLayer? = null
        updateRecipe("Profile: $profileName") { current ->
            val withProfile = ProfilePreviewEngine.applyProfileLookToRecipe(profileName, current, _customProfiles.value)
            val cleanedMasks = withProfile.masks.filterNot { it.id.startsWith("adaptive_profile_") }
            val amtScale = (withProfile.profileAmount / 100f).coerceIn(0f, 2f)
            val adaptiveLayer = when {
                profileName.equals("Adaptive: Portrait", ignoreCase = true) -> MaskLayer(
                    id = "adaptive_profile_portrait",
                    name = "Adaptive Portrait",
                    subMasks = listOf(SubMask.SelectPeople(id = "ap_sub_person", personPart = "Entire Person")),
                    localAdjustments = BasicAdjustments(
                        exposure = 0.22f * amtScale,
                        shadows = 16f * amtScale
                    ),
                    effectsAdjustments = EffectsAdjustments(
                        texture = -12f * amtScale,
                        clarity = 8f * amtScale
                    )
                )
                profileName.equals("Adaptive: Subject", ignoreCase = true) -> MaskLayer(
                    id = "adaptive_profile_subject",
                    name = "Adaptive Subject",
                    subMasks = listOf(SubMask.AISubject(id = "ap_sub_subject")),
                    localAdjustments = BasicAdjustments(
                        exposure = 0.18f * amtScale,
                        contrast = 14f * amtScale,
                        saturation = 8f * amtScale
                    ),
                    effectsAdjustments = EffectsAdjustments(
                        clarity = 16f * amtScale
                    )
                )
                profileName.equals("Adaptive: Sky", ignoreCase = true) -> MaskLayer(
                    id = "adaptive_profile_sky",
                    name = "Adaptive Sky",
                    subMasks = listOf(SubMask.AISky(id = "ap_sub_sky")),
                    localAdjustments = BasicAdjustments(
                        exposure = -0.25f * amtScale,
                        highlights = -24f * amtScale,
                        saturation = 16f * amtScale
                    ),
                    effectsAdjustments = EffectsAdjustments(
                        dehaze = 18f * amtScale
                    )
                )
                else -> null
            }
            if (adaptiveLayer != null) {
                adaptiveLayerToEval = adaptiveLayer
                withProfile.copy(masks = cleanedMasks + adaptiveLayer).syncLegacyFields()
            } else {
                withProfile.copy(masks = cleanedMasks).syncLegacyFields()
            }
        }
        adaptiveLayerToEval?.let { evaluateMaskPreviewAsync(it) }
    }

    fun samplePointColorAt(normX: Float, normY: Float) {
        val bmp = _bitmap.value ?: return
        val px = (normX.coerceIn(0f, 1f) * (bmp.width - 1)).toInt()
        val py = (normY.coerceIn(0f, 1f) * (bmp.height - 1)).toInt()
        val c = bmp.getPixel(px, py)
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(c, hsv)
        val newSwatch = com.cleanlr.model.PointColorSwatch(
            id = "pc_${System.currentTimeMillis()}",
            sourceHue = hsv[0],
            sourceSaturation = hsv[1],
            sourceLuminance = hsv[2],
            isActive = true
        )
        val existing = _recipe.value.pointColor.swatches.take(3) + newSwatch
        updateRecipe("Sample Point Color") {
            it.copy(pointColor = com.cleanlr.model.PointColorAdjustments(swatches = existing, activeIndex = existing.lastIndex))
        }
        _isPointColorSampling.value = false
        showTransientToast("Sampled H:${hsv[0].toInt()}°")
    }

    fun sampleFocusPointAt(normX: Float, normY: Float) {
        val pack = _opticalBlurPack.value
        if (pack == null) {
            buildOpticalCleanPlateAndDepth()
            updateRecipe("Point Focus") {
                it.copy(blur = it.blur.copy(focusMode = "Point", pointFocusX = normX.coerceIn(0f, 1f), pointFocusY = normY.coerceIn(0f, 1f)))
            }
            return
        }
        val z = com.cleanlr.ai.AiVisionPipeline.sampleDepthAt(pack, normX, normY)
        val start = (z - 0.09f).coerceIn(0f, 0.88f)
        val end = (z + 0.09f).coerceIn((start + 0.10f).coerceAtMost(1f), 1f)
        updateRecipe("Point Focus") {
            it.copy(
                blur = it.blur.copy(
                    focusMode = "Point",
                    pointFocusX = normX.coerceIn(0f, 1f),
                    pointFocusY = normY.coerceIn(0f, 1f),
                    focalRangeStart = start,
                    focalRangeEnd = end
                )
            )
        }
    }

    private val depthRefineMutex = kotlinx.coroutines.sync.Mutex()

    fun applyDepthRefineStroke(
        normX: Float,
        normY: Float,
        radius: Float,
        feather: Float,
        flow: Float,
        isFocusBrush: Boolean,
        targetDepthOverride: Float? = null,
        autoMask: Boolean = false
    ) {
        val curBlur = _recipe.value.blur
        if (!isFocusBrush && curBlur.amount <= 0.5f) {
            updateRecipe("Enable Lens Blur") { it.copy(blur = it.blur.copy(amount = 50f)) }
        }
        val blurSnapshot = _recipe.value.blur
        val inFocusZSnapshot = ((blurSnapshot.focalRangeStart + blurSnapshot.focalRangeEnd) * 0.5f).coerceIn(0.05f, 0.95f)
        val distNearSnap = kotlin.math.abs(0.04f - blurSnapshot.focalRangeStart)
        val distFarSnap = kotlin.math.abs(0.96f - blurSnapshot.focalRangeEnd)
        val outOfFocusZSnapshot = if (distFarSnap >= distNearSnap) 0.96f else 0.04f
        val targetZImmediate = targetDepthOverride?.coerceIn(0.04f, 0.96f)
            ?: if (isFocusBrush) inFocusZSnapshot else outOfFocusZSnapshot

        // Persist stroke immediately so strokes painted while DepthAnythingV2 is loading are never lost
        val immediateStroke = com.cleanlr.model.DepthRefinementStroke(
            normX = normX.coerceIn(0f, 1f),
            normY = normY.coerceIn(0f, 1f),
            radius = radius,
            feather = feather,
            flow = flow,
            targetDepth = targetZImmediate,
            autoMask = autoMask
        )
        run {
            val cur = _recipe.value
            val updatedStrokes = (cur.blur.depthRefinements + immediateStroke).takeLast(200)
            val updatedRecipe = cur.copy(blur = cur.blur.copy(depthRefinements = updatedStrokes))
            _recipe.value = updatedRecipe
            autoSaver.scheduleSave(currentPhotoKey(), updatedRecipe)
        }

        if (_opticalBlurPack.value == null) {
            buildOpticalCleanPlateAndDepth()
            return
        }
        val bmp = _bitmap.value
        viewModelScope.launch(Dispatchers.Default) {
            depthRefineMutex.withLock {
                val pack = _opticalBlurPack.value ?: return@withLock
                val updatedPack = com.cleanlr.ai.AiVisionPipeline.paintDepthRefinement(
                    pack = pack,
                    normX = normX,
                    normY = normY,
                    radiusNorm = (radius / 250f).coerceIn(0.02f, 0.25f),
                    feather = feather.coerceIn(0f, 100f),
                    flow = flow.coerceIn(5f, 100f),
                    targetDepthZ = targetZImmediate,
                    isFocusBrush = isFocusBrush,
                    sourceBitmap = bmp,
                    autoMask = autoMask
                )
                val bins = com.cleanlr.ai.AiVisionPipeline.computeDepthHistogramBins(updatedPack.depthMap16Bit)
                withContext(Dispatchers.Main) {
                    _opticalBlurPack.value = updatedPack
                    _depthHistogramBins.value = bins
                }
            }
        }
    }

    fun clearDepthRefinements() {
        val currentBlur = _recipe.value.blur
        if (currentBlur.depthRefinements.isEmpty()) return
        updateRecipe("Reset Depth Refinements") { it.copy(blur = it.blur.copy(depthRefinements = emptyList())) }
        _opticalBlurPack.value = null
        buildOpticalCleanPlateAndDepth()
    }

    fun createEditReplayVideo(context: Context, onComplete: (Uri?) -> Unit = {}) {
        val bmp = _bitmap.value ?: run {
            showTransientToast("Load a photo first")
            onComplete(null)
            return
        }
        if (_isGeneratingReplay.value) return
        _isGeneratingReplay.value = true
        showTransientToast("Generating MP4 Edit Replay...")
        viewModelScope.launch(Dispatchers.Default) {
            val uri = com.cleanlr.export.EditReplayExporter.exportEditReplayMp4(
                context = context,
                sourceBitmap = bmp,
                historyItems = historyManager.getUndoHistoryItems(),
                finalRecipe = _recipe.value
            )
            withContext(Dispatchers.Main) {
                _isGeneratingReplay.value = false
                if (uri != null) {
                    _exportStatus.value = "Edit Replay saved to Movies/StudioRAW!"
                    showTransientToast("Edit Replay MP4 saved!")
                    try {
                        com.cleanlr.export.MediaStoreWriter.launchShare(context, uri, "video/mp4")
                    } catch (e: Exception) {
                        android.util.Log.w("EditorViewModel", "Edit Replay share launch failed: ${e.message}")
                    }
                } else {
                    showTransientToast("Edit Replay generation failed")
                }
                onComplete(uri)
            }
        }
    }

    fun setActiveTab(tab: EditorToolTab) {
        _activeTab.value = tab
    }

    fun updateHistogram(data: HistogramData) {
        _histogramData.value = data
    }

    fun toggleTat() {
        val next = !_isTatActive.value
        _isTatActive.value = next
        if (!next) {
            _activeTatWeights.value = null
            _activeTatTargetName.value = null
        }
    }

    fun setTatMode(mode: com.cleanlr.engine.TatTargetMode) {
        _tatMode.value = mode
    }

    private var tatSampledLuma255: Float = 128f
    private var tatGradingBand: String = "Midtones"

    fun sampleTatPixel(normX: Float, normY: Float) {
        val bmp = _bitmap.value ?: return
        val px = (normX.coerceIn(0f, 1f) * (bmp.width - 1)).toInt()
        val py = (normY.coerceIn(0f, 1f) * (bmp.height - 1)).toInt()
        val pixel = bmp.getPixel(px, py)

        val r = android.graphics.Color.red(pixel) / 255.0f
        val g = android.graphics.Color.green(pixel) / 255.0f
        val b = android.graphics.Color.blue(pixel) / 255.0f
        val lum = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
        tatSampledLuma255 = lum * 255f

        if (_activeTab.value == EditorToolTab.CURVES) {
            _activeTatTargetName.value = "Curve Tone (${tatSampledLuma255.toInt()})"
            return
        }
        if (_activeTab.value == EditorToolTab.COLOR && _isColorGradingExpanded.value) {
            tatGradingBand = when {
                lum < 0.33f -> "Shadows"
                lum <= 0.67f -> "Midtones"
                else -> "Highlights"
            }
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(pixel, hsv)
            val currentGrading = _recipe.value.colorGrading
            val updated = when (tatGradingBand) {
                "Shadows" -> currentGrading.copy(shadows = currentGrading.shadows.copy(hue = hsv[0]))
                "Highlights" -> currentGrading.copy(highlights = currentGrading.highlights.copy(hue = hsv[0]))
                else -> currentGrading.copy(midtones = currentGrading.midtones.copy(hue = hsv[0]))
            }
            updateRecipe { it.copy(colorGrading = updated) }
            _activeTatTargetName.value = "$tatGradingBand (${hsv[0].toInt()}°)"
            return
        }

        val hsl = com.cleanlr.engine.TatEngine.rgbToHsl(r, g, b)
        val weights = com.cleanlr.engine.TatEngine.computeChannelWeights(hsl[0])
        _activeTatWeights.value = weights
        _activeTatTargetName.value = weights.dominantChannelName()
    }

    fun dragTat(deltaY: Float) {
        if (_activeTab.value == EditorToolTab.CURVES) {
            val deltaCurve = -deltaY * 0.45f
            val xTarget = tatSampledLuma255.coerceIn(10f, 245f)
            val currentPts = _recipe.value.curves.composite.sortedBy { it.x }.toMutableList()
            val nearIdx = currentPts.indexOfFirst { kotlin.math.abs(it.x - xTarget) < 16f }
            if (nearIdx != -1) {
                val pt = currentPts[nearIdx]
                val nextY = (pt.y + deltaCurve).coerceIn(0f, 255f)
                currentPts[nearIdx] = pt.copy(y = nextY)
            } else if (currentPts.size < 16) {
                val baseY = com.cleanlr.engine.SplineInterpolator.evaluateSpline(currentPts)[xTarget.toInt().coerceIn(0, 255)]
                currentPts.add(com.cleanlr.model.CurvePoint(xTarget, (baseY + deltaCurve).coerceIn(0f, 255f)))
                currentPts.sortBy { it.x }
            }
            updateRecipe("TAT Tone Curve") { r ->
                r.copy(curves = r.curves.copy(composite = currentPts, pointCurve = currentPts))
            }
            return
        }
        if (_activeTab.value == EditorToolTab.COLOR && _isColorGradingExpanded.value) {
            val shift = -deltaY * 0.35f
            updateRecipe("TAT Grading $tatGradingBand") { r ->
                val cg = r.colorGrading
                val nextCg = when (tatGradingBand) {
                    "Shadows" -> cg.copy(shadows = cg.shadows.copy(saturation = (cg.shadows.saturation + shift).coerceIn(0f, 100f)))
                    "Highlights" -> cg.copy(highlights = cg.highlights.copy(saturation = (cg.highlights.saturation + shift).coerceIn(0f, 100f)))
                    else -> cg.copy(midtones = cg.midtones.copy(saturation = (cg.midtones.saturation + shift).coerceIn(0f, 100f)))
                }
                r.copy(colorGrading = nextCg)
            }
            return
        }
        val weights = _activeTatWeights.value ?: return
        val updatedHsl = com.cleanlr.engine.TatEngine.applyTatDrag(
            currentHsl = _recipe.value.hsl,
            weights = weights,
            delta = -deltaY * 0.4f,
            mode = _tatMode.value
        )
        updateRecipe("TAT ${tatMode.value.label}") { it.copy(hsl = updatedHsl) }
    }

    fun exportImage(config: com.cleanlr.export.ExportConfig = com.cleanlr.export.ExportConfig()) {
        val bmp = _bitmap.value ?: return
        val current = _recipe.value
        _exportStatus.value = "Exporting..."

        viewModelScope.launch(Dispatchers.Default) {
            try {
                val context = getApplication<Application>()
                val uri = _sourceUri.value
                if (uri != null) {
                    val workId = com.cleanlr.export.ExportManager.enqueueSingle(context, uri, current, config)
                    _exportStatus.value = "Export scheduled (0%)..."
                    WorkManager.getInstance(context).getWorkInfoByIdFlow(workId).collect { workInfo ->
                        if (workInfo != null) {
                            when (workInfo.state) {
                                androidx.work.WorkInfo.State.RUNNING -> {
                                    val prog = workInfo.progress.getInt("progress", 0)
                                    _exportStatus.value = if (prog > 0) "Exporting ($prog%)..." else "Exporting..."
                                }
                                androidx.work.WorkInfo.State.SUCCEEDED -> {
                                    val outUriStr = workInfo.outputData.getString(com.cleanlr.export.ExportImageWorker.KEY_OUTPUT_URI)
                                    if (outUriStr != null) {
                                        _lastExportedUri.value = android.net.Uri.parse(outUriStr)
                                    }
                                    _lastExportedFormat.value = config.format
                                    _exportStatus.value = "Exported to Pictures/StudioRAW"
                                    if (config.autoShare && _lastExportedUri.value != null) {
                                        shareLastExport(context)
                                    }
                                }
                                androidx.work.WorkInfo.State.FAILED -> {
                                    _exportStatus.value = "Export failed"
                                }
                                else -> {}
                            }
                        }
                    }
                } else {
                    // Export directly via Headless Renderer
                    val renderer = com.cleanlr.export.HeadlessGlRenderer(context)
                    val rendered = renderer.renderFullResolution(bmp, current, targetGamut = config.colorSpace.gamutCode)
                    val outputUri = com.cleanlr.export.MediaStoreWriter.saveImage(
                        context = context,
                        bitmap = rendered,
                        config = config,
                        recipe = current
                    )
                    _lastExportedUri.value = outputUri
                    _lastExportedFormat.value = config.format
                    _exportStatus.value = "Exported to Pictures/StudioRAW"

                    if (config.autoShare) {
                        shareLastExport(context)
                    }
                }
            } catch (e: Exception) {
                Log.e("EditorViewModel", "Export failed", e)
                _exportStatus.value = "Export failed"
            }
        }
    }

    fun shareLastExport(context: Context) {
        val uri = _lastExportedUri.value
        if (uri != null) {
            val mimeType = com.cleanlr.export.MediaStoreWriter.getMimeType(_lastExportedFormat.value)
            com.cleanlr.export.MediaStoreWriter.launchShare(context, uri, mimeType)
        } else {
            showTransientToast("Exporting photo to share...")
            exportImage(com.cleanlr.export.ExportConfig(autoShare = true))
        }
    }

    /**
     * Shares either the active exported photo or multiple selected catalog URIs via Android's share sheet.
     */
    fun shareSelectedPhotos(context: Context, selectedUris: List<Uri>) {
        if (selectedUris.size <= 1) {
            shareLastExport(context)
        } else {
            com.cleanlr.export.MediaStoreWriter.launchShareMultiple(context, selectedUris)
        }
    }

    /**
     * Exports a full-resolution shareable copy, copies its MediaStore URI + develop summary to clipboard,
     * and opens Android's native share sheet.
     */
    fun sharePackageLink(context: Context) {
        val bmp = _bitmap.value
        if (bmp == null) {
            showTransientToast("Load a photo first")
            return
        }
        showTransientToast("Preparing shareable link & photo...")
        val current = _recipe.value
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val cfg = com.cleanlr.export.ExportConfig(includeExif = true)
                val renderer = com.cleanlr.export.HeadlessGlRenderer(context)
                val rendered = renderer.renderFullResolution(bmp, current, targetGamut = cfg.colorSpace.gamutCode)
                val outUri = com.cleanlr.export.MediaStoreWriter.saveImage(
                    context = context,
                    bitmap = rendered,
                    config = cfg,
                    recipe = current
                )
                withContext(Dispatchers.Main) {
                    _lastExportedUri.value = outUri
                    _lastExportedFormat.value = cfg.format
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    val summary = "Shared from StudioRAW • ${current.profile} • ${outUri}"
                    clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("StudioRAW Share", summary))
                    _exportStatus.value = "Shareable photo & link copied"
                    com.cleanlr.export.MediaStoreWriter.launchShare(
                        context = context,
                        imageUri = outUri,
                        mimeType = com.cleanlr.export.MediaStoreWriter.getMimeType(cfg.format),
                        chooserTitle = "Share Photo & Link"
                    )
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    showTransientToast("Share link failed: ${e.message}")
                }
            }
        }
    }

    /**
     * Publishes the active non-destructive edit recipe to the persistent local Discover Community feed.
     */
    fun publishCurrentEditToCommunity(title: String, category: String) {
        val cleanTitle = title.trim().ifBlank { "Untitled Edit" }
        val exif = _photoExif.value
        val gearSummary = listOfNotNull(
            exif?.focalLength?.ifBlank { null },
            exif?.aperture?.ifBlank { null },
            exif?.iso?.ifBlank { null },
            exif?.shutterSpeed?.ifBlank { null }
        ).joinToString(" • ").ifBlank { "StudioRAW Non-Destructive Edit" }

        val communityPrefs = getApplication<Application>().getSharedPreferences("cleanlr_community_prefs", Context.MODE_PRIVATE)
        val existingRaw = communityPrefs.getString("user_published_posts", null)
        val existing = runCatching {
            if (existingRaw.isNullOrBlank()) emptyList()
            else prefsJson.decodeFromString<List<com.cleanlr.ui.PublishedCommunityPost>>(existingRaw)
        }.getOrDefault(emptyList())

        val newPost = com.cleanlr.ui.PublishedCommunityPost(
            id = "user_post_${System.currentTimeMillis()}",
            title = cleanTitle,
            author = "@you",
            category = category,
            gear = gearSummary,
            recipe = _recipe.value
        )
        val updated = (listOf(newPost) + existing).take(40)
        val followed = (communityPrefs.getStringSet("followed_authors", emptySet()) ?: emptySet()) + "@you"
        communityPrefs.edit()
            .putString("user_published_posts", prefsJson.encodeToString(updated))
            .putStringSet("followed_authors", followed)
            .apply()
        viewModelScope.launch(Dispatchers.IO) {
            com.cleanlr.storage.CloudSyncClient(getApplication()).publishCommunityPost(
                title = cleanTitle,
                category = category,
                recipe = newPost.recipe
            )
        }
        showTransientToast("Published \"$cleanTitle\" to Community ($category)")
    }

    fun clearExportStatus() {
        _exportStatus.value = null
    }

    fun startBatchExport(items: List<BatchExportItem>) {
        if (items.isEmpty()) return
        val manager = BatchExportManager.instance
        val batchId = java.util.UUID.randomUUID().toString()
        currentBatchId = batchId
        _isBatchExportDialogVisible.value = true

        val context = getApplication<Application>()
        val processor = com.cleanlr.export.DefaultBatchItemProcessor(context)

        viewModelScope.launch(Dispatchers.Default) {
            manager.executeBatch(
                batchId = batchId,
                items = items,
                processor = processor,
                onProgressUpdate = { progress ->
                    _activeBatchProgress.value = progress
                }
            )
        }
    }

    fun cancelActiveBatch() {
        val id = currentBatchId ?: return
        BatchExportManager.instance.cancelBatch(id)
    }

    fun dismissBatchExportDialog() {
        _isBatchExportDialogVisible.value = false
        _activeBatchProgress.value = null
        currentBatchId = null
    }

    private val _activeMaskLayerIndex = MutableStateFlow(0)
    val activeMaskLayerIndex: StateFlow<Int> = _activeMaskLayerIndex.asStateFlow()

    private val _activeSubMaskIndex = MutableStateFlow(0)
    val activeSubMaskIndex: StateFlow<Int> = _activeSubMaskIndex.asStateFlow()

    private val _showMaskOverlay = MutableStateFlow(true)
    val showMaskOverlay: StateFlow<Boolean> = _showMaskOverlay.asStateFlow()

    private val _maskOverlayMode = MutableStateFlow("Ruby") // "Ruby", "Green", "Blue", "White", "WhiteOnBlack", "ImageOnBlack", "ImageOnWhite"
    val maskOverlayMode: StateFlow<String> = _maskOverlayMode.asStateFlow()

    private val _maskOverlayAlpha = MutableStateFlow(0.55f)
    val maskOverlayAlpha: StateFlow<Float> = _maskOverlayAlpha.asStateFlow()

    private val _detectedPersons = MutableStateFlow<List<com.cleanlr.ai.AiVisionPipeline.DetectedPersonRegion>>(emptyList())
    val detectedPersons: StateFlow<List<com.cleanlr.ai.AiVisionPipeline.DetectedPersonRegion>> = _detectedPersons.asStateFlow()
    private var lastDetectedPersonsSig: String? = null

    private val _maskBrushSize = MutableStateFlow(28f)
    val maskBrushSize: StateFlow<Float> = _maskBrushSize.asStateFlow()

    private val _maskBrushFeather = MutableStateFlow(50f)
    val maskBrushFeather: StateFlow<Float> = _maskBrushFeather.asStateFlow()

    private val _maskBrushFlow = MutableStateFlow(100f)
    val maskBrushFlow: StateFlow<Float> = _maskBrushFlow.asStateFlow()

    private val _isMaskBrushErasing = MutableStateFlow(false)
    val isMaskBrushErasing: StateFlow<Boolean> = _isMaskBrushErasing.asStateFlow()

    @Volatile
    private var isBrushStrokeActive = false

    // Live evaluated B&W silhouette bitmaps per MaskLayer.id (powers real Ruby Red canvas overlay + B&W dock thumbnails)
    private val _maskPreviewBitmaps = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    val maskPreviewBitmaps: StateFlow<Map<String, Bitmap>> = _maskPreviewBitmaps.asStateFlow()

    val activeMaskBitmap: StateFlow<Bitmap?> = kotlinx.coroutines.flow.combine(_maskPreviewBitmaps, _activeMaskLayerIndex, _recipe) { map, idx, r ->
        val layer = r.masks.getOrNull(idx) ?: return@combine null
        map[layer.id]
    }.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, null)

    /**
     * Sets the active mask visualization color or B&W overlay mode.
     */
    fun setMaskOverlayMode(mode: String) {
        _maskOverlayMode.value = mode
        _maskOverlayColor.value = when (mode) {
            "Green" -> MaskOverlayColor.GREEN
            "Blue" -> MaskOverlayColor.BLUE
            "White", "WhiteOnBlack", "ImageOnBlack", "ImageOnWhite" -> MaskOverlayColor.WHITE
            else -> MaskOverlayColor.RED
        }
    }

    fun cycleMaskOverlayMode() {
        val next = when (_maskOverlayMode.value) {
            "Ruby" -> "Green"
            "Green" -> "Blue"
            "Blue" -> "White"
            "White" -> "WhiteOnBlack"
            "WhiteOnBlack" -> "ImageOnBlack"
            "ImageOnBlack" -> "ImageOnWhite"
            else -> "Ruby"
        }
        setMaskOverlayMode(next)
    }

    fun setMaskOverlayAlpha(alpha: Float) {
        _maskOverlayAlpha.value = alpha.coerceIn(0.10f, 1.0f)
    }

    fun refreshDetectedPersons() {
        val src = _bitmap.value ?: return
        val sig = "${src.width}x${src.height}_${src.hashCode()}"
        if (lastDetectedPersonsSig == sig && _detectedPersons.value.isNotEmpty()) return
        viewModelScope.launch(Dispatchers.Default) {
            val regions = com.cleanlr.ai.AiVisionPipeline.detectPersonRegions(src)
            lastDetectedPersonsSig = sig
            _detectedPersons.value = regions
        }
    }

    fun setMaskBrushSize(v: Float) { _maskBrushSize.value = v.coerceIn(4f, 100f) }
    fun setMaskBrushFeather(v: Float) { _maskBrushFeather.value = v.coerceIn(0f, 100f) }
    fun setMaskBrushFlow(v: Float) { _maskBrushFlow.value = v.coerceIn(5f, 100f) }
    fun setMaskBrushErasing(erasing: Boolean) { _isMaskBrushErasing.value = erasing }

    fun setMaskBrushAutoMask(enabled: Boolean) {
        isBrushStrokeActive = false
        updateActiveSubMask { sub ->
            if (sub is SubMask.Brush) sub.copy(autoMask = enabled) else sub
        }
    }

    fun onMaskBrushStrokeEnded() {
        isBrushStrokeActive = false
        val currentLayers = _recipe.value.masks
        val idx = _activeMaskLayerIndex.value
        if (idx in currentLayers.indices) {
            evaluateMaskPreviewAsync(currentLayers[idx], allowAutoMaskRefine = true)
        }
    }

    fun selectMaskLayer(index: Int) {
        _activeMaskLayerIndex.value = index
        _activeSubMaskIndex.value = 0
    }

    fun selectSubMask(index: Int) {
        _activeSubMaskIndex.value = index.coerceAtLeast(0)
    }

    fun addMaskLayer(subMask: SubMask) {
        val currentLayers = _recipe.value.masks
        val baseTitle = when (subMask) {
            is SubMask.AISubject -> "Subject"
            is SubMask.AISky -> "Sky"
            is SubMask.AIBackground -> "Background"
            is SubMask.SelectPeople -> if (subMask.personPart == "Entire Person") "People" else subMask.personPart
            is SubMask.Objects -> "Objects"
            is SubMask.Brush -> "Brush"
            is SubMask.LinearGradient -> "Linear"
            is SubMask.RadialGradient -> "Radial"
            is SubMask.ColorRange -> "Color"
            is SubMask.LuminanceRange -> "Luminance"
            is SubMask.DepthRange -> "Depth Range"
        }
        val initializedSub = when (subMask) {
            is SubMask.LinearGradient -> if (subMask.startX == 0f && subMask.startY == 0f && subMask.endX == 0f && subMask.endY == 0f) {
                subMask.copy(startX = 0.5f, startY = 0.18f, endX = 0.5f, endY = 0.62f)
            } else subMask
            else -> subMask
        }
        val newLayer = MaskLayer(
            id = java.util.UUID.randomUUID().toString(),
            name = "$baseTitle ${currentLayers.size + 1}",
            subMasks = listOf(initializedSub)
        )
        val updated = currentLayers + newLayer
        updateRecipe("Add Mask: $baseTitle") { it.copy(masks = updated) }
        _activeMaskLayerIndex.value = updated.size - 1
        _activeSubMaskIndex.value = 0
        _showMaskOverlay.value = true
        if (initializedSub is SubMask.SelectPeople) refreshDetectedPersons()
        evaluateMaskPreviewAsync(newLayer)
    }

    fun addSubMaskToActive(subMask: SubMask) {
        val currentLayers = _recipe.value.masks.toMutableList()
        val idx = _activeMaskLayerIndex.value
        if (currentLayers.isEmpty()) return
        if (idx in currentLayers.indices) {
            val layer = currentLayers[idx]
            val initSub = when (subMask) {
                is SubMask.LinearGradient -> if (subMask.startX == 0f && subMask.startY == 0f && subMask.endX == 0f && subMask.endY == 0f) {
                    subMask.copy(startX = 0.5f, startY = 0.18f, endX = 0.5f, endY = 0.62f)
                } else subMask
                else -> subMask
            }
            val updatedLayer = layer.copy(subMasks = layer.subMasks + initSub)
            currentLayers[idx] = updatedLayer
            updateRecipe("Add Component to Mask") { it.copy(masks = currentLayers) }
            _activeSubMaskIndex.value = updatedLayer.subMasks.lastIndex
            evaluateMaskPreviewAsync(updatedLayer)
        }
    }

    fun updateActiveSubMask(transform: (SubMask) -> SubMask) {
        val currentLayers = _recipe.value.masks.toMutableList()
        val lIdx = _activeMaskLayerIndex.value
        if (lIdx !in currentLayers.indices) return
        val layer = currentLayers[lIdx]
        val sIdx = _activeSubMaskIndex.value.coerceIn(0, (layer.subMasks.lastIndex).coerceAtLeast(0))
        if (sIdx !in layer.subMasks.indices) return
        val updatedSubs = layer.subMasks.toMutableList()
        updatedSubs[sIdx] = transform(updatedSubs[sIdx])
        val updatedLayer = layer.copy(subMasks = updatedSubs)
        currentLayers[lIdx] = updatedLayer
        updateRecipe { it.copy(masks = currentLayers) }
        evaluateMaskPreviewAsync(updatedLayer)
    }

    fun appendMaskBrushPoint(normX: Float, normY: Float, isNewStroke: Boolean) {
        isBrushStrokeActive = true
        val cx = normX.coerceIn(0f, 1f)
        val cy = normY.coerceIn(0f, 1f)
        val rad = _maskBrushSize.value.coerceIn(4f, 100f)
        val feather = _maskBrushFeather.value
        val flow = (_maskBrushFlow.value / 100f).coerceIn(0.05f, 1f)
        val erasing = _isMaskBrushErasing.value

        updateActiveSubMask { sub ->
            if (sub !is SubMask.Brush) return@updateActiveSubMask sub
            if (erasing) {
                val eraseR = (rad / 360f).coerceIn(0.015f, 0.25f)
                sub.copy(points = sub.points.filter { kotlin.math.hypot(it.x - cx, it.y - cy) > eraseR })
            } else {
                val pts = sub.points
                val added = ArrayList<BrushStrokePoint>()
                if (isNewStroke || pts.isEmpty()) {
                    added.add(BrushStrokePoint(cx, cy, rad, feather, flow))
                } else {
                    val prev = pts.last()
                    val dx = cx - prev.x
                    val dy = cy - prev.y
                    val dist = kotlin.math.hypot(dx, dy)
                    val step = ((rad / 400f) * 0.25f).coerceIn(0.004f, 0.02f)
                    val n = kotlin.math.ceil(dist / step).toInt().coerceIn(1, 28)
                    for (i in 1..n) {
                        val t = i.toFloat() / n
                        added.add(BrushStrokePoint((prev.x + dx * t).coerceIn(0f, 1f), (prev.y + dy * t).coerceIn(0f, 1f), rad, feather, flow))
                    }
                }
                sub.copy(points = pts + added)
            }
        }
    }

    fun sampleColorRangeAt(normX: Float, normY: Float) {
        val bmp = _bitmap.value ?: return
        val px = (normX.coerceIn(0f, 1f) * (bmp.width - 1)).toInt()
        val py = (normY.coerceIn(0f, 1f) * (bmp.height - 1)).toInt()
        val color = bmp.getPixel(px, py)
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(color, hsv)
        val newHue = hsv[0]
        updateActiveSubMask { sub ->
            if (sub is SubMask.ColorRange) {
                val baseList = if (sub.sampledHues.isNotEmpty()) sub.sampledHues else listOf(sub.targetHue)
                val existingNear = baseList.indexOfFirst { h ->
                    val d = kotlin.math.abs(h - newHue)
                    minOf(d, 360f - d) < 8f
                }
                val updatedList = when {
                    existingNear >= 0 -> baseList.toMutableList().apply { set(existingNear, newHue) }
                    baseList.size < 5 -> baseList + newHue
                    else -> baseList.drop(1) + newHue
                }
                sub.copy(targetHue = newHue, sampledHues = updatedList, sampleRect = null)
            } else sub
        }
    }

    fun sampleColorRangeRegion(x0: Float, y0: Float, x1: Float, y1: Float) {
        val bmp = _bitmap.value ?: return
        val left = (minOf(x0, x1).coerceIn(0f, 1f) * (bmp.width - 1)).toInt()
        val right = (maxOf(x0, x1).coerceIn(0f, 1f) * (bmp.width - 1)).toInt().coerceAtLeast(left + 1)
        val top = (minOf(y0, y1).coerceIn(0f, 1f) * (bmp.height - 1)).toInt()
        val bottom = (maxOf(y0, y1).coerceIn(0f, 1f) * (bmp.height - 1)).toInt().coerceAtLeast(top + 1)

        val hsv = FloatArray(3)
        var sinSum = 0.0
        var cosSum = 0.0
        var cnt = 0
        val stepX = ((right - left) / 10).coerceAtLeast(1)
        val stepY = ((bottom - top) / 10).coerceAtLeast(1)
        val collected = mutableListOf<Float>()
        for (py in top..bottom step stepY) {
            for (px in left..right step stepX) {
                android.graphics.Color.colorToHSV(bmp.getPixel(px, py), hsv)
                if (hsv[1] > 0.06f) {
                    val rad = Math.toRadians(hsv[0].toDouble())
                    sinSum += kotlin.math.sin(rad)
                    cosSum += kotlin.math.cos(rad)
                    collected.add(hsv[0])
                    cnt++
                }
            }
        }
        if (cnt == 0) {
            sampleColorRangeAt((x0 + x1) * 0.5f, (y0 + y1) * 0.5f)
            return
        }
        val meanHue = ((Math.toDegrees(kotlin.math.atan2(sinSum, cosSum)) + 360.0) % 360.0).toFloat()
        var spreadSum = 0f
        for (h in collected) {
            val d = kotlin.math.abs(h - meanHue)
            spreadSum += minOf(d, 360f - d)
        }
        val avgSpread = (spreadSum / cnt).coerceIn(8f, 65f)
        updateActiveSubMask { sub ->
            if (sub is SubMask.ColorRange) {
                sub.copy(
                    targetHue = meanHue,
                    sampledHues = listOf(meanHue),
                    hueTolerance = (avgSpread * 1.4f).coerceIn(12f, 75f),
                    sampleRect = listOf(minOf(x0, x1), minOf(y0, y1), maxOf(x0, x1), maxOf(y0, y1))
                )
            } else sub
        }
    }

    fun removeColorRangeSwatch(index: Int) {
        updateActiveSubMask { sub ->
            if (sub is SubMask.ColorRange && sub.sampledHues.size > 1 && index in sub.sampledHues.indices) {
                val updated = sub.sampledHues.toMutableList().apply { removeAt(index) }
                sub.copy(sampledHues = updated, targetHue = updated.last())
            } else sub
        }
    }

    fun updateMaskLayer(layer: MaskLayer) {
        val currentLayers = _recipe.value.masks.toMutableList()
        val idx = _activeMaskLayerIndex.value
        if (currentLayers.isEmpty()) return
        if (idx in currentLayers.indices) {
            currentLayers[idx] = layer
            updateRecipe("Update Mask Adjustments") { it.copy(masks = currentLayers) }
            evaluateMaskPreviewAsync(layer)
        }
    }

    private val maskEvalJobs = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    /**
     * Evaluates a real continuous B&W alpha silhouette bitmap for [layer] using fast cached
     * BiRefNet-Lite (Subject/Background/People), Sky matte, MobileSAM (Objects), DepthAnythingV2 (DepthRange),
     * or MaskEvaluator (Gradients/Ranges/Brush) without ever running 5-stage Depth+LaMa.
     */
    private fun evaluateAllEnabledMasksAsync() {
        _recipe.value.masks.filter { it.enabled && it.subMasks.isNotEmpty() }.forEach { layer ->
            evaluateMaskPreviewAsync(layer)
        }
    }

    private fun evaluateMaskPreviewAsync(
        layer: MaskLayer,
        allowAutoMaskRefine: Boolean = !isBrushStrokeActive
    ) {
        val src = _bitmap.value ?: return
        val gen = photoGeneration.get()
        maskEvalJobs[layer.id]?.cancel()
        maskEvalJobs[layer.id] = viewModelScope.launch(Dispatchers.Default) {
            try {
                val highResMasks = getApplication<Application>()
                    .getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE)
                    .getBoolean("early_highres_masks", true)
                val maxEdge = if (highResMasks) 1024 else 256
                val scale = kotlin.math.min(1f, maxEdge.toFloat() / kotlin.math.max(src.width, src.height).coerceAtLeast(1))
                val w = (src.width * scale).toInt().coerceAtLeast(48)
                val h = (src.height * scale).toInt().coerceAtLeast(48)

                val needsBiRefNet = layer.subMasks.any { it is SubMask.AISubject || it is SubMask.AIBackground || it is SubMask.SelectPeople }
                val needsSky = layer.subMasks.any { it is SubMask.AISky }
                val needsDepth = layer.subMasks.any { it is SubMask.DepthRange }
                val needsObjects = layer.subMasks.any { it is SubMask.Objects }
                val reqMaskModels = buildList {
                    if (needsBiRefNet) add(com.cleanlr.ai.ModelRegistry.ID_BIREFNET_LITE)
                    if (needsSky) add(com.cleanlr.ai.ModelRegistry.ID_SEGFORMER_SKY)
                    if (needsDepth) add(com.cleanlr.ai.ModelRegistry.ID_DEPTH_ANYTHING_V2)
                    if (needsObjects) add(com.cleanlr.ai.ModelRegistry.ID_MOBILESAM)
                }
                if (reqMaskModels.isNotEmpty()) {
                    modelManager.ensureModelsReady(reqMaskModels)
                }

                val cachedAiAlpha: FloatArray? = if (needsBiRefNet) {
                    val existingPack = _opticalBlurPack.value
                    if (existingPack != null) {
                        val scaledA = Bitmap.createScaledBitmap(existingPack.alphaMatte, w, h, true)
                        val px = IntArray(w * h)
                        scaledA.getPixels(px, 0, w, 0, 0, w, h)
                        if (scaledA !== existingPack.alphaMatte) scaledA.recycle()
                        val rawAlpha = FloatArray(w * h) { i -> android.graphics.Color.red(px[i]) / 255f }
                        com.cleanlr.ai.AiVisionPipeline.refineHairlineAlpha(src, rawAlpha, w, h)
                    } else {
                        com.cleanlr.ai.AiVisionPipeline.segmentSubjectAlpha(src, modelManager, w, h)
                    }
                } else null

                val cachedSkyAlpha: FloatArray? = if (needsSky) {
                    com.cleanlr.ai.AiVisionPipeline.segmentSkyAlpha(src, modelManager, w, h)
                } else null

                val cachedDepthAlpha: FloatArray? = if (needsDepth) {
                    com.cleanlr.ai.AiVisionPipeline.segmentDepthAlpha(src, modelManager, w, h)
                } else null

                val personPartCache = HashMap<String, FloatArray?>()

                val acc = FloatArray(w * h)
                var isFirst = true
                for (sub in layer.subMasks) {
                    val subAlpha = when {
                        sub is SubMask.AISubject && cachedAiAlpha != null -> {
                            if (sub.isInverted) FloatArray(w * h) { 1f - cachedAiAlpha[it] } else cachedAiAlpha.copyOf()
                        }
                        sub is SubMask.AIBackground && cachedAiAlpha != null -> {
                            val bg = FloatArray(w * h) { 1f - cachedAiAlpha[it] }
                            if (sub.isInverted) FloatArray(w * h) { 1f - bg[it] } else bg
                        }
                        sub is SubMask.AISky && cachedSkyAlpha != null -> {
                            if (sub.isInverted) FloatArray(w * h) { 1f - cachedSkyAlpha[it] } else cachedSkyAlpha.copyOf()
                        }
                        sub is SubMask.SelectPeople -> {
                            val sig = "${src.width}x${src.height}_${src.hashCode()}"
                            if (lastDetectedPersonsSig != sig) {
                                val regions = com.cleanlr.ai.AiVisionPipeline.detectPersonRegions(src)
                                lastDetectedPersonsSig = sig
                                _detectedPersons.value = regions
                            }
                            val partKey = "${sub.personPart}_${sub.personIndex ?: -1}"
                            val partAlpha = personPartCache.getOrPut(partKey) {
                                com.cleanlr.ai.AiVisionPipeline.segmentPersonPartAlpha(
                                    bitmap = src,
                                    modelManager = modelManager,
                                    part = sub.personPart,
                                    targetWidth = w,
                                    targetHeight = h,
                                    personIndex = sub.personIndex
                                )
                            }
                            com.cleanlr.mask.MaskEvaluator.evaluateSubMask(
                                subMask = sub,
                                width = w,
                                height = h,
                                sourceBitmap = src,
                                aiPersonPartAlpha = partAlpha
                            )
                        }
                        sub is SubMask.Objects -> {
                            val objAlpha = com.cleanlr.ai.AiVisionPipeline.segmentObjectAlpha(
                                src,
                                modelManager,
                                sub.tapX,
                                sub.tapY,
                                sub.boxRect,
                                w,
                                h
                            )
                            com.cleanlr.mask.MaskEvaluator.evaluateSubMask(
                                subMask = sub,
                                width = w,
                                height = h,
                                sourceBitmap = src,
                                aiObjectAlpha = objAlpha
                            )
                        }
                        sub is SubMask.DepthRange -> {
                            com.cleanlr.mask.MaskEvaluator.evaluateSubMask(
                                subMask = sub,
                                width = w,
                                height = h,
                                sourceBitmap = src,
                                aiDepthAlpha = cachedDepthAlpha
                            )
                        }
                        sub is SubMask.Brush -> {
                            if (sub.autoMask && allowAutoMaskRefine && sub.points.isNotEmpty() && w >= 4 && h >= 4) {
                                val baseBrushAlpha = com.cleanlr.mask.MaskEvaluator.evaluateSubMask(
                                    sub.copy(autoMask = false, isInverted = false),
                                    w,
                                    h,
                                    src
                                )
                                val rawMaskBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                val rawPx = IntArray(w * h) { i ->
                                    val v = (baseBrushAlpha[i].coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255)
                                    android.graphics.Color.argb(v, v, v, v)
                                }
                                rawMaskBmp.setPixels(rawPx, 0, w, 0, 0, w, h)
                                val refinedMaskBmp = com.cleanlr.mask.EdgeAwareBrushRefiner.refineMask(src, rawMaskBmp)
                                val refinedPx = IntArray(w * h)
                                refinedMaskBmp.getPixels(refinedPx, 0, w, 0, 0, w, h)
                                if (!rawMaskBmp.isRecycled) rawMaskBmp.recycle()
                                if (!refinedMaskBmp.isRecycled) refinedMaskBmp.recycle()
                                FloatArray(w * h) { i ->
                                    val a = (android.graphics.Color.alpha(refinedPx[i]) / 255f).coerceIn(0f, 1f)
                                    if (sub.isInverted) 1f - a else a
                                }
                            } else {
                                com.cleanlr.mask.MaskEvaluator.evaluateSubMask(sub.copy(autoMask = false), w, h, src)
                            }
                        }
                        else -> com.cleanlr.mask.MaskEvaluator.evaluateSubMask(sub, w, h, src)
                    }
                    if (isFirst) {
                        System.arraycopy(subAlpha, 0, acc, 0, acc.size)
                        isFirst = false
                    } else {
                        when (sub.combineMode) {
                            MaskCombineMode.ADD -> for (i in acc.indices) acc[i] = (acc[i] + subAlpha[i]).coerceAtMost(1f)
                            MaskCombineMode.SUBTRACT -> for (i in acc.indices) acc[i] = (acc[i] - subAlpha[i]).coerceAtLeast(0f)
                            MaskCombineMode.INTERSECT -> for (i in acc.indices) acc[i] = (acc[i] * subAlpha[i]).coerceIn(0f, 1f)
                        }
                    }
                }
                val bwPixels = IntArray(w * h) { i ->
                    val v = (acc[i].coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255)
                    android.graphics.Color.argb(v, 255, 255, 255)
                }
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                    setPixels(bwPixels, 0, w, 0, 0, w, h)
                }
                withContext(Dispatchers.Main) {
                    if (photoGeneration.get() != gen) {
                        if (!bmp.isRecycled) bmp.recycle()
                        return@withContext
                    }
                    val map = _maskPreviewBitmaps.value.toMutableMap()
                    map[layer.id] = bmp
                    _maskPreviewBitmaps.value = map
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep geometric overlay fallback if background evaluation is interrupted
            }
        }
    }

    fun deleteActiveMaskLayer() {
        val currentLayers = _recipe.value.masks.toMutableList()
        val idx = _activeMaskLayerIndex.value
        if (currentLayers.isEmpty()) return
        if (idx in currentLayers.indices) {
            val removed = currentLayers.removeAt(idx)
            maskEvalJobs.remove(removed.id)?.cancel()
            val updatedMap = _maskPreviewBitmaps.value.toMutableMap().apply { remove(removed.id) }
            _maskPreviewBitmaps.value = updatedMap
            updateRecipe("Delete Mask") { it.copy(masks = currentLayers) }
            _activeMaskLayerIndex.value = (idx - 1).coerceAtLeast(0)
        }
    }

    fun deleteMaskLayer(idx: Int) {
        val currentLayers = _recipe.value.masks.toMutableList()
        if (currentLayers.isEmpty()) return
        if (idx in currentLayers.indices) {
            val removed = currentLayers.removeAt(idx)
            maskEvalJobs.remove(removed.id)?.cancel()
            val updatedMap = _maskPreviewBitmaps.value.toMutableMap().apply { remove(removed.id) }
            _maskPreviewBitmaps.value = updatedMap
            updateRecipe("Delete Mask") { it.copy(masks = currentLayers) }
            _activeMaskLayerIndex.value = (idx - 1).coerceAtLeast(0)
        }
    }

    private fun invertSubMaskList(subMasks: List<SubMask>): List<SubMask> = subMasks.map { sub ->
        when (sub) {
            is SubMask.Brush -> sub.copy(isInverted = !sub.isInverted)
            is SubMask.LinearGradient -> sub.copy(isInverted = !sub.isInverted)
            is SubMask.RadialGradient -> sub.copy(isInverted = !sub.isInverted)
            is SubMask.AISubject -> sub.copy(isInverted = !sub.isInverted)
            is SubMask.AISky -> sub.copy(isInverted = !sub.isInverted)
            is SubMask.AIBackground -> sub.copy(isInverted = !sub.isInverted)
            is SubMask.SelectPeople -> sub.copy(isInverted = !sub.isInverted)
            is SubMask.Objects -> sub.copy(isInverted = !sub.isInverted)
            is SubMask.ColorRange -> sub.copy(isInverted = !sub.isInverted)
            is SubMask.LuminanceRange -> sub.copy(isInverted = !sub.isInverted)
            is SubMask.DepthRange -> sub.copy(isInverted = !sub.isInverted)
        }
    }

    fun invertMaskLayer(idx: Int) {
        val currentLayers = _recipe.value.masks.toMutableList()
        if (currentLayers.isEmpty()) return
        if (idx in currentLayers.indices) {
            val layer = currentLayers[idx]
            currentLayers[idx] = layer.copy(subMasks = invertSubMaskList(layer.subMasks))
            updateRecipe("Invert Mask") { it.copy(masks = currentLayers) }
            evaluateMaskPreviewAsync(currentLayers[idx])
        }
    }

    fun duplicateMaskLayer(idx: Int) {
        val currentLayers = _recipe.value.masks.toMutableList()
        if (currentLayers.isEmpty()) return
        if (idx in currentLayers.indices) {
            val layer = currentLayers[idx]
            val duplicated = layer.copy(
                id = java.util.UUID.randomUUID().toString(),
                name = "${layer.name.ifEmpty { "Mask" }} Copy"
            )
            currentLayers.add(idx + 1, duplicated)
            _activeMaskLayerIndex.value = idx + 1
            updateRecipe("Duplicate Mask") { it.copy(masks = currentLayers) }
            evaluateMaskPreviewAsync(duplicated)
        }
    }

    fun duplicateAndInvertMaskLayer(idx: Int) {
        val currentLayers = _recipe.value.masks.toMutableList()
        if (idx !in currentLayers.indices) return
        val layer = currentLayers[idx]
        val baseName = layer.name.ifEmpty { "Mask" }
        val duplicatedInverted = layer.copy(
            id = java.util.UUID.randomUUID().toString(),
            name = "$baseName Inverted",
            subMasks = invertSubMaskList(layer.subMasks)
        )
        currentLayers.add(idx + 1, duplicatedInverted)
        _activeMaskLayerIndex.value = idx + 1
        updateRecipe("Duplicate and Invert Mask") { it.copy(masks = currentLayers) }
        evaluateMaskPreviewAsync(duplicatedInverted)
    }

    fun renameMaskLayer(idx: Int, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        val currentLayers = _recipe.value.masks.toMutableList()
        if (idx !in currentLayers.indices) return
        val layer = currentLayers[idx]
        if (layer.name == trimmed) return
        currentLayers[idx] = layer.copy(name = trimmed)
        updateRecipe("Rename Mask") { it.copy(masks = currentLayers) }
    }

    // =========================================================================
    // Tips 1–35 Darkroom Ergonomics & Surface Controls
    // =========================================================================

    // Tip 1: Canvas Background Control
    fun setCanvasBackground(bg: com.cleanlr.ui.theme.CanvasBackground) {
        _canvasBackground.value = bg
    }

    fun cycleCanvasBackground() {
        val values = com.cleanlr.ui.theme.CanvasBackground.values()
        val nextIdx = (_canvasBackground.value.ordinal + 1) % values.size
        _canvasBackground.value = values[nextIdx]
    }

    // Tip 2: Canvas Matting
    fun toggleCanvasMatting() {
        _isCanvasMattingActive.value = !_isCanvasMattingActive.value
    }

    fun setCanvasMatting(active: Boolean) {
        _isCanvasMattingActive.value = active
    }

    // Tip 6: 3-Snap Bottom Sheet
    fun setPanelSnapState(state: com.cleanlr.ui.theme.PanelSnapState) {
        _panelSnapState.value = state
    }

    fun cyclePanelSnapState() {
        _panelSnapState.value = when (_panelSnapState.value) {
            com.cleanlr.ui.theme.PanelSnapState.COLLAPSED -> com.cleanlr.ui.theme.PanelSnapState.COMPACT
            com.cleanlr.ui.theme.PanelSnapState.COMPACT -> com.cleanlr.ui.theme.PanelSnapState.EXPANDED
            com.cleanlr.ui.theme.PanelSnapState.EXPANDED -> com.cleanlr.ui.theme.PanelSnapState.COMPACT
        }
    }

    // Tips 8 & 9: Slider Dragging Dimming
    fun setSliderDragging(dragging: Boolean) {
        _isSliderDragging.value = dragging
    }

    fun setCleanScreenMode(active: Boolean) {
        _isCleanScreenMode.value = active
    }

    fun setBrushSize(size: Float) {
        _brushSize.value = size
    }

    // Tips 23 & 24: Active Modification Indicator Check
    fun isTabModified(tab: EditorToolTab): Boolean {
        val r = _recipe.value
        return when (tab) {
            EditorToolTab.CROP -> {
                r.crop.rotationDegrees != 0f || r.crop.straightenAngle != 0f ||
                r.crop.flipHorizontal || r.crop.flipVertical ||
                r.crop.left != 0f || r.crop.top != 0f || r.crop.right != 1f || r.crop.bottom != 1f ||
                r.crop.distortion != 0f || r.crop.verticalPerspective != 0f || r.crop.horizontalPerspective != 0f ||
                r.crop.geometryRotate != 0f || r.crop.geometryAspect != 0f || r.crop.geometryScale != 100f ||
                r.crop.geometryXOffset != 0f || r.crop.geometryYOffset != 0f || r.crop.isExpandEnabled
            }
            EditorToolTab.LIGHT -> {
                r.basic.exposure != 0f || r.basic.contrast != 0f ||
                r.basic.highlights != 0f || r.basic.shadows != 0f ||
                r.basic.whites != 0f || r.basic.blacks != 0f
            }
            EditorToolTab.COLOR -> {
                r.basic.temperature != 5500f || r.basic.tint != 0f ||
                r.basic.vibrance != 0f || r.basic.saturation != 0f ||
                r.hsl != com.cleanlr.model.HslAdjustments() ||
                r.grayMixer != com.cleanlr.model.HslAdjustments() ||
                r.isBlackAndWhite ||
                r.pointColor.swatches.isNotEmpty() ||
                r.colorGrading != com.cleanlr.model.ColorGrading()
            }
            EditorToolTab.EFFECTS -> {
                r.effects.texture != 0f || r.effects.clarity != 0f || r.effects.dehaze != 0f ||
                r.effects.vignetteAmount != 0f || r.effects.grainAmount != 0f
            }
            EditorToolTab.BLUR -> {
                r.blur.amount != 0f || r.blur.boost != 0f
            }
            EditorToolTab.DETAIL -> {
                r.detail.sharpening != 40f && r.detail.sharpening != 0f ||
                r.detail.luminanceNoise != 0f || r.detail.colorNoise != 25f
            }
            EditorToolTab.OPTICS -> {
                r.optics.removeChromaticAberration || r.optics.enableLensCorrections ||
                    r.optics.distortion != 0f || r.optics.vignetteAmount != 0f ||
                    r.optics.defringePurpleAmount != 0f || r.optics.defringeGreenAmount != 0f
            }
            EditorToolTab.PROFILES -> {
                r.profile != "Adobe Color"
            }
            EditorToolTab.CURVES -> {
                r.curves != com.cleanlr.model.ToneCurves()
            }
            EditorToolTab.PRESETS -> {
                _activePreset.value != null
            }
            EditorToolTab.VERSIONS -> {
                versions.value.size > 1
            }
            EditorToolTab.MASKS -> {
                r.masks.isNotEmpty()
            }
            EditorToolTab.ACTIONS -> false
            EditorToolTab.REMOVE -> false



        }
    }

    // Tip 25: Reset Single Tab on Long-Press
    fun resetTab(tab: EditorToolTab) {
        when (tab) {
            EditorToolTab.CROP -> {
                resetCrop()
            }
            EditorToolTab.LIGHT -> {
                updateRecipe("Reset Light") {
                    it.copy(basic = it.basic.copy(
                        exposure = 0f, contrast = 0f, highlights = 0f,
                        shadows = 0f, whites = 0f, blacks = 0f
                    ))
                }
            }
            EditorToolTab.COLOR -> {
                updateRecipe("Reset Color") {
                    it.copy(
                        basic = it.basic.copy(temperature = 5500f, tint = 0f, vibrance = 0f, saturation = 0f),
                        hsl = com.cleanlr.model.HslAdjustments(),
                        grayMixer = com.cleanlr.model.HslAdjustments(),
                        isBlackAndWhite = false,
                        pointColor = com.cleanlr.model.PointColorAdjustments(),
                        colorGrading = com.cleanlr.model.ColorGrading()
                    )
                }
            }
            EditorToolTab.BLUR -> {
                lensBlurDepthJob?.cancel()
                _isLensBlurDetecting.value = false
                _opticalBlurPack.value = null
                _depthHistogramBins.value = null
                updateRecipe("Reset Blur") {
                    it.copy(blur = com.cleanlr.model.BlurAdjustments())
                }
            }
            EditorToolTab.EFFECTS -> {
                updateRecipe("Reset Effects") {
                    it.copy(effects = com.cleanlr.model.EffectsAdjustments())
                }
            }
            EditorToolTab.DETAIL -> {
                updateRecipe("Reset Detail") {
                    it.copy(detail = com.cleanlr.model.DetailAdjustments())
                }
            }
            EditorToolTab.OPTICS -> {
                updateRecipe("Reset Optics") {
                    it.copy(optics = com.cleanlr.model.OpticsAdjustments())
                }
            }
            EditorToolTab.PROFILES -> {
                updateRecipe("Reset Profile") {
                    it.copy(profile = "Adobe Color")
                }
            }
            EditorToolTab.CURVES -> {
                updateRecipe("Reset Curves") {
                    it.copy(curves = com.cleanlr.model.ToneCurves())
                }
            }
            EditorToolTab.PRESETS -> {
                _activePreset.value = null
            }
            EditorToolTab.VERSIONS -> {}
            EditorToolTab.MASKS -> {
                maskEvalJobs.values.forEach { it.cancel() }
                maskEvalJobs.clear()
                _maskPreviewBitmaps.value = emptyMap()
                updateRecipe("Reset Masks") { it.copy(masks = emptyList()) }
            }
            EditorToolTab.ACTIONS -> {}
            EditorToolTab.REMOVE -> {}


        }
    }

    // Tip 26: Temporary Bypass on Double-Tap
    fun toggleBypassTab(tab: EditorToolTab) {
        val current = _bypassedTabs.value
        _bypassedTabs.value = if (current.contains(tab)) {
            current - tab
        } else {
            current + tab
        }
    }

    // Tips 33 & 34: Color Accordion Section Toggles
    fun toggleColorSection(section: String) {
        when (section) {
            "WB" -> _isColorWbExpanded.value = !_isColorWbExpanded.value
            "VIBRANCE" -> _isColorVibranceExpanded.value = !_isColorVibranceExpanded.value
            "MIXER" -> _isColorMixerExpanded.value = !_isColorMixerExpanded.value
            "GRADING" -> _isColorGradingExpanded.value = !_isColorGradingExpanded.value
        }
    }

    // Tips 201 & 202: 3D Film Emulation LUTs
    fun setFilm3dLut(lut: com.cleanlr.engine.stage.Film3dLut) {
        _activeFilm3dLut.value = lut
        historyManager.commitState(_recipe.value, "Film LUT: ${lut.label}")
    }

    fun setFilm3dLutIntensity(intensity: Float) {
        _film3dLutIntensity.value = intensity.coerceIn(0f, 1f)
    }
}
