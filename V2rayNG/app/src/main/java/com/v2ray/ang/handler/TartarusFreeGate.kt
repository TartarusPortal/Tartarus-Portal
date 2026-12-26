package com.v2ray.ang.handler

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tartarus Portal: the FreeGate tab's تفکیک سازی (categorization) of the
 * panel's free VPN Gate servers.
 *
 * Pure logic, no Android calls, so unit tests cover it directly: servers
 * are grouped by country (flag + country name + count), sorted within each
 * country by ping (fastest first, unmeasured last), and the countries
 * themselves are ordered by their fastest server. The tab also filters by
 * a search query (name / country / country code) and by region.
 *
 * A server is OpenVPN, not an Xray profile: it carries no editable
 * profile, so its row never opens an editor — tapping it only selects it
 * as the connect target for [TartarusOpenVpn].
 */
object TartarusFreeGate {

    /** Regions the FreeGate tab filters by. */
    enum class FreeGateRegion {
        EUROPE, ASIA, AMERICAS, AFRICA, OCEANIA, OTHER
    }

    /** One country's servers, as one section of the FreeGate list. */
    data class FreeGateCountryGroup(
        val country: String,
        val countryCode: String,
        val servers: List<TartarusPanelSync.FreeServer>,
    )

    // ISO 3166-1 alpha-2 codes per region. Anything not listed here is
    // [FreeGateRegion.OTHER]; the panel's ~20 servers are almost all
    // Europe / Asia / Americas, so the lists cover those well and the
    // fallback keeps an unlisted country visible instead of dropping it.
    private val EUROPE_CODES = setOf(
        "AL", "AD", "AT", "AZ", "BY", "BE", "BA", "BG", "HR", "CY", "CZ",
        "DK", "EE", "FI", "FR", "GE", "DE", "GR", "HU", "IS", "IE", "IT",
        "LV", "LI", "LT", "LU", "MT", "MD", "MC", "ME", "NL", "MK", "NO",
        "PL", "PT", "RO", "RU", "SM", "RS", "SK", "SI", "ES", "SE", "CH",
        "TR", "UA", "GB", "VA", "XK",
    )
    private val ASIA_CODES = setOf(
        "AF", "BH", "BD", "BN", "KH", "CN", "HK", "IN", "ID", "IR", "IQ",
        "IL", "JP", "JO", "KZ", "KW", "KG", "LA", "LB", "MO", "MY", "MV",
        "MN", "MM", "NP", "OM", "PK", "PS", "PH", "QA", "SA", "SG", "KR",
        "LK", "SY", "TW", "TJ", "TH", "TM", "AE", "UZ", "VN", "YE",
    )
    private val AMERICAS_CODES = setOf(
        "AG", "AR", "BS", "BB", "BZ", "BM", "BO", "BR", "KY", "CA", "CL",
        "CO", "CR", "CU", "DM", "DO", "EC", "SV", "GD", "GT", "GY", "HT",
        "HN", "JM", "MX", "NI", "PA", "PY", "PE", "PR", "KN", "LC", "VC",
        "SR", "TT", "US", "UY", "VE",
    )
    private val AFRICA_CODES = setOf(
        "DZ", "AO", "BJ", "BW", "BF", "BI", "CM", "CV", "CF", "TD", "KM",
        "CG", "CD", "DJ", "EG", "GQ", "ER", "SZ", "ET", "GA", "GM", "GH",
        "GN", "GW", "CI", "KE", "LS", "LR", "LY", "MG", "MW", "ML", "MR",
        "MU", "MA", "MZ", "NA", "NE", "NG", "RW", "ST", "SN", "SC", "SL",
        "SO", "ZA", "SS", "SD", "TZ", "TG", "TN", "UG", "ZM", "ZW",
    )
    private val OCEANIA_CODES = setOf(
        "AU", "FJ", "KI", "MH", "FM", "NR", "NZ", "PW", "PG", "WS", "SB",
        "TO", "TV", "VU",
    )

