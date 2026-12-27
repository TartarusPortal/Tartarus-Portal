package com.v2ray.ang.handler

import com.google.gson.JsonParser
import com.v2ray.ang.handler.TartarusFreeGate.AutoProfile
import com.v2ray.ang.handler.TartarusFreeGate.FreeGateMemory
import com.v2ray.ang.handler.TartarusFreeGate.FreeGateRegion
import com.v2ray.ang.handler.TartarusFreeGate.ManualSort
import com.v2ray.ang.handler.TartarusFreeGate.ServerHistory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Phases 1-3 (test draft): health scoring, Auto profiles,
 * per-network memory, favorites/recent/search/sort, panel
 * `freegate` config consumption, anonymous stats body. All values
 * are synthetic; no real server or credential appears here.
 */
class TartarusFreeGatePhasesTest {

    private val now = 1_800_000_000_000L

    private fun server(
        id: String,
        countryCode: String = "JP",
        ping: Int? = null,
        score: Int? = null,
        speedMbps: Double? = null,
        port: Int? = 443,
        name: String = id,
    ) = TartarusPanelSync.FreeServer(
        id = id,
        host = "203.0.113.10",
        port = port,
        ddns = "$id.opengw.net",
        name = name,
        country = "Japan",
        countryCode = countryCode,
        ping = ping,
        score = score,
        speedMbps = speedMbps,
        proto = "tcp",
    )

    @Test
    fun healthScoreRewardsProvenFastLowPingAndPenalizesFailures() {
        val proven = ServerHistory(
            attempts = 10, successes = 9, failures = 1,
            lastSuccessAt = now - 3_600_000, lastAttemptAt = now - 3_600_000,
        )
        val good = TartarusFreeGate.healthScore(
            server("a", speedMbps = 500.0, score = 500_000),
            devicePingMs = 90, history = proven, now = now,
        )
        val bad = TartarusFreeGate.healthScore(
            server("b", speedMbps = 5.0, score = 100, port = 1194),
            devicePingMs = -1,
            history = ServerHistory(
                attempts = 4, failures = 4, consecutiveFailures = 4,
                lastFailureAt = now - 60_000, lastAttemptAt = now - 60_000,
            ),
            now = now,
        )
        assertTrue(good.total > 75, "proven server scores high: $good")
        assertTrue(bad.total < 25, "failing dead server scores low: $bad")
        assertEquals(0, bad.ping)
        assertTrue(bad.penalty > 0)
        // Unknown server stays tryable, never zero.
        val unknown = TartarusFreeGate.healthScore(server("c"), now = now)
        assertTrue(unknown.total in 20..60, "unknown is neutral: $unknown")
    }

    @Test
    fun autoProfilesOrderDifferently() {
        val servers = listOf(
            server("fast-failing", speedMbps = 900.0),
            server("slow-proven", speedMbps = 80.0),
            server("low-ping", speedMbps = 200.0),
        )
        val memory = FreeGateMemory(
            history = mapOf(
                "fast-failing" to ServerHistory(
                    attempts = 6, failures = 6, consecutiveFailures = 6,
                    lastFailureAt = now - 3_600_000,
                ),
                "slow-proven" to ServerHistory(
                    attempts = 10, successes = 10,
                    lastSuccessAt = now - 3_600_000,
                ),
            ),
            lastSuccessId = "low-ping",
            lastSuccessNetwork = "net1",
        )
        val ping = mapOf("fast-failing" to 300L, "slow-proven" to 250L,
            "low-ping" to 60L)
        fun first(profile: AutoProfile) = TartarusFreeGate.autoCandidates(
            servers, null, ping, profile, memory, "net1", now = now,
        ).first().id
        assertEquals("slow-proven", first(AutoProfile.STABLE))
        assertEquals("fast-failing", first(AutoProfile.FAST))
        assertEquals("low-ping", first(AutoProfile.LOW_PING))
        assertEquals("low-ping", first(AutoProfile.LAST_SUCCESS))
        // Dead servers are excluded in every profile.
        val dead = TartarusFreeGate.autoCandidates(
            servers, null, ping + ("low-ping" to -1L),
            AutoProfile.LOW_PING, memory, "net1", now = now,
        )
        assertTrue(dead.none { it.id == "low-ping" })
        // Min health never empties Auto.
        val filtered = TartarusFreeGate.autoCandidates(
            servers, null, ping, AutoProfile.STABLE, memory, "net1",
            minHealthScore = 100, now = now,
        )
        assertEquals(3, filtered.size)
    }

