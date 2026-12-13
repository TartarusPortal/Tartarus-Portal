package com.v2ray.ang.handler

import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TartarusFoxyTest {

    @Test
    fun parseAccounts_readsQuota() {
        val resp = JSONObject(
            """{"accounts":[{"id":"a1","email":"u@example.com","status":"active",
               "usage":{"remaining_bytes":25000000000,"limit_bytes":50000000000,
               "reset_at":"2027-01-15T00:00:00Z"}}]}"""
        )
        val accounts = TartarusFoxy.parseAccounts(resp)
        assertEquals(1, accounts.size)
        assertEquals("u@example.com", accounts[0].email)
        assertEquals("25.0 / 50 GB · 2027-01-15", TartarusFoxy.quotaText(accounts[0]))
    }

    @Test
    fun parseAccounts_emptyWhenMissing() {
        assertEquals(emptyList<TartarusFoxy.FoxyAccount>(), TartarusFoxy.parseAccounts(JSONObject()))
    }

    @Test
    fun parseSignIn_needCode() {
        val parsed = TartarusFoxy.parseSignIn(
            JSONObject("""{"id":"s1","step":"need_code","message":"enter code"}""")
        )
        assertEquals(listOf("s1", "need_code", "enter code", "", ""), parsed)
    }

    @Test
    fun parseSignIn_nullWhenEmpty() {
        assertNull(TartarusFoxy.parseSignIn(JSONObject()))
        assertNull(TartarusFoxy.parseSignIn(null))
    }

    @Test
    fun stepAction_mapsUpstreamSteps() {
        assertEquals(TartarusFoxy.StepAction.Working, TartarusFoxy.stepAction("working"))
        assertEquals(TartarusFoxy.StepAction.NeedInput, TartarusFoxy.stepAction("need_email_code"))
        assertEquals(TartarusFoxy.StepAction.NeedInput, TartarusFoxy.stepAction("need_totp"))
        assertEquals(TartarusFoxy.StepAction.NeedInput, TartarusFoxy.stepAction("need_unblock_code"))
        assertEquals(TartarusFoxy.StepAction.NeedInput, TartarusFoxy.stepAction("need_captcha"))
        assertEquals(TartarusFoxy.StepAction.Unsupported, TartarusFoxy.stepAction("need_email_link"))
        assertEquals(TartarusFoxy.StepAction.Done, TartarusFoxy.stepAction("done"))
        assertEquals(TartarusFoxy.StepAction.Failed, TartarusFoxy.stepAction("failed"))
        assertEquals(TartarusFoxy.StepAction.Unknown, TartarusFoxy.stepAction("need_code"))
    }

    @Test
    fun parseSignIn_surfacesErrorCode() {
        val parsed = TartarusFoxy.parseSignIn(
            JSONObject(
                "{\"id\":\"s1\",\"step\":\"failed\",\"message\":\"no\"," +
                    "\"error\":\"DNS did not answer\",\"error_code\":\"dns\"}"
            )
        )
        assertEquals("DNS did not answer (dns)", parsed?.get(3))
    }

    @Test
    fun parseSignIn_captchaImage() {
        val parsed = TartarusFoxy.parseSignIn(
            JSONObject(
                "{\"id\":\"s1\",\"step\":\"need_captcha\",\"message\":\"type it\"," +
                    "\"captcha\":\"data:image/png;base64,AAAA\"}"
            )
        )
        assertEquals("need_captcha", parsed?.get(1))
        assertEquals("data:image/png;base64,AAAA", parsed?.get(4))
    }

    @Test
    fun signInTiming_captchaSurfacesWithinCoreWait() {
        // Core captcha wait is patched to 240s; app must poll well
        // inside it and outlast it while waiting on the person.
        assertEquals(180_000L, TartarusFoxy.SIGN_IN_TIMEOUT_MS)
        assertEquals(300_000L, TartarusFoxy.NEED_INPUT_TIMEOUT_MS)
        assertTrue(TartarusFoxy.POLL_MS <= 500L)
    }

    @Test
    fun quotaText_blankWithoutLimit() {
        val account = TartarusFoxy.FoxyAccount("a", "e", "active", 0, 0, "")
        assertEquals("", TartarusFoxy.quotaText(account))
    }

    @Test
    fun upstreamAddress_onlyWhenXrayProfileConnected() {
        assertEquals(
            "127.0.0.1:10808",
            TartarusFoxy.upstreamAddress(true, "some-guid", 10808)
        )
        assertNull(TartarusFoxy.upstreamAddress(false, "some-guid", 10808))
        // Foxy profile selected would loop fxcore -> Xray -> fxcore.
        assertNull(
            TartarusFoxy.upstreamAddress(true, TartarusFoxy.PROFILE_GUID, 10808)
        )
        assertNull(TartarusFoxy.upstreamAddress(true, "g", TartarusFoxy.SOCKS_PORT))
        assertNull(TartarusFoxy.upstreamAddress(true, "g", 0))
    }

    @Test
    fun applyUpstreamToConfig_setsAndClears() {
        val config = JSONObject("""{"network":{"warp_enabled":false}}""")
        TartarusFoxy.applyUpstreamToConfig(config, "127.0.0.1:10808", null, null)
        var network = config.getJSONObject("network")
        assertTrue(network.getBoolean("upstream_proxy_enabled"))
        assertEquals("127.0.0.1:10808", network.getString("upstream_proxy"))
        assertEquals("socks5", network.getString("upstream_proxy_type"))
        assertEquals("", network.getString("upstream_proxy_username"))

        TartarusFoxy.applyUpstreamToConfig(config, "127.0.0.1:10808", "u", "p")
        network = config.getJSONObject("network")
        assertEquals("u", network.getString("upstream_proxy_username"))
        assertEquals("p", network.getString("upstream_proxy_password"))

        TartarusFoxy.applyUpstreamToConfig(config, null, "u", "p")
        network = config.getJSONObject("network")
        assertEquals(false, network.getBoolean("upstream_proxy_enabled"))
        assertEquals("", network.getString("upstream_proxy"))
        assertEquals("", network.getString("upstream_proxy_password"))
    }
}
