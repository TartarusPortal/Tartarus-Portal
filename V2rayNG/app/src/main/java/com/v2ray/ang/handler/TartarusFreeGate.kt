package com.v2ray.ang.handler

import java.security.MessageDigest
import kotlin.math.ln
import kotlin.math.roundToInt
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
        // The Tartarus node is pinned separately (see pinnedNode);
        // never bury or duplicate it inside its country group.
        val deduped = servers.distinctBy { it.id }
            .filterNot { isTartarusNode(it) }
        val filtered = deduped.filter { server ->
            (region == null || regionOfCountry(server.countryCode) == region) &&
                matchesQuery(server, q)
        }
        val byCountry = filtered.groupBy { it.countryCode.trim().uppercase() }
        return byCountry.map { (code, list) ->
            FreeGateCountryGroup(
                country = list.firstOrNull()?.country?.takeIf { it.isNotBlank() } ?: code,
                countryCode = code,
                servers = list.sortedBy { it.ping ?: Int.MAX_VALUE },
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

    /**
     * The Tartarus-owned SoftEther node row (phase 4), injected by
     * [TartarusPanelSync.cachedFreeServers] only when the panel
     * marks it usable for this user. It is pinned in Manual, gets
     * its own labelled card in Auto, and its panel priority is
     * honoured in Auto ordering (lower = tried earlier; the
     * panel default 10 means first, matching MainActivity).
     */
    fun isTartarusNode(server: TartarusPanelSync.FreeServer): Boolean =
        server.kind == "tartarus_node" ||
            server.id == TartarusPanelSync.TARTARUS_NODE_ID

    /** Auto tier: node first when priority <= 10, else with feed. */
    private fun nodeTier(server: TartarusPanelSync.FreeServer): Int =
        if (isTartarusNode(server) && (server.priority ?: 10) <= 10) 0 else 1

    /**
     * The pinned Manual node row, or null when there is no usable
     * node or the current search/region/favorites filter excludes
     * it. [groupFreeServers] never contains the node, so Manual
     * renders this card once, at the very top, with no duplicate
     * buried in its country group. Pure.
     */
    fun pinnedNode(
        servers: List<TartarusPanelSync.FreeServer>,
        query: String = "",
        region: FreeGateRegion? = null,
        favoritesOnly: Boolean = false,
        memory: FreeGateMemory = FreeGateMemory(),
    ): TartarusPanelSync.FreeServer? =
        servers.distinctBy { it.id }.firstOrNull { server ->
            isTartarusNode(server) &&
                (region == null ||
                    regionOfCountry(server.countryCode) == region) &&
                (!favoritesOnly || server.id in memory.favorites) &&
                matchesQuery(server, query)
        }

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
                compareBy<TartarusPanelSync.FreeServer> { nodeTier(it) }
                    .thenBy {
                        if (code == "JP" && isJapanPublicVpn(it)) 0 else 1
                    }
                    .thenByDescending { it.speedMbps ?: 0.0 }
                    .thenByDescending { it.score ?: 0 }
                    .thenBy { it.name.lowercase() },
            )
    }

    // ------------------------------------------------------------------
    // Phases 1-2 (test draft): health scoring, Auto profiles,
    // per-network memory, favorites/recent, manual search/sort.
    // All pure logic; persistence lives in TartarusFreeGateStore.
    // ------------------------------------------------------------------

    /** Auto Connection ordering profiles (FreeGate body chips). */
    enum class AutoProfile { STABLE, FAST, LOW_PING, LAST_SUCCESS }

    /** Manual list ordering (FreeGate body chips). */
    enum class ManualSort { RECOMMENDED, PING, SPEED, SCORE, NAME, RECENT }

    /**
     * What this device learned about one server. Counts are lifetime;
     * [lastSuccessAt]/[lastFailureAt] drive recency + cooldown so an
     * old success cannot outrank a server that works today.
     */
    data class ServerHistory(
        val attempts: Int = 0,
        val successes: Int = 0,
        val failures: Int = 0,
        val consecutiveFailures: Int = 0,
        val lastAttemptAt: Long = 0,
        val lastSuccessAt: Long = 0,
        val lastFailureAt: Long = 0,
        val lastLatencyMs: Long? = null,
        val avgHealthMs: Long? = null,
    ) {
        /** This history after one finished attempt. Pure. */
        fun recorded(success: Boolean, now: Long, latencyMs: Long?): ServerHistory {
            val health = when {
                !success || latencyMs == null -> avgHealthMs
                avgHealthMs == null -> latencyMs
                else -> (avgHealthMs * 2 + latencyMs) / 3
            }
            return copy(
                attempts = attempts + 1,
                successes = successes + if (success) 1 else 0,
                failures = failures + if (success) 0 else 1,
                consecutiveFailures = if (success) 0 else consecutiveFailures + 1,
                lastAttemptAt = now,
                lastSuccessAt = if (success) now else lastSuccessAt,
                lastFailureAt = if (success) lastFailureAt else now,
                lastLatencyMs = latencyMs ?: lastLatencyMs,
                avgHealthMs = health,
            )
        }
    }

    /**
     * Everything FreeGate remembers on this device: favorites, recent
     * (most-recent first), lifetime history, per-network history
     * (network key -> server id -> history; keys are hashes, see
     * [networkKey]), the last server that passed real traffic, and
     * the chosen Auto profile.
     */
    data class FreeGateMemory(
        val favorites: Set<String> = emptySet(),
        val recent: List<String> = emptyList(),
        val history: Map<String, ServerHistory> = emptyMap(),
        val networkHistory: Map<String, Map<String, ServerHistory>> = emptyMap(),
        val lastSuccessId: String? = null,
        val lastSuccessNetwork: String? = null,
        val lastSuccessAt: Long = 0,
        val profile: AutoProfile = AutoProfile.STABLE,
    ) {
        fun toggleFavorite(id: String): FreeGateMemory =
            copy(favorites = if (id in favorites) favorites - id else favorites + id)

        /** [id] to the front of recent, deduped, capped. Pure. */
        fun withRecent(id: String, cap: Int = 12): FreeGateMemory =
            copy(recent = (listOf(id) + recent.filter { it != id }).take(cap))

        /**
         * Records one finished attempt globally and under
         * [networkKey] (when known). A success also becomes the
         * last-success server for the LAST_SUCCESS profile. Pure.
         */
        fun recorded(
            id: String,
            success: Boolean,
            now: Long,
            latencyMs: Long?,
            networkKey: String?,
        ): FreeGateMemory {
            val global = history + (id to (history[id] ?: ServerHistory())
                .recorded(success, now, latencyMs))
            val perNetwork = if (networkKey.isNullOrBlank()) networkHistory else {
                val bucket = networkHistory[networkKey].orEmpty()
                networkHistory + (networkKey to (bucket +
                    (id to (bucket[id] ?: ServerHistory())
                        .recorded(success, now, latencyMs))))
            }
            return copy(
                history = global,
                networkHistory = perNetwork,
                lastSuccessId = if (success) id else lastSuccessId,
                lastSuccessNetwork = if (success) networkKey else lastSuccessNetwork,
                lastSuccessAt = if (success) now else lastSuccessAt,
            ).withRecent(id)
        }

        /** History that matters here: this network's, else lifetime. */
        fun historyFor(id: String, networkKey: String?): ServerHistory? =
            networkKey?.let { networkHistory[it]?.get(id) } ?: history[id]
    }

    /** Explainable 0..100 health score; parts sum (minus penalty). */
    data class ScoreBreakdown(
        val total: Int,
        val speed: Int,
        val panelScore: Int,
        val ping: Int,
        val reliability: Int,
        val recency: Int,
        val port: Int,
        val penalty: Int,
        /** Tartarus node panel-priority bonus (0 for feed rows). */
        val priority: Int = 0,
    )

    /**
     * Health score 0..100 from everything known BEFORE connecting:
     * reported speed (25, log scale — 1000 Mbps is not 10x better
     * than 100 in practice), panel score (15, log), device ping
     * (20; unmeasured is neutral, dead/-1 is 0), proven reliability
     * on this network/device (25; no history is neutral-low, never
     * zero — new servers must stay tryable), recent success (10),
     * preferred port (5). Penalties: consecutive failures and a
     * failure in the last 15 minutes (cooldown, so Auto does not
     * immediately retry a server that just failed here).
     */
    fun healthScore(
        server: TartarusPanelSync.FreeServer,
        devicePingMs: Long? = null,
        history: ServerHistory? = null,
        preferredPorts: List<Int> = listOf(443),
        now: Long = System.currentTimeMillis(),
    ): ScoreBreakdown {
        val speed = server.speedMbps?.takeIf { it > 0 }?.let {
            (25.0 * (ln(it + 1.0) / ln(1001.0))).roundToInt()
        } ?: 6
        val panel = server.score?.takeIf { it > 0 }?.let {
            (15.0 * (ln(it + 1.0) / ln(1_000_001.0))).roundToInt()
        } ?: 4
        val ping = when {
            devicePingMs != null && devicePingMs < 0 -> 0
            devicePingMs != null -> pingPoints(devicePingMs, 20)
            server.ping != null && server.ping > 0 ->
                // Panel ping is measured on VPN Gate's network, not
                // this device: half weight, never above neutral+2.
                minOf(12, pingPoints(server.ping.toLong(), 20) / 2 + 2)
            else -> 8
        }
        val reliability = when {
            history == null || history.attempts == 0 -> 10
            else -> {
                // Laplace-smoothed success rate: 1/1 is promising,
                // not proven; 9/10 beats it.
                val rate = (history.successes + 1.0) / (history.attempts + 2.0)
                (25.0 * rate).roundToInt()
            }
        }
        val recency = when {
            history == null || history.lastSuccessAt <= 0 -> 0
            now - history.lastSuccessAt < 6 * 3_600_000L -> 10
            now - history.lastSuccessAt < 24 * 3_600_000L -> 7
            now - history.lastSuccessAt < 7 * 24 * 3_600_000L -> 4
            else -> 1
        }
        // The node's own port (e.g. 8443) is panel-chosen, not a
        // volunteer oddity: it always earns the port points.
        val port = if (isTartarusNode(server) ||
            (server.port ?: 443) in preferredPorts) 5 else 0
        // Own-node bonus when panel priority puts it first
        // (<= 10, the default): it must not score like an unknown
        // volunteer row with no reported speed/score. A priority
        // above 10 ranks it with the feed, bonus included.
        val priorityBonus = if (nodeTier(server) == 0) 25 else 0
        var penalty = 0
        if (history != null) {
            penalty += minOf(24, history.consecutiveFailures * 8)
            if (history.lastFailureAt > 0 &&
                now - history.lastFailureAt < 15 * 60_000L &&
                history.lastSuccessAt < history.lastFailureAt
            ) penalty += 12
        }
        val total = (speed + panel + ping + reliability + recency + port +
            priorityBonus - penalty).coerceIn(0, 100)
        return ScoreBreakdown(
            total, speed, panel, ping, reliability, recency, port,
            penalty, priorityBonus,
        )
    }

    private fun pingPoints(ms: Long, max: Int): Int = when {
        ms <= 80 -> max
        ms <= 150 -> max * 17 / 20
        ms <= 230 -> max * 14 / 20
        ms <= 400 -> max * 10 / 20
        ms <= 700 -> max * 6 / 20
        ms <= 1200 -> max * 3 / 20
        else -> 1
    }

    /**
     * Auto candidates for [profile]. Dead/-1 device pings are out;
     * a picked country stays inside it; Japan public-vpn-* relays
     * keep their first tier for Japan (Matin's standing rule).
     * STABLE = health score; FAST = reported speed first (the old
     * Auto order, health as tiebreak); LOW_PING = device ping first
     * (unmeasured after measured, panel ping only as tiebreak);
     * LAST_SUCCESS = the server that last passed real traffic here
     * (same network first), then STABLE. Favorites get a small
     * stable-mode boost, never enough to beat a proven server.
     * Servers under the panel [minHealthScore] are dropped only
     * when at least one server passes — Auto never empties itself.
     */
    fun autoCandidates(
        servers: List<TartarusPanelSync.FreeServer>,
        countryCode: String?,
        devicePing: Map<String, Long>,
        profile: AutoProfile,
        memory: FreeGateMemory,
        networkKey: String?,
        preferredPorts: List<Int> = listOf(443),
        minHealthScore: Int = 0,
        now: Long = System.currentTimeMillis(),
    ): List<TartarusPanelSync.FreeServer> {
        val code = countryCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        val pool = available(servers, devicePing)
            .filter { code == null || it.countryCode.trim().uppercase() == code }
        fun score(s: TartarusPanelSync.FreeServer): Int =
            healthScore(s, devicePing[s.id], memory.historyFor(s.id, networkKey),
                preferredPorts, now).total +
                if (s.id in memory.favorites) 4 else 0
        val passing = if (minHealthScore > 0) {
            // The pinned node is never dropped by the health floor:
            // the panel already decided it is usable for this user.
            pool.filter { isTartarusNode(it) || score(it) >= minHealthScore }
        } else pool
        val usable = passing.ifEmpty { pool }
        val byProfile = when (profile) {
            AutoProfile.STABLE -> compareByDescending<TartarusPanelSync.FreeServer> { score(it) }
                .thenByDescending { it.speedMbps ?: 0.0 }
            AutoProfile.FAST -> compareByDescending<TartarusPanelSync.FreeServer> {
                    it.speedMbps ?: 0.0
                }.thenByDescending { score(it) }
            AutoProfile.LOW_PING -> compareBy<TartarusPanelSync.FreeServer> {
                    devicePing[it.id]?.takeIf { ms -> ms >= 0 } ?: Long.MAX_VALUE
                }.thenBy { it.ping ?: Int.MAX_VALUE }
                .thenByDescending { score(it) }
            AutoProfile.LAST_SUCCESS -> compareBy<TartarusPanelSync.FreeServer> {
                    when {
                        it.id == memory.lastSuccessId &&
                            memory.lastSuccessNetwork == networkKey -> 0
                        it.id == memory.lastSuccessId -> 1
                        else -> 2
                    }
                }.thenByDescending { score(it) }
        }
        return usable.sortedWith(
            compareBy<TartarusPanelSync.FreeServer> { nodeTier(it) }
                .thenBy {
                    if (code == "JP" && isJapanPublicVpn(it)) 0 else 1
                }
                .then(byProfile).thenBy { it.name.lowercase() },
        )
    }

    /** Search match: name/country/code/host/ddns/proto/port. Pure. */
    fun matchesQuery(server: TartarusPanelSync.FreeServer, query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        return listOfNotNull(
            server.name, server.country, server.countryCode,
            server.host, server.ddns, server.proto,
            server.kind, server.source,
            if (isTartarusNode(server)) "tartarus portal server softether" else null,
            (server.port ?: 443).toString(),
        ).any { it.lowercase().contains(q) }
    }

    /**
     * Manual list, grouped by country like before, with search,
     * region, favorites-only and [sort] applied inside each country.
     * RECOMMENDED = health score; RECENT = recently used first
     * (never-used keep health order after). Favorites float to the
     * top of their country in every sort except NAME.
     */
    fun groupFreeServers(
        servers: List<TartarusPanelSync.FreeServer>,
        query: String,
        region: FreeGateRegion?,
        sort: ManualSort,
        memory: FreeGateMemory,
        devicePing: Map<String, Long>,
        favoritesOnly: Boolean = false,
        preferredPorts: List<Int> = listOf(443),
        now: Long = System.currentTimeMillis(),
    ): List<FreeGateCountryGroup> {
        // Node excluded here: Manual pins it on top (pinnedNode).
        val filtered = servers.distinctBy { it.id }
            .filterNot { isTartarusNode(it) }
            .filter { server ->
                (region == null || regionOfCountry(server.countryCode) == region) &&
                    (!favoritesOnly || server.id in memory.favorites) &&
                    matchesQuery(server, query)
            }
        fun score(s: TartarusPanelSync.FreeServer): Int =
            healthScore(s, devicePing[s.id], memory.history[s.id], preferredPorts, now).total
        val recentRank = memory.recent.withIndex().associate { (i, id) -> id to i }
        val comparator = when (sort) {
            ManualSort.RECOMMENDED ->
                compareByDescending<TartarusPanelSync.FreeServer> { score(it) }
            ManualSort.PING -> compareBy<TartarusPanelSync.FreeServer> {
                devicePing[it.id]?.takeIf { ms -> ms >= 0 }
                    ?: it.ping?.toLong() ?: Long.MAX_VALUE
            }
            ManualSort.SPEED ->
                compareByDescending<TartarusPanelSync.FreeServer> { it.speedMbps ?: 0.0 }
            ManualSort.SCORE ->
                compareByDescending<TartarusPanelSync.FreeServer> { it.score ?: 0 }
            ManualSort.NAME ->
                compareBy<TartarusPanelSync.FreeServer> { it.name.lowercase() }
            ManualSort.RECENT -> compareBy<TartarusPanelSync.FreeServer> {
                recentRank[it.id] ?: Int.MAX_VALUE
            }.thenByDescending { score(it) }
        }
        val withFavorites = if (sort == ManualSort.NAME) comparator else {
            compareByDescending<TartarusPanelSync.FreeServer> {
                it.id in memory.favorites
            }.then(comparator)
        }
        return filtered.groupBy { it.countryCode.trim().uppercase() }
            .map { (code, list) ->
                FreeGateCountryGroup(
                    country = list.firstOrNull()?.country?.takeIf { it.isNotBlank() } ?: code,
                    countryCode = code,
                    servers = list.sortedWith(
                        withFavorites.thenBy { it.name.lowercase() }),
                )
            }
            .sortedWith(
                compareByDescending<FreeGateCountryGroup> { group ->
                    group.servers.maxOfOrNull { score(it) } ?: 0
                }.thenBy { it.country },
            )
    }

    /**
     * Stable per-network key from non-identifying parts (transport,
     * carrier, gateway). Hashed: the stored key reveals neither the
     * gateway address nor the carrier. No SSID/location is ever read.
     */
    fun networkKey(parts: List<String>): String? {
        val joined = parts.map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }.joinToString("|")
        if (joined.isEmpty()) return null
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(joined.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    /** Real-traffic verdict: BOTH directions must move bytes. */
    data class HealthVerdict(val ok: Boolean, val reason: String)

    fun healthVerdict(downloadOk: Boolean, uploadOk: Boolean): HealthVerdict =
        when {
            downloadOk && uploadOk -> HealthVerdict(true, "ok")
            !downloadOk && !uploadOk -> HealthVerdict(false, "no-traffic")
            !downloadOk -> HealthVerdict(false, "no-download")
            else -> HealthVerdict(false, "no-upload")
        }

    /** Anonymous-stats sampling decision. Pure; [roll] in [0,1). */
    fun shouldSample(enabled: Boolean, sampleRate: Double, roll: Double): Boolean =
        enabled && sampleRate > 0.0 && roll < sampleRate.coerceIn(0.0, 1.0)

    // ------------------------------------------------------------------
    // Phase 3 consumption: the panel's `freegate` config-lite block.
    // Defaults reproduce today's app behaviour exactly, so an old
    // panel/cache (no block) changes nothing.
    // ------------------------------------------------------------------

    /** Tartarus-owned SoftEther node (phase 4 block, when usable). */
    data class TartarusNode(
        val host: String,
        val port: Int,
        val hub: String,
        val username: String,
        val password: String,
        val name: String,
        val country: String,
        val countryCode: String,
        val priority: Int,
    )

    data class FreeGatePanelConfig(
        val enabled: Boolean = true,
        val configVersion: Int = 1,
        val preferredPorts: List<Int> = listOf(443),
        val allowedPorts: List<Int> = emptyList(),
        val blockedPorts: List<Int> = emptyList(),
        val softEtherTcp: Boolean = true,
        val openVpnTcp: Boolean = true,
        val openVpnUdp: Boolean = true,
        /** Panel protocol -> usable (engine exists AND flag on). */
        val capabilities: Map<String, Boolean> = emptyMap(),
        val connectTimeoutMs: Int = 25_000,
        val handshakeTimeoutMs: Int = 25_000,
        val probeTimeoutMs: Int = 5_000,
        val healthTimeoutMs: Int = 8_000,
        val maxAttempts: Int = 8,
        val minHealthScore: Int = 0,
        val mtu: Int = 1400,
        val dnsMode: String = "system",
        val dnsServers: List<String> = emptyList(),
        val statsEnabled: Boolean = true,
        val statsSampleRate: Double = 1.0,
        val statsEndpoint: String = "/api/freegate/stats",
        val node: TartarusNode? = null,
    ) {
        /**
         * MTU actually applied. The panel value is honoured when it
         * lowers the MTU, but never above 1300: that cap is the
         * phone-verified PMTU-black-hole fix (see TartarusSoftEther)
         * and a panel default of 1400 must not silently undo it.
         */
        val effectiveMtu: Int get() = mtu.coerceIn(1100, 1300)

        /**
         * DNS actually applied: panel custom servers when set;
         * otherwise the pinned known-good pair. "system"/"off" keep
         * the pin too — volunteer DHCP DNS is often broken and the
         * module cannot use the phone's pre-VPN DNS inside the TUN.
         */
        val effectiveDns: List<String>
            get() = if (dnsMode == "custom" && dnsServers.isNotEmpty()) {
                dnsServers.take(2)
            } else listOf("8.8.8.8", "8.8.4.4")

        /** Probe timeout, fail-fast capped at today's 2.5 s. */
        val effectiveProbeMs: Int get() = probeTimeoutMs.coerceIn(500, 2_500)

        /** Auto handshake wait: panel value, capped at today's 35 s. */
        val effectiveHandshakeMs: Long
            get() = (handshakeTimeoutMs + 10_000).coerceIn(10_000, 35_000).toLong()

        /**
         * Protocols the app may offer: panel capability usable
         * (engine exists AND flag on). Experimental protocols
         * (SSTP/L2TP/WireGuard/VPN-over-DNS/ICMP) have no Android
         * engine here, so a panel flag alone never renders a
         * connect option. Empty capabilities (old panel) = the
         * stable SoftEther path only. Pure.
         */
        fun usableProtocols(): Set<String> =
            if (capabilities.isEmpty()) {
                if (softEtherTcp) setOf("softether_tcp") else emptySet()
            } else {
                capabilities.filterValues { it }.keys
            }

        /** A feed row passes the panel port rules. Pure. */
        fun portAllowed(port: Int): Boolean =
            (allowedPorts.isEmpty() || port in allowedPorts) && port !in blockedPorts

        /** Clamp every field to the panel's own safe ranges. Pure. */
        fun normalized(): FreeGatePanelConfig = copy(
            configVersion = configVersion.coerceIn(1, 1_000_000_000),
            preferredPorts = cleanPorts(preferredPorts),
            allowedPorts = cleanPorts(allowedPorts),
            blockedPorts = cleanPorts(blockedPorts),
            connectTimeoutMs = connectTimeoutMs.coerceIn(1_000, 60_000),
            handshakeTimeoutMs = handshakeTimeoutMs.coerceIn(1_000, 60_000),
            probeTimeoutMs = probeTimeoutMs.coerceIn(500, 30_000),
            healthTimeoutMs = healthTimeoutMs.coerceIn(2_000, 20_000),
            maxAttempts = maxAttempts.coerceIn(1, 20),
            minHealthScore = minHealthScore.coerceIn(0, 100),
            mtu = mtu.coerceIn(1100, 1500),
            dnsMode = dnsMode.takeIf { it in setOf("system", "custom", "off") }
                ?: "system",
            dnsServers = dnsServers.map { it.trim() }
                .filter { it.matches(Regex("^[0-9a-fA-F:.]{2,45}$")) }
                .distinct().take(8),
            statsSampleRate = statsSampleRate.coerceIn(0.0, 1.0),
            statsEndpoint = statsEndpoint.takeIf {
                it.startsWith("/api/") && !it.contains("://")
            } ?: "/api/freegate/stats",
            node = node?.takeIf {
                it.host.isNotBlank() && it.hub.isNotBlank() &&
                    it.username.isNotBlank() && it.password.isNotEmpty()
            }?.let { it.copy(port = it.port.coerceIn(1, 65535)) },
        )

        private fun cleanPorts(ports: List<Int>): List<Int> =
            ports.filter { it in 1..65535 }.distinct().take(64)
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