    /** The region of an ISO country code; unlisted codes are [OTHER]. */
    fun regionOfCountry(countryCode: String): FreeGateRegion {
        return when (countryCode.trim().uppercase()) {
            in EUROPE_CODES -> FreeGateRegion.EUROPE
            in ASIA_CODES -> FreeGateRegion.ASIA
            in AMERICAS_CODES -> FreeGateRegion.AMERICAS
            in AFRICA_CODES -> FreeGateRegion.AFRICA
            in OCEANIA_CODES -> FreeGateRegion.OCEANIA
            else -> FreeGateRegion.OTHER
        }
    }

    /**
     * Filters [servers] by [query] (name / country / country code,
     * case-insensitive) and [region] (null means all regions), then groups
     * them by country: servers sorted by ping (fastest first, unmeasured
     * last), countries ordered by their fastest server, then by name.
     */
    fun groupFreeServers(
        servers: List<TartarusPanelSync.FreeServer>,
        query: String,
        region: FreeGateRegion?,
        sortMode: SortMode = SortMode.RECOMMENDED,
        devicePing: Map<String, Long> = emptyMap(),
        attempts: List<TartarusFreeGateStore.Attempt> = emptyList(),
        favorites: Set<String> = emptySet(),
    ): List<FreeGateCountryGroup> {
        val q = query.trim().lowercase()
        // The FreeGate LazyColumn uses server id as its item key, so a
        // duplicate id crashes the app on scroll (IllegalArgumentException:
        // Key ... was already used). VPN Gate can list the same host/IP
        // twice (two server entries behind one IP — live 2026-12-10:
        // 109.68.187.94 appeared twice, both RU), and the panel derives
        // the id from the hostname, so those rows share an id. The panel
        // dedupes too, but a stale cached list can still carry one — so
        // drop duplicates here as well, keeping the first (highest-score)
        // entry. This makes the tab immune to duplicate ids from any
        // source.
        val deduped = servers.distinctBy { it.id }
        val filtered = deduped.filter { server ->
            (region == null || regionOfCountry(server.countryCode) == region) &&
                (q.isEmpty() ||
                    server.name.lowercase().contains(q) ||
                    server.country.lowercase().contains(q) ||
                    server.countryCode.lowercase().contains(q))
        }
        val byCountry = filtered.groupBy { it.countryCode.trim().uppercase() }
        return byCountry.map { (code, list) ->
            FreeGateCountryGroup(
                country = list.firstOrNull()?.country?.takeIf { it.isNotBlank() } ?: code,
                countryCode = code,
                servers = when (sortMode) {
                    SortMode.SPEED -> list.sortedByDescending { it.speedMbps ?: 0.0 }
                    SortMode.PING -> list.sortedBy { devicePing[it.id]?.takeIf { p -> p >= 0 } ?: it.ping?.toLong() ?: Long.MAX_VALUE }
                    SortMode.STABILITY, SortMode.RECOMMENDED -> list.sortedByDescending { healthScore(it, devicePing, attempts, favorite = it.id in favorites).score }
                    SortMode.CROWDING -> list.sortedBy { it.sessions ?: Int.MAX_VALUE }
                },
            )
        }.sortedWith(
            compareBy<FreeGateCountryGroup> { it.servers.firstOrNull()?.ping ?: Int.MAX_VALUE }
                .thenBy { it.country },
        )
    }

    /**
     * The flag emoji for an ISO country code (regional indicator symbols),
     * e.g. "SE" -> 🇸🇪. Returns "" for a code that is not two ASCII
     * letters, so the row falls back to the country name alone.
     */
    fun countryFlagEmoji(countryCode: String): String {
        val code = countryCode.trim().uppercase()
        if (code.length != 2 || !code.all { it in 'A'..'Z' }) return ""
        return buildString {
            code.forEach { letter ->
                append(Character.toChars(0x1F1E6 + (letter - 'A')))
            }
        }
    }

    /** One Auto Connection location: exact available server count. */
    data class AutoCountry(
        val country: String,
        val countryCode: String,
        val count: Int,
        val bestSpeedMbps: Double?,
    )

