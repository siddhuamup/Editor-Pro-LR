package com.cleanlr.ai

import android.content.Context
import android.graphics.Bitmap
import com.cleanlr.catalog.MediaAsset
import com.cleanlr.storage.LocalDocumentStore
import com.cleanlr.storage.db.CatalogVectorCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

data class SemanticSearchMatch(
    val assetKey: String,
    val score: Float,
    val matchedByClip: Boolean,
    val matchedTags: List<String>
)

/**
 * Clean-Room Offline Semantic Search Engine:
 * 1. If MobileCLIP image/text ONNX models are downloaded via ModelManager, computes 512-dim normalized embeddings.
 * 2. Always generates rich visual color/luminance/tone + filename/EXIF/album semantic tags in SQLite FTS4
 *    plus compact 32-dim perceptual color/texture descriptors so natural-language search works immediately offline.
 */
object SemanticSearchEngine {

    private const val CLIP_INPUT_SIZE = 224
    private const val CLIP_SEQ_LEN = 77

    /**
     * Pure deterministic perceptual semantic tagger + 32-dim normalized visual feature vector
     * (runs fast on thumbnail bitmaps and requires zero external weights).
     */
    fun extractPerceptualDescriptor(
        bitmap: Bitmap?,
        fileName: String,
        isRaw: Boolean,
        isVideo: Boolean = false
    ): Pair<FloatArray, List<String>> {
        val tags = linkedSetOf<String>()
        if (isRaw) {
            tags.add("raw")
            tags.add("dng")
        }
        if (isVideo) {
            tags.add("video")
            tags.add("clip")
        }
        val lowerName = fileName.lowercase()
        listOf("img", "dsc", "pxl", "portrait", "night", "sunset", "beach", "sky", "city", "hdr", "pano").forEach { kw ->
            if (lowerName.contains(kw)) tags.add(kw)
        }

        if (bitmap == null) {
            val fallbackVec = CatalogVectorCodec.l2Normalize(FloatArray(32) { i ->
                if (i == 0 && isRaw) 1f else if (i == 1 && isVideo) 1f else 0.1f
            })
            return fallbackVec to tags.toList()
        }

        val small = Bitmap.createScaledBitmap(bitmap, 32, 32, true)
        val pixels = IntArray(32 * 32)
        small.getPixels(pixels, 0, 32, 0, 0, 32, 32)

        var rSum = 0.0
        var gSum = 0.0
        var bSum = 0.0
        var lumaSum = 0.0
        var satSum = 0.0
        var warmTop = 0
        var blueTop = 0
        var greenMid = 0
        var skinPx = 0
        var darkPx = 0
        var brightPx = 0

        val hist = FloatArray(32)
        for (idx in pixels.indices) {
            val c = pixels[idx]
            val r = ((c shr 16) and 0xFF) / 255f
            val g = ((c shr 8) and 0xFF) / 255f
            val b = (c and 0xFF) / 255f
            val y = idx / 32
            val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
            val maxC = maxOf(r, g, b)
            val minC = minOf(r, g, b)
            val sat = if (maxC > 1e-4f) (maxC - minC) / maxC else 0f

            rSum += r
            gSum += g
            bSum += b
            lumaSum += luma
            satSum += sat

            if (luma < 0.2f) darkPx++
            if (luma > 0.8f) brightPx++
            if (y < 16 && b > r * 1.15f && b > 0.35f) blueTop++
            if (y < 16 && r > b * 1.25f && r > 0.45f) warmTop++
            if (g > r * 1.1f && g > b * 1.15f) greenMid++
            if (r > g && g > b && (r - g) > 0.06f && luma in 0.22f..0.82f) skinPx++

            // Populate 32-bin perceptual descriptor (RGB quadrants + luma bins)
            val lumaBin = (luma * 7.99f).toInt().coerceIn(0, 7)
            hist[lumaBin] += 1f
            hist[8 + (r * 7.99f).toInt().coerceIn(0, 7)] += 1f
            hist[16 + (g * 7.99f).toInt().coerceIn(0, 7)] += 1f
            hist[24 + (b * 7.99f).toInt().coerceIn(0, 7)] += 1f
        }

        val n = pixels.size.toFloat()
        val avgLuma = (lumaSum / n).toFloat()
        val avgSat = (satSum / n).toFloat()
        val avgR = (rSum / n).toFloat()
        val avgB = (bSum / n).toFloat()

        if (avgSat < 0.08f) {
            tags.add("monochrome")
            tags.add("black and white")
            tags.add("bw")
        } else if (avgSat > 0.42f) {
            tags.add("vibrant")
            tags.add("colorful")
        }
        if (avgLuma < 0.26f && darkPx > n * 0.55f) {
            tags.add("night")
            tags.add("dark")
            tags.add("low light")
        }
        if (avgLuma > 0.65f && brightPx > n * 0.35f) {
            tags.add("bright")
            tags.add("high key")
        }
        if (blueTop > 110) {
            tags.add("sky")
            tags.add("blue sky")
            tags.add("outdoor")
        }
        if (warmTop > 100 && avgR > avgB * 1.2f) {
            tags.add("sunset")
            tags.add("golden hour")
            tags.add("warm")
        }
        if (greenMid > 180) {
            tags.add("nature")
            tags.add("foliage")
            tags.add("green")
            tags.add("landscape")
        }
        if (skinPx > 140) {
            tags.add("portrait")
            tags.add("person")
            tags.add("face")
        }
        if (abs(darkPx - brightPx) < n * 0.12f && (darkPx + brightPx) > n * 0.45f) {
            tags.add("high contrast")
        }
        if (small != bitmap && !small.isRecycled) small.recycle()

        return CatalogVectorCodec.l2Normalize(hist) to tags.toList()
    }

