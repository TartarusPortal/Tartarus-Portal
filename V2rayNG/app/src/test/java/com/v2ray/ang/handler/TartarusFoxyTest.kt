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

    @Test
    fun parseHttpBody_chunkedNeedCaptchaOver2Kb() {
        // Go core answers the need_captcha view (image data URI)
        // chunked; the old plain-JSON read dropped the step.
        val image = "data:image/png;base64," + "A".repeat(3000)
        val json = "{\"id\":\"s1\",\"step\":\"need_captcha\"," +
            "\"message\":\"type it\",\"captcha\":\"$image\"}"
        val bytes = json.toByteArray()
        val chunked = buildString {
            append("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n")
            append("Transfer-Encoding: chunked\r\n\r\n")
            var pos = 0
            while (pos < bytes.size) {
                val n = minOf(1024, bytes.size - pos)
                append(n.toString(16)).append("\r\n")
                append(bytes.copyOfRange(pos, pos + n).decodeToString())
                append("\r\n")
                pos += n
            }
            append("0\r\n\r\n")
        }
        val body = TartarusFoxy.parseHttpBody(chunked.toByteArray())
        val parsed = TartarusFoxy.parseSignIn(JSONObject(body!!))
        assertEquals("need_captcha", parsed?.get(1))
        assertEquals(image, parsed?.get(4))
    }

    @Test
    fun parseHttpBody_contentLengthAndPlain() {
        val json = "{\"ok\":true}"
        val raw = "HTTP/1.1 200 OK\r\nContent-Length: ${json.length}\r\n\r\n$json"
        assertEquals(json, TartarusFoxy.parseHttpBody(raw.toByteArray()))
        assertNull(TartarusFoxy.parseHttpBody("garbage".toByteArray()))
    }

    @Test
    fun webChannelAction_statusCanLinkLogin() {
        fun msg(command: String, data: String = "{}") =
            "{\"kind\":\"webchannel\",\"detail\":{\"id\":\"accounts\"," +
                "\"message\":{\"messageId\":\"m1\",\"command\":\"$command\"," +
                "\"data\":$data}}}"
        val status = TartarusFoxy.webChannelAction(msg("fxaccounts:fxa_status"))
        assertTrue(status is TartarusFoxy.WebChannelAction.Reply)
        assertTrue(
            (status as TartarusFoxy.WebChannelAction.Reply).js
                .contains("signedInUser")
        )
        val canLink = TartarusFoxy.webChannelAction(msg("fxaccounts:can_link_account"))
        assertTrue(canLink is TartarusFoxy.WebChannelAction.Reply)

        val token = "a".repeat(64)
        val login = TartarusFoxy.webChannelAction(
            msg(
                "fxaccounts:login",
                "{\"email\":\"u@example.com\",\"sessionToken\":\"$token\"}"
            )
        )
        assertEquals(
            TartarusFoxy.WebChannelAction.Login("u@example.com", token), login
        )
        // Short/garbage tokens and unknown commands are ignored.
        assertNull(
            TartarusFoxy.webChannelAction(
                msg("fxaccounts:login", "{\"sessionToken\":\"short\"}")
            )
        )
        assertNull(TartarusFoxy.webChannelAction(msg("fxaccounts:logout")))
        assertNull(TartarusFoxy.webChannelAction("not json"))
    }

    @Test
    fun parseLocations_dedupesAndKeepsRecommended() {
        val resp = org.json.JSONObject(
            """{"locations":[
              {"code":"REC","name":"Recommended","recommended":true},
              {"code":"de","name":"Germany","city":"Frankfurt","ping_ms":42},
              {"code":"DE","name":"Germany again"},
              {"code":"","name":"Nowhere"},
              {"code":"US","name":"United States"}
            ]}"""
        )
        val locations = TartarusFoxy.parseLocations(resp)
        assertEquals(listOf("REC", "DE", "US"), locations.map { it.code })
        assertTrue(locations[0].recommended)
        assertEquals("Frankfurt", locations[1].city)
        assertEquals(42L, locations[1].pingMs)
        assertTrue(TartarusFoxy.parseLocations(org.json.JSONObject("{}")).isEmpty())
    }

    @Test
    fun normalizeLocation_choices() {
        assertEquals("", TartarusFoxy.normalizeLocation(""))
        assertEquals("", TartarusFoxy.normalizeLocation("recommended"))
        assertEquals("", TartarusFoxy.normalizeLocation("REC"))
        assertEquals("fastest", TartarusFoxy.normalizeLocation("Fastest"))
        assertEquals("DE", TartarusFoxy.normalizeLocation("de"))
        assertEquals("fastest", TartarusFoxy.normalizeLocation("garbage!"))
        assertEquals("fastest", TartarusFoxy.normalizeLocation(null))
    }

    @Test
    fun filterLocations_searchesNameCityCode() {
        val locations = listOf(
            TartarusFoxy.FoxyLocation("DE", "Germany", "Frankfurt", false, 42),
            TartarusFoxy.FoxyLocation("US", "United States", "", false, 0),
            TartarusFoxy.FoxyLocation("JP", "Japan", "Tokyo", false, 90)
        )
        assertEquals(3, TartarusFoxy.filterLocations(locations, "").size)
        assertEquals(
            listOf("DE"),
            TartarusFoxy.filterLocations(locations, "germ").map { it.code }
        )
        assertEquals(
            listOf("JP"),
            TartarusFoxy.filterLocations(locations, "tokyo").map { it.code }
        )
        assertEquals(
            listOf("US"),
            TartarusFoxy.filterLocations(locations, "us").map { it.code }
        )
        assertTrue(TartarusFoxy.filterLocations(locations, "zzz").isEmpty())
    }
}
