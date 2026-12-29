package com.cleanlr.export

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Processor contract for individual export items, facilitating unit testing without
 * live EGL hardware contexts.
 */
fun interface BatchItemProcessor {
    suspend fun processItem(
        item: BatchExportItem,
        onItemProgress: (percent: Int) -> Unit,
        isCancelled: () -> Boolean
    ): String
}

/**
 * Default production implementation of [BatchItemProcessor] using [HeadlessGlRenderer],
 * [TileProcessor], and MediaStore output with Exif preservation.
 */
class DefaultBatchItemProcessor(private val context: Context) : BatchItemProcessor {

    override suspend fun processItem(
        item: BatchExportItem,
        onItemProgress: (percent: Int) -> Unit,
        isCancelled: () -> Boolean
    ): String = withContext(Dispatchers.IO) {
        if (isCancelled()) throw CancellationException("Item export cancelled")

        onItemProgress(10)

        // 1. Load source bitmap with EXIF orientation applied (crop ratios match live editor)
        val sourceBitmap = ExportBitmapHelper.loadOrientedBitmap(
            context = context,
            uri = item.sourceUri,
            maxSourceEdge = 4096
        ) ?: throw IllegalStateException("Failed to decode source bitmap: ${item.sourceUriString}")

        if (isCancelled()) {
            sourceBitmap.recycle()
            throw CancellationException("Item export cancelled before rendering")
        }

        onItemProgress(30)

        // 2. Render via HeadlessGlRenderer & TileProcessor (post-crop sizing runs in MediaStoreWriter)
        val renderer = HeadlessGlRenderer(context)
        val renderedBitmap = try {
            renderer.renderFullResolution(sourceBitmap, item.recipe, targetGamut = item.config.colorSpace.gamutCode)
        } finally {
            sourceBitmap.recycle()
        }

        if (isCancelled()) {
            renderedBitmap.recycle()
            throw CancellationException("Item export cancelled after rendering")
        }

        onItemProgress(75)

        // 4. Save to MediaStore via unified MediaStoreWriter
        val outputUri = try {
            MediaStoreWriter.saveImage(
                context = context,
                bitmap = renderedBitmap,
                config = item.config,
                recipe = item.recipe,
                sourceUri = item.sourceUri,
                customFilename = "CleanLR_${System.currentTimeMillis()}_${item.id.take(6)}"
            )
        } finally {
            renderedBitmap.recycle()
        }

        onItemProgress(100)
        return@withContext outputUri.toString()
    }
}

/**
 * Manages batch export operations for 10-50+ images.
 * Provides queue management, atomic progress tracking (e.g. "Exporting 3 of 10..."),
 * and graceful mid-batch cancellation.
 */
class BatchExportManager {

    companion object {
        const val TAG = "BatchExportManager"
        val instance: BatchExportManager by lazy { BatchExportManager() }
    }

    private val progressFlows = ConcurrentHashMap<String, MutableStateFlow<BatchExportProgress>>()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val cancelledBatchIds = ConcurrentHashMap.newKeySet<String>()
    private val mutex = Mutex()

    /**
     * Obtains the observable [StateFlow] of progress for a given [batchId].
     */
    fun observeProgress(batchId: String): StateFlow<BatchExportProgress?> {
        val flow = progressFlows.computeIfAbsent(batchId) {
            MutableStateFlow(
                BatchExportProgress(
                    batchId = batchId,
                    totalCount = 0
                )
            )
        }
        return flow.asStateFlow()
    }

    /**
     * Gets current progress snapshot for [batchId].
     */
    fun getProgress(batchId: String): BatchExportProgress? {
        return progressFlows[batchId]?.value
    }

    /**
     * Cancels an ongoing batch export. Stops active item execution and marks
     * all queued items as [BatchItemStatus.CANCELLED].
     */
    fun cancelBatch(batchId: String) {
        cancelledBatchIds.add(batchId)
        activeJobs[batchId]?.cancel()

        val currentProgress = progressFlows[batchId]?.value ?: return
        val updatedStates = currentProgress.itemStates.map { itemProgress ->
            if (itemProgress.status == BatchItemStatus.QUEUED || itemProgress.status == BatchItemStatus.PROCESSING) {
                itemProgress.copy(status = BatchItemStatus.CANCELLED)
            } else {
                itemProgress
            }
        }
        val completed = updatedStates.count { it.status == BatchItemStatus.COMPLETED }
        val failed = updatedStates.count { it.status == BatchItemStatus.FAILED }
        val cancelled = updatedStates.count { it.status == BatchItemStatus.CANCELLED }

        val finalProgress = currentProgress.copy(
            completedCount = completed,
            failedCount = failed,
            cancelledCount = cancelled,
            isCancelled = true,
            isFinished = true,
            itemStates = updatedStates
        )
        progressFlows[batchId]?.value = finalProgress
    }

    /**
     * Initiates asynchronous batch processing in the provided [scope].
     * Returns the unique [batchId].
     */
    fun startBatch(
        items: List<BatchExportItem>,
        processor: BatchItemProcessor,
        scope: CoroutineScope = CoroutineScope(Dispatchers.Default),
        batchId: String = UUID.randomUUID().toString()
    ): String {
        val initialStates = items.map { item ->
            BatchItemProgress(
                id = item.id,
                sourceUriString = item.sourceUriString,
                status = BatchItemStatus.QUEUED
            )
        }

        val initialProgress = BatchExportProgress(
            batchId = batchId,
            totalCount = items.size,
            itemStates = initialStates
        )

        val flow = progressFlows.computeIfAbsent(batchId) { MutableStateFlow(initialProgress) }
        flow.value = initialProgress

        val job = scope.launch {
            executeBatch(batchId, items, processor)
        }
        activeJobs[batchId] = job
        job.invokeOnCompletion {
            activeJobs.remove(batchId)
        }

        return batchId
    }