    @Test
    fun perNetworkMemoryAndLastSuccess() {
        var memory = FreeGateMemory()
        memory = memory.recorded("a", true, now, 1200, "wifi-home")
        memory = memory.recorded("a", false, now + 1000, null, "cellular")
        memory = memory.recorded("b", true, now + 2000, 900, "cellular")
        assertEquals(1, memory.historyFor("a", "wifi-home")?.successes)
        assertEquals(1, memory.historyFor("a", "cellular")?.failures)
        assertEquals("b", memory.lastSuccessId)
        assertEquals("cellular", memory.lastSuccessNetwork)
        assertEquals(listOf("b", "a"), memory.recent)
        // Favorites toggle + recent cap/dedupe.
        memory = memory.toggleFavorite("a").withRecent("a")
        assertTrue("a" in memory.favorites)
        assertEquals("a", memory.recent.first())
        assertFalse("a" in memory.toggleFavorite("a").favorites)
        // Network key is a hash: stable, and reveals no input.
        val key = TartarusFreeGate.networkKey(listOf("wifi", "192.168.1.1"))
        assertEquals(key, TartarusFreeGate.networkKey(listOf("WiFi", "192.168.1.1")))
        assertFalse(key!!.contains("192"))
        assertNull(TartarusFreeGate.networkKey(listOf("", " ")))
    }

    @Test
    fun manualSearchSortFavoritesRecent() {
        val servers = listOf(
            server("jp-1", speedMbps = 100.0, score = 10, name = "tokyo"),
            server("jp-2", speedMbps = 500.0, score = 99, name = "osaka"),
            server("se-1", countryCode = "SE", speedMbps = 300.0, name = "stockholm"),
        )
        val memory = FreeGateMemory(
            favorites = setOf("jp-1"), recent = listOf("jp-2", "jp-1"),
        )
        fun ids(
            query: String = "",
            sort: ManualSort = ManualSort.SPEED,
            favoritesOnly: Boolean = false,
        ) = TartarusFreeGate.groupFreeServers(
            servers, query, null, sort, memory, emptyMap(),
            favoritesOnly, now = now,
        ).flatMap { it.servers }.map { it.id }
        // Search hits host/ddns/port too, not only name/country.
        assertEquals(listOf("jp-2"), ids(query = "jp-2.opengw"))
        assertEquals(3, ids(query = "443").size)
        assertEquals(listOf("jp-1"), ids(favoritesOnly = true))
        // Favorite floats first in its country; speed orders the rest.
        val speed = ids()
        assertTrue(speed.indexOf("jp-1") < speed.indexOf("jp-2"))
        // Recent sort: jp-2 used most recently (favorite still first
        // in-country is the documented float; check JP internal order
        // via a memory without favorites).
        val recent = TartarusFreeGate.groupFreeServers(
            servers, "", null, ManualSort.RECENT,
            FreeGateMemory(recent = listOf("jp-2", "jp-1")),
            emptyMap(), now = now,
        ).first { it.countryCode == "JP" }.servers.map { it.id }
        assertEquals(listOf("jp-2", "jp-1"), recent)
        // Region filter still applies.
        val europe = TartarusFreeGate.groupFreeServers(
            servers, "", FreeGateRegion.EUROPE, ManualSort.NAME,
            memory, emptyMap(), now = now,
        )
        assertEquals(listOf("se-1"), europe.flatMap { it.servers }.map { it.id })
    }

    @Test
    fun healthVerdictNeedsBothDirections() {
        assertTrue(TartarusFreeGate.healthVerdict(true, true).ok)
        assertEquals("no-upload", TartarusFreeGate.healthVerdict(true, false).reason)
        assertEquals("no-download", TartarusFreeGate.healthVerdict(false, true).reason)
        assertEquals("no-traffic", TartarusFreeGate.healthVerdict(false, false).reason)
        assertTrue(TartarusFreeGate.shouldSample(true, 0.5, 0.4))
        assertFalse(TartarusFreeGate.shouldSample(true, 0.5, 0.6))
        assertFalse(TartarusFreeGate.shouldSample(false, 1.0, 0.0))
        assertFalse(TartarusFreeGate.shouldSample(true, 0.0, 0.0))
    }

