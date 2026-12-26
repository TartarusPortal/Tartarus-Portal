package com.v2ray.ang.handler

import com.v2ray.ang.handler.TartarusFreeGate.FreeGateRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Unit tests for [TartarusFreeGate]: the FreeGate tab's categorization
 * of the panel's free VPN Gate servers. All values here are synthetic
 * test data, not real servers.
 */
class TartarusFreeGateTest {

    private fun freeServer(
        id: String,
        name: String = id,
        country: String = "",
        countryCode: String = "",
        ping: Int? = null,
        score: Int? = null,
        speedMbps: Double? = null,
    ) = TartarusPanelSync.FreeServer(
        id = id,
        name = name,
        country = country,
        countryCode = countryCode,
        ping = ping,
        score = score,
        speedMbps = speedMbps,
        proto = "UDP",
    )

    @Test
    fun regionOfCountryMapsKnownCodes() {
        assertEquals(FreeGateRegion.EUROPE, TartarusFreeGate.regionOfCountry("SE"))
        assertEquals(FreeGateRegion.EUROPE, TartarusFreeGate.regionOfCountry("de"))
        assertEquals(FreeGateRegion.ASIA, TartarusFreeGate.regionOfCountry("JP"))
        assertEquals(FreeGateRegion.AMERICAS, TartarusFreeGate.regionOfCountry("US"))
        assertEquals(FreeGateRegion.AFRICA, TartarusFreeGate.regionOfCountry("ZA"))
        assertEquals(FreeGateRegion.OCEANIA, TartarusFreeGate.regionOfCountry("AU"))
    }

    @Test
    fun regionOfCountryFallsBackToOther() {
        assertEquals(FreeGateRegion.OTHER, TartarusFreeGate.regionOfCountry("XX"))
        assertEquals(FreeGateRegion.OTHER, TartarusFreeGate.regionOfCountry(""))
    }

    @Test
    fun groupsByCountrySortedByFastestPing() {
        val servers = listOf(
            freeServer("jp-1", "Japan 1", "Japan", "JP", ping = 200),
            freeServer("se-1", "Sweden 1", "Sweden", "SE", ping = 150),
            freeServer("se-2", "Sweden 2", "Sweden", "SE", ping = 90),
            freeServer("jp-2", "Japan 2", "Japan", "JP", ping = 300),
        )
        val groups = TartarusFreeGate.groupFreeServers(servers, "", null)

        assertEquals(listOf("SE", "JP"), groups.map { it.countryCode })
        assertEquals("Sweden", groups[0].country)
        // Fastest first inside the country; unmeasured last.
        assertEquals(listOf("se-2", "se-1"), groups[0].servers.map { it.id })
        assertEquals(listOf("jp-1", "jp-2"), groups[1].servers.map { it.id })
    }

    @Test
    fun unmeasuredServersSortLast() {
        val servers = listOf(
            freeServer("a", "A", "Sweden", "SE", ping = null),
            freeServer("b", "B", "Sweden", "SE", ping = 50),
        )
        val groups = TartarusFreeGate.groupFreeServers(servers, "", null)

        assertEquals(listOf("b", "a"), groups.single().servers.map { it.id })
    }

    @Test
    fun searchFiltersByNameCountryAndCode() {
        val servers = listOf(
            freeServer("jp-1", "Tokyo Fast", "Japan", "JP", ping = 100),
            freeServer("se-1", "Stockholm", "Sweden", "SE", ping = 100),
        )
        assertEquals(
            listOf("jp-1"),
            TartarusFreeGate.groupFreeServers(servers, "tokyo", null)
                .flatMap { it.servers }.map { it.id },
        )
        assertEquals(
            listOf("se-1"),
            TartarusFreeGate.groupFreeServers(servers, "sweden", null)
                .flatMap { it.servers }.map { it.id },
        )
        assertEquals(
            listOf("jp-1"),
            TartarusFreeGate.groupFreeServers(servers, "jp", null)
                .flatMap { it.servers }.map { it.id },
        )
        assertTrue(
            TartarusFreeGate.groupFreeServers(servers, "zzz", null).isEmpty(),
        )
    }

    @Test
    fun regionFilterKeepsOnlyThatRegion() {
        val servers = listOf(
            freeServer("jp-1", "Japan 1", "Japan", "JP", ping = 100),
            freeServer("se-1", "Sweden 1", "Sweden", "SE", ping = 100),
            freeServer("us-1", "US 1", "United States", "US", ping = 100),
        )
        val groups = TartarusFreeGate.groupFreeServers(servers, "", FreeGateRegion.EUROPE)
        assertEquals(listOf("SE"), groups.map { it.countryCode })
    }

