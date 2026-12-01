package io.github.h4ndbask3t.healthconnectbridge

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigTest {
    @Test fun clientIdMustBeAGuid() {
        assertTrue(Config.isValidClientId("1234abcd-12ab-34cd-56ef-1234567890ab"))
        assertTrue(Config.isValidClientId("  1234ABCD-12AB-34CD-56EF-1234567890AB "))
        assertFalse(Config.isValidClientId(""))
        assertFalse(Config.isValidClientId(null))
        assertFalse(Config.isValidClientId("not-a-guid"))
        assertFalse(Config.isValidClientId("1234abcd12ab34cd56ef1234567890ab"))
    }

    @Test fun fixedNames() {
        assertEquals("hcbridge-sync", Config.WORK_NAME)
        assertEquals("https://www.googleapis.com/auth/drive.readonly", Config.GDRIVE_SCOPE)
        assertTrue(Regex("[a-z0-9]{1,16}").matches(Config.RECORD_ID_PREFIX))
    }

    @Test fun msalConfigIsPersonalAccountsWithEncodedRedirect() {
        val o = JSONObject(Auth.msalConfigJson("1234abcd-12ab-34cd-56ef-1234567890ab", "com.example.app", "Ab/c+d="))
        assertEquals("1234abcd-12ab-34cd-56ef-1234567890ab", o.getString("client_id"))
        assertEquals("msauth://com.example.app/Ab%2Fc%2Bd%3D", o.getString("redirect_uri"))
        val aud = o.getJSONArray("authorities").getJSONObject(0).getJSONObject("audience")
        assertEquals("PersonalMicrosoftAccount", aud.getString("type"))
        assertEquals("consumers", aud.getString("tenant_id"))
        assertEquals("SINGLE", o.getString("account_mode"))
    }
}
