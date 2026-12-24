package com.cleanlr.export

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.cleanlr.history.HistoryItem
import com.cleanlr.model.EditRecipe
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Renders a progressive non-destructive MP4 Edit Replay video from EditRecipe history
 * using HeadlessGlRenderer + hardware MediaCodec (H.264) + MediaMuxer, published to MediaStore.Video.
 */
object EditReplayExporter {
    private const val TAG = "EditReplayExporter"

    suspend fun exportEditReplayMp4(
        context: Context,
        sourceBitmap: Bitmap,
        historyItems: List<HistoryItem>,
        finalRecipe: EditRecipe
    ): Uri? {
        val steps: List<Pair<String, EditRecipe>> = buildReplaySteps(historyItems, finalRecipe)
        if (steps.isEmpty()) return null

        // Target even dimensions <= 1080p fitting photo aspect cleanly on darkroom card
        val aspect = sourceBitmap.width.toFloat() / sourceBitmap.height.coerceAtLeast(1)
        val outW: Int
        val outH: Int
        if (aspect >= 1f) {
            outW = 1080
            outH = ((1080f / aspect).roundToInt().coerceIn(540, 1080) / 16) * 16
        } else {
            outH = 1280
            outW = ((1280f * aspect).roundToInt().coerceIn(540, 1080) / 16) * 16
        }

        // Downscale source once for fast hardware GLSL per-step replay
        val previewScale = min(1f, maxOf(outW, outH).toFloat() / maxOf(sourceBitmap.width, sourceBitmap.height).coerceAtLeast(1))
        val pw = (sourceBitmap.width * previewScale).roundToInt().coerceAtLeast(64)
        val ph = (sourceBitmap.height * previewScale).roundToInt().coerceAtLeast(64)
        val scaledSource = Bitmap.createScaledBitmap(sourceBitmap, pw, ph, true)

        val renderer = HeadlessGlRenderer(context)
        val stepBitmaps = ArrayList<Pair<String, Bitmap>>(steps.size)
        for ((label, stepRecipe) in steps) {
            val bmp = renderer.renderBitmap(scaledSource, stepRecipe)
            stepBitmaps.add(label to bmp)
        }
        if (scaledSource !== sourceBitmap) scaledSource.recycle()

        val tempFile = File(context.cacheDir, "edit_replay_${System.currentTimeMillis()}.mp4")
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outW, outH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 6_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val inputSurface = codec.createInputSurface()
            codec.start()

            muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var trackIndex = -1
            val bufferInfo = MediaCodec.BufferInfo()

            val bgPaint = Paint().apply { color = Color.rgb(17, 17, 19) }
            val photoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(175, 24, 24, 28) }
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 28f
                textAlign = Paint.Align.CENTER
            }

            fun drain(endOfStream: Boolean) {
                if (endOfStream) codec.signalEndOfInputStream()
                while (true) {
                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        if (!endOfStream) break
                    } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        trackIndex = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    } else if (outIdx >= 0) {
                        val encoded = codec.getOutputBuffer(outIdx) ?: break
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            bufferInfo.size = 0
                        }
                        if (bufferInfo.size > 0 && muxerStarted) {
                            encoded.position(bufferInfo.offset)
                            encoded.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(trackIndex, encoded, bufferInfo)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                    }
                }
            }

            val framesPerTransition = 10
            val holdFramesPerStep = 8
            val finalHoldFrames = 24
            var frameIndex = 0L

            for (idx in stepBitmaps.indices) {
                val (label, targetBmp) = stepBitmaps[idx]
                val prevBmp = if (idx > 0) stepBitmaps[idx - 1].second else targetBmp
                val totalForStep = if (idx == stepBitmaps.lastIndex) finalHoldFrames else (framesPerTransition + holdFramesPerStep)

                for (f in 0 until totalForStep) {
                    val canvas: Canvas = inputSurface.lockCanvas(null)
                    try {
                        canvas.drawRect(0f, 0f, outW.toFloat(), outH.toFloat(), bgPaint)
                        val fitScale = min(outW.toFloat() / targetBmp.width, outH.toFloat() / targetBmp.height)
                        val dw = targetBmp.width * fitScale
                        val dh = targetBmp.height * fitScale
                        val dst = RectF((outW - dw) * 0.5f, (outH - dh) * 0.5f, (outW + dw) * 0.5f, (outH + dh) * 0.5f)

                        if (idx > 0 && f < framesPerTransition) {
                            val t = (f + 1).toFloat() / framesPerTransition
                            photoPaint.alpha = 255
                            canvas.drawBitmap(prevBmp, null, dst, photoPaint)
                            photoPaint.alpha = (t * 255f).toInt().coerceIn(0, 255)
                            canvas.drawBitmap(targetBmp, null, dst, photoPaint)
                            photoPaint.alpha = 255
                        } else {
                            photoPaint.alpha = 255
                            canvas.drawBitmap(targetBmp, null, dst, photoPaint)
                        }

                        // Subtle Adobe Lightroom Edit Replay label pill
                        val pillW = (textPaint.measureText(label) + 48f).coerceAtMost(outW * 0.85f)
                        val pillRect = RectF((outW - pillW) * 0.5f, outH - 84f, (outW + pillW) * 0.5f, outH - 34f)
                        canvas.drawRoundRect(pillRect, 25f, 25f, badgeBgPaint)
                        canvas.drawText(label, outW * 0.5f, outH - 50f, textPaint)
                    } finally {
                        inputSurface.unlockCanvasAndPost(canvas)
                    }
                    drain(false)
                    frameIndex++
                }
            }
            drain(true)
            inputSurface.release()

            val filename = "CleanLR_EditReplay_${System.currentTimeMillis()}.mp4"
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, filename)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/StudioRAW")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
            val uri = context.contentResolver.insert(collection, values)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    tempFile.inputStream().use { inp -> inp.copyTo(out) }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Video.Media.IS_PENDING, 0)
                    context.contentResolver.update(uri, values, null, null)
                }
                return uri
            }
            return null
        } catch (e: Exception) {
            Log.e(TAG, "Failed exporting MP4 Edit Replay", e)
            return null
        } finally {
            stepBitmaps.forEach { (_, b) -> if (!b.isRecycled) b.recycle() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { tempFile.delete() }
        }
    }

    private fun buildReplaySteps(
        historyItems: List<HistoryItem>,
        finalRecipe: EditRecipe
    ): List<Pair<String, EditRecipe>> {
        if (historyItems.size >= 2) {
            val sampled = if (historyItems.size <= 7) historyItems else {
                val idxs = (0..6).map { i -> ((i.toFloat() / 6f) * (historyItems.lastIndex)).roundToInt() }.distinct()
                idxs.map { historyItems[it] }
            }
            val list = mutableListOf("Original" to EditRecipe())
            sampled.forEach { list.add(it.description to it.recipe) }
            if (list.last().second != finalRecipe) list.add("Final Edit" to finalRecipe)
            return list
        }
        return listOf(
            "Original" to EditRecipe(),
            "Tone & Light" to finalRecipe.copy(
                colorGrading = com.cleanlr.model.ColorGrading.default(),
                hsl = com.cleanlr.model.HslAdjustments.default(),
                effects = com.cleanlr.model.EffectsAdjustments(),
                masks = emptyList(),
                blur = com.cleanlr.model.BlurAdjustments()
            ),
            "Color & Grading" to finalRecipe.copy(
                effects = com.cleanlr.model.EffectsAdjustments(),
                masks = emptyList(),
                blur = com.cleanlr.model.BlurAdjustments()
            ),
            "Final Edit" to finalRecipe
        )
    }
}
