package com.v2ray.ang.handler

import com.v2ray.ang.core.AetherCoreManager
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.AetherProtocol
import com.v2ray.ang.enums.AetherTransport
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TartarusMasqueTest {

    @Test
    fun nat64Of_acceptsNat64CountriesOnly() {
        assertEquals("GB", TartarusMasque.nat64Of("gb"))
        assertEquals("NL", TartarusMasque.nat64Of(" NL "))
        assertNull(TartarusMasque.nat64Of(null))
        assertNull(TartarusMasque.nat64Of("IR"))
        assertNull(TartarusMasque.nat64Of("off"))
    }

    @Test
    fun nat64Argument_normalizes() {
        assertEquals("FI", AetherCoreManager.nat64Argument("fi"))
        assertEquals("off", AetherCoreManager.nat64Argument("OFF"))
        assertNull(AetherCoreManager.nat64Argument(null))
        assertNull(AetherCoreManager.nat64Argument("DE"))
    }

    @Test
    fun buildArguments_goolCarriesNat64AndSni() {
        val profile = ProfileItem.create(EConfigType.AETHER).apply {
            aetherProtocol = AetherProtocol.WG_OVER_MASQUE.type
            aetherTransport = "h2"
            aetherMasqueSni = TartarusMasque.MASQUE_SNI
            aetherNat64 = "GB"
        }
        val args = AetherCoreManager.buildArguments(profile, 1819)
        val nat64 = args.indexOf("--nat64")
        assertTrue(nat64 >= 0)
        assertEquals("GB", args[nat64 + 1])
        val sni = args.indexOf("--masque-sni")
        assertEquals("chatgpt.com", args[sni + 1])
    }

    @Test
    fun buildArguments_noNat64WhenAutoOrNotGool() {
        val auto = ProfileItem.create(EConfigType.AETHER).apply {
            aetherProtocol = AetherProtocol.WG_OVER_MASQUE.type
        }
        assertFalse("--nat64" in AetherCoreManager.buildArguments(auto, 1819))

        val masque = ProfileItem.create(EConfigType.AETHER).apply {
            aetherProtocol = AetherProtocol.MASQUE.type
            aetherNat64 = "GB"
        }
        assertFalse("--nat64" in AetherCoreManager.buildArguments(masque, 1819))
    }

    @Test
    fun transportOf_autoDefaultsToH3() {
        assertEquals(TartarusMasque.Transport.AUTO, TartarusMasque.transportOf(null))
        assertEquals(TartarusMasque.Transport.AUTO, TartarusMasque.transportOf("bogus"))
        assertEquals(TartarusMasque.Transport.H2, TartarusMasque.transportOf("h2"))
        assertEquals(AetherTransport.HTTP3, TartarusMasque.aetherTransportOf(null))
        assertEquals(AetherTransport.HTTP3, TartarusMasque.aetherTransportOf("H3"))
        assertEquals(AetherTransport.HTTP2, TartarusMasque.aetherTransportOf("H2"))
    }

    @Test
    fun buildArguments_h3HasNoH2OrFragment_h2HasBoth() {
        val h3 = ProfileItem.create(EConfigType.AETHER).apply {
            aetherProtocol = AetherProtocol.WG_OVER_MASQUE.type
            aetherTransport = TartarusMasque.aetherTransportOf("AUTO").type
            aetherMasqueSni = TartarusMasque.MASQUE_SNI
            aetherFragment = false
        }
        val h3Args = AetherCoreManager.buildArguments(h3, 1819)
        assertFalse("--h2" in h3Args)
        assertFalse("--fragment" in h3Args)
        assertEquals("chatgpt.com", h3Args[h3Args.indexOf("--masque-sni") + 1])

        val h2 = ProfileItem.create(EConfigType.AETHER).apply {
            aetherProtocol = AetherProtocol.WG_OVER_MASQUE.type
            aetherTransport = TartarusMasque.aetherTransportOf("H2").type
            aetherMasqueSni = TartarusMasque.MASQUE_SNI
            aetherFragment = true
        }
        val h2Args = AetherCoreManager.buildArguments(h2, 1819)
        assertTrue("--h2" in h2Args)
        assertTrue("--fragment" in h2Args)
    }

    @Test
    fun warmUpOutcome_timesOutOnlyAfterCap() {
        assertEquals(
            AetherCoreManager.WarmUpOutcome.TIMED_OUT,
            AetherCoreManager.warmUpOutcome(false, true, true, 120_000, 120_000)
        )
        assertEquals(
            AetherCoreManager.WarmUpOutcome.CORE_EXITED,
            AetherCoreManager.warmUpOutcome(false, true, true, 30_000, 120_000)
        )
        assertEquals(
            AetherCoreManager.WarmUpOutcome.LISTENING,
            AetherCoreManager.warmUpOutcome(true, true, true, 999_999, 120_000)
        )
        assertEquals(
            AetherCoreManager.WarmUpOutcome.ABANDONED,
            AetherCoreManager.warmUpOutcome(false, false, true, 999_999, 120_000)
        )
    }

    @Test
    fun needsInfoLines_forMasqueAndGool() {
        assertTrue(AetherCoreManager.needsInfoLines(listOf("--protocol", "gool")))
        assertTrue(AetherCoreManager.needsInfoLines(listOf("--masque-sni", "chatgpt.com")))
        assertFalse(AetherCoreManager.needsInfoLines(listOf("--protocol", "wg")))
    }

    @Test
    fun toggleDecision_stopOnlyWhenMasqueRunningAndNotRestart() {
        assertEquals(
            TartarusMasque.ToggleDecision.STOP,
            TartarusMasque.toggleDecision(true, true, false)
        )
        // Chip change while connected reconnects with the new choice.
        assertEquals(
            TartarusMasque.ToggleDecision.START,
            TartarusMasque.toggleDecision(true, true, true)
        )
        assertEquals(
            TartarusMasque.ToggleDecision.START,
            TartarusMasque.toggleDecision(false, true, false)
        )
        assertEquals(
            TartarusMasque.ToggleDecision.START,
            TartarusMasque.toggleDecision(true, false, false)
        )
    }
}
