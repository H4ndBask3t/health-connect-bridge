package io.github.h4ndbask3t.healthconnectbridge

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android side of Dropbox PKCE. The refresh token is kept in [SecureStore] (Android Keystore);
 * short-lived access tokens are only cached in memory.
 */
object DropboxAuth {
    private const val REFRESH = "dropbox_refresh_token"
    @Volatile private var cached: DropboxPkce.Tokens? = null

    val appKey: String get() = BuildConfig.DROPBOX_APP_KEY
    fun isConfigured() = appKey.isNotEmpty()
    fun isConnected(c: Context) = SecureStore.has(c, REFRESH)

    /** Opens the Dropbox consent page in the browser. */
    fun start(activity: Activity) {
        check(isConfigured()) { "Dropbox isn't configured in this build: set bridge.dropbox.appKey (see docs/setup/dropbox.md)." }
        val verifier = DropboxPkce.newVerifier()
        val state = DropboxPkce.newState()
        Prefs.setDropboxPending(activity, verifier, state)
        val url = DropboxPkce.authorizeUrl(appKey, DropboxPkce.redirectUri(activity.packageName), verifier, state)
        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    /** Handles <applicationId>://dropbox-auth?code=...&state=... */
    suspend fun finish(c: Context, redirect: Uri) = withContext(Dispatchers.IO) {
        val (verifier, state) = Prefs.dropboxPending(c)
        val query = redirect.queryParameterNames.associateWith { redirect.getQueryParameter(it) }
        Prefs.setDropboxPending(c, null, null)   // one use only
        val code = DropboxPkce.codeFromRedirect(query, state)
        val body = DropboxPkce.codeExchangeBody(appKey, code, requireNotNull(verifier), DropboxPkce.redirectUri(c.packageName))
        val t = DropboxPkce.parseTokens(postForm(DropboxPkce.TOKEN, body), now())
        SecureStore.put(c, REFRESH, requireNotNull(t.refreshToken) { "Dropbox returned no refresh token" })
        cached = t
    }

    /** Fresh access token for background sync, or null when the user must connect again. */
    suspend fun accessToken(c: Context): String? = withContext(Dispatchers.IO) {
        cached?.takeIf { it.expiresAtEpochSec > now() }?.let { return@withContext it.accessToken }
        val refresh = SecureStore.get(c, REFRESH) ?: return@withContext null
        try {
            DropboxPkce.parseTokens(postForm(DropboxPkce.TOKEN, DropboxPkce.refreshBody(appKey, refresh)), now())
                .also { cached = it }.accessToken
        } catch (e: HttpError) {
            if (e.code == 400 || e.code == 401) { cached = null; null } else throw e   // revoked / invalid_grant
        }
    }

    fun invalidate() { cached = null }

    suspend fun disconnect(c: Context) = withContext(Dispatchers.IO) {
        val t = cached?.accessToken
        if (t != null) runCatching {
            Http.request("POST", "https://api.dropboxapi.com/2/auth/token/revoke", headers = mapOf("Authorization" to "Bearer $t"))
        }
        cached = null
        SecureStore.remove(c, REFRESH)
    }

    private fun postForm(url: String, body: String): String = Http.request(
        "POST", url, headers = mapOf("Content-Type" to "application/x-www-form-urlencoded"),
        body = body.toByteArray(Charsets.UTF_8),
    ).body

    private fun now() = System.currentTimeMillis() / 1000
}

/** Receives the Dropbox OAuth redirect, finishes the exchange, returns to settings. No UI of its own. */
class DropboxAuthActivity : androidx.activity.ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = intent?.data
        if (data == null) { finish(); return }
        lifecycleScope.launch {
            val msg = runCatching { DropboxAuth.finish(applicationContext, data) }.fold(
                onSuccess = {
                    Prefs.setActiveSources(applicationContext,
                        SourceConfig.toggle(Prefs.activeSources(applicationContext), SourceId.DROPBOX, true, Prefs.multipleSources(applicationContext)))
                    SyncWorker.schedule(applicationContext); SyncWorker.syncNow(applicationContext)
                    "Dropbox connected"
                },
                onFailure = { "Dropbox connection failed: ${it.message}" },
            )
            Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show()
            startActivity(Intent(this@DropboxAuthActivity, SetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            finish()
        }
    }
}
