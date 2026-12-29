package com.cleanlr.storage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.InputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * User-selectable Google Drive storage dedication cap for StudioRAW.
 * Ensures the app never consumes more than the user's chosen slice of their personal Google Drive.
 */
enum class DriveStorageCap(
    val key: String,
    val label: String,
    val maxBytes: Long
) {
    GB_1("1gb", "1 GB", 1024L * 1024L * 1024L),
    GB_1_5("1.5gb", "1.5 GB", 1610612736L), // 1.5 * 1024^3
    GB_2("2gb", "2 GB", 2L * 1024L * 1024L * 1024L),
    GB_5("5gb", "5 GB", 5L * 1024L * 1024L * 1024L),
    UNLIMITED("unlimited", "Unlimited", Long.MAX_VALUE);

    companion object {
        fun fromKey(key: String?): DriveStorageCap =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: GB_1_5
    }
}

data class DriveSyncConfig(
    val syncEnabled: Boolean = false,
    val wifiOnlyForPhotos: Boolean = true,
    val syncOriginalPhotos: Boolean = false,
    val syncOnlyImportedPhotos: Boolean = true,
    val storageCap: DriveStorageCap = DriveStorageCap.GB_1_5,
    val usedBytes: Long = 0L,
    val accountEmail: String = "",
    val lastSyncTimestampMs: Long = 0L,
    val lastStatus: String = ""
) {
    val isConnected: Boolean get() = accountEmail.isNotBlank()
    val usageFraction: Float
        get() = if (storageCap == DriveStorageCap.UNLIMITED || storageCap.maxBytes <= 0L) {
            0f
        } else {
            (usedBytes.toDouble() / storageCap.maxBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        }
    val remainingBytes: Long
        get() = if (storageCap == DriveStorageCap.UNLIMITED) Long.MAX_VALUE
        else (storageCap.maxBytes - usedBytes).coerceAtLeast(0L)

    fun canFit(bytes: Long): Boolean =
        storageCap == DriveStorageCap.UNLIMITED || (usedBytes + bytes <= storageCap.maxBytes)
}

sealed class DriveSyncOutcome {
    data class Success(val pushedCount: Int, val pulledCount: Int, val usedBytes: Long) : DriveSyncOutcome()
    data class DedicatedCapReached(val usedBytes: Long, val cap: DriveStorageCap) : DriveSyncOutcome()
    data object GoogleQuotaExceeded : DriveSyncOutcome()
    data class AuthRequired(val reason: String) : DriveSyncOutcome()
    data class Failure(val message: String) : DriveSyncOutcome()
}

/**
 * Lightweight, zero-SDK Google Drive REST API v3 client for optional personal cloud sync.
 *
 * Uses ONLY non-restricted Google Drive scopes:
 *  - `drive.file`: visible `StudioRAW_Photos` folder for RAW/JPEG originals & exports
 *  - `drive.appdata`: hidden `appDataFolder` for non-destructive JSON/XMP recipes, presets & catalog metadata
 *
 * Enforces the user's chosen dedicated storage cap (`1 GB`, `1.5 GB`, `2 GB`, `5 GB`, or `Unlimited`),
 * supports chunked Resumable Uploads for 20–100 MB RAW files, handles `storageQuotaExceeded` (403)
 * and rate-limit backoff (429/5xx), and encrypts OAuth tokens via AndroidKeyStore AES-256-GCM.
 */
class GoogleDriveSyncClient(private val context: Context) {

    companion object {
        const val SCOPE_DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
        const val SCOPE_DRIVE_APPDATA = "https://www.googleapis.com/auth/drive.appdata"
        const val PHOTOS_FOLDER_NAME = "StudioRAW_Photos"

        private const val DRIVE_API_BASE = "https://www.googleapis.com/drive/v3"
        private const val DRIVE_UPLOAD_BASE = "https://www.googleapis.com/upload/drive/v3"
        private const val CHUNK_SIZE_BYTES = 2 * 1024 * 1024 // 2 MB (multiple of 256 KB required by Drive)

        private const val PREFS_NAME = "cleanlr_gdrive_sync_prefs"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val TOKEN_KEY_ALIAS = "cleanlr_gdrive_oauth_aes_key"
        private const val ENC_PREFIX = "enc_v1:"
    }

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun getOrCreateKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(TOKEN_KEY_ALIAS, null) as? SecretKey) ?: run {
            val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            kg.init(
                KeyGenParameterSpec.Builder(
                    TOKEN_KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            kg.generateKey()
        }
    }.getOrNull()

    private fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        return runCatching {
            val key = getOrCreateKey() ?: return plain
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + ct.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(ct, 0, combined, iv.size, ct.size)
            ENC_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.getOrDefault(plain)
    }

    private fun decrypt(stored: String): String {
        if (stored.isEmpty()) return ""
        if (!stored.startsWith(ENC_PREFIX)) return stored
        return runCatching {
            val key = getOrCreateKey() ?: return ""
            val raw = Base64.decode(stored.removePrefix(ENC_PREFIX), Base64.NO_WRAP)
            if (raw.size <= 12) return ""
            val iv = raw.copyOfRange(0, 12)
            val ct = raw.copyOfRange(12, raw.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrDefault("")
    }

    fun registerImportedAsset(assetId: String) {
        if (assetId.isBlank()) return
        val current = prefs.getStringSet("imported_asset_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
        if (current.add(assetId)) {
            prefs.edit().putStringSet("imported_asset_ids", current).apply()
        }
    }

    fun isAssetImported(assetId: String): Boolean {
        val current = prefs.getStringSet("imported_asset_ids", emptySet()).orEmpty()
        return assetId in current
    }

    fun loadConfig(): DriveSyncConfig = DriveSyncConfig(
        syncEnabled = prefs.getBoolean("sync_enabled", false),
        wifiOnlyForPhotos = prefs.getBoolean("wifi_only_photos", true),
        syncOriginalPhotos = prefs.getBoolean("sync_original_photos", false),
        syncOnlyImportedPhotos = prefs.getBoolean("sync_only_imported", true),
        storageCap = DriveStorageCap.fromKey(prefs.getString("storage_cap", DriveStorageCap.GB_1_5.key)),
        usedBytes = prefs.getLong("used_bytes", 0L).coerceAtLeast(0L),
        accountEmail = prefs.getString("account_email", "").orEmpty(),
        lastSyncTimestampMs = prefs.getLong("last_sync_ms", 0L),
        lastStatus = prefs.getString("last_status", "").orEmpty()
    )

    fun saveConfig(config: DriveSyncConfig) {
        prefs.edit()
            .putBoolean("sync_enabled", config.syncEnabled)
            .putBoolean("wifi_only_photos", config.wifiOnlyForPhotos)
            .putBoolean("sync_original_photos", config.syncOriginalPhotos)
            .putBoolean("sync_only_imported", config.syncOnlyImportedPhotos)
            .putString("storage_cap", config.storageCap.key)
            .putLong("used_bytes", config.usedBytes.coerceAtLeast(0L))
            .putString("account_email", config.accountEmail)
            .putLong("last_sync_ms", config.lastSyncTimestampMs)
            .putString("last_status", config.lastStatus)
            .apply()
    }

    fun saveOAuthToken(accountEmail: String, accessToken: String) {
        prefs.edit()
            .putString("account_email", accountEmail)
            .putString("oauth_access_token", encrypt(accessToken))
            .apply()
    }

    fun getOAuthToken(): String = decrypt(prefs.getString("oauth_access_token", "").orEmpty())

    fun disconnectAccount() {
        prefs.edit()
            .putBoolean("sync_enabled", false)
            .remove("oauth_access_token")
            .remove("account_email")
            .remove("photos_folder_id")
            .putString("last_status", "Disconnected (local photos & edits intact)")
            .apply()
    }

    fun formatBytes(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 0.1) String.format(Locale.US, "%.2f GB", gb)
        else String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    /**
     * Fetches the signed-in user's Google email using the Drive v3 `about` endpoint (no extra scope needed).
     */
    suspend fun fetchAccountEmail(token: String): String = withContext(Dispatchers.IO) {
        val (code, body) = requestWithBackoff(
            "GET",
            "$DRIVE_API_BASE/about?fields=user(emailAddress)",
            null,
            token
        )
        if (code in 200..299) {
            runCatching {
                json.parseToJsonElement(body).jsonObject["user"]?.jsonObject
                    ?.get("emailAddress")?.jsonPrimitive?.content
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Google Drive Connected"
        } else {
            "Google Drive Connected"
        }
    }

    private suspend fun resolveValidToken(): String? {
        val stored = getOAuthToken()
        if (stored.isNotBlank()) return stored
        return GoogleDriveAuthHelper.trySilentTokenRefresh(context)
    }

    /**
     * Performs one full non-destructive delta sync cycle:
     * 1. Pushes queued JSON edit recipes to hidden `appDataFolder` (`drive.appdata`).
     * 2. Pulls remote recipe deltas modified since last sync.
     * 3. Refreshes exact bytes consumed in `StudioRAW_Photos` + `appDataFolder`.
     */
    suspend fun syncRecipesDelta(store: LocalDocumentStore): DriveSyncOutcome = withContext(Dispatchers.IO) {
        val cfg = loadConfig()
        if (!cfg.syncEnabled) return@withContext DriveSyncOutcome.Success(0, 0, cfg.usedBytes)
        var token: String = resolveValidToken().orEmpty()
        if (token.isBlank()) {
            return@withContext DriveSyncOutcome.AuthRequired("Tap Connect Google Drive in Settings to sign in.")
        }

        val pendingOps = store.getPendingSyncOperations(limit = 40)
        var pushed = 0
        val completedIds = mutableListOf<String>()

        val importedIds = prefs.getStringSet("imported_asset_ids", emptySet()).orEmpty()
        for (op in pendingOps) {
            if (op.entityType != "recipe") {
                completedIds.add(op.opId)
                continue
            }
            if (cfg.syncOnlyImportedPhotos && importedIds.isNotEmpty() && op.entityId !in importedIds) {
                // Skip non-imported gallery photos so only StudioRAW imported photos sync to Drive
                continue
            }
            val payloadBytes = op.payloadJson.toByteArray(Charsets.UTF_8)
            val liveCfg = loadConfig()
            if (!liveCfg.canFit(payloadBytes.size.toLong())) {
                saveConfig(liveCfg.copy(lastStatus = "Dedicated ${liveCfg.storageCap.label} Drive cap reached"))
                return@withContext DriveSyncOutcome.DedicatedCapReached(liveCfg.usedBytes, liveCfg.storageCap)
            }
            val fileName = "recipe_${op.entityId}.json"
            var upRes = upsertAppDataJson(token, fileName, op.payloadJson)
            if (upRes is ApiResult.Unauthorized) {
                val refreshed = GoogleDriveAuthHelper.trySilentTokenRefresh(context)
                if (!refreshed.isNullOrBlank()) {
                    token = refreshed
                    upRes = upsertAppDataJson(token, fileName, op.payloadJson)
                }
            }
            when (upRes) {
                is ApiResult.Ok -> {
                    completedIds.add(op.opId)
                    runCatching {
                        val pushedRecipe = json.decodeFromString<com.cleanlr.model.EditRecipe>(op.payloadJson)
                        saveSyncBaseRecipe(op.entityId, pushedRecipe)
                    }
                    pushed++
                }
                is ApiResult.QuotaExceeded -> {
                    saveConfig(liveCfg.copy(lastStatus = "Google Drive 15 GB storage full (storageQuotaExceeded)"))
                    return@withContext DriveSyncOutcome.GoogleQuotaExceeded
                }
                is ApiResult.Unauthorized -> {
                    return@withContext DriveSyncOutcome.AuthRequired("Google Drive token expired; re-authorize in Settings.")
                }
                is ApiResult.Error -> {
                    saveConfig(liveCfg.copy(lastStatus = "Sync paused: ${upRes.message}"))
                    return@withContext DriveSyncOutcome.Failure(upRes.message)
                }
            }
        }
        if (completedIds.isNotEmpty()) {
            store.markSyncOperationsCompleted(completedIds)
        }

        // Pull remote delta JSON recipes from hidden appDataFolder
        var pullRes = pullAppDataRecipes(token, store, cfg.lastSyncTimestampMs)
        if (pullRes is ApiResult.Unauthorized) {
            val refreshed = GoogleDriveAuthHelper.trySilentTokenRefresh(context)
            if (!refreshed.isNullOrBlank()) {
                token = refreshed
                pullRes = pullAppDataRecipes(token, store, cfg.lastSyncTimestampMs)
            }
        }
        val pulled = when (pullRes) {
            is ApiResult.Ok -> pullRes.value
            is ApiResult.Unauthorized -> return@withContext DriveSyncOutcome.AuthRequired("Google Drive token expired.")
            is ApiResult.QuotaExceeded -> return@withContext DriveSyncOutcome.GoogleQuotaExceeded
            is ApiResult.Error -> 0
        }

        val usedBytes = refreshUsedStorageBytes(token).getOrDefault(cfg.usedBytes)
        val now = System.currentTimeMillis()
        saveConfig(
            loadConfig().copy(
                usedBytes = usedBytes,
                lastSyncTimestampMs = now,
                lastStatus = "Synced (↑$pushed ↓$pulled • ${formatBytes(usedBytes)} / ${cfg.storageCap.label})"
            )
        )
        DriveSyncOutcome.Success(pushed, pulled, usedBytes)
    }

    /**
     * Resumable chunked upload for large 20–100 MB RAW/JPEG originals into visible `StudioRAW_Photos/` (`drive.file`).
     * Enforces the user's dedicated storage cap before starting and resumes from last committed byte if interrupted.
     */
    suspend fun uploadOriginalPhotoResumable(
        file: File,
        mimeType: String = "image/jpeg"
    ): DriveSyncOutcome = withContext(Dispatchers.IO) {
        val cfg = loadConfig()
        if (!cfg.syncEnabled || !cfg.syncOriginalPhotos) {
            return@withContext DriveSyncOutcome.Success(0, 0, cfg.usedBytes)
        }
        val token = resolveValidToken()
        if (token.isNullOrBlank()) {
            return@withContext DriveSyncOutcome.AuthRequired("Tap Connect Google Drive in Settings to sign in.")
        }
        val totalSize = file.length()
        if (totalSize <= 0L) return@withContext DriveSyncOutcome.Failure("Empty file")
        if (!cfg.canFit(totalSize)) {
            val msg = "Dedicated ${cfg.storageCap.label} limit reached (${formatBytes(cfg.usedBytes)} used)"
            saveConfig(cfg.copy(lastStatus = msg))
            return@withContext DriveSyncOutcome.DedicatedCapReached(cfg.usedBytes, cfg.storageCap)
        }

        val folderId = ensurePhotosFolderId(token)
            ?: return@withContext DriveSyncOutcome.Failure("Could not access $PHOTOS_FOLDER_NAME folder on Drive")

        val resumeKey = "resume_uri_${file.name}_$totalSize"
        var sessionUri = prefs.getString(resumeKey, null)
        var startOffset = 0L

        if (!sessionUri.isNullOrBlank()) {
            // Probe existing resumable session offset
            startOffset = probeResumableOffset(sessionUri, totalSize) ?: run {
                sessionUri = null
                0L
            }
        }

        if (sessionUri.isNullOrBlank()) {
            val initMeta = buildJsonObject {
                put("name", file.name)
                put("parents", JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive(folderId))))
            }.toString()
            val initRes = initiateResumableSession(token, initMeta, mimeType, totalSize)
            when (initRes) {
                is ApiResult.Ok -> {
                    sessionUri = initRes.value
                    prefs.edit().putString(resumeKey, sessionUri).apply()
                }
                is ApiResult.QuotaExceeded -> {
                    saveConfig(cfg.copy(lastStatus = "Google Drive storage full (storageQuotaExceeded)"))
                    return@withContext DriveSyncOutcome.GoogleQuotaExceeded
                }
                is ApiResult.Unauthorized -> return@withContext DriveSyncOutcome.AuthRequired("Token expired")
                is ApiResult.Error -> return@withContext DriveSyncOutcome.Failure(initRes.message)
            }
        }

        val activeUri = sessionUri ?: return@withContext DriveSyncOutcome.Failure("Missing resumable session URI")
        file.inputStream().use { input ->
            if (startOffset > 0L) skipFully(input, startOffset)
            val buffer = ByteArray(CHUNK_SIZE_BYTES)
            var offset = startOffset
            while (offset < totalSize) {
                val read = readChunkFully(input, buffer)
                if (read <= 0) break
                val endByte = offset + read - 1
                val chunkRes = uploadChunkWithBackoff(activeUri, buffer, read, offset, endByte, totalSize, mimeType)
                when (chunkRes) {
                    is ApiResult.Ok -> {
                        offset += read
                    }
                    is ApiResult.QuotaExceeded -> {
                        prefs.edit().remove(resumeKey).apply()
                        saveConfig(cfg.copy(lastStatus = "Google Drive storage full (storageQuotaExceeded)"))
                        return@withContext DriveSyncOutcome.GoogleQuotaExceeded
                    }
                    is ApiResult.Unauthorized -> return@withContext DriveSyncOutcome.AuthRequired("Token expired")
                    is ApiResult.Error -> {
                        // Keep sessionUri saved so next sync resumes right from `offset`
                        saveConfig(cfg.copy(lastStatus = "Upload paused at ${(offset * 100 / totalSize)}% (resumable)"))
                        return@withContext DriveSyncOutcome.Failure(chunkRes.message)
                    }
                }
            }
        }

        prefs.edit().remove(resumeKey).apply()
        val updatedUsed = cfg.usedBytes + totalSize
        saveConfig(
            cfg.copy(
                usedBytes = updatedUsed,
                lastSyncTimestampMs = System.currentTimeMillis(),
                lastStatus = "Uploaded ${file.name} (${formatBytes(updatedUsed)} / ${cfg.storageCap.label})"
            )
        )
        DriveSyncOutcome.Success(1, 0, updatedUsed)
    }

    suspend fun refreshUsedStorageBytes(token: String = getOAuthToken()): Result<Long> = withContext(Dispatchers.IO) {
        if (token.isBlank()) return@withContext Result.failure(IllegalStateException("Not signed in"))
        runCatching {
            var total = 0L
            // 1. Sum sizes in hidden appDataFolder
            val appDataUrl = "$DRIVE_API_BASE/files?spaces=appDataFolder&fields=files(size)&pageSize=200"
            val (c1, r1) = requestWithBackoff("GET", appDataUrl, null, token)
            if (c1 in 200..299) {
                json.parseToJsonElement(r1).jsonObject["files"]?.jsonArray?.forEach { el ->
                    total += (el as? JsonObject)?.get("size")?.jsonPrimitive?.longOrNull ?: 0L
                }
            }
            // 2. Sum sizes in visible StudioRAW_Photos folder (only files created by this app via drive.file)
            val folderId = prefs.getString("photos_folder_id", null)
            if (!folderId.isNullOrBlank()) {
                val q = URLEncoder.encode("'$folderId' in parents and trashed = false", "UTF-8")
                val photosUrl = "$DRIVE_API_BASE/files?q=$q&fields=files(size)&pageSize=200"
                val (c2, r2) = requestWithBackoff("GET", photosUrl, null, token)
                if (c2 in 200..299) {
                    json.parseToJsonElement(r2).jsonObject["files"]?.jsonArray?.forEach { el ->
                        total += (el as? JsonObject)?.get("size")?.jsonPrimitive?.longOrNull ?: 0L
                    }
                }
            }
            saveConfig(loadConfig().copy(usedBytes = total))
            total
        }
    }

    private sealed class ApiResult<out T> {
        data class Ok<T>(val value: T) : ApiResult<T>()
        data object QuotaExceeded : ApiResult<Nothing>()
        data object Unauthorized : ApiResult<Nothing>()
        data class Error(val message: String) : ApiResult<Nothing>()
    }

    private suspend fun ensurePhotosFolderId(token: String): String? {
        prefs.getString("photos_folder_id", null)?.takeIf { it.isNotBlank() }?.let { return it }
        val q = URLEncoder.encode(
            "name = '$PHOTOS_FOLDER_NAME' and mimeType = 'application/vnd.google-apps.folder' and trashed = false",
            "UTF-8"
        )
        val (code, body) = requestWithBackoff("GET", "$DRIVE_API_BASE/files?q=$q&fields=files(id)", null, token)
        if (code in 200..299) {
            val existing = runCatching {
                json.parseToJsonElement(body).jsonObject["files"]?.jsonArray
                    ?.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.content
            }.getOrNull()
            if (!existing.isNullOrBlank()) {
                prefs.edit().putString("photos_folder_id", existing).apply()
                return existing
            }
        }
        val createBody = buildJsonObject {
            put("name", PHOTOS_FOLDER_NAME)
            put("mimeType", "application/vnd.google-apps.folder")
        }.toString()
        val (c2, b2) = requestWithBackoff("POST", "$DRIVE_API_BASE/files?fields=id", createBody, token)
        if (c2 in 200..299) {
            val createdId = runCatching {
                json.parseToJsonElement(b2).jsonObject["id"]?.jsonPrimitive?.content
            }.getOrNull()
            if (!createdId.isNullOrBlank()) {
                prefs.edit().putString("photos_folder_id", createdId).apply()
                return createdId
            }
        }
        return null
    }

    private suspend fun upsertAppDataJson(token: String, fileName: String, contentJson: String): ApiResult<String> {
        val q = URLEncoder.encode("name = '$fileName' and trashed = false", "UTF-8")
        val (listCode, listBody) = requestWithBackoff(
            "GET",
            "$DRIVE_API_BASE/files?spaces=appDataFolder&q=$q&fields=files(id)",
            null,
            token
        )
        if (listCode == 401) return ApiResult.Unauthorized
        val existingId = if (listCode in 200..299) {
            runCatching {
                json.parseToJsonElement(listBody).jsonObject["files"]?.jsonArray
                    ?.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.content
            }.getOrNull()
        } else null

        val (code, resp) = if (!existingId.isNullOrBlank()) {
            requestWithBackoff(
                "PATCH",
                "$DRIVE_UPLOAD_BASE/files/$existingId?uploadType=media",
                contentJson,
                token
            )
        } else {
            val boundary = "cleanlr_boundary_${System.currentTimeMillis()}"
            val meta = """{"name":"$fileName","parents":["appDataFolder"]}"""
            val multipart = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n" +
                "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$contentJson\r\n--$boundary--"
            requestWithBackoff(
                "POST",
                "$DRIVE_UPLOAD_BASE/files?uploadType=multipart&fields=id",
                multipart,
                token,
                contentType = "multipart/related; boundary=$boundary"
            )
        }
        return classifyResponse(code, resp)
    }

    private suspend fun pullAppDataRecipes(
        token: String,
        store: LocalDocumentStore,
        sinceMs: Long
    ): ApiResult<Int> {
        val qRaw = if (sinceMs > 0L) {
            val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date(sinceMs))
            "name contains 'recipe_' and modifiedTime > '$iso' and trashed = false"
        } else {
            "name contains 'recipe_' and trashed = false"
        }
        val q = URLEncoder.encode(qRaw, "UTF-8")
        val (code, body) = requestWithBackoff(
            "GET",
            "$DRIVE_API_BASE/files?spaces=appDataFolder&q=$q&fields=files(id,name)&pageSize=100",
            null,
            token
        )
        if (code == 401) return ApiResult.Unauthorized
        if (code !in 200..299) return classifyResponse(code, body).let {
            when (it) {
                is ApiResult.QuotaExceeded -> ApiResult.QuotaExceeded
                is ApiResult.Unauthorized -> ApiResult.Unauthorized
                is ApiResult.Error -> ApiResult.Error(it.message)
                is ApiResult.Ok -> ApiResult.Ok(0)
            }
        }
        var applied = 0
        val files = runCatching { json.parseToJsonElement(body).jsonObject["files"]?.jsonArray }.getOrNull()
        if (files != null) {
            for (el in files) {
                val o = el as? JsonObject ?: continue
                val fileId = o["id"]?.jsonPrimitive?.content.orEmpty()
                val name = o["name"]?.jsonPrimitive?.content.orEmpty()
                if (fileId.isNotBlank() && name.startsWith("recipe_") && name.endsWith(".json")) {
                    val assetId = name.removePrefix("recipe_").removeSuffix(".json")
                    val (dc, content) = requestWithBackoff("GET", "$DRIVE_API_BASE/files/$fileId?alt=media", null, token)
                    if (dc == 401) return ApiResult.Unauthorized
                    if (dc in 200..299 && content.isNotBlank()) {
                        val remoteRecipe = runCatching {
                            json.decodeFromString<com.cleanlr.model.EditRecipe>(content)
                        }.getOrNull() ?: continue
                        val mergeRes = mergeRemoteRecipeWithBase(store, assetId, remoteRecipe)
                        val normalizedRemote = remoteRecipe.syncLegacyFields().copy(
                            assetId = mergeRes.merged.assetId,
                            version = mergeRes.merged.version,
                            updatedAt = mergeRes.merged.updatedAt
                        )
                        val shouldPushBack = mergeRes.hadSectionConflicts ||
                            (mergeRes.merged != remoteRecipe && mergeRes.merged != normalizedRemote)
                        if (shouldPushBack) {
                            val mergedJson = json.encodeToString(com.cleanlr.model.EditRecipe.serializer(), mergeRes.merged)
                            when (upsertAppDataJson(token, name, mergedJson)) {
                                is ApiResult.Ok -> saveSyncBaseRecipe(assetId, mergeRes.merged)
                                is ApiResult.Unauthorized -> {
                                    store.enqueueSyncOperation("recipe", assetId, "UPSERT", mergedJson)
                                    return ApiResult.Unauthorized
                                }
                                is ApiResult.QuotaExceeded -> {
                                    store.enqueueSyncOperation("recipe", assetId, "UPSERT", mergedJson)
                                    return ApiResult.QuotaExceeded
                                }
                                is ApiResult.Error -> {
                                    store.enqueueSyncOperation("recipe", assetId, "UPSERT", mergedJson)
                                }
                            }
                        }
                        applied++
                    }
                }
            }
        }
        return ApiResult.Ok(applied)
    }

    /**
     * Resolves remote recipe syncs non-destructively against local edits and the last-synced
     * ancestor using [RecipeDeltaMerger.merge], then persists the merged recipe and updates the
     * synced baseline snapshot.
     */
    internal fun mergeRemoteRecipeWithBase(
        store: LocalDocumentStore,
        assetId: String,
        remote: com.cleanlr.model.EditRecipe
    ): RecipeDeltaMerger.MergeResult {
        val local = store.loadRecipeDirect(assetId)
        if (local == null) {
            store.saveRecipeDirect(assetId, remote)
            saveSyncBaseRecipe(assetId, remote)
            return RecipeDeltaMerger.MergeResult(
                merged = remote,
                hadSectionConflicts = false,
                mergedSectionsFromRemote = listOf("all")
            )
        }
        val base = loadSyncBaseRecipe(assetId) ?: com.cleanlr.model.EditRecipe(assetId = assetId)
        val mergeResult = RecipeDeltaMerger.merge(base = base, local = local, remote = remote)
        store.saveRecipeDirect(assetId, mergeResult.merged)
        saveSyncBaseRecipe(assetId, mergeResult.merged)
        if (mergeResult.hadSectionConflicts || mergeResult.mergedSectionsFromRemote.isNotEmpty()) {
            android.util.Log.d(
                "GoogleDriveSyncClient",
                "Merged remote recipe for $assetId (conflicts=${mergeResult.hadSectionConflicts}, remoteSections=${mergeResult.mergedSectionsFromRemote})"
            )
        }
        return mergeResult
    }

    private fun syncBaseFile(assetId: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(assetId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val dir = File(context.filesDir, "drive_sync_base")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "$digest.json")
    }

    private fun loadSyncBaseRecipe(assetId: String): com.cleanlr.model.EditRecipe? = runCatching {
        val file = syncBaseFile(assetId)
        if (!file.exists()) return null
        json.decodeFromString<com.cleanlr.model.EditRecipe>(file.readText())
    }.getOrNull()

    private fun saveSyncBaseRecipe(assetId: String, recipe: com.cleanlr.model.EditRecipe) {
        runCatching {
            syncBaseFile(assetId).writeText(json.encodeToString(recipe))
        }
    }

    private suspend fun initiateResumableSession(
        token: String,
        metadataJson: String,
        mimeType: String,
        totalSize: Long
    ): ApiResult<String> {
        val conn = (URL("$DRIVE_UPLOAD_BASE/files?uploadType=resumable").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10000
            readTimeout = 15000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("X-Upload-Content-Type", mimeType)
            setRequestProperty("X-Upload-Content-Length", totalSize.toString())
            doOutput = true
            OutputStreamWriter(outputStream, Charsets.UTF_8).use { it.write(metadataJson) }
        }
        val code = conn.responseCode
        val location = conn.getHeaderField("Location")
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code in 200..299 && !location.isNullOrBlank()) return ApiResult.Ok(location)
        return classifyResponse(code, body)
    }

    private fun probeResumableOffset(sessionUri: String, totalSize: Long): Long? = runCatching {
        val conn = (URL(sessionUri).openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            connectTimeout = 8000
            readTimeout = 10000
            setRequestProperty("Content-Range", "bytes */$totalSize")
            setFixedLengthStreamingMode(0)
            doOutput = true
        }
        val code = conn.responseCode
        val range = conn.getHeaderField("Range")
        conn.disconnect()
        when (code) {
            308 -> range?.substringAfter('-')?.toLongOrNull()?.plus(1L) ?: 0L
            200, 201 -> totalSize
            else -> null
        }
    }.getOrNull()

    private suspend fun uploadChunkWithBackoff(
        sessionUri: String,
        buffer: ByteArray,
        length: Int,
        startByte: Long,
        endByte: Long,
        totalSize: Long,
        mimeType: String
    ): ApiResult<Unit> {
        var backoffMs = 1000L
        repeat(3) { attempt ->
            val conn = (URL(sessionUri).openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                connectTimeout = 12000
                readTimeout = 30000
                setRequestProperty("Content-Type", mimeType)
                setRequestProperty("Content-Range", "bytes $startByte-$endByte/$totalSize")
                setFixedLengthStreamingMode(length)
                doOutput = true
                outputStream.use { it.write(buffer, 0, length) }
            }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()
            if (code in 200..299 || code == 308) return ApiResult.Ok(Unit)
            if (code == 401) return ApiResult.Unauthorized
            if (code == 403 && body.contains("storageQuotaExceeded", ignoreCase = true)) {
                return ApiResult.QuotaExceeded
            }
            if ((code == 429 || code in 500..599) && attempt < 2) {
                delay(backoffMs)
                backoffMs *= 2
            } else {
                return ApiResult.Error("HTTP $code: ${body.take(120)}")
            }
        }
        return ApiResult.Error("Chunk upload failed after retries")
    }

    private suspend fun requestWithBackoff(
        method: String,
        urlStr: String,
        body: String?,
        token: String,
        contentType: String = "application/json; charset=UTF-8"
    ): Pair<Int, String> {
        var backoffMs = 1000L
        var lastCode = 0
        var lastText = ""
        repeat(3) { attempt ->
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 8000
                readTimeout = 15000
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Type", contentType)
                doInput = true
                if (body != null) {
                    doOutput = true
                    OutputStreamWriter(outputStream, Charsets.UTF_8).use { it.write(body) }
                }
            }
            lastCode = conn.responseCode
            val stream = if (lastCode in 200..299) conn.inputStream else conn.errorStream
            lastText = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()
            if ((lastCode == 429 || lastCode in 500..599) && attempt < 2) {
                delay(backoffMs)
                backoffMs *= 2
            } else {
                return lastCode to lastText
            }
        }
        return lastCode to lastText
    }

    private fun classifyResponse(code: Int, body: String): ApiResult<String> = when {
        code in 200..299 -> ApiResult.Ok(body)
        code == 401 -> ApiResult.Unauthorized
        code == 403 && body.contains("storageQuotaExceeded", ignoreCase = true) -> ApiResult.QuotaExceeded
        else -> ApiResult.Error("HTTP $code: ${body.take(140)}")
    }

    private fun skipFully(input: InputStream, bytesToSkip: Long) {
        var rem = bytesToSkip
        while (rem > 0L) {
            val skipped = input.skip(rem)
            if (skipped <= 0L) break
            rem -= skipped
        }
    }

    private fun readChunkFully(input: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val n = input.read(buffer, total, buffer.size - total)
            if (n == -1) break
            total += n
        }
        return total
    }
}
