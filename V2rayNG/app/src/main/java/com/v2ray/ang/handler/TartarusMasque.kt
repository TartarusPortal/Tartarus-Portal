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
 * SNI chatgpt.com and the HTTP/2 carrier with ClientHello
 * fragmentation, mirroring what was verified for MASQUE in Iran.
 */
object TartarusMasque {

    const val PROFILE_GUID = "tartarus-masque-gool"
    const val MASQUE_SNI = "chatgpt.com"

    /** NAT64 exit choices shown in the tab; null entry = core's choice. */
    val COUNTRIES: List<String?> = listOf(null, "NL", "GB", "FI", "US")

    /** Normalizes a tab country choice to a --nat64 value, or null. */
    internal fun nat64Of(country: String?): String? =
        country?.trim()?.uppercase()?.takeIf { it in setOf("NL", "GB", "FI", "US") }

    /**
     * Creates/refreshes the synthetic gool profile for [country]
     * (null = Auto) and selects it. Returns its GUID.
     */
    fun ensureProfile(country: String?): String {
        val nat64 = nat64Of(country)
        val profile = ProfileItem.create(EConfigType.AETHER).apply {
            remarks = if (nat64 == null) "Masque (Aether gool)" else "Masque (Aether gool · $nat64)"
            subscriptionId = AppConfig.DEFAULT_SUBSCRIPTION_ID
            aetherProtocol = AetherProtocol.WG_OVER_MASQUE.type
            aetherTransport = AetherTransport.HTTP2.type
            aetherMasqueSni = MASQUE_SNI
            aetherFragment = true
            aetherNat64 = nat64
        }
        MmkvManager.encodeServerConfig(PROFILE_GUID, profile)
        MmkvManager.setSelectServer(PROFILE_GUID)
        return PROFILE_GUID
    }
}
