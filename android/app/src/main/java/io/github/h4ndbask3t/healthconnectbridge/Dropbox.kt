package io.github.h4ndbask3t.healthconnectbridge

import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.OffsetDateTime
import java.util.Base64

/**
 * Dropbox OAuth 2 "code + PKCE" for a public client: app key only, no app secret in the APK.
 * Redirect URI = "<applicationId>://dropbox-auth" (register it in the Dropbox App Console).
 * Pure helpers, unit-tested; the Android side is in DropboxAuth.
 */
object DropboxPkce {
    const val AUTHORIZE = "https://www.dropbox.com/oauth2/authorize"
    const val TOKEN = "https://api.dropboxapi.com/oauth2/token"
    private val rnd = SecureRandom()
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"

    fun redirectUri(packageName: String) = "$packageName://dropbox-auth"

    /** RFC 7636 code_verifier: 64 unreserved characters. */
    fun newVerifier(): String = String(CharArray(64) { ALPHABET[rnd.nextInt(ALPHABET.length)] })
    fun newState(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(16).also { rnd.nextBytes(it) })

    /** S256 challenge = BASE64URL(SHA-256(ASCII(verifier))), no padding. */
    fun challenge(verifier: String): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun authorizeUrl(appKey: String, redirectUri: String, verifier: String, state: String): String =
        "$AUTHORIZE?client_id=${enc(appKey)}&response_type=code&token_access_type=offline" +
            "&code_challenge=${enc(challenge(verifier))}&code_challenge_method=S256" +
            "&redirect_uri=${enc(redirectUri)}&state=${enc(state)}&scope=${enc(Config.DROPBOX_SCOPES)}"

    fun codeExchangeBody(appKey: String, code: String, verifier: String, redirectUri: String) =
        "grant_type=authorization_code&code=${enc(code)}&code_verifier=${enc(verifier)}&client_id=${enc(appKey)}&redirect_uri=${enc(redirectUri)}"

    fun refreshBody(appKey: String, refreshToken: String) =
        "grant_type=refresh_token&refresh_token=${enc(refreshToken)}&client_id=${enc(appKey)}"

    data class Tokens(val accessToken: String, val expiresAtEpochSec: Long, val refreshToken: String?)

    fun parseTokens(body: String, nowEpochSec: Long): Tokens {
        val o = JSONObject(body)
        return Tokens(
            accessToken = o.getString("access_token"),
            expiresAtEpochSec = nowEpochSec + o.optLong("expires_in", 14_400L) - 60,   // refresh a minute early
            refreshToken = o.optString("refresh_token").ifEmpty { null },
        )
    }

    /**
     * Checks a redirect back from Dropbox. Returns the authorization code, or throws with a clear reason
     * (state mismatch = possible CSRF / stale attempt; error=access_denied = user said no).
     */
    fun codeFromRedirect(query: Map<String, String?>, expectedState: String?): String {
        query["error"]?.let { throw IllegalStateException("Dropbox: ${query["error_description"] ?: it}") }
        require(expectedState != null && query["state"] == expectedState) { "Dropbox sign-in expired or was not started here. Tap Connect again." }
        return requireNotNull(query["code"]?.takeIf { it.isNotEmpty() }) { "Dropbox returned no authorization code" }
    }
}

/** Minimal Dropbox API v2 client (files.metadata.read + files.content.read). Call off the main thread. */
class Dropbox(private val token: String) {

    /** Lists [path] ("" = root). A missing folder is an empty inbox. */
    fun listFolder(path: String): List<InboxFile> {
        val out = ArrayList<InboxFile>()
        var r = rpc("files/list_folder", JSONObject().put("path", path).put("recursive", false).put("limit", 2000))
            ?: return emptyList()
        while (true) {
            val (files, cursor) = parseListFolder(r)
            out += files
            r = cursor?.let { rpc("files/list_folder/continue", JSONObject().put("cursor", it)) } ?: break
        }
        return out
    }

    fun download(f: InboxFile): String {
        val arg = JSONObject().put("path", requireNotNull(f.ref) { "Dropbox file id missing" }).toString()
        return Http.request(
            "POST", "$CONTENT/files/download",
            headers = mapOf("Authorization" to "Bearer $token", "Dropbox-API-Arg" to asciiJson(arg),
                "Content-Type" to "application/octet-stream", "Accept" to "*/*"),
            body = ByteArray(0),
        ).body
    }

    /** RPC call; returns null for a 409 path/not_found (missing folder). */
    private fun rpc(endpoint: String, arg: JSONObject): String? = try {
        Http.request(
            "POST", "$API/$endpoint",
            headers = mapOf("Authorization" to "Bearer $token", "Content-Type" to "application/json"),
            body = arg.toString().toByteArray(Charsets.UTF_8),
        ).body
    } catch (e: HttpError) {
        if (e.code == 409 && e.message.orEmpty().contains("not_found")) null else throw e
    }

    companion object {
        const val API = "https://api.dropboxapi.com/2"
        const val CONTENT = "https://content.dropboxapi.com/2"

        /** Dropbox-API-Arg must be ASCII: escape non-ASCII as \\uXXXX. */
        fun asciiJson(s: String): String = buildString {
            s.forEach { ch -> if (ch.code < 0x7f) append(ch) else append("\\u%04x".format(ch.code)) }
        }

        /** One page: files only (folders/deleted skipped), and the cursor if has_more. */
        fun parseListFolder(body: String): Pair<List<InboxFile>, String?> {
            val o = JSONObject(body)
            val arr = o.optJSONArray("entries")
            val out = ArrayList<InboxFile>()
            if (arr != null) for (i in 0 until arr.length()) {
                val e = arr.getJSONObject(i)
                if (e.optString(".tag") != "file") continue
                val modified = e.optString("server_modified").ifEmpty { e.optString("client_modified") }
                out += InboxFile(
                    name = e.getString("name"),
                    eTag = e.optString("rev").ifEmpty { e.optString("content_hash") },
                    lastModifiedEpochSec = runCatching { OffsetDateTime.parse(modified).toEpochSecond() }.getOrDefault(0L),
                    downloadUrl = null,
                    ref = e.optString("id").ifEmpty { e.optString("path_lower") },
                )
            }
            val cursor = if (o.optBoolean("has_more")) o.optString("cursor").ifEmpty { null } else null
            return out to cursor
        }
    }
}
