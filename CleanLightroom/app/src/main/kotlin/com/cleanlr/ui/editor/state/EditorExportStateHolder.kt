package com.cleanlr.ui.editor.state

import android.net.Uri
import com.cleanlr.engine.TatChannelWeights
import com.cleanlr.engine.TatTargetMode
import com.cleanlr.export.BatchExportProgress
import com.cleanlr.export.ExportFormat
import com.cleanlr.model.EditRecipe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Modular State Holder for Single/Batch Export status, Targeted Adjustment Tool (TAT), and Edit Clipboard.
 */
class EditorExportStateHolder {
    internal val _exportStatus = MutableStateFlow<String?>(null)
    val exportStatus: StateFlow<String?> = _exportStatus.asStateFlow()

    internal val _lastExportedUri = MutableStateFlow<Uri?>(null)
    val lastExportedUri: StateFlow<Uri?> = _lastExportedUri.asStateFlow()

    internal val _lastExportedFormat = MutableStateFlow(ExportFormat.JPEG)
    val lastExportedFormat: StateFlow<ExportFormat> = _lastExportedFormat.asStateFlow()

    internal val _activeBatchProgress = MutableStateFlow<BatchExportProgress?>(null)
    val activeBatchProgress: StateFlow<BatchExportProgress?> = _activeBatchProgress.asStateFlow()

    internal val _isBatchExportDialogVisible = MutableStateFlow(false)
    val isBatchExportDialogVisible: StateFlow<Boolean> = _isBatchExportDialogVisible.asStateFlow()

    internal val _isTatActive = MutableStateFlow(false)
    val isTatActive: StateFlow<Boolean> = _isTatActive.asStateFlow()

    internal val _tatMode = MutableStateFlow(TatTargetMode.SATURATION)
    val tatMode: StateFlow<TatTargetMode> = _tatMode.asStateFlow()

    internal val _activeTatWeights = MutableStateFlow<TatChannelWeights?>(null)
    val activeTatWeights: StateFlow<TatChannelWeights?> = _activeTatWeights.asStateFlow()

    internal val _activeTatTargetName = MutableStateFlow<String?>(null)
    val activeTatTargetName: StateFlow<String?> = _activeTatTargetName.asStateFlow()

    internal val _clipboardRecipe = MutableStateFlow<EditRecipe?>(null)
    val clipboardRecipe: StateFlow<EditRecipe?> = _clipboardRecipe.asStateFlow()
}