    /** Japan academic relays (public-vpn-*) get first try in Auto. */
    fun isJapanPublicVpn(server: TartarusPanelSync.FreeServer): Boolean =
        server.countryCode.trim().uppercase() == "JP" &&
            server.name.trim().lowercase().startsWith("public-vpn-")

    private fun available(
        servers: List<TartarusPanelSync.FreeServer>,
        devicePing: Map<String, Long>,
    ): List<TartarusPanelSync.FreeServer> =
        servers.distinctBy { it.id }.filter { server ->
            // Dead servers are out: a device TCP test that failed is
            // stored as -1 (see MainViewModel.testAllFreeServers).
            val measured = devicePing[server.id]
            measured == null || measured >= 0
        }


    enum class AutoProfile { STABLE, FAST, LOW_PING, LAST_SUCCESS }
    enum class SortMode { RECOMMENDED, SPEED, PING, STABILITY, CROWDING }

    data class ScoredServer(val server: TartarusPanelSync.FreeServer, val score: Int, val reason: String)

    fun healthScore(
        server: TartarusPanelSync.FreeServer,
        devicePing: Map<String, Long> = emptyMap(),
        attempts: List<TartarusFreeGateStore.Attempt> = emptyList(),
        networkKey: String = "",
        favorite: Boolean = false,
    ): ScoredServer {
        var score = server.healthScore?.coerceIn(0, 100) ?: 45
        val reasons = mutableListOf<String>()
        val speed = server.speedMbps ?: 0.0
        when {
            speed >= 300 -> { score += 18; reasons += "very fast feed speed" }
            speed >= 100 -> { score += 12; reasons += "fast feed speed" }
            speed >= 30 -> score += 6
            speed > 0 -> score += 2
        }
        val ping = devicePing[server.id]?.takeIf { it >= 0 } ?: server.ping?.toLong()
        when {
            ping == null -> Unit
            ping <= 120 -> { score += 14; reasons += "low device ping" }
            ping <= 250 -> score += 9
            ping <= 500 -> score += 4
            ping > 1000 -> score -= 8
        }
        when {
            (server.sessions ?: 0) >= 100 -> score -= 12
            (server.sessions ?: 0) >= 50 -> score -= 7
            (server.sessions ?: 0) in 1..20 -> { score += 4; reasons += "not crowded" }
        }
        when {
            (server.uptimeHours ?: 0.0) >= 720 -> { score += 8; reasons += "long uptime" }
            (server.uptimeHours ?: 0.0) >= 168 -> score += 5
            (server.uptimeHours ?: 0.0) in 0.1..6.0 -> score -= 4
        }
        val mine = attempts.filter { it.serverId == server.id }
        val sameNetwork = mine.filter { it.networkKey == networkKey }
        val successes = sameNetwork.count { it.success }
        val failures = sameNetwork.count { !it.success }
        if (successes > 0) { score += (successes * 6).coerceAtMost(24); reasons += "worked on this network" }
        if (failures > 0) score -= (failures * 8).coerceAtMost(32)
        if (server.tartarusNode) { score += 10; reasons += "Tartarus node" }
        if (isJapanPublicVpn(server)) { score += 6; reasons += "Japan public relay" }
        if (favorite) score += 5
        val finalScore = score.coerceIn(0, 100)
        return ScoredServer(server, finalScore, reasons.ifEmpty { listOf("balanced speed and stability") }.joinToString(" • "))
    }