    /**
     * Executes the batch sequentially with cooperative cancellation and atomic progress updates.
     */
    suspend fun executeBatch(
        batchId: String,
        items: List<BatchExportItem>,
        processor: BatchItemProcessor,
        onProgressUpdate: (suspend (BatchExportProgress) -> Unit)? = null
    ): BatchExportProgress = kotlinx.coroutines.coroutineScope {
        val total = items.size
        val itemStates = items.map {
            BatchItemProgress(id = it.id, sourceUriString = it.sourceUriString, status = BatchItemStatus.QUEUED)
        }.toMutableList()

        val flow = progressFlows.computeIfAbsent(batchId) {
            MutableStateFlow(
                BatchExportProgress(
                    batchId = batchId,
                    totalCount = total,
                    itemStates = itemStates.toList()
                )
            )
        }

        fun buildAndPublishProgress(
            currentItemIndex: Int,
            itemProgress: Int,
            isCancelled: Boolean = false,
            isFinished: Boolean = false
        ): BatchExportProgress {
            val completed = itemStates.count { it.status == BatchItemStatus.COMPLETED }
            val failed = itemStates.count { it.status == BatchItemStatus.FAILED }
            val cancelled = itemStates.count { it.status == BatchItemStatus.CANCELLED }

            val overall = if (total > 0) {
                if (isFinished && !isCancelled) 100
                else {
                    val weighted = (completed * 100 + itemProgress) / total
                    weighted.coerceIn(0, 100)
                }
            } else 100

            val progress = BatchExportProgress(
                batchId = batchId,
                totalCount = total,
                completedCount = completed,
                failedCount = failed,
                cancelledCount = cancelled,
                currentItemIndex = currentItemIndex,
                currentItemProgress = itemProgress,
                overallProgressPercent = overall,
                isCancelled = isCancelled,
                isFinished = isFinished,
                itemStates = itemStates.toList()
            )

            flow.value = progress
            return progress
        }

        suspend fun emitProgress(
            currentItemIndex: Int,
            itemProgress: Int,
            isCancelled: Boolean = false,
            isFinished: Boolean = false
        ) {
            val progress = buildAndPublishProgress(currentItemIndex, itemProgress, isCancelled, isFinished)
            onProgressUpdate?.invoke(progress)
        }

        // Check if already cancelled before starting
        if (cancelledBatchIds.contains(batchId)) {
            itemStates.indices.forEach { idx ->
                itemStates[idx] = itemStates[idx].copy(status = BatchItemStatus.CANCELLED)
            }
            emitProgress(0, 0, isCancelled = true, isFinished = true)
            return@coroutineScope flow.value
        }

        for (index in items.indices) {
            val item = items[index]
            val itemIndex1Based = index + 1

            // 1. Check cancellation before item
            if (cancelledBatchIds.contains(batchId)) {
                for (rem in index until items.size) {
                    itemStates[rem] = itemStates[rem].copy(status = BatchItemStatus.CANCELLED)
                }
                emitProgress(itemIndex1Based, 0, isCancelled = true, isFinished = true)
                break
            }

            // 2. Mark item PROCESSING
            itemStates[index] = itemStates[index].copy(
                status = BatchItemStatus.PROCESSING,
                progressPercent = 0
            )
            emitProgress(itemIndex1Based, 0)

            try {
                val outputUriString = processor.processItem(
                    item = item,
                    onItemProgress = { percent ->
                        itemStates[index] = itemStates[index].copy(progressPercent = percent)
                        val progress = buildAndPublishProgress(itemIndex1Based, percent)
                        if (onProgressUpdate != null) {
                            launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                                onProgressUpdate.invoke(progress)
                            }
                        }
                    },
                    isCancelled = { cancelledBatchIds.contains(batchId) }
                )

                // Item Completed
                itemStates[index] = itemStates[index].copy(
                    status = BatchItemStatus.COMPLETED,
                    progressPercent = 100,
                    outputUriString = outputUriString
                )
                emitProgress(itemIndex1Based, 100)

            } catch (e: CancellationException) {
                // Cancelled during processing
                cancelledBatchIds.add(batchId)
                itemStates[index] = itemStates[index].copy(
                    status = BatchItemStatus.CANCELLED,
                    error = "Cancelled by user"
                )
                for (rem in (index + 1) until items.size) {
                    itemStates[rem] = itemStates[rem].copy(status = BatchItemStatus.CANCELLED)
                }
                emitProgress(itemIndex1Based, 0, isCancelled = true, isFinished = true)
                break
            } catch (e: Exception) {
                // Item failed - log and continue to next item in batch!
                Log.e(TAG, "Item ${item.id} failed: ${e.message}", e)
                itemStates[index] = itemStates[index].copy(
                    status = BatchItemStatus.FAILED,
                    error = e.message ?: "Unknown error"
                )
                emitProgress(itemIndex1Based, 0)
            }
        }

        // Finalize if not cancelled
        if (!cancelledBatchIds.contains(batchId)) {
            emitProgress(total, 100, isCancelled = false, isFinished = true)
        }

        flow.value
    }
}
