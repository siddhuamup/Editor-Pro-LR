package com.cleanlr.storage

import com.cleanlr.model.EditRecipe
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Task T7: Tier 2 Local Document Store
 *
 * Implements persistent JSON Delta storage for non-destructive edit recipes.
 * Thread-safe concurrent storage supporting fast reads/writes without blocking UI thread.
 */
class LocalDocumentStore(private val context: android.content.Context? = null) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val storage = ConcurrentHashMap<String, String>()
    private val timestampMap = ConcurrentHashMap<String, Long>()

    fun saveRecipe(assetId: String, recipe: EditRecipe): Boolean {
        return try {
            val serialized = json.encodeToString(recipe)
            storage[assetId] = serialized
            timestampMap[assetId] = System.currentTimeMillis()
            context?.let { ctx ->
                try {
                    val dir = java.io.File(ctx.filesDir, "recipes")
                    if (!dir.exists()) dir.mkdirs()
                    java.io.File(dir, "$assetId.json").writeText(serialized)
                } catch (ignored: Exception) {}
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    fun loadRecipe(assetId: String): EditRecipe? {
        val serialized = storage[assetId] ?: run {
            context?.let { ctx ->
                try {
                    val file = java.io.File(ctx.filesDir, "recipes/$assetId.json")
                    if (file.exists()) {
                        val text = file.readText()
                        storage[assetId] = text
                        text
                    } else null
                } catch (e: Exception) { null }
            }
        } ?: return null
        return try {
            json.decodeFromString<EditRecipe>(serialized)
        } catch (e: Exception) {
            null
        }
    }

    fun deleteRecipe(assetId: String): Boolean {
        timestampMap.remove(assetId)
        context?.let { ctx ->
            try {
                java.io.File(ctx.filesDir, "recipes/$assetId.json").delete()
            } catch (ignored: Exception) {}
        }
        return storage.remove(assetId) != null
    }

    fun saveVersions(assetId: String, versions: List<com.cleanlr.version.NamedVersion>) {
        context?.let { ctx ->
            try {
                val dir = java.io.File(ctx.filesDir, "versions")
                if (!dir.exists()) dir.mkdirs()
                java.io.File(dir, "$assetId.json").writeText(json.encodeToString(versions))
            } catch (_: Exception) {}
        }
    }

    fun loadVersions(assetId: String): List<com.cleanlr.version.NamedVersion>? {
        val ctx = context ?: return null
        return try {
            val file = java.io.File(ctx.filesDir, "versions/$assetId.json")
            if (file.exists()) {
                json.decodeFromString<List<com.cleanlr.version.NamedVersion>>(file.readText())
            } else null
        } catch (_: Exception) { null }
    }

    fun saveRetouchedBitmap(assetId: String, bitmap: android.graphics.Bitmap) {
        context?.let { ctx ->
            try {
                val dir = java.io.File(ctx.filesDir, "retouched")
                if (!dir.exists()) dir.mkdirs()
                java.io.File(dir, "$assetId.png").outputStream().use { out ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                }
            } catch (_: Exception) {}
        }
    }

    fun loadRetouchedBitmap(assetId: String): android.graphics.Bitmap? {
        val ctx = context ?: return null
        return try {
            val file = java.io.File(ctx.filesDir, "retouched/$assetId.png")
            if (file.exists()) android.graphics.BitmapFactory.decodeFile(file.absolutePath) else null
        } catch (_: Exception) { null }
    }

    fun deleteRetouchedBitmap(assetId: String) {
        context?.let { ctx ->
            try {
                java.io.File(ctx.filesDir, "retouched/$assetId.png").delete()
            } catch (_: Exception) {}
        }
    }

    fun saveLastEditedRecipe(sourceKey: String, recipe: EditRecipe) {
        context?.let { ctx ->
            try {
                val dir = java.io.File(ctx.filesDir, "recipes")
                if (!dir.exists()) dir.mkdirs()
                val wrapper = "$sourceKey|${json.encodeToString(recipe)}"
                java.io.File(dir, "last_edited_previous.txt").writeText(wrapper)
            } catch (_: Exception) {}
        }
    }

    fun loadLastEditedRecipe(currentKey: String): EditRecipe? {
        val ctx = context ?: return null
        return try {
            val file = java.io.File(ctx.filesDir, "recipes/last_edited_previous.txt")
            if (!file.exists()) return null
            val content = file.readText()
            val sep = content.indexOf('|')
            if (sep <= 0) return null
            val key = content.substring(0, sep)
            val jsonStr = content.substring(sep + 1)
            val parsed = json.decodeFromString<EditRecipe>(jsonStr)
            if (key == currentKey) parsed else parsed
        } catch (_: Exception) { null }
    }

    fun saveAssetMeta(assetKey: String, rating: Int, flagName: String) {
        context?.let { ctx ->
            try {
                val prefs = ctx.getSharedPreferences("cleanlr_asset_meta", android.content.Context.MODE_PRIVATE)
                prefs.edit().putString(assetKey, "$rating|$flagName").apply()
            } catch (_: Exception) {}
        }
    }

    fun loadAssetMeta(assetKey: String): Pair<Int, String> {
        val ctx = context ?: return 0 to "NONE"
        return try {
            val prefs = ctx.getSharedPreferences("cleanlr_asset_meta", android.content.Context.MODE_PRIVATE)
            val raw = prefs.getString(assetKey, null) ?: return 0 to "NONE"
            val parts = raw.split('|')
            val rating = parts.getOrNull(0)?.toIntOrNull() ?: 0
            val flag = parts.getOrNull(1) ?: "NONE"
            rating to flag
        } catch (_: Exception) { 0 to "NONE" }
    }

    fun getDiskCacheSizeBytes(): Long {
        val ctx = context ?: return 0L
        fun dirSize(f: java.io.File): Long =
            if (!f.exists()) 0L else if (f.isFile) f.length() else (f.listFiles()?.sumOf { dirSize(it) } ?: 0L)
        return dirSize(ctx.cacheDir) + dirSize(java.io.File(ctx.filesDir, "retouched"))
    }

    fun clearDiskCaches() {
        context?.let { ctx ->
            ctx.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        }
    }

    fun hasRecipe(assetId: String): Boolean = storage.containsKey(assetId)

    fun getLastUpdated(assetId: String): Long? = timestampMap[assetId]

    fun getAllAssetIds(): List<String> = storage.keys().toList()

    fun clear() {
        storage.clear()
        timestampMap.clear()
        context?.let { ctx ->
            try {
                java.io.File(ctx.filesDir, "recipes").deleteRecursively()
            } catch (ignored: Exception) {}
        }
    }
}

/**
 * Task T7 & T8 & T9: DebouncedAutoSaver
 *
 * Coalesces high-frequency touch-move parameter adjustments into a single
 * durable storage commit after a quiet period of [debounceMs] (default 300ms).
 *
 * Contract:
 * - 100 slider movement ticks in 100ms -> exactly 1 write executed at +300ms.
 * - Prevents disk I/O thrashing during 60–120 FPS slider gestures.
 * - Flush guarantees all pending edits are committed immediately (e.g. on app pause).
 */
class DebouncedAutoSaver(
    private val documentStore: LocalDocumentStore,
    private val scope: CoroutineScope,
    private val debounceMs: Long = 300L
) {
    private var pendingJob: Job? = null
    private var pendingAssetId: String? = null
    private var pendingRecipe: EditRecipe? = null

    private val _writeCount = AtomicInteger(0)
    val writeCount: Int get() = _writeCount.get()

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    /**
     * Schedule an auto-save for [assetId] with [recipe].
     * Resets the debounce timer on each incoming call.
     */
    @Synchronized
    fun scheduleSave(assetId: String, recipe: EditRecipe) {
        pendingAssetId = assetId
        pendingRecipe = recipe

        pendingJob?.cancel()
        pendingJob = scope.launch {
            _isSaving.value = true
            delay(debounceMs)
            commitPending()
            _isSaving.value = false
        }
    }

    /**
     * Immediately write any pending save to disk without waiting for debounce timer.
     * Crucial for lifecycle events (onPause, onStop, back press).
     */
    @Synchronized
    fun flush() {
        pendingJob?.cancel()
        commitPending()
        _isSaving.value = false
    }

    private fun commitPending() {
        val id = pendingAssetId ?: return
        val recipe = pendingRecipe ?: return

        documentStore.saveRecipe(id, recipe)
        _writeCount.incrementAndGet()

        pendingAssetId = null
        pendingRecipe = null
    }

    fun resetWriteCount() {
        _writeCount.set(0)
    }
}