    fun smartCandidates(
        servers: List<TartarusPanelSync.FreeServer>,
        countryCode: String?,
        devicePing: Map<String, Long> = emptyMap(),
        profile: AutoProfile = AutoProfile.STABLE,
        settings: TartarusPanelSync.FreeGateSettings = TartarusPanelSync.FreeGateSettings(),
        state: TartarusFreeGateStore.State = TartarusFreeGateStore.State(),
        networkKey: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): List<ScoredServer> {
        val code = countryCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        val lastSuccess = state.attempts.asReversed().firstOrNull { it.success && it.networkKey == networkKey }?.serverId
        val filtered = available(servers, devicePing).filter { server ->
            val keys = listOf(server.id, server.host.orEmpty(), server.name, server.operator.orEmpty()).map { it.lowercase() }
            (code == null || server.countryCode.trim().uppercase() == code) &&
                (settings.allowedPorts.isEmpty() || (server.port ?: 443) in settings.allowedPorts) && (server.port ?: 443) !in settings.blockedPorts && (server.score ?: 0) >= settings.minFeedScore && settings.sslVpnEnabled &&
                keys.none { it in settings.blacklistSet || it in settings.quarantineSet } &&
                (state.quarantineUntil[server.id] ?: 0L) <= nowMs &&
                (if (server.tartarusNode) settings.tartarusNodeEnabled else true) &&
                (when (server.source?.lowercase()) {
                    "web", "website", "volunteer" -> settings.webEnabled
                    "tartarus" -> settings.tartarusNodeEnabled
                    else -> settings.csvEnabled
                })
        }
        val scored = filtered.map { healthScore(it, devicePing, state.attempts, networkKey, it.id in state.favorites) }
            .filter { it.score >= settings.minScore || it.server.id in state.favorites }
        val countryRank = settings.countryPriority.withIndex().associate { it.value to it.index }
        val sorted = when (profile) {
            AutoProfile.FAST -> scored.sortedWith(compareByDescending<ScoredServer> { it.server.speedMbps ?: 0.0 }.thenByDescending { it.score })
            AutoProfile.LOW_PING -> scored.sortedWith(compareBy<ScoredServer> { devicePing[it.server.id]?.takeIf { p -> p >= 0 } ?: it.server.ping?.toLong() ?: Long.MAX_VALUE }.thenByDescending { it.score })
            AutoProfile.LAST_SUCCESS -> scored.sortedWith(compareBy<ScoredServer> { if (it.server.id == lastSuccess) 0 else 1 }.thenByDescending { it.score })
            AutoProfile.STABLE -> scored.sortedWith(
                compareBy<ScoredServer> { if (code == "JP" && isJapanPublicVpn(it.server)) 0 else 1 }
                    .thenBy { countryRank[it.server.countryCode.uppercase()] ?: 999 }
                    .thenBy { settings.preferredPorts.indexOf(it.server.port ?: 443).takeIf { i -> i >= 0 } ?: 999 }
                    .thenByDescending { it.score }
                    .thenByDescending { it.server.speedMbps ?: 0.0 }
            )
        }
        // Diversity cap per country when Auto country is selected.
        if (code != null) return sorted
        val counts = mutableMapOf<String, Int>()
        return sorted.filter { item ->
            val c = item.server.countryCode.uppercase()
            val n = counts.getOrDefault(c, 0)
            if (n >= settings.maxPerCountry) false else { counts[c] = n + 1; true }
        }
    }

    /**
     * Auto Connection locations with EXACT available counts (dead/-1
     * excluded, duplicates removed). Works for however many countries
     * the feed carries (designed for 6-15; more simply scroll).
     * Ordered by count, then best speed, then name.
     */
    fun autoCountries(
        servers: List<TartarusPanelSync.FreeServer>,
        devicePing: Map<String, Long> = emptyMap(),
    ): List<AutoCountry> =
        available(servers, devicePing)
            .groupBy { it.countryCode.trim().uppercase() }
            .filterKeys { it.isNotEmpty() }
            .map { (code, list) ->
                AutoCountry(
                    country = list.firstOrNull()?.country?.takeIf { it.isNotBlank() } ?: code,
                    countryCode = code,
                    count = list.size,
                    bestSpeedMbps = list.mapNotNull { it.speedMbps }.maxOrNull(),
                )
            }
            .sortedWith(
                compareByDescending<AutoCountry> { it.count }
                    .thenByDescending { it.bestSpeedMbps ?: 0.0 }
                    .thenBy { it.country },
            )