    @Test
    fun panelConfigDefaultsPreserveTodayAndClamp() {
        val defaults = TartarusPanelSync.parseFreeGateConfig(null)
        assertEquals(1300, defaults.effectiveMtu)
        assertEquals(listOf("8.8.8.8", "8.8.4.4"), defaults.effectiveDns)
        assertEquals(2500, defaults.effectiveProbeMs)
        assertEquals(8, defaults.maxAttempts)
        assertNull(defaults.node)
        val parsed = TartarusPanelSync.parseFreeGateConfig(
            JsonParser.parseString(
                """
                {"enabled":true,"config_version":7,
                 "preferred_ports":[8443,443,99999],
                 "allowed_ports":[],"blocked_ports":[1194],
                 "protocols":{"softether_tcp":true,"sstp":true},
                 "capabilities":{"sstp":{"usable":false},
                                 "softether_tcp":{"usable":true}},
                 "timeouts":{"connect_ms":90000,"handshake_ms":1000,
                             "probe_ms":9000,"health_ms":6000},
                 "max_attempts":99,"min_health_score":40,"mtu":1200,
                 "dns":{"mode":"custom","servers":["1.1.1.1","bad host!"]},
                 "stats":{"enabled":true,"sample_rate":0.25},
                 "stats_endpoint":"/api/freegate/stats",
                 "tartarus_node":{"usable":false,"host":"node.example",
                   "password":"synthetic","hub":"freegate",
                   "username":"tartarus"}}
                """.trimIndent(),
            ).asJsonObject,
        )
        assertEquals(7, parsed.configVersion)
        assertEquals(listOf(8443, 443), parsed.preferredPorts)
        assertFalse(parsed.portAllowed(1194))
        assertTrue(parsed.portAllowed(443))
        assertEquals(60_000, parsed.connectTimeoutMs)
        assertEquals(2500, parsed.effectiveProbeMs)
        assertEquals(20, parsed.maxAttempts)
        assertEquals(1200, parsed.effectiveMtu)
        assertEquals(listOf("1.1.1.1"), parsed.effectiveDns)
        assertEquals(0.25, parsed.statsSampleRate)
        assertEquals(false, parsed.capabilities["sstp"])
        // Experimental usable=false never becomes an offered protocol.
        assertEquals(setOf("softether_tcp"), parsed.usableProtocols())
        assertEquals(
            setOf("softether_tcp"),
            TartarusFreeGate.FreeGatePanelConfig().usableProtocols(),
        )
        assertEquals(true, parsed.capabilities["softether_tcp"])
        // Kill-switched / unusable node: credential never kept.
        assertNull(parsed.node)
        assertNull(TartarusPanelSync.tartarusNodeServer(parsed))
    }

    @Test
    fun usableNodeBecomesRowWithCredential() {
        val config = TartarusPanelSync.parseFreeGateConfig(
            JsonParser.parseString(
                """
                {"enabled":true,
                 "tartarus_node":{"usable":true,"host":"node.example",
                   "port":8443,"hub":"freegate","username":"tartarus",
                   "password":"synthetic","name":"Tartarus Node",
                   "country":"United States","country_code":"us",
                   "priority":5}}
                """.trimIndent(),
            ).asJsonObject,
        )
        val row = TartarusPanelSync.tartarusNodeServer(config)!!
        assertEquals(TartarusPanelSync.TARTARUS_NODE_ID, row.id)
        assertEquals("node.example", row.host)
        assertEquals(8443, row.port)
        assertEquals("freegate", row.hub)
        assertEquals("US", row.countryCode)
        assertEquals(5, row.priority)
        // SoftEther config carries the node credential + panel MTU/DNS.
        val conn = TartarusSoftEther.buildConnectionConfig(
            row, row.host!!, port = row.port!!,
            panelConfig = config.copy(mtu = 1250),
        )
        assertEquals("tartarus", conn.username)
        assertEquals("freegate", conn.virtualHub)
        assertEquals(1250, conn.mtu)
        // Panel protocol off hides the node row too.
        assertNull(
            TartarusPanelSync.tartarusNodeServer(
                config.copy(softEtherTcp = false),
            ),
        )
    }

    private fun node(priority: Int? = 10) = TartarusPanelSync.FreeServer(
        id = TartarusPanelSync.TARTARUS_NODE_ID,
        host = "203.0.113.20",
        port = 8443,
        name = "Tartarus Node",
        country = "United States",
        countryCode = "US",
        ping = null,
        score = null,
        speedMbps = null,
        proto = "tcp",
        kind = "tartarus_node",
        source = "tartarus",
        priority = priority,
    )

