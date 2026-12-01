package io.github.h4ndbask3t.healthconnectbridge

import android.app.Activity
import android.content.Context
import com.microsoft.identity.client.AcquireTokenSilentParameters
import com.microsoft.identity.client.AuthenticationCallback
import com.microsoft.identity.client.IAuthenticationResult
import com.microsoft.identity.client.ISingleAccountPublicClientApplication
import com.microsoft.identity.client.PublicClientApplication
import com.microsoft.identity.client.SignInParameters
import com.microsoft.identity.client.exception.MsalException
import com.microsoft.identity.client.exception.MsalUiRequiredException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** MSAL single-account wrapper. Personal Microsoft account, delegated Files.Read. */
object Auth {
    @Volatile private var app: ISingleAccountPublicClientApplication? = null

    /**
     * Build-time default client ID (bridge.msal.clientId; empty in the public build, so the user pastes
     * the Application (client) ID of their own Entra registration on the setup screen).
     */
    val DEFAULT_CLIENT_ID: String = BuildConfig.MSAL_CLIENT_ID
    fun isValidClientId(id: String?): Boolean = Config.isValidClientId(id)

    class ClientIdMissing : IllegalStateException("Enter your Entra Application (client) ID on the setup screen first.")
    class NotConfigured : IllegalStateException(
        "OneDrive sign-in isn't configured in this build: set bridge.msal.signatureHash (see docs/setup/microsoft.md).")

    /**
     * MSAL configuration, generated (no res/raw template): personal Microsoft accounts ("consumers"),
     * redirect msauth://<package>/<URL-encoded signature hash>. Pure; unit-tested.
     */
    fun msalConfigJson(clientId: String, packageName: String, signatureHash: String): String =
        org.json.JSONObject()
            .put("client_id", clientId)
            .put("authorization_user_agent", "DEFAULT")
            .put("redirect_uri", "msauth://$packageName/" + java.net.URLEncoder.encode(signatureHash, "UTF-8"))
            .put("account_mode", "SINGLE")
            .put("broker_redirect_uri_registered", false)
            .put("authorities", org.json.JSONArray().put(org.json.JSONObject()
                .put("type", "AAD")
                .put("audience", org.json.JSONObject().put("type", "PersonalMicrosoftAccount").put("tenant_id", "consumers"))
                .put("default", true)))
            .toString()

    /** Synchronous MSAL creation must run off the main thread. Config file is regenerated for the effective client ID. */
    suspend fun app(ctx: Context): ISingleAccountPublicClientApplication = app ?: withContext(Dispatchers.IO) {
        synchronized(this@Auth) {
            app ?: run {
                val c = ctx.applicationContext
                if (BuildConfig.MSAL_SIGNATURE_HASH.isEmpty()) throw NotConfigured()
                val custom = clientId(c).takeIf { isValidClientId(it) } ?: throw ClientIdMissing()
                val f = java.io.File(c.filesDir, "msal_config.json")
                f.writeText(msalConfigJson(custom, c.packageName, BuildConfig.MSAL_SIGNATURE_HASH))
                PublicClientApplication.createSingleAccountPublicClientApplication(c, f)
            }.also { app = it }
        }
    }

    /** Save / switch the Entra app registration. Signs out of the old one first. Returns false if not a GUID. */
    suspend fun setClientId(ctx: Context, id: String?): Boolean {
        val v = id?.trim().orEmpty()
        if (v.isNotEmpty() && !isValidClientId(v)) return false
        signOut(ctx)
        Prefs.setClientId(ctx, v.takeIf { it.isNotEmpty() && !it.equals(DEFAULT_CLIENT_ID, ignoreCase = true) })
        synchronized(this) { app = null }
        return true
    }

    fun clientId(ctx: Context): String = Prefs.clientId(ctx) ?: DEFAULT_CLIENT_ID
    fun hasClientId(ctx: Context): Boolean = isValidClientId(clientId(ctx))

    suspend fun accountName(ctx: Context): String? = withContext(Dispatchers.IO) {
        runCatching { app(ctx).currentAccount?.currentAccount?.username }.getOrNull()
    }

    /** Interactive sign-in (once). Opens a browser tab; returns the signed-in username. */
    suspend fun signIn(activity: Activity): String {
        val a = app(activity)
        withContext(Dispatchers.IO) { runCatching { a.signOut() } }   // single-account: clear any stale account
        return suspendCancellableCoroutine { cont ->
            a.signIn(
                SignInParameters.builder()
                    .withActivity(activity)
                    .withScopes(Config.GRAPH_SCOPES)
                    .withCallback(object : AuthenticationCallback {
                        override fun onSuccess(r: IAuthenticationResult) { cont.resume(r.account.username) }
                        override fun onError(e: MsalException) { cont.resumeWithException(e) }
                        override fun onCancel() { cont.resumeWithException(IllegalStateException("Sign-in cancelled")) }
                    })
                    .build()
            )
        }
    }

    suspend fun signOut(ctx: Context) = withContext(Dispatchers.IO) { runCatching { app(ctx).signOut() } }

    /** Background token. Returns null if the user must sign in again (MsalUiRequiredException / no account). */
    suspend fun silentToken(ctx: Context): String? = withContext(Dispatchers.IO) {
        val a = app(ctx)
        val account = a.currentAccount?.currentAccount ?: return@withContext null
        try {
            a.acquireTokenSilent(
                AcquireTokenSilentParameters.Builder()
                    .forAccount(account)
                    .fromAuthority(account.authority)
                    .withScopes(Config.GRAPH_SCOPES)
                    .build()
            ).accessToken
        } catch (e: MsalUiRequiredException) {
            null
        }
    }
}
