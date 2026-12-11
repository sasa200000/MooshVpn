package com.uacspoofer.mobile.engine.geph

import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.simorgh.auto.AutoEngineSettings
import com.uacspoofer.mobile.simorgh.auto.AutoEngineStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GephAccountTest {

    @Test fun normalizesPastedCodes() {
        assertEquals("123456789012345678901234", GephAccount.normalizeSecret("1234 5678-9012 3456 7890 1234"))
        assertEquals("123456789012345678901234", GephAccount.normalizeSecret("۱۲۳۴۵۶۷۸۹۰۱۲۳۴۵۶۷۸۹۰۱۲۳۴"))
        assertNull(GephAccount.normalizeSecret("1234"))
        assertNull(GephAccount.normalizeSecret("not a code"))
        assertEquals("1234 5678 9012", GephAccount.formatSecret("123456789012"))
    }

    @Test fun credentialRoundTrip() {
        val secret = GephCredential.Secret("123456789012345678901234")
        assertEquals(secret, GephCredential.fromJson(secret.toJson()))
        val legacy = GephCredential.Legacy("ali", "pw")
        assertEquals(legacy, GephCredential.fromJson(legacy.toJson()))
        assertNull(GephCredential.fromJson(JSONObject().put("secret", "12")))
        assertNull(GephCredential.fromJson(JSONObject()))
        assertNull(GephCredential.fromJson(null))
    }

    @Test fun parsesUserInfoLevels() {
        val now = 1_800_000_000L
        val free = GephAccount.Info.parse(JSONObject().put("user_id", 42).put("plus_expires_unix", JSONObject.NULL).put("recurring", false))!!
        assertEquals(42L, free.userId)
        assertEquals(GephLevel.FREE, free.level(now))
        val plus = GephAccount.Info.parse(
            JSONObject().put("user_id", 7).put("plus_expires_unix", now + 3600).put("recurring", true)
                .put("bw_consumption", JSONObject().put("mb_used", 100).put("mb_limit", 5000)),
        )!!
        assertEquals(GephLevel.PLUS, plus.level(now))
        assertEquals(5000, plus.bwLimitMb)
        val expired = GephAccount.Info.parse(JSONObject().put("user_id", 7).put("plus_expires_unix", now - 1))!!
        assertEquals(GephLevel.FREE, expired.level(now))
        assertNull(GephAccount.Info.parse(JSONObject()))
        assertEquals(plus, GephAccount.Info.parse(plus.toJson()))
    }

    @Test fun parsesSecretStatus() {
        assertEquals(GephAccount.SecretStatus.Current(9), GephAccount.SecretStatus.parse(JSONObject().put("current", JSONObject().put("user_id", 9))))
        assertEquals(GephAccount.SecretStatus.Retired, GephAccount.SecretStatus.parse("retired"))
        assertEquals(GephAccount.SecretStatus.Invalid, GephAccount.SecretStatus.parse("nonexistent"))
        assertEquals(GephAccount.SecretStatus.Invalid, GephAccount.SecretStatus.parse(null))
    }

    private fun netStatus(): JSONObject {
        fun exit(country: String, city: String, load: Double, levels: List<String>, category: String = "core") =
            JSONArray().put("pubkey")
                .put(JSONObject().put("country", country).put("city", city).put("load", load).put("b2e_listen", "1.1.1.1:1"))
                .put(JSONObject().put("allowed_levels", JSONArray(levels)).put("category", category))
        return JSONObject().put(
            "exits",
            JSONObject()
                .put("a", exit("NL", "Amsterdam", 0.4, listOf("Free", "Plus")))
                .put("b", exit("DE", "Frankfurt", 0.2, listOf("Plus")))
                .put("c", exit("NL", "Rotterdam", 0.1, listOf("Free", "Plus")))
                .put("d", exit("US", "NYC", 0.5, listOf("Plus"), "streaming"))
                .put("bad", exit("", "", 0.1, listOf("Free"))),
        )
    }

    @Test fun freeAccountsSeeFreeExitsOnly() {
        val exits = GephExits.parse(netStatus())
        assertEquals(4, exits.size)
        val free = GephExits.countries(exits, GephLevel.FREE)
        assertEquals(listOf("NL"), free.map { it.code })
        assertEquals(listOf("Rotterdam", "Amsterdam"), free.single().cities)
        val plus = GephExits.countries(exits, GephLevel.PLUS)
        assertEquals(setOf("NL", "DE", "US"), plus.map { it.code }.toSet())
        assertTrue(exits.first { it.country == "US" }.streaming)
        assertTrue(GephExits.parse(null).isEmpty())
    }

    @Test fun autoPicksLowestMeasuredAllowedCountry() {
        val now = 10_000_000_000L
        val pings = mapOf(
            "NL" to GephPing(true, 180, now - 1000),
            "DE" to GephPing(true, 90, now - 1000),
            "US" to GephPing(false, null, now - 1000),
            "FI" to GephPing(true, 50, now - 10L * 24 * 3600 * 1000),
        )
        assertEquals("DE", GephExits.fastestMeasured(pings, null, now))
        // A free account may not use DE: the fastest it may use wins.
        assertEquals("NL", GephExits.fastestMeasured(pings, setOf("NL"), now))
        assertNull(GephExits.fastestMeasured(emptyMap(), null, now))
    }

    @Test fun autoPlanPutsGephAfterPsiphon() {
        val order = AutoEngineSettings.DEFAULT_ORDER
        assertEquals(order.indexOf(EngineMode.UAC_POW) + 1, order.indexOf(EngineMode.GEPH))
        assertTrue(EngineMode.GEPH in AutoEngineSettings().included)
        val old = listOf(EngineMode.XRAY_CF, EngineMode.UAC_POW, EngineMode.TOR_WEBTUNNEL)
        assertEquals(
            listOf(EngineMode.XRAY_CF, EngineMode.UAC_POW, EngineMode.GEPH, EngineMode.TOR_WEBTUNNEL),
            AutoEngineStore.withGephAfterPsiphon(old),
        )
        assertEquals(EngineMode.GEPH, EngineMode.fromStored("geph"))
    }

    /** A failed registration always reads as an action plus the engine's own words. */
    @Test fun explainsRegistrationFailuresInWords() {
        val broker = GephAccount.explain(IllegalStateException("broker unreachable: broker RPC timed out after 15s: get_puzzle"))
        assertTrue(broker.contains("بروکر"))
        assertTrue(broker.contains("جزئیات"))
        assertTrue(broker.contains("get_puzzle"))

        val captcha = GephAccount.explain(IllegalStateException("Firefox Accounts requires a CAPTCHA"))
        assertTrue(captcha.contains("ضدربات"))

        val timeout = GephAccount.explain(IllegalStateException("puzzle timeout: ..."))
        assertTrue(timeout.contains("۱۰ دقیقه"))

        val engine = GephAccount.explain(IllegalStateException("Could not start Geph"))
        assertTrue(engine.contains("موتور Geph"))

        // No reason recorded at all still says something rather than an empty string.
        assertTrue(GephAccount.explain(null).isNotBlank())
    }
}
