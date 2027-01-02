package com.github.epsilon.accounts

import com.github.epsilon.accounts.types.CrackedAccount
import com.github.epsilon.accounts.types.MicrosoftAccount
import com.github.epsilon.accounts.types.SessionAccount
import com.github.epsilon.accounts.types.TheAlteningAccount
import com.github.epsilon.gui.screen.accounts.UuidFormat
import com.google.gson.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AccountRefactoringTest {

    @Test
    fun `account json round trip preserves legacy token fields and tolerates missing cache`() {
        val cracked = CrackedAccount("Steve").apply { cache.username = "Steve" }
        val crackedJson = JsonObject().also(cracked::write)
        val restoredCracked = Account.fromJson(crackedJson)
        assertTrue(restoredCracked is CrackedAccount)
        assertEquals("Steve", restoredCracked.username)
        assertEquals(cracked, restoredCracked)
        assertEquals(cracked.hashCode(), restoredCracked.hashCode())

        val session = SessionAccount("session-jwt-token").apply {
            cache.username = "Alex"
            cache.uuid = "0123456789abcdef0123456789abcdef"
        }
        val sessionJson = JsonObject().also(session::write)
        assertEquals("session-jwt-token", sessionJson.get("token").asString)
        val restoredSession = Account.fromJson(sessionJson)
        assertTrue(restoredSession is SessionAccount)
        assertEquals("session-jwt-token", restoredSession.getToken())
        assertEquals("Alex", restoredSession.username)
        assertEquals(session, restoredSession)
        assertEquals(session.hashCode(), restoredSession.hashCode())

        val altening = TheAlteningAccount("alt-token@alt.com").apply {
            cache.username = "AltUser"
            cache.uuid = "fedcba9876543210fedcba9876543210"
        }
        val alteningJson = JsonObject().also(altening::write)
        assertEquals("alt-token@alt.com", alteningJson.get("token").asString)
        val restoredAltening = Account.fromJson(alteningJson)
        assertTrue(restoredAltening is TheAlteningAccount)
        assertEquals("alt-token@alt.com", restoredAltening.getToken())
        assertEquals(altening, restoredAltening)
        assertEquals(altening.hashCode(), restoredAltening.hashCode())

        // Legacy JSON missing cache object should still deserialize cleanly.
        val legacyJson = JsonObject().apply {
            addProperty("type", AccountType.Session.name)
            addProperty("name", "legacy-label")
            addProperty("token", "legacy-token")
        }
        val legacyRestored = Account.fromJson(legacyJson)
        assertTrue(legacyRestored is SessionAccount)
        assertEquals("legacy-token", legacyRestored.getToken())
    }

    @Test
    fun `microsoft account equality deduplicates by normalized uuid even when refresh token rotates`() {
        val first = MicrosoftAccount("refresh-token-1").apply {
            cache.username = "PlayerOne"
            cache.uuid = "01234567-89ab-cdef-0123-456789abcdef"
        }
        val second = MicrosoftAccount("refresh-token-2").apply {
            cache.username = "PlayerOne"
            cache.uuid = "0123456789ABCDEF0123456789ABCDEF"
        }
        val third = MicrosoftAccount("refresh-token-3").apply {
            cache.username = "PlayerTwo"
            cache.uuid = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        }

        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
        assertNotEquals(first, third)
    }

    @Test
    fun `microsoft login query parser and form encoding handle special characters`() {
        val params = MicrosoftLogin.parseQuery("code=M.R3_BAY.abc%2B123%3D&state=hello+world&empty=")
        assertEquals("M.R3_BAY.abc+123=", params["code"])
        assertEquals("hello world", params["state"])
        assertEquals("", params["empty"])

        val encoded = MicrosoftLogin.formParams(
            "refresh_token" to "tok+en/with=chars&more",
            "redirect_uri" to "http://127.0.0.1:9675",
        )
        assertTrue(encoded.contains("refresh_token=tok%2Ben%2Fwith%3Dchars%26more"))
        assertTrue(encoded.contains("redirect_uri=http%3A%2F%2F127.0.0.1%3A9675"))

        assertFalse(MicrosoftLogin.LoginData(mcToken = "", newRefreshToken = "r", uuid = "u", username = "n").isGood())
        assertFalse(MicrosoftLogin.LoginData(mcToken = "t", newRefreshToken = "r", uuid = "", username = "n").isGood())
        assertTrue(MicrosoftLogin.LoginData(mcToken = "t", newRefreshToken = "r", uuid = "u", username = "n").isGood())
    }

    @Test
    fun `uuid format formats all modes cleanly`() {
        val raw = "01234567-89AB-CDEF-0123-456789ABCDEF"
        assertEquals("01234567-89ab-cdef-0123-456789abcdef", UuidFormat.HYPHENATED.format(raw))
        assertEquals("0123456789abcdef0123456789abcdef", UuidFormat.HEXADECIMAL.format(raw))
        assertEquals("[I;19088743,-1985229329,19088743,-1985229329]", UuidFormat.INT_ARRAY.format(raw))
        assertEquals("not-a-uuid", UuidFormat.HYPHENATED.format("not-a-uuid"))
    }
}