    @Test
    fun duplicateIdsAreDedupedKeepingFirst() {
        // Live 2026-12-10: VPN Gate listed 109.68.187.94 twice (two
        // server entries behind one IP) and the panel derives the id
        // from the hostname, so both rows shared an id. The FreeGate
        // LazyColumn uses id as its item key, so the duplicate crashed
        // the app on scroll (Key ... was already used). The tab must
        // never show the same id twice, whatever the feed sends.
        val servers = listOf(
            freeServer("vg-109-68-187-94", "vpn774748764", "Russian Federation", "RU", ping = 21),
            freeServer("vg-109-68-187-94", "vpn814872525", "Russian Federation", "RU", ping = 21),
            freeServer("jp-1", "Japan 1", "Japan", "JP", ping = 100),
        )
        val groups = TartarusFreeGate.groupFreeServers(servers, "", null)
        val ids = groups.flatMap { it.servers }.map { it.id }
        assertEquals(listOf("vg-109-68-187-94", "jp-1"), ids)
        assertEquals("vpn774748764", groups.flatMap { it.servers }.first().name)
    }

    @Test
    fun flagEmojiForCountryCode() {
        assertEquals("🇸🇪", TartarusFreeGate.countryFlagEmoji("SE"))
        assertEquals("🇯🇵", TartarusFreeGate.countryFlagEmoji("jp"))
        assertEquals("", TartarusFreeGate.countryFlagEmoji(""))
        assertEquals("", TartarusFreeGate.countryFlagEmoji("SWE"))
        assertEquals("", TartarusFreeGate.countryFlagEmoji("S1"))
    }

    @Test
    fun autoCandidatesRankBySpeedNotPingAndJapanPublicTopForJapan() {
        val servers = listOf(
            // Fastest speed overall, best ping too — but not Japan public.
            freeServer("kr-1", "vpn111", "Korea", "KR", ping = 10, speedMbps = 900.0),
            // Japan volunteer, faster than the public relay.
            freeServer("jp-vol", "vpn222", "Japan", "JP", ping = 20, speedMbps = 800.0),
            // Japan public-vpn relay: priority tier, speed inside tier.
            freeServer("jp-pub-slow", "public-vpn-10", "Japan", "JP", ping = 300, speedMbps = 100.0),
            freeServer("jp-pub-fast", "public-vpn-20", "Japan", "JP", ping = 400, speedMbps = 200.0),
        )
        // Auto country: pure fastest-by-speed across locations.
        val auto = TartarusFreeGate.autoCandidates(servers, null)
        assertEquals(
            listOf("kr-1", "jp-vol", "jp-pub-fast", "jp-pub-slow"),
            auto.map { it.id },
        )
        // A picked country stays inside that country.
        val japan = TartarusFreeGate.autoCandidates(servers, "JP")
        assertEquals(listOf("jp-pub-fast", "jp-pub-slow", "jp-vol"), japan.map { it.id })
        val korea = TartarusFreeGate.autoCandidates(servers, "KR")
        assertEquals(listOf("kr-1"), korea.map { it.id })
    }

    @Test
    fun autoExcludesDeadMinusOneAndCountsExactAvailable() {
        val servers = listOf(
            freeServer("jp-1", "public-vpn-1", "Japan", "JP", speedMbps = 100.0),
            freeServer("jp-2", "public-vpn-2", "Japan", "JP", speedMbps = 200.0),
            freeServer("jp-2", "public-vpn-2-dup", "Japan", "JP", speedMbps = 200.0),
            freeServer("kr-1", "vpn333", "Korea", "KR", speedMbps = 300.0),
        )
        val devicePing = mapOf("jp-2" to -1L, "kr-1" to 50L)
        val candidates = TartarusFreeGate.autoCandidates(servers, null, devicePing)
        assertEquals(listOf("kr-1", "jp-1"), candidates.map { it.id })
        val countries = TartarusFreeGate.autoCountries(servers, devicePing)
        assertEquals(1, countries.first { it.countryCode == "JP" }.count)
        assertEquals(1, countries.first { it.countryCode == "KR" }.count)
    }

    @Test
    fun smartCandidatesUseHealthHistoryAndQuarantine() {
        val good = freeServer("good", "Good", "Japan", "JP", ping = 100, speedMbps = 200.0)
        val bad = freeServer("bad", "Bad", "Japan", "JP", ping = 50, speedMbps = 900.0)
        val state = TartarusFreeGateStore.State(
            attempts = listOf(
                TartarusFreeGateStore.Attempt("good", "cellular:test", true, 1),
                TartarusFreeGateStore.Attempt("bad", "cellular:test", false, 2),
            ),
            quarantineUntil = mapOf("bad" to Long.MAX_VALUE),
        )
        val result = TartarusFreeGate.smartCandidates(
            listOf(bad, good), "JP", profile = TartarusFreeGate.AutoProfile.STABLE,
            state = state, networkKey = "cellular:test", nowMs = 10,
        )
        assertEquals(listOf("good"), result.map { it.server.id })
        assertTrue(result.single().reason.contains("worked on this network"))
    }

    @Test
    fun smartCandidatesRespectPanelBlacklistPortsAndMinScore() {
        val a = freeServer("a", "A", "Sweden", "SE", ping = 100, speedMbps = 100.0)
        val b = freeServer("b", "B", "Sweden", "SE", ping = 100, speedMbps = 100.0)
        val settings = TartarusPanelSync.FreeGateSettings(
            blacklist = listOf("a"), allowed_ports = listOf(443), min_score = 0,
        )
        val result = TartarusFreeGate.smartCandidates(listOf(a, b), "SE", settings = settings)
        assertEquals(listOf("b"), result.map { it.server.id })
    }
}
