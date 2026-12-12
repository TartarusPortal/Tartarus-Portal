package com.v2ray.ang.handler

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/** CHAIN (1.0.16 test): mode normalization + SOCKS5 request bytes. */
class TartarusChainTest {

    @Test
    fun modeOfNormalizesAndDefaultsOff() {
        assertEquals(TartarusChain.Mode.OFF, TartarusChain.modeOf(null))
        assertEquals(TartarusChain.Mode.OFF, TartarusChain.modeOf("bogus"))
        assertEquals(TartarusChain.Mode.VIA_SERVER, TartarusChain.modeOf("via_server"))
        assertEquals(TartarusChain.Mode.VIA_AETHER, TartarusChain.modeOf(" VIA_AETHER "))
    }

    @Test
    fun socks5ConnectRequestIsDomainForm() {
        val req = TartarusChain.socks5ConnectRequest("public-vpn-88.opengw.net", 443)
        val host = "public-vpn-88.opengw.net".toByteArray(Charsets.US_ASCII)
        val expected = byteArrayOf(0x05, 0x01, 0x00, 0x03, host.size.toByte()) +
            host + byteArrayOf(0x01, 0xBB.toByte())
        assertArrayEquals(expected, req)
    }

    @Test
    fun socks5ConnectRequestRejectsBadInput() {
        assertThrows(IllegalArgumentException::class.java) {
            TartarusChain.socks5ConnectRequest("", 443)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TartarusChain.socks5ConnectRequest("a".repeat(256), 443)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TartarusChain.socks5ConnectRequest("example.com", 0)
        }
    }

    @Test
    fun socks5AuthRequestIsRfc1929() {
        val req = TartarusChain.socks5AuthRequest("user", "pass")
        assertArrayEquals(
            byteArrayOf(0x01, 4) + "user".toByteArray() + byteArrayOf(4) + "pass".toByteArray(),
            req,
        )
        assertThrows(IllegalArgumentException::class.java) {
            TartarusChain.socks5AuthRequest("", "pass")
        }
    }

    @Test
    fun chainConfigDialsForwarderAndExcludesApp() {
        val server = TartarusPanelSync.FreeServer(
            id = "s", name = "JP", country = "Japan", countryCode = "JP",
            ping = 1, score = 1, proto = "tcp",
        )
        val config = TartarusSoftEther.buildConnectionConfig(
            server, "127.0.0.1", port = 14443,
            excludedApps = listOf("com.tartarus.portal"),
        )
        assertEquals("127.0.0.1", config.serverHost)
        assertEquals(14443, config.serverPort)
        assertEquals(listOf("com.tartarus.portal"), config.excludedApps)
        // Direct default unchanged.
        val direct = TartarusSoftEther.buildConnectionConfig(server, "1.2.3.4")
        assertEquals(443, direct.serverPort)
        assertEquals(emptyList<String>(), direct.excludedApps)
    }
}
