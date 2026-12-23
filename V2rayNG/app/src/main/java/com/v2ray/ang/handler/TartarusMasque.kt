package com.v2ray.ang.handler

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.AetherProtocol
import com.v2ray.ang.enums.AetherTransport
import com.v2ray.ang.enums.EConfigType
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket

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

    /**
     * TartarusPortal 2026-12-15 filtering update: one fixed SNI is no
     * longer enough (SniMirage/Aether down for many, H2/H3 with other
     * SNIs still pass). The tab now walks this list sequentially,
     * H3 (STUN opener) first, then H2, then the next SNI, and only
     * calls an attempt good when real traffic (small upload +
     * response) crosses the tunnel. Obscure entries are subdomains
     * of the same services, verified on Cloudflare ranges.
     */
    val SNI_LIST: List<String> = listOf(
        "chatgpt.com", "grok.com", "www.chess.com",
        "ab.chatgpt.com", "assets.grok.com", "images.chesscomfiles.com"
    )

    enum class Operator { MCI, IRANCELL, UNKNOWN }

    /** Operator from TelephonyManager name/code (MCI 43211, Irancell 43235). */
    internal fun operatorOf(name: String?, code: String?): Operator {
        val n = name?.lowercase().orEmpty()
        return when {
            code == "43211" || "mci" in n || "hamrah" in n || "همراه" in n -> Operator.MCI
            code == "43235" || "irancell" in n || "ایرانسل" in n -> Operator.IRANCELL
            else -> Operator.UNKNOWN
        }
    }

    /** SNI order per operator: MCI grok/chess first, Irancell chatgpt first. */
    internal fun sniOrder(operator: Operator): List<String> = when (operator) {
        Operator.MCI -> listOf(
            "grok.com", "www.chess.com", "assets.grok.com",
            "images.chesscomfiles.com", "chatgpt.com", "ab.chatgpt.com"
        )
        Operator.IRANCELL -> listOf(
            "chatgpt.com", "ab.chatgpt.com", "grok.com",
            "www.chess.com", "assets.grok.com", "images.chesscomfiles.com"
        )
        Operator.UNKNOWN -> SNI_LIST
    }

    data class Attempt(val sni: String, val transport: Transport)

    /**
     * Sequential fallback plan, capped so a dead network cannot loop
     * forever. AUTO walks H3 then H2 per SNI; an explicit H2/H3
     * choice is respected across SNIs. [lastGood] (remembered for
     * this operator) goes first when it is in the plan.
     */
    internal fun attemptPlan(
        operator: Operator,
        preferred: Transport,
        lastGood: Attempt? = null,
        maxAttempts: Int = 8,
        handshakeCountry: Boolean = false
    ): List<Attempt> {
        // More Country handshake migration exists only on H3. The normal
        // default remains first; operator fallbacks run only after it fails.
        val transports = when {
            handshakeCountry -> listOf(Transport.H3)
            preferred == Transport.AUTO -> listOf(Transport.H3, Transport.H2)
            else -> listOf(preferred)
        }
        var plan = sniOrder(operator).flatMap { sni ->
            transports.map { Attempt(sni, it) }
        }.take(maxAttempts)
        // Paterniha (2026-12-17), fallback only — defaults unchanged
        // (WG over MASQUE, H3 with STUN opener first): on MCI the
        // H2 + www.chess.com attempt must survive the cap, since H2
        // with that SNI is the known-good MCI fallback. Endpoint
        // IPs/ports he listed (162.159.198.2, 162.159.199.1, IPv6
        // 2606:4700:103::1/::2, ports 8095/1701/4500/4443/8443/
        // 500/443) are the core scanner's domain; pinning an outer
        // peer here could break gool/NAT64, so they are not pinned.
        if (operator == Operator.MCI && preferred == Transport.AUTO && !handshakeCountry) {
            // Paterniha: Tehran H2 chess IPv6 and west/north H2 chatgpt are
            // both known MCI fallbacks. Keep both inside the capped plan,
            // after the unchanged H3-first default attempts.
            val required = listOf(
                Attempt("www.chess.com", Transport.H2),
                Attempt("chatgpt.com", Transport.H2)
            )
            for (attempt in required) {
                if (attempt !in plan && plan.isNotEmpty()) {
                    plan = plan.dropLast(1) + attempt
                }
            }
        }
        return if (lastGood != null && lastGood in plan) {
            listOf(lastGood) + plan.filter { it != lastGood }
        } else plan
    }

    internal fun encodeAttempt(attempt: Attempt): String =
        "${attempt.transport.name}|${attempt.sni}"

    internal fun decodeAttempt(text: String?): Attempt? {
        val parts = text?.split("|") ?: return null
        if (parts.size != 2 || parts[1] !in SNI_LIST) return null
        val transport = Transport.entries.firstOrNull { it.name == parts[0] } ?: return null
        if (transport == Transport.AUTO) return null
        return Attempt(parts[1], transport)
    }

    data class ProbeResult(val ok: Boolean, val stage: String)

    /**
     * Success gate: real traffic through the local SOCKS5 (Xray ->
     * Aether), not just a listening core. Sends a small HTTP POST
     * (upload) to cp.cloudflare.com and requires an HTTP response.
     * Blocking; call off the main thread.
     */
    fun probeTraffic(socksPort: Int, timeoutMs: Int = 6_000): ProbeResult {
        return try {
            Socket().use { socket ->
                socket.soTimeout = timeoutMs
                socket.connect(InetSocketAddress("127.0.0.1", socksPort), timeoutMs)
                val out = socket.getOutputStream()
                val input = socket.getInputStream()
                out.write(byteArrayOf(5, 1, 0)); out.flush()
                val hello = readExactly(input, 2)
                if (hello[0].toInt() != 5 || hello[1].toInt() != 0) {
                    return ProbeResult(false, "socks-auth")
                }
                val host = "cp.cloudflare.com".toByteArray(Charsets.US_ASCII)
                out.write(
                    byteArrayOf(5, 1, 0, 3, host.size.toByte()) + host +
                        byteArrayOf(0, 80)
                ); out.flush()
                val head = readExactly(input, 4)
                if (head[1].toInt() != 0) return ProbeResult(false, "socks-connect")
                val addrLen = when (head[3].toInt()) {
                    1 -> 4; 4 -> 16
                    3 -> readExactly(input, 1)[0].toInt() and 0xFF
                    else -> return ProbeResult(false, "socks-addr")
                }
                readExactly(input, addrLen + 2)
                val body = ByteArray(16_384) { 'x'.code.toByte() }
                out.write(
                    ("POST /generate_204 HTTP/1.1\r\nHost: cp.cloudflare.com\r\n" +
                        "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n")
                        .toByteArray(Charsets.US_ASCII)
                )
                out.write(body); out.flush()
                val response = ByteArray(64)
                val read = input.read(response)
                if (read > 0 && String(response, 0, read, Charsets.US_ASCII).startsWith("HTTP/")) {
                    ProbeResult(true, "traffic-ok")
                } else ProbeResult(false, "no-response")
            }
        } catch (e: Exception) {
            ProbeResult(false, "error:${e.javaClass.simpleName}")
        }
    }

    private fun readExactly(input: InputStream, count: Int): ByteArray {
        val buffer = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buffer, offset, count - offset)
            if (read < 0) throw IllegalStateException("eof")
            offset += read
        }
        return buffer
    }

    /** NAT64 exit choices shown in the tab; null entry = core's choice. */
    val COUNTRIES: List<String?> = listOf(null, "NL", "GB", "FI", "US")

    /** More Country choices: Psiphon handshake countries for H3. */
    val MORE_COUNTRIES: List<Pair<String, String>> = listOf(
        "DE" to "Germany", "FR" to "France", "CA" to "Canada",
        "JP" to "Japan", "SG" to "Singapore", "CH" to "Switzerland",
        "SE" to "Sweden", "AT" to "Austria", "IT" to "Italy",
        "ES" to "Spain", "PL" to "Poland", "NO" to "Norway",
        "DK" to "Denmark", "IE" to "Ireland", "BE" to "Belgium",
        "CZ" to "Czechia", "HU" to "Hungary", "RO" to "Romania",
        "BG" to "Bulgaria", "SK" to "Slovakia", "RS" to "Serbia"
    )

    internal fun handshakeCountryOf(country: String?): String? =
        country?.trim()?.uppercase()?.takeIf { code ->
            MORE_COUNTRIES.any { it.first == code }
        }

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
    fun ensureProfile(
        country: String?,
        transport: String? = null,
        sni: String = MASQUE_SNI
    ): String {
        val nat64 = nat64Of(country)
        val handshakeCountry = handshakeCountryOf(country)
        val carrier = aetherTransportOf(transport)
        val profile = ProfileItem.create(EConfigType.AETHER).apply {
            remarks = when {
                handshakeCountry != null -> "Masque (Aether · $handshakeCountry)"
                nat64 != null -> "Masque (Aether gool · $nat64)"
                else -> "Masque (Aether gool)"
            }
            subscriptionId = AppConfig.DEFAULT_SUBSCRIPTION_ID
            aetherProtocol = AetherProtocol.WG_OVER_MASQUE.type
            aetherTransport = carrier.type
            aetherMasqueSni = sni.takeIf { it in SNI_LIST } ?: MASQUE_SNI
            // Fragmentation shapes the h2 ClientHello only; h3 ignores it.
            aetherFragment = carrier == AetherTransport.HTTP2
            aetherNat64 = nat64
            aetherHandshakeVia = handshakeCountry?.takeIf {
                carrier != AetherTransport.HTTP2
            }
        }
        MmkvManager.encodeServerConfig(PROFILE_GUID, profile)
        MmkvManager.setSelectServer(PROFILE_GUID)
        return PROFILE_GUID
    }
}