    @Test
    fun tartarusNodePinnedManualAndFirstInAuto() {
        val servers = listOf(
            server("us-1", countryCode = "US", speedMbps = 900.0,
                score = 900_000, name = "fast-us"),
            server("jp-1", speedMbps = 800.0, name = "public-vpn-1"),
            node(),
        )
        // Manual: node pinned separately, never inside a group.
        val pinned = TartarusFreeGate.pinnedNode(servers)
        assertEquals(TartarusPanelSync.TARTARUS_NODE_ID, pinned?.id)
        val groups = TartarusFreeGate.groupFreeServers(
            servers, "", null, ManualSort.RECOMMENDED,
            FreeGateMemory(), emptyMap(), now = now,
        )
        assertTrue(groups.flatMap { it.servers }
            .none { TartarusFreeGate.isTartarusNode(it) })
        // Search finds it by clear label words; region/favorites
        // filters still apply to the pinned card.
        assertEquals(pinned?.id,
            TartarusFreeGate.pinnedNode(servers, "tartarus")?.id)
        assertEquals(pinned?.id,
            TartarusFreeGate.pinnedNode(servers, "softether")?.id)
        assertNull(TartarusFreeGate.pinnedNode(
            servers, "", FreeGateRegion.EUROPE))
        assertNull(TartarusFreeGate.pinnedNode(
            servers, "", null, favoritesOnly = true))
        // Auto: panel priority 10 tries the node first in every
        // profile, even against faster/proven feed servers, and
        // the health floor never drops it.
        for (profile in AutoProfile.entries) {
            val first = TartarusFreeGate.autoCandidates(
                servers, null, emptyMap(), profile,
                FreeGateMemory(), null, minHealthScore = 100, now = now,
            ).first()
            assertEquals(TartarusPanelSync.TARTARUS_NODE_ID, first.id,
                "node first for $profile")
        }
        // A picked non-US country stays inside that country.
        val japan = TartarusFreeGate.autoCandidates(
            servers, "JP", emptyMap(), AutoProfile.STABLE,
            FreeGateMemory(), null, now = now,
        )
        assertTrue(japan.none { TartarusFreeGate.isTartarusNode(it) })
        // Priority above 10 ranks it with the feed instead.
        val demoted = TartarusFreeGate.autoCandidates(
            listOf(servers[0], node(priority = 50)), null, emptyMap(),
            AutoProfile.FAST, FreeGateMemory(), null, now = now,
        )
        assertEquals("us-1", demoted.first().id)
        // Health score carries the own-node bonus, not volunteer-low.
        val nodeScore = TartarusFreeGate.healthScore(node(), now = now)
        assertEquals(25, nodeScore.priority)
        assertTrue(nodeScore.total >= 50, "node score: $nodeScore")
    }

    @Test
    fun memoryJsonRoundTripAndStatsBodyPrivacy() {
        val memory = FreeGateMemory(
            favorites = setOf("a"),
            recent = listOf("b", "a"),
            history = mapOf("a" to ServerHistory(
                attempts = 3, successes = 2, failures = 1,
                lastSuccessAt = now, lastLatencyMs = 800,
            )),
            networkHistory = mapOf("net1" to mapOf(
                "a" to ServerHistory(attempts = 1, successes = 1),
            )),
            lastSuccessId = "a",
            lastSuccessNetwork = "net1",
            lastSuccessAt = now,
            profile = AutoProfile.LOW_PING,
        )
        val decoded = TartarusFreeGateStore.decodeMemory(
            TartarusFreeGateStore.encodeMemory(memory),
        )
        assertEquals(memory, decoded)
        assertEquals(
            FreeGateMemory(),
            TartarusFreeGateStore.decodeMemory("not json"),
        )
        val body = TartarusFreeGateStore.statsBody(
            server("vg-203-0-113-10"), "success", 1234,
        )
        assertTrue(body.contains("\"server_id\":\"vg-203-0-113-10\""))
        assertTrue(body.contains("\"protocol\":\"softether_tcp\""))
        assertFalse(body.contains("device"))
        assertFalse(body.contains("license"))
        assertFalse(body.contains("203.0.113"))
    }
}
