package com.v2ray.ang.handler

import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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
        assertEquals(listOf("s1", "need_code", "enter code", ""), parsed)
    }

    @Test
    fun parseSignIn_nullWhenEmpty() {
        assertNull(TartarusFoxy.parseSignIn(JSONObject()))
        assertNull(TartarusFoxy.parseSignIn(null))
    }

    @Test
    fun quotaText_blankWithoutLimit() {
        val account = TartarusFoxy.FoxyAccount("a", "e", "active", 0, 0, "")
        assertEquals("", TartarusFoxy.quotaText(account))
    }
}
