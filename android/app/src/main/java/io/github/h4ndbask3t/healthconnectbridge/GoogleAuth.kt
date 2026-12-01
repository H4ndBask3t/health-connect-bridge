package io.github.h4ndbask3t.healthconnectbridge

import android.accounts.Account
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.tasks.await

/**
 * Google Drive authorization with Play services AuthorizationClient (play-services-auth).
 * No sign-in/ID token is needed (we only call Drive), so Credential Manager isn't used: the
 * AuthorizationClient shows Google's own account picker + consent once, then hands out fresh
 * access tokens silently (also from WorkManager). Android OAuth client = package + SHA-1, no secret.
 */
object GoogleAuth {
    private val SCOPES = listOf(Scope(Config.GDRIVE_SCOPE))

    private fun request(ctx: Context): AuthorizationRequest = AuthorizationRequest.builder()
        .setRequestedScopes(SCOPES)
        .apply { Prefs.googleAccount(ctx)?.let { setAccount(Account(it, "com.google")) } }
        .build()

    /** If the result hasResolution(), launch its pendingIntent (account picker / consent). */
    suspend fun authorize(ctx: Context): AuthorizationResult =
        Identity.getAuthorizationClient(ctx).authorize(request(ctx)).await()

    fun resultFromIntent(ctx: Context, data: Intent?): AuthorizationResult =
        Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(data)

    /** Background token, or null when the user has to open the app and connect again. */
    suspend fun silentToken(ctx: Context): String? {
        val r = authorize(ctx.applicationContext)
        return if (r.hasResolution()) null else r.accessToken
    }

    /** Drops a rejected (401) token from the Play services cache so the next authorize() mints a new one. */
    suspend fun clearToken(ctx: Context, token: String) {
        runCatching {
            Identity.getAuthorizationClient(ctx).clearToken(ClearTokenRequest.builder().setToken(token).build()).await()
        }
    }

    suspend fun disconnect(ctx: Context) {
        val email = Prefs.googleAccount(ctx)
        if (email != null) runCatching {
            Identity.getAuthorizationClient(ctx).revokeAccess(
                RevokeAccessRequest.builder().setAccount(Account(email, "com.google")).setScopes(SCOPES).build()
            ).await()
        }
        Prefs.setGoogleAccount(ctx, null)
    }
}
