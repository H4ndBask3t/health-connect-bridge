package io.github.h4ndbask3t.healthconnectbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder
import java.time.OffsetDateTime

class DropboxTest {
    @Test fun pkceChallengeMatchesRfc7636Example() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", DropboxPkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
    }

    @Test fun verifierAndStateAreRandomAndWellFormed() {
        val v = DropboxPkce.newVerifier()
        assertTrue(Regex("^[A-Za-z0-9._~-]{64}$").matches(v))
        assertNotEquals(v, DropboxPkce.newVerifier())
        assertNotEquals(DropboxPkce.newState(), DropboxPkce.newState())
    }

    @Test fun authorizeUrlHasPkceOfflineAndNoSecret() {
        val url = DropboxPkce.authorizeUrl("appkey123", DropboxPkce.redirectUri("com.example.app"), "v".repeat(64), "st")
        val q = url.substringAfter('?').split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        assertTrue(url.startsWith("https://www.dropbox.com/oauth2/authorize?"))
        assertEquals("appkey123", q["client_id"]); assertEquals("code", q["response_type"])
        assertEquals("S256", q["code_challenge_method"]); assertEquals(DropboxPkce.challenge("v".repeat(64)), q["code_challenge"])
        assertEquals("offline", q["token_access_type"]); assertEquals("com.example.app://dropbox-auth", q["redirect_uri"])
        assertEquals("st", q["state"]); assertEquals("files.metadata.read files.content.read", q["scope"])
        assertNull(q["client_secret"])
        assertTrue(DropboxPkce.codeExchangeBody("k", "c", "ver", "r://x").contains("code_verifier=ver"))
        assertTrue(DropboxPkce.refreshBody("k", "rt").startsWith("grant_type=refresh_token&refresh_token=rt"))
    }

    @Test fun redirectChecksStateAndErrors() {
        assertEquals("abc", DropboxPkce.codeFromRedirect(mapOf("code" to "abc", "state" to "s1"), "s1"))
        assertThrows(IllegalArgumentException::class.java) { DropboxPkce.codeFromRedirect(mapOf("code" to "abc", "state" to "evil"), "s1") }
        assertThrows(IllegalArgumentException::class.java) { DropboxPkce.codeFromRedirect(mapOf("code" to "abc", "state" to "s1"), null) }
        assertThrows(IllegalStateException::class.java) {
            DropboxPkce.codeFromRedirect(mapOf("error" to "access_denied", "state" to "s1"), "s1")
        }
    }

    @Test fun tokenParsing() {
        val t = DropboxPkce.parseTokens("""{"access_token":"sl.A","expires_in":14400,"token_type":"bearer","refresh_token":"R"}""", 1000)
        assertEquals("sl.A", t.accessToken); assertEquals("R", t.refreshToken); assertEquals(1000 + 14400 - 60L, t.expiresAtEpochSec)
        assertNull(DropboxPkce.parseTokens("""{"access_token":"sl.B","expires_in":100}""", 0).refreshToken)
    }

    @Test fun listFolderParsingSkipsFoldersAndFollowsCursor() {
        val (files, cursor) = Dropbox.parseListFolder("""{"entries":[
          {".tag":"file","name":"2026-11-29.json","id":"id:a1","rev":"015f","server_modified":"2026-11-30T03:15:00Z","content_hash":"h"},
          {".tag":"folder","name":"old","id":"id:f1"},
          {".tag":"deleted","name":"2026-11-01.json"}],"cursor":"C1","has_more":true}""")
        assertEquals(listOf("2026-11-29.json"), files.map { it.name })
        assertEquals("015f", files[0].eTag); assertEquals("id:a1", files[0].ref)
        assertEquals(OffsetDateTime.parse("2026-11-30T03:15:00Z").toEpochSecond(), files[0].lastModifiedEpochSec)
        assertEquals("C1", cursor)
        assertNull(Dropbox.parseListFolder("""{"entries":[],"cursor":"C2","has_more":false}""").second)
    }

    @Test fun apiArgIsAsciiAndPathsNormalized() {
        assertEquals("{\"path\":\"/caf\\u00e9\"}", Dropbox.asciiJson("{\"path\":\"/café\"}"))
        assertEquals("/HealthBridge/inbox", SourceConfig.normalizeDropboxPath(" HealthBridge//inbox/ ", "/x"))
        assertEquals("/x", SourceConfig.normalizeDropboxPath("", "/x"))
    }
}
