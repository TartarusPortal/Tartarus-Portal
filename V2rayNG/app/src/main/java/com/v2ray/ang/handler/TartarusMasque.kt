package com.v2ray.ang.handler

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.AetherProtocol
import com.v2ray.ang.enums.AetherTransport
import com.v2ray.ang.enums.EConfigType

/**
 * Tartarus Portal TEST build (foxy-test branch): Masque tab = Aether
 * gool (WireGuard WARP identity registered inside a MASQUE tunnel).
 *
 * This reuses PattNG's existing Aether integration end to end: the
 * profile below is a stock AETHER profile, so CoreServiceManager runs
 * libaether.so and Xray dials its loopback SOCKS5 exactly as for any
 * Aether profile the user adds by hand. No second engine process and
 * no extra port are introduced (the core keeps its usual listener).
 *
 * What is new in the test build is the core version: CI stages the
 * upstream CluvexStudio/Aether v2.5.0 Android arm64 binary as
 * libaether.so (AGPL-3.0, like the v2.4.0 fork PattNG already ships).
 * Since 2.5.0 gool exits through a NAT64 (NL/GB/FI/US, --nat64 picks
 * one), so the exit location is foreign instead of local (Iran).
 *
 * Iran notes: masque-h2 with the default www.cloudflare.com SNI is
 * blocked on IPv4, while whitelisted SNIs pass, so the profile pins
 * SNI chatgpt.com on either carrier (the HTTP host stays the core's;
 * --masque-sni only shapes the ClientHello). Matin's 2026-12-12 test
 * hung forever on the h2 carrier, so the tab now offers the carrier:
 * Auto/H3 is the default (v2.5 h3 starts with a STUN opener), H2
 * keeps ClientHello fragmentation as the fallback.
 */
object TartarusMasque {

    const val PROFILE_GUID = "tartarus-masque-gool"
    const val MASQUE_SNI = "chatgpt.com"

    /** NAT64 exit choices shown in the tab; null entry = core's choice. */
    val COUNTRIES: List<String?> = listOf(null, "NL", "GB", "FI", "US")

    /** Carrier choices shown in the tab; AUTO resolves to H3. */
    enum class Transport { AUTO, H3, H2 }

    /** Normalizes a tab transport choice; unknown/null = AUTO. */
    internal fun transportOf(value: String?): Transport =
        Transport.entries.firstOrNull { it.name == value?.trim()?.uppercase() } ?: Transport.AUTO

    /** The AetherTransport a tab choice runs: Auto = H3 (STUN opener). */
    internal fun aetherTransportOf(value: String?): AetherTransport =
        if (transportOf(value) == Transport.H2) AetherTransport.HTTP2 else AetherTransport.HTTP3

    /** Normalizes a tab country choice to a --nat64 value, or null. */
    internal fun nat64Of(country: String?): String? =
        country?.trim()?.uppercase()?.takeIf { it in setOf("NL", "GB", "FI", "US") }

    enum class ToggleDecision { STOP, START }

    /** FAB/tab toggle: stop only when Masque is the running engine
     * and this is not a chip-change reconnect. */
    internal fun toggleDecision(
        isRunning: Boolean,
        masqueSelected: Boolean,
        forceRestart: Boolean
    ): ToggleDecision =
        if (isRunning && masqueSelected && !forceRestart) ToggleDecision.STOP
        else ToggleDecision.START

    /**
     * Creates/refreshes the synthetic gool profile for [country]
     * (null = Auto) and selects it. Returns its GUID.
     */
    fun ensureProfile(country: String?, transport: String? = null): String {
        val nat64 = nat64Of(country)
        val carrier = aetherTransportOf(transport)
        val profile = ProfileItem.create(EConfigType.AETHER).apply {
            remarks = if (nat64 == null) "Masque (Aether gool)" else "Masque (Aether gool · $nat64)"
            subscriptionId = AppConfig.DEFAULT_SUBSCRIPTION_ID
            aetherProtocol = AetherProtocol.WG_OVER_MASQUE.type
            aetherTransport = carrier.type
            aetherMasqueSni = MASQUE_SNI
            // Fragmentation shapes the h2 ClientHello only; h3 ignores it.
            aetherFragment = carrier == AetherTransport.HTTP2
            aetherNat64 = nat64
        }
        MmkvManager.encodeServerConfig(PROFILE_GUID, profile)
        MmkvManager.setSelectServer(PROFILE_GUID)
        return PROFILE_GUID
    }
}
