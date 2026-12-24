package com.cleanlr.storage

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Android Google Sign-In / OAuth 2.0 AuthorizationClient helper for optional Google Drive backup.
 *
 * Strictly requests ONLY non-restricted scopes:
 *  - `drive.file` (StudioRAW_Photos folder created by this app)
 *  - `drive.appdata` (hidden appDataFolder for non-destructive JSON recipes & presets)
 */
object GoogleDriveAuthHelper {

    sealed class DriveAuthState {
        data class Authorized(val accessToken: String, val accountEmail: String) : DriveAuthState()
        data class NeedsConsent(val intentSender: IntentSender) : DriveAuthState()
        data class Failed(val message: String) : DriveAuthState()
    }

    private fun buildDriveAuthRequest(): AuthorizationRequest {
        val scopes = listOf(
            Scope(GoogleDriveSyncClient.SCOPE_DRIVE_FILE),
            Scope(GoogleDriveSyncClient.SCOPE_DRIVE_APPDATA)
        )
        return AuthorizationRequest.builder()
            .setRequestedScopes(scopes)
            .build()
    }

    /**
     * Initiates Google Drive OAuth authorization via Play Services [Identity.getAuthorizationClient].
     * Returns [DriveAuthState.NeedsConsent] if the user needs to pick an account or grant consent,
     * or [DriveAuthState.Authorized] immediately if consent was already granted.
     */
    suspend fun requestAuthorization(context: Context): DriveAuthState {
        val authResult = runCatching {
            suspendCancellableCoroutine { cont ->
                Identity.getAuthorizationClient(context)
                    .authorize(buildDriveAuthRequest())
                    .addOnSuccessListener { result ->
                        if (cont.isActive) cont.resume(Result.success(result))
                    }
                    .addOnFailureListener { ex ->
                        if (cont.isActive) cont.resume(Result.failure(ex))
                    }
            }
        }.getOrElse { Result.failure(it) }

        val result = authResult.getOrElse { ex ->
            return DriveAuthState.Failed(formatPlayServicesError(ex))
        }

        if (result.hasResolution()) {
            val sender = result.pendingIntent?.intentSender
                ?: return DriveAuthState.Failed("Google authorization UI unavailable on this device.")
            return DriveAuthState.NeedsConsent(sender)
        }

        val token = result.accessToken
        if (token.isNullOrBlank()) {
            return DriveAuthState.Failed("Google Drive did not return an access token.")
        }

        val client = GoogleDriveSyncClient(context)
        val email = result.toGoogleSignInAccount()?.email?.takeIf { it.isNotBlank() }
            ?: client.fetchAccountEmail(token)
        client.saveOAuthToken(email, token)
        return DriveAuthState.Authorized(accessToken = token, accountEmail = email)
    }

    /**
     * Completes the OAuth consent flow after StartIntentSenderForResult returns.
     */
    suspend fun handleConsentResult(
        context: Context,
        resultCode: Int,
        data: Intent?
    ): DriveAuthState {
        if (resultCode != Activity.RESULT_OK || data == null) {
            return DriveAuthState.Failed("Google Drive sign-in canceled.")
        }
        val authResult = runCatching {
            Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
        }.getOrElse { ex ->
            return DriveAuthState.Failed(formatPlayServicesError(ex))
        }

        val token = authResult.accessToken
        if (token.isNullOrBlank()) {
            return DriveAuthState.Failed("Authorization completed without an access token.")
        }

        val client = GoogleDriveSyncClient(context)
        val email = authResult.toGoogleSignInAccount()?.email?.takeIf { it.isNotBlank() }
            ?: client.fetchAccountEmail(token)
        client.saveOAuthToken(email, token)
        return DriveAuthState.Authorized(accessToken = token, accountEmail = email)
    }

    /**
     * Attempts a silent background token refresh (no UI) when a 1-hour OAuth access token expires.
     * Returns the fresh access token if silent refresh succeeds, or null if interactive re-consent is needed.
     */
    suspend fun trySilentTokenRefresh(context: Context): String? {
        val result = runCatching {
            suspendCancellableCoroutine { cont ->
                Identity.getAuthorizationClient(context)
                    .authorize(buildDriveAuthRequest())
                    .addOnSuccessListener { res ->
                        if (cont.isActive) cont.resume(res)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(null)
                    }
            }
        }.getOrNull() ?: return null

        if (result.hasResolution()) return null
        val freshToken = result.accessToken?.takeIf { it.isNotBlank() } ?: return null
        val client = GoogleDriveSyncClient(context)
        val existingEmail = client.loadConfig().accountEmail.ifBlank {
            result.toGoogleSignInAccount()?.email?.takeIf { it.isNotBlank() }
                ?: client.fetchAccountEmail(freshToken)
        }
        client.saveOAuthToken(existingEmail, freshToken)
        return freshToken
    }

    private fun formatPlayServicesError(ex: Throwable): String {
        if (ex is ApiException) {
            return when (ex.statusCode) {
                10 -> "OAuth setup required: add your keystore SHA-1 to Google Cloud Console Android OAuth Client (code 10)."
                16 -> "Google Drive sign-in canceled."
                7 -> "Network unavailable for Google sign-in."
                else -> "Google sign-in error (code ${ex.statusCode}): ${ex.localizedMessage ?: "unknown"}"
            }
        }
        return ex.localizedMessage ?: "Google Drive authorization failed."
    }
}
