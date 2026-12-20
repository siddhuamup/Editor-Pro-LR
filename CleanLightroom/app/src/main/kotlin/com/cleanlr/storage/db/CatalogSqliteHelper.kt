package com.cleanlr.storage.db

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.cleanlr.storage.LibraryAlbum
import com.cleanlr.storage.LibraryFolder
import com.cleanlr.storage.TrashEntry
import com.cleanlr.storage.VirtualCopyRecord
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

@Serializable
data class SyncOutboxRecord(
    val opId: String = UUID.randomUUID().toString(),
    val entityType: String,
    val entityId: String,
    val operation: String,
    val payloadJson: String,
    val attempts: Int = 0,
    val lastError: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

data class StoredClipEmbedding(
    val assetKey: String,
    val modelId: String,
    val vector: FloatArray,
    val tagsSummary: String,
    val indexedAt: Long
)

/**
 * Pure vector & binary serialization utilities shared by SQLite storage and JVM tests.
 */
object CatalogVectorCodec {
    fun floatArrayToBytes(vec: FloatArray): ByteArray {
        val buf = ByteBuffer.allocate(vec.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in vec) buf.putFloat(v)
        return buf.array()
    }

    fun bytesToFloatArray(bytes: ByteArray): FloatArray {
        if (bytes.size < 4 || bytes.size % 4 != 0) return FloatArray(0)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val out = FloatArray(bytes.size / 4)
        for (i in out.indices) out[i] = buf.getFloat()
        return out
    }

    fun l2Normalize(vec: FloatArray): FloatArray {
        var sumSq = 0.0
        for (v in vec) sumSq += v * v
        val norm = kotlin.math.sqrt(sumSq).toFloat()
        if (norm <= 1e-8f) return vec.copyOf()
        return FloatArray(vec.size) { i -> vec[i] / norm }
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            val va = a[i].toDouble()
            val vb = b[i].toDouble()
            dot += va * vb
            normA += va * va
            normB += vb * vb
        }
        val denom = kotlin.math.sqrt(normA) * kotlin.math.sqrt(normB)
        if (denom <= 1e-12) return 0f
        return (dot / denom).toFloat().coerceIn(-1f, 1f)
    }
}

/**
 * Clean-Room Relational SQLite Catalog Database (WAL + FTS4 + Vector Blobs + SyncOutbox).
 * Automatically migrates legacy JSON catalog files on first initialization.
 */
