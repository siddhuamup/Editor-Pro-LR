package com.cleanlr.storage

import com.cleanlr.model.EditRecipe
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@Serializable
data class LibraryFolder(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
data class LibraryAlbum(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val folderId: String? = null,
    val photoUriStrings: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
data class VirtualCopyRecord(
    val id: String = UUID.randomUUID().toString(),
    val sourceUriString: String,
    val copyName: String,
    val recipeKey: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
data class TrashEntry(
    val id: String = UUID.randomUUID().toString(),
    val uriString: String,
    val fileName: String = "",
    val virtualCopyId: String? = null,
    val virtualCopyName: String? = null,
    val virtualCopyRecipeKey: String? = null,
    val deletedAtMs: Long = System.currentTimeMillis(),
    val expiresAtMs: Long = deletedAtMs + TRASH_RETENTION_MS
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs >= expiresAtMs

    fun daysRemaining(nowMs: Long = System.currentTimeMillis()): Int {
        val remMs = (expiresAtMs - nowMs).coerceAtLeast(0L)
        return ((remMs + DAY_MS - 1L) / DAY_MS).toInt()
    }

    companion object {
        const val DAY_MS = 24L * 3600L * 1000L
        const val TRASH_RETENTION_DAYS = 60
        const val TRASH_RETENTION_MS = TRASH_RETENTION_DAYS * DAY_MS
    }
}

/**
 * Task T7: Tier 2 Local Document Store
 *
 * Implements persistent JSON Delta storage for non-destructive edit recipes,
 * named versions, retouched plates, folders/albums, and virtual copies.
 */
class LocalDocumentStore(private val context: android.content.Context? = null) {

    companion object {
        private const val PREF_ACTIVE_COPIES = "cleanlr_virtual_copy_bindings"

        fun recipeKeyForUri(uriString: String): String {
            return try {
                val md = MessageDigest.getInstance("MD5")
                val bytes = md.digest(uriString.toByteArray())
                "photo_" + bytes.joinToString("") { "%02x".format(it) }
            } catch (_: Exception) {
                "photo_" + uriString.hashCode().toUInt().toString(16)
            }
        }
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val storage = ConcurrentHashMap<String, String>()
    private val timestampMap = ConcurrentHashMap<String, Long>()
    private val activeCopyBindings = ConcurrentHashMap<String, String>()
    private val inMemoryFolders = CopyOnWriteArrayList<LibraryFolder>()
    private val inMemoryAlbums = CopyOnWriteArrayList<LibraryAlbum>()
    private val inMemoryVirtualCopies = CopyOnWriteArrayList<VirtualCopyRecord>()
    private val inMemoryTrashEntries = CopyOnWriteArrayList<TrashEntry>()
    private val inMemoryAssetMeta = ConcurrentHashMap<String, Pair<Int, String>>()
    private val inMemoryColorLabels = ConcurrentHashMap<String, String>()

    fun setActiveCopyRecipeKey(baseAssetKey: String, copyRecipeKey: String?) {
        if (copyRecipeKey == null) {
            activeCopyBindings.remove(baseAssetKey)
        } else {
            activeCopyBindings[baseAssetKey] = copyRecipeKey
        }
        context?.let { ctx ->
            try {
                val prefs = ctx.getSharedPreferences(PREF_ACTIVE_COPIES, android.content.Context.MODE_PRIVATE)
                prefs.edit().apply {
                    if (copyRecipeKey == null) remove(baseAssetKey)
                    else putString(baseAssetKey, copyRecipeKey)
                }.apply()
            } catch (_: Exception) {}
        }
    }

    fun getActiveCopyRecipeKey(baseAssetKey: String): String? {
        activeCopyBindings[baseAssetKey]?.let { return it }
        val ctx = context ?: return null
        return try {
            val prefs = ctx.getSharedPreferences(PREF_ACTIVE_COPIES, android.content.Context.MODE_PRIVATE)
            prefs.getString(baseAssetKey, null)?.also { activeCopyBindings[baseAssetKey] = it }
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveTargetRecipeKey(assetId: String): String =
        getActiveCopyRecipeKey(assetId) ?: assetId

    fun saveRecipe(assetId: String, recipe: EditRecipe): Boolean {
        val targetKey = resolveTargetRecipeKey(assetId)
        return saveRecipeDirect(targetKey, recipe)
    }

    fun saveRecipeDirect(targetKey: String, recipe: EditRecipe): Boolean {
        return try {
            val serialized = json.encodeToString(recipe)
            storage[targetKey] = serialized
            timestampMap[targetKey] = System.currentTimeMillis()
            context?.let { ctx ->
                try {
                    val dir = java.io.File(ctx.filesDir, "recipes")
                    if (!dir.exists()) dir.mkdirs()
                    java.io.File(dir, "$targetKey.json").writeText(serialized)
                } catch (_: Exception) {}
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun loadRecipe(assetId: String): EditRecipe? {
        val targetKey = resolveTargetRecipeKey(assetId)
        return loadRecipeDirect(targetKey)
    }

    fun loadRecipeDirect(targetKey: String): EditRecipe? {
        val serialized = storage[targetKey] ?: run {
            context?.let { ctx ->
                try {
                    val file = java.io.File(ctx.filesDir, "recipes/$targetKey.json")
                    if (file.exists()) {
                        val text = file.readText()
                        storage[targetKey] = text
                        text
                    } else null
                } catch (_: Exception) { null }
            }
        } ?: return null
        return try {
            json.decodeFromString<EditRecipe>(serialized)
        } catch (_: Exception) {
            null
        }
    }

    fun deleteRecipe(assetId: String): Boolean {
        timestampMap.remove(assetId)
        context?.let { ctx ->
            try {
                java.io.File(ctx.filesDir, "recipes/$assetId.json").delete()
            } catch (_: Exception) {}
        }
        return storage.remove(assetId) != null
    }

    // -------------------------------------------------------------------------
    // Folders & Albums Management
    // -------------------------------------------------------------------------

    fun loadFolders(): List<LibraryFolder> {
        val ctx = context ?: return inMemoryFolders.toList()
        return try {
            val file = java.io.File(ctx.filesDir, "catalog/folders.json")
            if (file.exists()) json.decodeFromString<List<LibraryFolder>>(file.readText())
            else emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveFolders(folders: List<LibraryFolder>) {
        inMemoryFolders.clear()
        inMemoryFolders.addAll(folders)
        context?.let { ctx ->
            try {
                val dir = java.io.File(ctx.filesDir, "catalog").apply { mkdirs() }
                java.io.File(dir, "folders.json").writeText(json.encodeToString(folders))
            } catch (_: Exception) {}
        }
    }

    fun createFolder(name: String): LibraryFolder {
        val trimmed = name.trim().ifBlank { "Untitled Folder" }
        val existing = loadFolders()
        val folder = LibraryFolder(name = trimmed)
        saveFolders(existing + folder)
        return folder
    }

    fun deleteFolder(folderId: String): Boolean {
        val existing = loadFolders()
        val updated = existing.filterNot { it.id == folderId }
        if (updated.size == existing.size) return false
        saveFolders(updated)
        val updatedAlbums = loadAlbums().map { album ->
            if (album.folderId == folderId) album.copy(folderId = null) else album
        }
        saveAlbums(updatedAlbums)
        return true
    }

    fun loadAlbums(): List<LibraryAlbum> {
        val ctx = context ?: return inMemoryAlbums.toList()
        return try {
            val file = java.io.File(ctx.filesDir, "catalog/albums.json")
            if (file.exists()) json.decodeFromString<List<LibraryAlbum>>(file.readText())
            else emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveAlbums(albums: List<LibraryAlbum>) {
        inMemoryAlbums.clear()
        inMemoryAlbums.addAll(albums)
        context?.let { ctx ->
            try {
                val dir = java.io.File(ctx.filesDir, "catalog").apply { mkdirs() }
                java.io.File(dir, "albums.json").writeText(json.encodeToString(albums))
            } catch (_: Exception) {}
        }
    }

    fun createAlbum(name: String, folderId: String? = null): LibraryAlbum {
        val trimmed = name.trim().ifBlank { "Untitled Album" }
        val existing = loadAlbums()
        val album = LibraryAlbum(name = trimmed, folderId = folderId)
        saveAlbums(existing + album)
        return album
    }

    fun deleteAlbum(albumId: String): Boolean {
        val existing = loadAlbums()
        val updated = existing.filterNot { it.id == albumId }
        if (updated.size == existing.size) return false
        saveAlbums(updated)
        return true
    }

    fun addPhotosToAlbum(albumId: String, uriStrings: Collection<String>): LibraryAlbum? {
        if (uriStrings.isEmpty()) return loadAlbums().firstOrNull { it.id == albumId }
        val existing = loadAlbums()
        var targetResult: LibraryAlbum? = null
        val updated = existing.map { album ->
            if (album.id == albumId) {
                val merged = (album.photoUriStrings + uriStrings).distinct()
                album.copy(photoUriStrings = merged).also { targetResult = it }
            } else {
                album
            }
        }
        saveAlbums(updated)
        return targetResult
    }

    fun movePhotosToAlbum(
        targetAlbumId: String,
        uriStrings: Collection<String>,
        sourceAlbumId: String? = null
    ): LibraryAlbum? {
        if (uriStrings.isEmpty()) return loadAlbums().firstOrNull { it.id == targetAlbumId }
        val uriSet = uriStrings.toSet()
        val existing = loadAlbums()
        var targetResult: LibraryAlbum? = null
        val updated = existing.map { album ->
            when {
                album.id == targetAlbumId -> {
                    val merged = (album.photoUriStrings + uriStrings).distinct()
                    album.copy(photoUriStrings = merged).also { targetResult = it }
                }
                sourceAlbumId != null && album.id == sourceAlbumId -> {
                    album.copy(photoUriStrings = album.photoUriStrings.filterNot { it in uriSet })
                }
                else -> album
            }
        }
        saveAlbums(updated)
        return targetResult
    }

    fun removePhotosFromAlbums(uriStrings: Collection<String>) {
        if (uriStrings.isEmpty()) return
        val uriSet = uriStrings.toSet()
        val updated = loadAlbums().map { album ->
            album.copy(photoUriStrings = album.photoUriStrings.filterNot { it in uriSet })
        }
        saveAlbums(updated)
    }

    // -------------------------------------------------------------------------
    // Virtual Copies Management
    // -------------------------------------------------------------------------

    fun loadVirtualCopies(): List<VirtualCopyRecord> {
        val ctx = context ?: return inMemoryVirtualCopies.toList()
        return try {
            val file = java.io.File(ctx.filesDir, "catalog/virtual_copies.json")
            if (file.exists()) json.decodeFromString<List<VirtualCopyRecord>>(file.readText())
            else emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveVirtualCopies(copies: List<VirtualCopyRecord>) {
        inMemoryVirtualCopies.clear()
        inMemoryVirtualCopies.addAll(copies)
        context?.let { ctx ->
            try {
                val dir = java.io.File(ctx.filesDir, "catalog").apply { mkdirs() }
                java.io.File(dir, "virtual_copies.json").writeText(json.encodeToString(copies))
            } catch (_: Exception) {}
        }
    }

    fun createVirtualCopy(sourceUriString: String, sourceRecipeKey: String): VirtualCopyRecord {
        val existing = loadVirtualCopies()
        val sameUriCount = existing.count { it.sourceUriString == sourceUriString }
        val copyId = UUID.randomUUID().toString().take(8)
        val vcRecipeKey = "vc_${sourceRecipeKey}_$copyId"
        val baseRecipe = loadRecipeDirect(sourceRecipeKey) ?: EditRecipe(assetId = vcRecipeKey)
        saveRecipeDirect(vcRecipeKey, baseRecipe.copy(assetId = vcRecipeKey, updatedAt = System.currentTimeMillis()))

        val record = VirtualCopyRecord(
            id = copyId,
            sourceUriString = sourceUriString,
            copyName = "Copy ${sameUriCount + 1}",
            recipeKey = vcRecipeKey
        )
        saveVirtualCopies(existing + record)
        return record
    }

    fun deleteVirtualCopy(copyId: String): Boolean {
        val existing = loadVirtualCopies()
        val target = existing.firstOrNull { it.id == copyId } ?: return false
        val baseKey = recipeKeyForUri(target.sourceUriString)
        if (getActiveCopyRecipeKey(baseKey) == target.recipeKey) {
            setActiveCopyRecipeKey(baseKey, null)
        }
        deleteRecipe(target.recipeKey)
        saveVirtualCopies(existing.filterNot { it.id == copyId })
        return true
    }

    fun deleteVirtualCopiesForUri(uriString: String) {
        val existing = loadVirtualCopies()
        val matching = existing.filter { it.sourceUriString == uriString }
        if (matching.isEmpty()) return
        val baseKey = recipeKeyForUri(uriString)
        setActiveCopyRecipeKey(baseKey, null)
        matching.forEach { deleteRecipe(it.recipeKey) }
        saveVirtualCopies(existing.filterNot { it.sourceUriString == uriString })
    }

    // -------------------------------------------------------------------------
    // Existing Version / Retouch / Meta Persistence
    // -------------------------------------------------------------------------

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
        val clampedRating = rating.coerceIn(0, 5)
        inMemoryAssetMeta[assetKey] = clampedRating to flagName
        context?.let { ctx ->
            try {
                val prefs = ctx.getSharedPreferences("cleanlr_asset_meta", android.content.Context.MODE_PRIVATE)
                prefs.edit().putString(assetKey, "$clampedRating|$flagName").apply()
            } catch (_: Exception) {}
        }
    }

    fun loadAssetMeta(assetKey: String): Pair<Int, String> {
        val ctx = context ?: return inMemoryAssetMeta[assetKey] ?: (0 to "NONE")
        return try {
            val prefs = ctx.getSharedPreferences("cleanlr_asset_meta", android.content.Context.MODE_PRIVATE)
            val raw = prefs.getString(assetKey, null) ?: return inMemoryAssetMeta[assetKey] ?: (0 to "NONE")
            val parts = raw.split('|')
            val rating = (parts.getOrNull(0)?.toIntOrNull() ?: 0).coerceIn(0, 5)
            val flag = parts.getOrNull(1) ?: "NONE"
            (rating to flag).also { inMemoryAssetMeta[assetKey] = it }
        } catch (_: Exception) { inMemoryAssetMeta[assetKey] ?: (0 to "NONE") }
    }

    /**
     * Persists a per-photo color label (e.g., NONE, RED, YELLOW, GREEN, BLUE, PURPLE).
     */
    fun saveAssetColorLabel(assetKey: String, colorLabelName: String) {
        inMemoryColorLabels[assetKey] = colorLabelName
        context?.let { ctx ->
            try {
                val prefs = ctx.getSharedPreferences("cleanlr_asset_color_labels", android.content.Context.MODE_PRIVATE)
                prefs.edit().putString(assetKey, colorLabelName).apply()
            } catch (_: Exception) {}
        }
    }

    /**
     * Loads the persisted per-photo color label name (defaults to "NONE").
     */
    fun loadAssetColorLabel(assetKey: String): String {
        val ctx = context ?: return inMemoryColorLabels[assetKey] ?: "NONE"
        return try {
            val prefs = ctx.getSharedPreferences("cleanlr_asset_color_labels", android.content.Context.MODE_PRIVATE)
            (prefs.getString(assetKey, null) ?: inMemoryColorLabels[assetKey] ?: "NONE")
                .also { inMemoryColorLabels[assetKey] = it }
        } catch (_: Exception) {
            inMemoryColorLabels[assetKey] ?: "NONE"
        }
    }

    data class CatalogStatsSummary(
        val recipeCount: Int,
        val albumCount: Int,
        val virtualCopyCount: Int,
        val ratedCount: Int,
        val pickedCount: Int,
        val rejectedCount: Int,
        val colorLabeledCount: Int,
        val diskCacheBytes: Long
    )

    /**
     * Computes live local catalog & cache statistics across recipes, albums, flags, ratings, and virtual copies.
     */
    fun getCatalogStats(): CatalogStatsSummary {
        val ctx = context
        val recipeFilesCount = if (ctx != null) {
            java.io.File(ctx.filesDir, "recipes").listFiles()?.count { it.isFile && it.extension == "json" } ?: 0
        } else {
            storage.size
        }
        val metaEntries: Map<String, Pair<Int, String>> = if (ctx != null) {
            runCatching {
                val prefs = ctx.getSharedPreferences("cleanlr_asset_meta", android.content.Context.MODE_PRIVATE)
                prefs.all.mapNotNull { (k, v) ->
                    val parts = (v as? String)?.split('|') ?: return@mapNotNull null
                    k to ((parts.getOrNull(0)?.toIntOrNull() ?: 0) to (parts.getOrNull(1) ?: "NONE"))
                }.toMap()
            }.getOrDefault(inMemoryAssetMeta)
        } else {
            inMemoryAssetMeta
        }
        val labelCount = if (ctx != null) {
            runCatching {
                val prefs = ctx.getSharedPreferences("cleanlr_asset_color_labels", android.content.Context.MODE_PRIVATE)
                prefs.all.values.count { (it as? String)?.equals("NONE", ignoreCase = true) == false }
            }.getOrDefault(0)
        } else {
            inMemoryColorLabels.values.count { !it.equals("NONE", ignoreCase = true) }
        }
        return CatalogStatsSummary(
            recipeCount = recipeFilesCount,
            albumCount = loadAlbums().size,
            virtualCopyCount = loadVirtualCopies().size,
            ratedCount = metaEntries.values.count { it.first > 0 },
            pickedCount = metaEntries.values.count { it.second == "PICK" },
            rejectedCount = metaEntries.values.count { it.second == "REJECT" },
            colorLabeledCount = labelCount,
            diskCacheBytes = getDiskCacheSizeBytes()
        )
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

    /**
     * Trims oldest cached temporary files and retouched plates if total cache exceeds [maxBytes].
     */
    fun enforceCacheLimitBytes(maxBytes: Long): Long {
        val ctx = context ?: return 0L
        if (maxBytes <= 0L) return getDiskCacheSizeBytes()
        var current = getDiskCacheSizeBytes()
        if (current <= maxBytes) return current

        val candidates = mutableListOf<java.io.File>()
        fun collectFiles(dir: java.io.File) {
            if (!dir.exists()) return
            dir.listFiles()?.forEach { f ->
                if (f.isDirectory) collectFiles(f) else candidates.add(f)
            }
        }
        collectFiles(ctx.cacheDir)
        collectFiles(java.io.File(ctx.filesDir, "retouched"))
        candidates.sortBy { it.lastModified() }
        for (f in candidates) {
            if (current <= maxBytes) break
            val len = f.length()
            if (f.delete()) {
                current = (current - len).coerceAtLeast(0L)
            }
        }
        return current
    }

    fun hasRecipe(assetId: String): Boolean {
        val targetKey = resolveTargetRecipeKey(assetId)
        return storage.containsKey(targetKey)
    }

    fun loadTrashEntries(nowMs: Long = System.currentTimeMillis()): List<TrashEntry> {
        val raw: List<TrashEntry> = context?.let { ctx ->
            try {
                val file = java.io.File(ctx.filesDir, "catalog/trash_entries.json")
                if (file.exists()) json.decodeFromString<List<TrashEntry>>(file.readText())
                else emptyList()
            } catch (_: Exception) {
                inMemoryTrashEntries.toList()
            }
        } ?: inMemoryTrashEntries.toList()

        val active = mutableListOf<TrashEntry>()
        val expired = mutableListOf<TrashEntry>()
        for (entry in raw) {
            if (entry.isExpired(nowMs)) expired.add(entry) else active.add(entry)
        }
        if (expired.isNotEmpty()) {
            expired.forEach { exp ->
                exp.virtualCopyRecipeKey?.let { deleteRecipe(it) }
            }
            saveTrashEntries(active)
        } else if (context != null) {
            inMemoryTrashEntries.clear()
            inMemoryTrashEntries.addAll(active)
        }
        return active.sortedByDescending { it.deletedAtMs }
    }

    private fun saveTrashEntries(entries: List<TrashEntry>) {
        inMemoryTrashEntries.clear()
        inMemoryTrashEntries.addAll(entries)
        context?.let { ctx ->
            try {
                val dir = java.io.File(ctx.filesDir, "catalog").apply { mkdirs() }
                java.io.File(dir, "trash_entries.json").writeText(json.encodeToString(entries))
            } catch (_: Exception) {}
        }
    }

    fun trashedAssetUriSet(nowMs: Long = System.currentTimeMillis()): Set<String> {
        return loadTrashEntries(nowMs)
            .filter { it.virtualCopyId == null }
            .mapTo(HashSet()) { it.uriString }
    }

    fun softDeleteToTrash(
        uriStrings: Collection<String>,
        fileNamesByUri: Map<String, String> = emptyMap(),
        nowMs: Long = System.currentTimeMillis()
    ): List<TrashEntry> {
        val cleanUris = uriStrings.distinct().filter { it.isNotBlank() }
        if (cleanUris.isEmpty()) return emptyList()
        val existing = loadTrashEntries(nowMs).toMutableList()
        val added = mutableListOf<TrashEntry>()
        for (uri in cleanUris) {
            val alreadyIdx = existing.indexOfFirst { it.virtualCopyId == null && it.uriString == uri }
            val entry = TrashEntry(
                uriString = uri,
                fileName = fileNamesByUri[uri].orEmpty(),
                deletedAtMs = nowMs,
                expiresAtMs = nowMs + TrashEntry.TRASH_RETENTION_MS
            )
            if (alreadyIdx >= 0) {
                existing[alreadyIdx] = entry
            } else {
                existing.add(entry)
            }
            added.add(entry)
        }
        saveTrashEntries(existing)
        return added
    }

    fun softDeleteVirtualCopiesToTrash(
        copies: Collection<VirtualCopyRecord>,
        nowMs: Long = System.currentTimeMillis()
    ): List<TrashEntry> {
        if (copies.isEmpty()) return emptyList()
        val copyIds = copies.mapTo(HashSet()) { it.id }
        val activeCopies = loadVirtualCopies()
        saveVirtualCopies(activeCopies.filterNot { it.id in copyIds })

        val existing = loadTrashEntries(nowMs).toMutableList()
        val added = copies.map { vc ->
            TrashEntry(
                uriString = vc.sourceUriString,
                fileName = vc.copyName,
                virtualCopyId = vc.id,
                virtualCopyName = vc.copyName,
                virtualCopyRecipeKey = vc.recipeKey,
                deletedAtMs = nowMs,
                expiresAtMs = nowMs + TrashEntry.TRASH_RETENTION_MS
            )
        }
        existing.removeAll { it.virtualCopyId != null && it.virtualCopyId in copyIds }
        existing.addAll(added)
        saveTrashEntries(existing)
        return added
    }

    fun restoreFromTrash(entryIds: Collection<String>, nowMs: Long = System.currentTimeMillis()): List<TrashEntry> {
        if (entryIds.isEmpty()) return emptyList()
        val idSet = entryIds.toSet()
        val existing = loadTrashEntries(nowMs)
        val restored = existing.filter { it.id in idSet }
        if (restored.isEmpty()) return emptyList()

        val copiesToRestore = restored.mapNotNull { entry ->
            val vcId = entry.virtualCopyId
            val vcKey = entry.virtualCopyRecipeKey
            if (vcId != null && vcKey != null) {
                VirtualCopyRecord(
                    id = vcId,
                    sourceUriString = entry.uriString,
                    copyName = entry.virtualCopyName ?: "Restored Copy",
                    recipeKey = vcKey,
                    createdAt = entry.deletedAtMs
                )
            } else null
        }
        if (copiesToRestore.isNotEmpty()) {
            val currentCopies = loadVirtualCopies().toMutableList()
            val existingIds = currentCopies.mapTo(HashSet()) { it.id }
            copiesToRestore.forEach { if (it.id !in existingIds) currentCopies.add(it) }
            saveVirtualCopies(currentCopies)
        }
        saveTrashEntries(existing.filterNot { it.id in idSet })
        return restored
    }

    fun permanentlyDeleteFromTrash(entryIds: Collection<String>, nowMs: Long = System.currentTimeMillis()): List<TrashEntry> {
        if (entryIds.isEmpty()) return emptyList()
        val idSet = entryIds.toSet()
        val existing = loadTrashEntries(nowMs)
        val removed = existing.filter { it.id in idSet }
        if (removed.isEmpty()) return emptyList()
        removed.forEach { entry ->
            entry.virtualCopyRecipeKey?.let { deleteRecipe(it) }
        }
        saveTrashEntries(existing.filterNot { it.id in idSet })
        return removed
    }

    fun getLastUpdated(assetId: String): Long? = timestampMap[resolveTargetRecipeKey(assetId)]

    fun getAllAssetIds(): List<String> = storage.keys().toList()

    fun clear() {
        storage.clear()
        timestampMap.clear()
        activeCopyBindings.clear()
        inMemoryFolders.clear()
        inMemoryAlbums.clear()
        inMemoryVirtualCopies.clear()
        inMemoryTrashEntries.clear()
        inMemoryAssetMeta.clear()
        inMemoryColorLabels.clear()
        context?.let { ctx ->
            try {
                java.io.File(ctx.filesDir, "recipes").deleteRecursively()
            } catch (_: Exception) {}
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