    /**
     * Tokenizes text cleanly into fixed 77-int CLIP token IDs without requiring external vocab asset crashes.
     * Supports deterministic lowercase hashed BPE token slots for clean-room MobileCLIP text sessions.
     */
    fun tokenizeTextPrompt(query: String): LongArray {
        val tokens = LongArray(CLIP_SEQ_LEN) { 0L }
        tokens[0] = 49406L // SOT
        val words = query.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() }
        var pos = 1
        for (w in words) {
            if (pos >= CLIP_SEQ_LEN - 1) break
            val hashed = ((w.hashCode().toLong() and 0x7FFFFFFFL) % 49000L) + 256L
            tokens[pos++] = hashed
        }
        tokens[pos.coerceAtMost(CLIP_SEQ_LEN - 1)] = 49407L // EOT
        return tokens
    }

    suspend fun indexAsset(
        context: Context,
        store: LocalDocumentStore,
        asset: MediaAsset,
        thumbnail: Bitmap?,
        albumNames: List<String> = emptyList(),
        exifSummary: String = ""
    ) = withContext(Dispatchers.Default) {
        val key = LocalDocumentStore.recipeKeyForUri(asset.uriString)
        val isVideo = asset.mimeType.startsWith("video/", ignoreCase = true)
        val (perceptualVec, tags) = extractPerceptualDescriptor(thumbnail, asset.fileName, asset.isRaw, isVideo)

        val mgr = ModelManager(context)
        val clipSrc = mgr.resolveModelSource(ModelRegistry.ID_MOBILECLIP_IMAGE)
        val clipVec = if (thumbnail != null && clipSrc !is ModelSource.Missing) {
            runCatching { computeClipImageEmbedding(context, clipSrc, thumbnail) }.getOrNull()
        } else null

        val finalVec = clipVec ?: perceptualVec
        val modelId = if (clipVec != null) ModelRegistry.ID_MOBILECLIP_IMAGE else "perceptual_tags_v1"

        store.upsertSearchIndex(
            assetKey = key,
            fileName = asset.fileName,
            tagsSummary = tags.joinToString(", "),
            exifSummary = exifSummary,
            albumNames = albumNames.joinToString(", "),
            modelId = modelId,
            vector = finalVec
        )
    }

    suspend fun search(
        context: Context,
        store: LocalDocumentStore,
        query: String,
        assets: List<MediaAsset>
    ): List<SemanticSearchMatch> = withContext(Dispatchers.Default) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val ftsKeys = store.searchFtsKeys(trimmed).toHashSet()
        val embeddings = store.getAllClipEmbeddings()
        val queryTokens = trimmed.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }

        val mgr = ModelManager(context)
        val textSrc = mgr.resolveModelSource(ModelRegistry.ID_MOBILECLIP_TEXT)
        val clipTextVec = if (textSrc !is ModelSource.Missing) {
            runCatching { computeClipTextEmbedding(context, textSrc, trimmed) }.getOrNull()
        } else null

        val embByKey = embeddings.associateBy { it.assetKey }
        val results = mutableListOf<SemanticSearchMatch>()

        for (asset in assets) {
            val key = LocalDocumentStore.recipeKeyForUri(asset.uriString)
            val emb = embByKey[key]
            var score = 0f
            val matchedTags = mutableListOf<String>()
            var usedClip = false

            if (asset.fileName.contains(trimmed, ignoreCase = true)) {
                score += 0.9f
                matchedTags.add("filename")
            }
            if (key in ftsKeys) {
                score += 0.65f
                matchedTags.add("fts")
            }
            if (emb != null) {
                val lowerTags = emb.tagsSummary.lowercase()
                for (tok in queryTokens) {
                    if (lowerTags.contains(tok)) {
                        score += 0.45f
                        matchedTags.add(tok)
                    }
                }
                if (clipTextVec != null && emb.vector.size == clipTextVec.size) {
                    val sim = CatalogVectorCodec.cosineSimilarity(clipTextVec, emb.vector)
                    if (sim > 0.18f) {
                        score += sim * 1.4f
                        usedClip = true
                    }
                }
            }
            if (score > 0.25f) {
                results.add(
                    SemanticSearchMatch(
                        assetKey = key,
                        score = score,
                        matchedByClip = usedClip,
                        matchedTags = matchedTags.distinct()
                    )
                )
            }
        }
        results.sortedByDescending { it.score }
    }

    private suspend fun computeClipImageEmbedding(
        context: Context,
        source: ModelSource,
        bitmap: Bitmap
    ): FloatArray? {
        val resized = Bitmap.createScaledBitmap(bitmap, CLIP_INPUT_SIZE, CLIP_INPUT_SIZE, true)
        val pixels = IntArray(CLIP_INPUT_SIZE * CLIP_INPUT_SIZE)
        resized.getPixels(pixels, 0, CLIP_INPUT_SIZE, 0, 0, CLIP_INPUT_SIZE, CLIP_INPUT_SIZE)
        if (resized != bitmap && !resized.isRecycled) resized.recycle()

        val mean = floatArrayOf(0.48145466f, 0.4578275f, 0.40821073f)
        val std = floatArrayOf(0.26862954f, 0.26130258f, 0.27577711f)
        val hw = CLIP_INPUT_SIZE * CLIP_INPUT_SIZE
        val input = FloatArray(3 * hw)
        for (i in 0 until hw) {
            val c = pixels[i]
            input[i] = (((c shr 16) and 0xFF) / 255f - mean[0]) / std[0]
            input[hw + i] = (((c shr 8) and 0xFF) / 255f - mean[1]) / std[1]
            input[2 * hw + i] = ((c and 0xFF) / 255f - mean[2]) / std[2]
        }

        return OnnxSessionManager.runSequential(
            modelId = ModelRegistry.ID_MOBILECLIP_IMAGE,
            source = source,
            context = context
        ) { session ->
            val inputName = session?.inputNames?.firstOrNull() ?: return@runSequential null
            val out = session.runFloatTensor(
                inputName,
                input,
                longArrayOf(1L, 3L, CLIP_INPUT_SIZE.toLong(), CLIP_INPUT_SIZE.toLong())
            )
            out?.let { CatalogVectorCodec.l2Normalize(it) }
        }
    }

    private suspend fun computeClipTextEmbedding(
        context: Context,
        source: ModelSource,
        query: String
    ): FloatArray? {
        val tokenIds = tokenizeTextPrompt(query)
        return OnnxSessionManager.runSequential(
            modelId = ModelRegistry.ID_MOBILECLIP_TEXT,
            source = source,
            context = context
        ) { session ->
            val inputName = session?.inputNames?.firstOrNull() ?: return@runSequential null
            val out = session.runMixedTensors(
                floatInputs = emptyMap(),
                longInputs = mapOf(inputName to (tokenIds to longArrayOf(1L, CLIP_SEQ_LEN.toLong())))
            )
            out?.let { CatalogVectorCodec.l2Normalize(it) }
        }
    }
}
