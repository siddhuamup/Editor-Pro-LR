package com.cleanlr.engine.video

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.cleanlr.model.EditRecipe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

data class ReelClipSpec(
    val uri: Uri,
    val fileName: String,
    val isVideo: Boolean,
    val durationMs: Long = 2500L
)

object VideoExportAndFrameHelper {

    /**
     * Frame Grab: Extracts the exact still frame at [positionUs] from a video URI and saves it
     * to MediaStore Images as a JPEG ready for Photo Loupe editing.
     */
    suspend fun extractStillFrameToMediaStore(
        context: Context,
        videoUri: Uri,
        positionUs: Long
    ): Uri? = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        var frame: Bitmap? = null
        try {
            retriever.setDataSource(context, videoUri)
            frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getFrameAtTime(positionUs.coerceAtLeast(0L), MediaMetadataRetriever.OPTION_CLOSEST)
            } else {
                retriever.getFrameAtTime(positionUs.coerceAtLeast(0L), MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            } ?: return@withContext null

            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "CleanLR_FrameGrab_$stamp.jpg"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.WIDTH, frame.width)
                put(MediaStore.Images.Media.HEIGHT, frame.height)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/StudioRAW")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val outUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext null
            resolver.openOutputStream(outUri)?.use { out ->
                frame.compress(Bitmap.CompressFormat.JPEG, 96, out)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(outUri, values, null, null)
            }
            outUri
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
            if (frame != null && !frame.isRecycled) frame.recycle()
        }
    }

    /**
     * Hardware-accelerated non-destructive Video Export using Media3 Transformer + GLSL [VideoRecipeEffect].
     */
    @OptIn(UnstableApi::class)
    suspend fun exportGradedVideo(
        context: Context,
        sourceUri: Uri,
        recipe: EditRecipe,
        trimStartMs: Long,
        trimEndMs: Long,
        muteAudio: Boolean
    ): Result<Uri> = withContext(Dispatchers.Main) {
        val tempOut = File(context.cacheDir, "graded_export_${System.currentTimeMillis()}.mp4")
        val mediaItemBuilder = MediaItem.Builder().setUri(sourceUri)
        if (trimEndMs > trimStartMs && trimEndMs > 0L) {
            mediaItemBuilder.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(trimStartMs.coerceAtLeast(0L))
                    .setEndPositionMs(trimEndMs)
                    .build()
            )
        }
        val videoEffects: List<Effect> = listOf(VideoRecipeEffect { recipe })
        val editedItem = EditedMediaItem.Builder(mediaItemBuilder.build())
            .setRemoveAudio(muteAudio)
            .setEffects(Effects(emptyList<androidx.media3.common.audio.AudioProcessor>(), videoEffects))
            .build()

        val exportResult = runTransformerSingle(context, Composition.Builder(listOf(EditedMediaItemSequence.Builder(listOf(editedItem)).build())).build(), tempOut)
        if (exportResult.isFailure) {
            tempOut.delete()
            return@withContext Result.failure(exportResult.exceptionOrNull() ?: IllegalStateException("Video export failed"))
        }

        val savedUri = withContext(Dispatchers.IO) {
            saveMp4ToMovies(context, tempOut, "CleanLR_Video_${System.currentTimeMillis()}.mp4")
        }
        tempOut.delete()
        if (savedUri != null) Result.success(savedUri)
        else Result.failure(IllegalStateException("Failed writing MP4 to Movies"))
    }

    /**
     * Multi-clip 9:16 1080x1920 Reels Composer Export with preset grading & optional procedural beat track.
     */
    @OptIn(UnstableApi::class)
    suspend fun exportReel(
        context: Context,
        clips: List<ReelClipSpec>,
        lookRecipe: EditRecipe,
        audioTrackId: String
    ): Result<Uri> = withContext(Dispatchers.Main) {
        if (clips.isEmpty()) return@withContext Result.failure(IllegalArgumentException("No clips selected"))

        val videoEffects: List<Effect> = listOf(
            Presentation.createForWidthAndHeight(1080, 1920, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP),
            VideoRecipeEffect { lookRecipe }
        )

        val editedItems = clips.map { clip ->
            val mediaItem = MediaItem.Builder()
                .setUri(clip.uri)
                .apply {
                    if (!clip.isVideo) setImageDurationMs(clip.durationMs.coerceIn(1000L, 10000L))
                }
                .build()
            EditedMediaItem.Builder(mediaItem)
                .setRemoveAudio(audioTrackId != "track_none")
                .apply { if (!clip.isVideo) setDurationUs(clip.durationMs.coerceIn(1000L, 10000L) * 1000L).setFrameRate(30) }
                .setEffects(Effects(emptyList(), videoEffects))
                .build()
        }

        val sequences = mutableListOf(EditedMediaItemSequence.Builder(editedItems).build())
        val totalSeconds = clips.sumOf { it.durationMs.coerceAtLeast(1500L) } / 1000f
        var wavFile: File? = null
        if (audioTrackId != "track_none") {
            wavFile = withContext(Dispatchers.IO) {
                val f = File(context.cacheDir, "reel_audio_${System.currentTimeMillis()}.wav")
                ProceduralBeatTrackGenerator.generateWavToFile(audioTrackId, totalSeconds.coerceAtLeast(3f), f)
            }
            val audioItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(wavFile)))
                .setRemoveVideo(true)
                .build()
            sequences.add(EditedMediaItemSequence.Builder(listOf(audioItem)).build())
        }

        val tempOut = File(context.cacheDir, "reel_export_${System.currentTimeMillis()}.mp4")
        val comp = Composition.Builder(sequences).build()
        val exportResult = runTransformerSingle(context, comp, tempOut)
        wavFile?.delete()
        if (exportResult.isFailure) {
            tempOut.delete()
            return@withContext Result.failure(exportResult.exceptionOrNull() ?: IllegalStateException("Reel export failed"))
        }

        val savedUri = withContext(Dispatchers.IO) {
            saveMp4ToMovies(context, tempOut, "CleanLR_Reel_${System.currentTimeMillis()}.mp4")
        }
        tempOut.delete()
        if (savedUri != null) Result.success(savedUri)
        else Result.failure(IllegalStateException("Failed saving Reel MP4"))
    }

    @OptIn(UnstableApi::class)
    private suspend fun runTransformerSingle(
        context: Context,
        composition: Composition,
        outputFile: File
    ): Result<File> = suspendCancellableCoroutine { cont ->
        val transformer = Transformer.Builder(context)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (cont.isActive) cont.resume(Result.success(outputFile))
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    if (cont.isActive) cont.resume(Result.failure(exportException))
                }
            })
            .build()
        cont.invokeOnCancellation { runCatching { transformer.cancel() } }
        transformer.start(composition, outputFile.absolutePath)
    }

    private fun saveMp4ToMovies(context: Context, sourceMp4: File, displayName: String): Uri? {
        if (!sourceMp4.exists()) return null
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/StudioRAW")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        val resolver = context.contentResolver
        val outUri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        resolver.openOutputStream(outUri)?.use { out ->
            sourceMp4.inputStream().use { it.copyTo(out) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(outUri, values, null, null)
        }
        return outUri
    }
}
