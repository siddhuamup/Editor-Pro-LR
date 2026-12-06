package com.cleanlr.ai

import android.content.Context
import java.io.File

/**
 * Compatibility facade delegating all ONNX Runtime execution & single-session eviction
 * to [OnnxSessionManager].
 */
object SequentialOnnxRunner {
    const val ORT_VERSION: String = OnnxSessionManager.ORT_VERSION

    val activeLoadedModelId: String?
        get() = OnnxSessionManager.activeLoadedModelId

    val peakConcurrentModels: Int
        get() = OnnxSessionManager.peakConcurrentModels

    val lastActiveDelegate: HardwareDelegate
        get() = OnnxSessionManager.lastActiveDelegate

    val lastLoadMode: String
        get() = OnnxSessionManager.lastLoadMode

    val lastInferenceMs: Long
        get() = OnnxSessionManager.lastInferenceMs

    val delegatePriorityOrder: List<HardwareDelegate>
        get() = OnnxSessionManager.delegatePriorityOrder

    fun isOnnxRuntimeAvailable(): Boolean = OnnxSessionManager.isOnnxRuntimeAvailable()

    suspend fun <T> runSequential(
        modelId: String,
        source: ModelSource,
        context: Context? = null,
        onStageLog: ((String) -> Unit)? = null,
        block: (session: InferenceSessionHandle?) -> T
    ): T = OnnxSessionManager.runSequential(
        modelId = modelId,
        source = source,
        context = context,
        onStageLog = onStageLog,
        block = block
    )

    suspend fun <T> runSequential(
        modelId: String,
        modelFile: File?,
        onStageLog: ((String) -> Unit)? = null,
        block: (session: InferenceSessionHandle?) -> T
    ): T = OnnxSessionManager.runSequential(
        modelId = modelId,
        modelFile = modelFile,
        context = null,
        onStageLog = onStageLog,
        block = block
    )
}