class CatalogSqliteHelper(
    private val appContext: Context
) : SQLiteOpenHelper(appContext, DB_NAME, null, DB_VERSION) {

    companion object {
        const val DB_NAME = "cleanlr_catalog.db"
        const val DB_VERSION = 1
        private const val PREF_MIGRATION = "cleanlr_db_migration"
        private const val KEY_MIGRATED_V1 = "migrated_json_v1"
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Volatile
    private var legacyChecked = false

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS folders (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                revision INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS albums (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                folder_id TEXT REFERENCES folders(id) ON DELETE SET NULL,
                revision INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_albums_folder ON albums(folder_id)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS album_assets (
                album_id TEXT NOT NULL REFERENCES albums(id) ON DELETE CASCADE,
                uri_string TEXT NOT NULL,
                sort_order INTEGER NOT NULL DEFAULT 0,
                added_at INTEGER NOT NULL,
                PRIMARY KEY (album_id, uri_string)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS edit_recipes (
                recipe_key TEXT PRIMARY KEY,
                asset_id TEXT NOT NULL,
                recipe_json TEXT NOT NULL,
                revision INTEGER NOT NULL DEFAULT 1,
                dirty_sync INTEGER NOT NULL DEFAULT 1,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS virtual_copies (
                id TEXT PRIMARY KEY,
                source_uri_string TEXT NOT NULL,
                copy_name TEXT NOT NULL,
                recipe_key TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_vc_source ON virtual_copies(source_uri_string)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS trash_entries (
                id TEXT PRIMARY KEY,
                uri_string TEXT NOT NULL,
                file_name TEXT NOT NULL DEFAULT '',
                virtual_copy_id TEXT,
                virtual_copy_name TEXT,
                virtual_copy_recipe_key TEXT,
                deleted_at_ms INTEGER NOT NULL,
                expires_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS asset_metadata (
                asset_key TEXT PRIMARY KEY,
                rating INTEGER NOT NULL DEFAULT 0,
                flag TEXT NOT NULL DEFAULT 'NONE',
                color_label TEXT NOT NULL DEFAULT 'NONE',
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS clip_embeddings (
                asset_key TEXT PRIMARY KEY,
                model_id TEXT NOT NULL,
                dim INTEGER NOT NULL,
                vector_blob BLOB NOT NULL,
                tags_summary TEXT NOT NULL DEFAULT '',
                indexed_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE VIRTUAL TABLE IF NOT EXISTS assets_fts USING fts4(
                asset_key,
                file_name,
                tags_summary,
                exif_summary,
                album_names
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS sync_outbox (
                op_id TEXT PRIMARY KEY,
                entity_type TEXT NOT NULL,
                entity_id TEXT NOT NULL,
                operation TEXT NOT NULL,
                payload_json TEXT NOT NULL,
                attempts INTEGER NOT NULL DEFAULT 0,
                last_error TEXT,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_sync_outbox_created ON sync_outbox(created_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    fun ensureMigrated(): SQLiteDatabase {
        val db = writableDatabase
        if (!legacyChecked) {
            synchronized(this) {
                if (!legacyChecked) {
                    migrateLegacyJsonIfNeeded(db)
                    legacyChecked = true
                }
            }
        }
        return db
    }

    private fun migrateLegacyJsonIfNeeded(db: SQLiteDatabase) {
        val prefs = appContext.getSharedPreferences(PREF_MIGRATION, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_MIGRATED_V1, false)) return

        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            val catalogDir = File(appContext.filesDir, "catalog")
            val foldersFile = File(catalogDir, "folders.json")
            if (foldersFile.exists()) {
                runCatching {
                    val folders = json.decodeFromString<List<LibraryFolder>>(foldersFile.readText())
                    for (f in folders) {
                        val cv = ContentValues().apply {
                            put("id", f.id)
                            put("name", f.name)
                            put("revision", 1)
                            put("created_at", f.createdAt)
                            put("updated_at", now)
                        }
                        db.insertWithOnConflict("folders", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
                    }
                }
            }

            val albumsFile = File(catalogDir, "albums.json")
            if (albumsFile.exists()) {
                runCatching {
                    val albums = json.decodeFromString<List<LibraryAlbum>>(albumsFile.readText())
                    for (a in albums) {
                        val cv = ContentValues().apply {
                            put("id", a.id)
                            put("name", a.name)
                            put("folder_id", a.folderId)
                            put("revision", 1)
                            put("created_at", a.createdAt)
                            put("updated_at", now)
                        }
                        db.insertWithOnConflict("albums", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
                        a.photoUriStrings.forEachIndexed { idx, uri ->
                            val acv = ContentValues().apply {
                                put("album_id", a.id)
                                put("uri_string", uri)
                                put("sort_order", idx)
                                put("added_at", a.createdAt)
                            }
                            db.insertWithOnConflict("album_assets", null, acv, SQLiteDatabase.CONFLICT_IGNORE)
                        }
                    }
                }
            }

            val vcFile = File(catalogDir, "virtual_copies.json")
            if (vcFile.exists()) {
                runCatching {
                    val copies = json.decodeFromString<List<VirtualCopyRecord>>(vcFile.readText())
                    for (vc in copies) {
                        val cv = ContentValues().apply {
                            put("id", vc.id)
                            put("source_uri_string", vc.sourceUriString)
                            put("copy_name", vc.copyName)
                            put("recipe_key", vc.recipeKey)
                            put("created_at", vc.createdAt)
                        }
                        db.insertWithOnConflict("virtual_copies", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
                    }
                }
            }

            val trashFile = File(catalogDir, "trash_entries.json")
            if (trashFile.exists()) {
                runCatching {
                    val entries = json.decodeFromString<List<TrashEntry>>(trashFile.readText())
                    for (t in entries) {
                        val cv = ContentValues().apply {
                            put("id", t.id)
                            put("uri_string", t.uriString)
                            put("file_name", t.fileName)
                            put("virtual_copy_id", t.virtualCopyId)
                            put("virtual_copy_name", t.virtualCopyName)
                            put("virtual_copy_recipe_key", t.virtualCopyRecipeKey)
                            put("deleted_at_ms", t.deletedAtMs)
                            put("expires_at_ms", t.expiresAtMs)
                        }
                        db.insertWithOnConflict("trash_entries", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
                    }
                }
            }

            val recipesDir = File(appContext.filesDir, "recipes")
            if (recipesDir.exists()) {
                recipesDir.listFiles()?.filter { it.isFile && it.extension == "json" }?.forEach { file ->
                    runCatching {
                        val key = file.nameWithoutExtension
                        val cv = ContentValues().apply {
                            put("recipe_key", key)
                            put("asset_id", key)
                            put("recipe_json", file.readText())
                            put("revision", 1)
                            put("dirty_sync", 1)
                            put("updated_at", file.lastModified().takeIf { it > 0 } ?: now)
                        }
                        db.insertWithOnConflict("edit_recipes", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
                    }
                }
            }

            val metaPrefs = appContext.getSharedPreferences("cleanlr_asset_meta", Context.MODE_PRIVATE)
            val labelPrefs = appContext.getSharedPreferences("cleanlr_asset_color_labels", Context.MODE_PRIVATE)
            val allKeys = (metaPrefs.all.keys + labelPrefs.all.keys).distinct()
            for (k in allKeys) {
                val raw = (metaPrefs.all[k] as? String)?.split('|')
                val rating = (raw?.getOrNull(0)?.toIntOrNull() ?: 0).coerceIn(0, 5)
                val flag = raw?.getOrNull(1) ?: "NONE"
                val label = (labelPrefs.all[k] as? String) ?: "NONE"
                val cv = ContentValues().apply {
                    put("asset_key", k)
                    put("rating", rating)
                    put("flag", flag)
                    put("color_label", label)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("asset_metadata", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }

            db.setTransactionSuccessful()
            prefs.edit().putBoolean(KEY_MIGRATED_V1, true).apply()
        } finally {
            db.endTransaction()
        }
    }

    fun upsertRecipe(recipeKey: String, assetId: String, recipeJson: String, updatedAt: Long) {
        val db = ensureMigrated()
        val cv = ContentValues().apply {
            put("recipe_key", recipeKey)
            put("asset_id", assetId)
            put("recipe_json", recipeJson)
            put("dirty_sync", 1)
            put("updated_at", updatedAt)
        }
        val rows = db.update("edit_recipes", cv, "recipe_key = ?", arrayOf(recipeKey))
        if (rows == 0) {
            cv.put("revision", 1L)
            db.insert("edit_recipes", null, cv)
        } else {
            db.execSQL("UPDATE edit_recipes SET revision = revision + 1 WHERE recipe_key = ?", arrayOf(recipeKey))
        }
        enqueueOutbox("recipe", recipeKey, "upsert", recipeJson)
    }

    fun loadRecipeJson(recipeKey: String): String? {
        val db = ensureMigrated()
        db.rawQuery("SELECT recipe_json FROM edit_recipes WHERE recipe_key = ? LIMIT 1", arrayOf(recipeKey)).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    fun deleteRecipe(recipeKey: String): Boolean {
        val db = ensureMigrated()
        val count = db.delete("edit_recipes", "recipe_key = ?", arrayOf(recipeKey))
        if (count > 0) {
            enqueueOutbox("recipe", recipeKey, "delete", "{\"recipe_key\":\"$recipeKey\"}")
        }
        return count > 0
    }

    fun countRecipes(): Int {
        val db = ensureMigrated()
        db.rawQuery("SELECT COUNT(*) FROM edit_recipes", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun getAllRecipeKeys(): List<String> {
        val db = ensureMigrated()
        val list = mutableListOf<String>()
        db.rawQuery("SELECT recipe_key FROM edit_recipes", null).use { c ->
            while (c.moveToNext()) list.add(c.getString(0))
        }
        return list
    }

    fun saveFolders(folders: List<LibraryFolder>) {
        val db = ensureMigrated()
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.delete("folders", null, null)
            for (f in folders) {
                val cv = ContentValues().apply {
                    put("id", f.id)
                    put("name", f.name)
                    put("revision", 1)
                    put("created_at", f.createdAt)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("folders", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun loadFolders(): List<LibraryFolder> {
        val db = ensureMigrated()
        val list = mutableListOf<LibraryFolder>()
        db.rawQuery("SELECT id, name, created_at FROM folders ORDER BY created_at ASC", null).use { c ->
            while (c.moveToNext()) {
                list.add(LibraryFolder(id = c.getString(0), name = c.getString(1), createdAt = c.getLong(2)))
            }
        }
        return list
    }

    fun saveAlbums(albums: List<LibraryAlbum>) {
        val db = ensureMigrated()
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.delete("album_assets", null, null)
            db.delete("albums", null, null)
            for (a in albums) {
                val cv = ContentValues().apply {
                    put("id", a.id)
                    put("name", a.name)
                    put("folder_id", a.folderId)
                    put("revision", 1)
                    put("created_at", a.createdAt)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("albums", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                a.photoUriStrings.forEachIndexed { idx, uri ->
                    val acv = ContentValues().apply {
                        put("album_id", a.id)
                        put("uri_string", uri)
                        put("sort_order", idx)
                        put("added_at", a.createdAt)
                    }
                    db.insertWithOnConflict("album_assets", null, acv, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun loadAlbums(): List<LibraryAlbum> {
        val db = ensureMigrated()
        val urisByAlbum = HashMap<String, MutableList<String>>()
        db.rawQuery("SELECT album_id, uri_string FROM album_assets ORDER BY sort_order ASC", null).use { c ->
            while (c.moveToNext()) {
                val aid = c.getString(0)
                urisByAlbum.getOrPut(aid) { mutableListOf() }.add(c.getString(1))
            }
        }
        val list = mutableListOf<LibraryAlbum>()
        db.rawQuery("SELECT id, name, folder_id, created_at FROM albums ORDER BY created_at ASC", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                list.add(
                    LibraryAlbum(
                        id = id,
                        name = c.getString(1),
                        folderId = if (c.isNull(2)) null else c.getString(2),
                        photoUriStrings = urisByAlbum[id] ?: emptyList(),
                        createdAt = c.getLong(3)
                    )
                )
            }
        }
        return list
    }

    fun saveVirtualCopies(copies: List<VirtualCopyRecord>) {
        val db = ensureMigrated()
        db.beginTransaction()
        try {
            db.delete("virtual_copies", null, null)
            for (vc in copies) {
                val cv = ContentValues().apply {
                    put("id", vc.id)
                    put("source_uri_string", vc.sourceUriString)
                    put("copy_name", vc.copyName)
                    put("recipe_key", vc.recipeKey)
                    put("created_at", vc.createdAt)
                }
                db.insertWithOnConflict("virtual_copies", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun loadVirtualCopies(): List<VirtualCopyRecord> {
        val db = ensureMigrated()
        val list = mutableListOf<VirtualCopyRecord>()
        db.rawQuery("SELECT id, source_uri_string, copy_name, recipe_key, created_at FROM virtual_copies ORDER BY created_at ASC", null).use { c ->
            while (c.moveToNext()) {
                list.add(
                    VirtualCopyRecord(
                        id = c.getString(0),
                        sourceUriString = c.getString(1),
                        copyName = c.getString(2),
                        recipeKey = c.getString(3),
                        createdAt = c.getLong(4)
                    )
                )
            }
        }
        return list
    }

    fun saveTrashEntries(entries: List<TrashEntry>) {
        val db = ensureMigrated()
        db.beginTransaction()
        try {
            db.delete("trash_entries", null, null)
            for (t in entries) {
                val cv = ContentValues().apply {
                    put("id", t.id)
                    put("uri_string", t.uriString)
                    put("file_name", t.fileName)
                    put("virtual_copy_id", t.virtualCopyId)
                    put("virtual_copy_name", t.virtualCopyName)
                    put("virtual_copy_recipe_key", t.virtualCopyRecipeKey)
                    put("deleted_at_ms", t.deletedAtMs)
                    put("expires_at_ms", t.expiresAtMs)
                }
                db.insertWithOnConflict("trash_entries", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun loadTrashEntries(): List<TrashEntry> {
        val db = ensureMigrated()
        val list = mutableListOf<TrashEntry>()
        db.rawQuery(
            "SELECT id, uri_string, file_name, virtual_copy_id, virtual_copy_name, virtual_copy_recipe_key, deleted_at_ms, expires_at_ms FROM trash_entries ORDER BY deleted_at_ms DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    TrashEntry(
                        id = c.getString(0),
                        uriString = c.getString(1),
                        fileName = c.getString(2),
                        virtualCopyId = if (c.isNull(3)) null else c.getString(3),
                        virtualCopyName = if (c.isNull(4)) null else c.getString(4),
                        virtualCopyRecipeKey = if (c.isNull(5)) null else c.getString(5),
                        deletedAtMs = c.getLong(6),
                        expiresAtMs = c.getLong(7)
                    )
                )
            }
        }
        return list
    }

    fun saveAssetMeta(assetKey: String, rating: Int, flagName: String) {
        val db = ensureMigrated()
        val existingLabel = loadAssetColorLabel(assetKey)
        val cv = ContentValues().apply {
            put("asset_key", assetKey)
            put("rating", rating.coerceIn(0, 5))
            put("flag", flagName)
            put("color_label", existingLabel)
            put("updated_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("asset_metadata", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun loadAssetMeta(assetKey: String): Pair<Int, String>? {
        val db = ensureMigrated()
        db.rawQuery("SELECT rating, flag FROM asset_metadata WHERE asset_key = ? LIMIT 1", arrayOf(assetKey)).use { c ->
            return if (c.moveToFirst()) c.getInt(0).coerceIn(0, 5) to c.getString(1) else null
        }
    }

    fun saveAssetColorLabel(assetKey: String, colorLabel: String) {
        val db = ensureMigrated()
        val existingMeta = loadAssetMeta(assetKey) ?: (0 to "NONE")
        val cv = ContentValues().apply {
            put("asset_key", assetKey)
            put("rating", existingMeta.first)
            put("flag", existingMeta.second)
            put("color_label", colorLabel)
            put("updated_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("asset_metadata", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun loadAssetColorLabel(assetKey: String): String {
        val db = ensureMigrated()
        db.rawQuery("SELECT color_label FROM asset_metadata WHERE asset_key = ? LIMIT 1", arrayOf(assetKey)).use { c ->
            return if (c.moveToFirst()) c.getString(0) else "NONE"
        }
    }

    fun countRated(): Int = queryCount("SELECT COUNT(*) FROM asset_metadata WHERE rating > 0")
    fun countPicked(): Int = queryCount("SELECT COUNT(*) FROM asset_metadata WHERE flag = 'PICK'")
    fun countRejected(): Int = queryCount("SELECT COUNT(*) FROM asset_metadata WHERE flag = 'REJECT'")
    fun countColorLabeled(): Int = queryCount("SELECT COUNT(*) FROM asset_metadata WHERE color_label != 'NONE'")

    private fun queryCount(sql: String): Int {
        val db = ensureMigrated()
        db.rawQuery(sql, null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun upsertSearchAndClip(
        assetKey: String,
        fileName: String,
        tagsSummary: String,
        exifSummary: String,
        albumNames: String,
        modelId: String,
        vector: FloatArray?
    ) {
        val db = ensureMigrated()
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.delete("assets_fts", "asset_key = ?", arrayOf(assetKey))
            val ftsCv = ContentValues().apply {
                put("asset_key", assetKey)
                put("file_name", fileName)
                put("tags_summary", tagsSummary)
                put("exif_summary", exifSummary)
                put("album_names", albumNames)
            }
            db.insert("assets_fts", null, ftsCv)

            if (vector != null && vector.isNotEmpty()) {
                val clipCv = ContentValues().apply {
                    put("asset_key", assetKey)
                    put("model_id", modelId)
                    put("dim", vector.size)
                    put("vector_blob", CatalogVectorCodec.floatArrayToBytes(vector))
                    put("tags_summary", tagsSummary)
                    put("indexed_at", now)
                }
                db.insertWithOnConflict("clip_embeddings", null, clipCv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun searchFtsKeys(query: String): List<String> {
        val clean = query.trim().replace(Regex("[^a-zA-Z0-9_\\s]"), " ").trim()
        if (clean.isBlank()) return emptyList()
        val ftsExpr = clean.split(Regex("\\s+")).filter { it.isNotBlank() }.joinToString(" OR ") { "$it*" }
        val db = ensureMigrated()
        val out = mutableListOf<String>()
        runCatching {
            db.rawQuery("SELECT asset_key FROM assets_fts WHERE assets_fts MATCH ? LIMIT 250", arrayOf(ftsExpr)).use { c ->
                while (c.moveToNext()) out.add(c.getString(0))
            }
        }
        return out
    }

    fun loadAllClipEmbeddings(): List<StoredClipEmbedding> {
        val db = ensureMigrated()
        val out = mutableListOf<StoredClipEmbedding>()
        db.rawQuery(
            "SELECT asset_key, model_id, vector_blob, tags_summary, indexed_at FROM clip_embeddings",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val vec = CatalogVectorCodec.bytesToFloatArray(c.getBlob(2))
                if (vec.isNotEmpty()) {
                    out.add(
                        StoredClipEmbedding(
                            assetKey = c.getString(0),
                            modelId = c.getString(1),
                            vector = vec,
                            tagsSummary = c.getString(3),
                            indexedAt = c.getLong(4)
                        )
                    )
                }
            }
        }
        return out
    }

    fun enqueueOutbox(entityType: String, entityId: String, operation: String, payloadJson: String) {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("op_id", UUID.randomUUID().toString())
            put("entity_type", entityType)
            put("entity_id", entityId)
            put("operation", operation)
            put("payload_json", payloadJson)
            put("attempts", 0)
            put("created_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("sync_outbox", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun pendingOutbox(limit: Int = 50): List<SyncOutboxRecord> {
        val db = ensureMigrated()
        val out = mutableListOf<SyncOutboxRecord>()
        db.rawQuery(
            "SELECT op_id, entity_type, entity_id, operation, payload_json, attempts, last_error, created_at FROM sync_outbox ORDER BY created_at ASC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    SyncOutboxRecord(
                        opId = c.getString(0),
                        entityType = c.getString(1),
                        entityId = c.getString(2),
                        operation = c.getString(3),
                        payloadJson = c.getString(4),
                        attempts = c.getInt(5),
                        lastError = if (c.isNull(6)) null else c.getString(6),
                        createdAt = c.getLong(7)
                    )
                )
            }
        }
        return out
    }

    fun deleteOutboxOps(opIds: Collection<String>) {
        if (opIds.isEmpty()) return
        val db = ensureMigrated()
        db.beginTransaction()
        try {
            for (id in opIds) {
                db.delete("sync_outbox", "op_id = ?", arrayOf(id))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun clearAllTables() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            listOf(
                "album_assets", "albums", "folders", "edit_recipes",
                "virtual_copies", "trash_entries", "asset_metadata",
                "clip_embeddings", "assets_fts", "sync_outbox"
            ).forEach { table ->
                db.delete(table, null, null)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
