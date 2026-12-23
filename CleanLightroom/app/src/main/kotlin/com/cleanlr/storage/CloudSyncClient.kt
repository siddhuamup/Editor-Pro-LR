package com.cleanlr.storage

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

@Serializable
data class CloudSessionState(
    val serverBaseUrl: String = "http://10.0.2.2:8000",
    val accessToken: String = "",
    val email: String = "",
    val planTier: String = "free",
    val aiCredits: Int = 25
) {
    val isSignedIn: Boolean get() = accessToken.isNotBlank()
}

/**
 * Clean-Room HTTP Client connecting Android LocalDocumentStore (SQLite SyncOutbox)
 * to the user-owned FastAPI backend (`CleanLightroom/server/cloud_app.py`).
 */
class CloudSyncClient(private val context: Context) {

    private val prefs by lazy {
        context.getSharedPreferences("cleanlr_cloud_session", Context.MODE_PRIVATE)
    }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun loadSession(): CloudSessionState = CloudSessionState(
        serverBaseUrl = prefs.getString("server_url", "http://10.0.2.2:8000").orEmpty().ifBlank { "http://10.0.2.2:8000" },
        accessToken = prefs.getString("access_token", "").orEmpty(),
        email = prefs.getString("email", "").orEmpty(),
        planTier = prefs.getString("plan_tier", "free").orEmpty(),
        aiCredits = prefs.getInt("ai_credits", 25)
    )

    fun saveSession(state: CloudSessionState) {
        prefs.edit()
            .putString("server_url", state.serverBaseUrl.trimEnd('/'))
            .putString("access_token", state.accessToken)
            .putString("email", state.email)
            .putString("plan_tier", state.planTier)
            .putInt("ai_credits", state.aiCredits)
            .apply()
    }

    fun signOut() {
        prefs.edit().remove("access_token").remove("email").apply()
    }

    suspend fun login(baseUrl: String, email: String, password: String): Result<CloudSessionState> =
        authPost(
            baseUrl,
            "/v1/auth/login",
            buildJsonObject {
                put("email", email)
                put("password", password)
            }.toString()
        )

    suspend fun register(baseUrl: String, email: String, password: String, displayName: String = ""): Result<CloudSessionState> =
        authPost(
            baseUrl,
            "/v1/auth/register",
            buildJsonObject {
                put("email", email)
                put("password", password)
                put("display_name", displayName)
            }.toString()
        )

    private suspend fun authPost(baseUrl: String, path: String, bodyJson: String): Result<CloudSessionState> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanBase = baseUrl.trimEnd('/')
                val (code, respText) = request("POST", "$cleanBase$path", bodyJson, null)
                if (code !in 200..299) throw IllegalStateException("HTTP $code: $respText")
                val obj = json.parseToJsonElement(respText).jsonObject
                val token = obj["access_token"]?.jsonPrimitive?.content.orEmpty()
                val userObj = obj["user"]?.jsonObject
                val state = CloudSessionState(
                    serverBaseUrl = cleanBase,
                    accessToken = token,
                    email = userObj?.get("email")?.jsonPrimitive?.content.orEmpty(),
                    planTier = userObj?.get("plan_tier")?.jsonPrimitive?.content ?: "free",
                    aiCredits = userObj?.get("ai_credits")?.jsonPrimitive?.content?.toIntOrNull() ?: 25
                )
                saveSession(state)
                state
            }
        }

    /**
     * Flushes all queued [SyncOutboxRecord] rows to `/v1/sync/push` and marks applied ops completed.
     */
    suspend fun pushPendingOutbox(store: LocalDocumentStore): Result<Int> = withContext(Dispatchers.IO) {
        val session = loadSession()
        if (!session.isSignedIn) return@withContext Result.failure(IllegalStateException("Not signed in"))
        val ops = store.getPendingSyncOperations(limit = 50)
        if (ops.isEmpty()) return@withContext Result.success(0)

        runCatching {
            val opsJson = ops.joinToString(",") { op ->
                val parsedPayload = runCatching {
                    json.parseToJsonElement(op.payloadJson.ifBlank { "{}" })
                }.getOrElse { JsonObject(emptyMap()) }
                val payloadObj = if (op.entityType == "recipe") {
                    buildJsonObject { put("recipe", parsedPayload) }
                } else if (parsedPayload is JsonObject) {
                    parsedPayload
                } else {
                    buildJsonObject { put("value", parsedPayload) }
                }
                buildJsonObject {
                    put("op_id", op.opId)
                    put("entity_type", op.entityType)
                    put("entity_id", op.entityId)
                    put("operation", op.operation)
                    put("base_rev", 0)
                    put("payload", payloadObj)
                }.toString()
            }
            val (code, respText) = request("POST", "${session.serverBaseUrl}/v1/sync/push", """{"ops":[$opsJson]}""", session.accessToken)
            if (code !in 200..299) throw IllegalStateException("Sync push failed HTTP $code: $respText")
            val appliedIds = ops.map { it.opId }
            store.markSyncOperationsCompleted(appliedIds)
            appliedIds.size
        }
    }

    suspend fun createSharedGalleryLink(title: String, assetIds: List<String>): Result<String> =
        withContext(Dispatchers.IO) {
            val session = loadSession()
            if (!session.isSignedIn) return@withContext Result.failure(IllegalStateException("Sign in to publish Web Gallery"))
            runCatching {
                val idsJson = json.encodeToString(assetIds)
                val body = """{"title":${json.encodeToString(title)},"asset_ids":$idsJson,"allow_download":false,"allow_comments":true}"""
                val (code, respText) = request("POST", "${session.serverBaseUrl}/v1/shares", body, session.accessToken)
                if (code !in 200..299) throw IllegalStateException("Share failed HTTP $code: $respText")
                val obj = json.parseToJsonElement(respText).jsonObject
                obj["public_url"]?.jsonPrimitive?.content ?: throw IllegalStateException("Missing public_url")
            }
        }

    private fun request(method: String, urlStr: String, body: String?, bearerToken: String?): Pair<Int, String> {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 8000
            readTimeout = 12000
            setRequestProperty("Content-Type", "application/json")
            if (!bearerToken.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $bearerToken")
            }
            doInput = true
            if (body != null) {
                doOutput = true
                OutputStreamWriter(outputStream, Charsets.UTF_8).use { it.write(body) }
            }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        return code to text
    }
}