    /**
     * Auto Connection candidate order for [countryCode] (null = Auto
     * country, every location). Criterion is SPEED (VPN Gate reported
     * Mbps), never ping. Dead/-1 servers are excluded. Japan
     * public-vpn-* relays are tried first (Auto and Japan alike);
     * inside each tier, fastest speed first, score only as the
     * tiebreak for servers with no reported speed.
     */
    fun autoCandidates(
        servers: List<TartarusPanelSync.FreeServer>,
        countryCode: String?,
        devicePing: Map<String, Long> = emptyMap(),
    ): List<TartarusPanelSync.FreeServer> {
        val code = countryCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        return available(servers, devicePing)
            .filter { code == null || it.countryCode.trim().uppercase() == code }
            .sortedWith(
                compareBy<TartarusPanelSync.FreeServer> {
                    if (code == "JP" && isJapanPublicVpn(it)) 0 else 1
                }
                    .thenByDescending { it.speedMbps ?: 0.0 }
                    .thenByDescending { it.score ?: 0 }
                    .thenBy { it.name.lowercase() },
            )
    }
}

/**
 * FreeGate Auto Connection log + running flag, shared between
 * MainActivity (which runs the attempt sequence) and the FreeGate
 * tab's log box. Lines are appended as stages actually happen —
 * never pre-written — so the box is a truthful trace.
 */
object TartarusFreeGateAuto {
    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    fun begin() {
        _log.value = emptyList()
        _running.value = true
    }

    fun add(line: String) {
        _log.value = (_log.value + line).takeLast(60)
    }

    fun finish() {
        _running.value = false
    }
}

/** Device-local FreeGate learning state (favorites/history/quarantine). */
object TartarusFreeGateStore {
    data class Attempt(
        val serverId: String,
        val networkKey: String,
        val success: Boolean,
        val atMs: Long,
        val latencyMs: Long? = null,
        val reason: String? = null,
    )
    data class State(
        val favorites: Set<String> = emptySet(),
        val attempts: List<Attempt> = emptyList(),
        val profile: String = "stable",
        val quarantineUntil: Map<String, Long> = emptyMap(),
    )
    private val _state = MutableStateFlow(load())
    val state: StateFlow<State> = _state.asStateFlow()
    private fun load(): State = try {
        val json = MmkvManager.decodeTartarusFreeGateState()
        if (json.isNullOrBlank()) State() else com.v2ray.ang.util.JsonUtil.fromJsonSafe(json, State::class.java) ?: State()
    } catch (_: Throwable) { State() }
    private fun save(next: State) {
        val trimmed = next.copy(attempts = next.attempts.takeLast(300))
        _state.value = trimmed
        try { MmkvManager.encodeTartarusFreeGateState(com.v2ray.ang.util.JsonUtil.toJson(trimmed)) } catch (_: Throwable) {}
    }
    fun toggleFavorite(id: String) {
        val cur = _state.value
        save(cur.copy(favorites = if (id in cur.favorites) cur.favorites - id else cur.favorites + id))
    }
    fun setProfile(profile: String) = save(_state.value.copy(profile = profile))
    fun record(serverId: String, networkKey: String, success: Boolean, latencyMs: Long? = null, reason: String? = null) {
        val now = System.currentTimeMillis()
        val cur = _state.value
        val recentFailures = cur.attempts.count { it.serverId == serverId && !it.success && now - it.atMs < 6 * 60 * 60 * 1000L } + if (success) 0 else 1
        val quarantine = if (!success && recentFailures >= 3) {
            cur.quarantineUntil + (serverId to now + 6 * 60 * 60 * 1000L)
        } else if (success) cur.quarantineUntil - serverId else cur.quarantineUntil
        save(cur.copy(
            attempts = cur.attempts + Attempt(serverId, networkKey, success, now, latencyMs, reason),
            quarantineUntil = quarantine,
        ))
    }
    fun recentIds(limit: Int = 8): List<String> =
        _state.value.attempts.asReversed().map { it.serverId }.distinct().take(limit)
    fun lastSuccessId(networkKey: String): String? =
        _state.value.attempts.asReversed().firstOrNull { it.success && it.networkKey == networkKey }?.serverId
}
