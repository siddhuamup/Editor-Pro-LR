package com.cleanlr.ui.editor.state

import android.content.Context
import android.graphics.Bitmap
import com.cleanlr.ai.AiVisionPipeline
import com.cleanlr.engine.GenerativeAiConfig
import com.cleanlr.engine.GenerativeAiConfigStore
import com.cleanlr.engine.RemoveToolMode
import com.cleanlr.model.BrushStrokePoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Modular State Holder for Generative Remove/Heal/Clone, Optical Lens Blur Pack, and Color/WB Samplers.
 */
class EditorRemoveAiStateHolder(context: Context) {
    internal val _genAiConfig = MutableStateFlow(GenerativeAiConfigStore.load(context))
    val genAiConfig: StateFlow<GenerativeAiConfig> = _genAiConfig.asStateFlow()

    internal val _isGenAiProcessing = MutableStateFlow(false)
    val isGenAiProcessing: StateFlow<Boolean> = _isGenAiProcessing.asStateFlow()

    internal val _isLensBlurDetecting = MutableStateFlow(false)
    val isLensBlurDetecting: StateFlow<Boolean> = _isLensBlurDetecting.asStateFlow()

    internal val _showGenAiSettingsDialog = MutableStateFlow(false)
    val showGenAiSettingsDialog: StateFlow<Boolean> = _showGenAiSettingsDialog.asStateFlow()

    internal val _removeBrushPoints = MutableStateFlow<List<BrushStrokePoint>>(emptyList())
    val removeBrushPoints: StateFlow<List<BrushStrokePoint>> = _removeBrushPoints.asStateFlow()

    internal val _removeStrokeBreakIndices = MutableStateFlow<Set<Int>>(emptySet())
    val removeStrokeBreakIndices: StateFlow<Set<Int>> = _removeStrokeBreakIndices.asStateFlow()

    internal val _useGenerativeAiRemove = MutableStateFlow(true)
    val useGenerativeAiRemove: StateFlow<Boolean> = _useGenerativeAiRemove.asStateFlow()

    internal val _removeToolMode = MutableStateFlow(RemoveToolMode.REMOVE)
    val removeToolMode: StateFlow<RemoveToolMode> = _removeToolMode.asStateFlow()

    internal val _healFeather = MutableStateFlow(50f)
    val healFeather: StateFlow<Float> = _healFeather.asStateFlow()

    internal val _healOpacity = MutableStateFlow(100f)
    val healOpacity: StateFlow<Float> = _healOpacity.asStateFlow()

    internal val _detectObjectsRemove = MutableStateFlow(false)
    val detectObjectsRemove: StateFlow<Boolean> = _detectObjectsRemove.asStateFlow()

    internal val _removeShadows = MutableStateFlow(true)
    val removeShadows: StateFlow<Boolean> = _removeShadows.asStateFlow()

    internal val _isRefineEraseMode = MutableStateFlow(false)
    val isRefineEraseMode: StateFlow<Boolean> = _isRefineEraseMode.asStateFlow()

    internal val _healCloneSourceNorm = MutableStateFlow<Pair<Float, Float>?>(null)
    val healCloneSourceNorm: StateFlow<Pair<Float, Float>?> = _healCloneSourceNorm.asStateFlow()

    internal val _showModelManagerSheet = MutableStateFlow(false)
    val showModelManagerSheet: StateFlow<Boolean> = _showModelManagerSheet.asStateFlow()

    internal val _opticalBlurPack = MutableStateFlow<AiVisionPipeline.OpticalBlurPack?>(null)
    val opticalBlurPack: StateFlow<AiVisionPipeline.OpticalBlurPack?> = _opticalBlurPack.asStateFlow()

    internal val _depthHistogramBins = MutableStateFlow<FloatArray?>(null)
    val depthHistogramBins: StateFlow<FloatArray?> = _depthHistogramBins.asStateFlow()

    internal val _pointColorVisualize = MutableStateFlow(false)
    val pointColorVisualize: StateFlow<Boolean> = _pointColorVisualize.asStateFlow()

    internal val _isPointColorSampling = MutableStateFlow(false)
    val isPointColorSampling: StateFlow<Boolean> = _isPointColorSampling.asStateFlow()

    internal val _isWbSampling = MutableStateFlow(false)
    val isWbSampling: StateFlow<Boolean> = _isWbSampling.asStateFlow()

    internal val _isAiDenoiseProcessing = MutableStateFlow(false)
    val isAiDenoiseProcessing: StateFlow<Boolean> = _isAiDenoiseProcessing.asStateFlow()

    internal val _removeVariations = MutableStateFlow<List<Bitmap>>(emptyList())
    val removeVariations: StateFlow<List<Bitmap>> = _removeVariations.asStateFlow()

    internal val _selectedVariationIndex = MutableStateFlow(0)
    val selectedVariationIndex: StateFlow<Int> = _selectedVariationIndex.asStateFlow()

    internal val _isGeneratingReplay = MutableStateFlow(false)
    val isGeneratingReplay: StateFlow<Boolean> = _isGeneratingReplay.asStateFlow()

    internal val _opticalStageStatus = MutableStateFlow<String?>(null)
    val opticalStageStatus: StateFlow<String?> = _opticalStageStatus.asStateFlow()
}
