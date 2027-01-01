package com.v2ray.ang.handler

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.v2ray.ang.AppConfig
import com.v2ray.ang.core.CoreServiceManager
import com.v2ray.ang.dto.UrlContentRequest
import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Tartarus Portal: fetches the server list from the Phantom VPN admin panel and
 * turns it into PattNG profiles.
 *
 * The panel is the web admin Matin already uses. The app reaches it through
 * https://tartarus.cv/ (Matin's domain on the Holland server, reverse-proxying
 * to the panel Worker) because workers.dev is filtered in Iran and the list
 * must refresh without a VPN (2026-12-11). The app fetches the LITE config
 * (GET /api/config-lite, a few KB): the full /api/config inlined every free
 * server's .ovpn and reached 1.3 MB, which stalled half-loaded on Matin's
 * filtered line; lite free entries are metadata + host only and the one
 * .ovpn a connect needs is fetched on demand. Premium servers are gated by
 * a license code (?license=): without a valid code the panel serves only
 * the free-tier premium servers Matin marked — the rest never reach the
 * device. Each premium server is the exact
 * proxy URI Matin pasted (vless:// / trojan:// / vmess:// ...), stored
 * verbatim in the entry's `uri` field, and the app imports that URI directly
 * through the existing [AngConfigManager.importBatchConfig] and the existing
 * VlessFmt/TrojanFmt/... parsers — no conversion, so nothing can be lost.
 * The free VPN Gate servers are cached on device and shown in the FreeGate
 * tab (SoftEther connects to the entry's `host`; OpenVPN fetches the .ovpn
 * on demand). A presence heartbeat (POST /api/heartbeat, anonymous device
 * id) powers the online-users count in the panel and the app.
 *
 * The sing-box `outbound` next to the URI is only a parsed preview for the
 * admin UI. It is NOT used to build a profile when `uri` exists: the old
 * URI -> sing-box -> URI round trip was lossy (spiderX / encryption / flow /
 * transport could be mangled or dropped) and a panel server could say
 * "Connected" while passing no traffic. Entries without a `uri` (added as
 * raw sing-box JSON, which has no URI) still go through the legacy
 * [premiumEntryToUri] conversion, clearly marked as such.
 *
 * The core/Xray connect path is untouched: a fetched server is just a normal
 * profile once it lands in the store.
 */
object TartarusPanelSync {

    /**
     * The lite panel endpoint (metadata-only free list, a few KB — the
     * full config stalled on filtered lines). The stored license code,
     * when one exists, rides along as ?license= (see [panelConfigUrl]).
     */
    const val PANEL_CONFIG_URL = "https://tartarus.cv/api/config-lite"

    /** One free server's .ovpn, fetched on demand for the OpenVPN engine. */
    const val PANEL_OVPN_URL = "https://tartarus.cv/api/vpngate/ovpn"

    /** Presence heartbeat (online-users count; 5-minute TTL panel-side). */
    const val PANEL_HEARTBEAT_URL = "https://tartarus.cv/api/heartbeat"

    /** The subscription group the panel-fetched premium servers live in. */
    const val PANEL_GROUP_ID = "tartarus-panel"

    /** Row id of the Tartarus-owned node in the FreeGate list. */
    const val TARTARUS_NODE_ID = "tartarus-node-1"

    /** Result of a successful refresh. */
    data class PanelSyncResult(
        /** How many premium servers were imported from the panel. */
        val premiumImported: Int,
        /** How many free VPN Gate servers the panel returned. */
        val freeCount: Int,
    )

    /** A free VPN Gate server, as the FreeGate tab shows it. */
    data class FreeServer(
        val id: String,
        /** The server host/IP (lite entries carry it; older cached
         * entries may not — [freeServerRemote] falls back to the .ovpn). */
        val host: String? = null,
        /** Per-server SoftEther TCP port (volunteer rows from the VPN
         * Gate website table; academic relays are 443). Null in older
         * cached lists = 443. */
        val port: Int? = null,
        /** DDNS hostname (vpnXXXX.opengw.net) for display; connect
         * dials [host] (the IP) per VPN Gate's censorship guidance. */
        val ddns: String? = null,
        val name: String,
        val country: String,
        val countryCode: String,
        val ping: Int?,
        val score: Int?,
        /** VPN Gate reported line speed (Mbps); Auto Connection ranks
         * by this, never by ping. Null in older cached lists. */
        val speedMbps: Double? = null,
        val proto: String?,
        /**
         * The server's .ovpn config, base64 (the panel's `ovpn_base64`).
         * Lite entries do not carry it; the OpenVPN engine fetches it on
         * demand ([fetchOvpnBase64]) when this is null.
         */
        val ovpnBase64: String? = null,
        /** Feed kind/source (softether/openvpn, web/csv) when sent. */
        val kind: String? = null,
        val source: String? = null,
        /** Tartarus node only: hub credential. Null for VPN Gate
         * rows (public vpn/vpn on the vpngate hub). Never cached
         * in the free list; injected at read time from config. */
        val username: String? = null,
        val password: String? = null,
        val hub: String? = null,
        /** Tartarus node Auto priority hint; null for feed rows. */
        val priority: Int? = null,
    )

    /**
     * App remote-config, as the admin panel serves it in /api/config-lite
     * `app_config`: links Matin sets in the panel (Telegram channel,
     * support URL) that the app picks up on its next refresh — no app
     * update needed to change them. Empty until he sets them. Field
     * names are snake_case to match the panel JSON (plain Gson, no
     * naming policy), like `warp_enabled` above.
     */
    data class TartarusAppConfig(
        val telegram_channel: String = "",
        val support_url: String = "",
        /** Banner text shown under the header; empty hides it. */
        val announcement: String = "",
        /** Where the update banner sends the user; empty hides it. */
        val update_url: String = "",
        /** Newest released version; the update banner shows when this
         * is newer than the running app. Empty hides it. */
        val latest_version: String = "",
        /** In-app update mode from the panel: off / optional / forced.
         * Empty (old panel/cache) means optional, the old banner. */
        val update_mode: String = "",
        /** Changelog text shown in the in-app update sheet. */
        val update_changelog: String = "",
        /** Direct APK link downloaded inside the app; empty falls
         * back to opening [update_url] in the browser. */
        val update_apk_url: String = "",
        /**
         * Tab visibility. Nullable on purpose: Gson bypasses Kotlin
         * defaults for fields missing in an old cached JSON, so a
         * non-null Boolean would deserialize as false and hide the tab
         * for everyone upgrading. Null means "not set" = visible.
         */
        val show_freegate: Boolean? = null,
        val show_masque: Boolean? = null,
    ) {
        /** FreeGate tab visible unless the panel explicitly hid it. */
        val showFreeGate: Boolean get() = show_freegate != false

        /** Masque tab visible unless the panel explicitly hid it. */
        val showMasque: Boolean get() = show_masque != false

        /** Normalized update mode: off, optional or forced. */
        val updateMode: String
            get() = when (update_mode?.trim()?.lowercase()) {
                "off" -> "off"
                "forced" -> "forced"
                else -> "optional"
            }
    }

    /**
     * The panel's verdict on the stored license code, as served in the
     * config's `license` block. [expiresAt] is epoch millis, null for a
     * code without expiry (or no code at all).
     */
    data class LicenseStatus(
        val valid: Boolean = false,
        val label: String? = null,
        val expiresAt: Long? = null,
        /** Panel rejection reason: device_mismatch = the code is bound
         * to another device (one-device lock, 2026-12-17). */
        val reason: String? = null,
    )

    /**
     * Live panel status the home reads: license verdict, online-users
     * count, and the app remote-config. Seeded from cache so the first
     * frame already shows the right tabs/banner; [refreshFromPanel]
     * and [sendHeartbeat] update it.
     */
    data class PanelStatus(
        val license: LicenseStatus = LicenseStatus(),
        val onlineUsers: Int = 0,
        val appConfig: TartarusAppConfig = TartarusAppConfig(),
        /** Panel server name -> subscription/category, for Servers E grouping. */
        val serverCategories: Map<String, String> = emptyMap(),
        /** Starred server names: Matin's own clean dedicated servers. */
        val starredServers: Set<String> = emptySet(),
    )

    private val _status = MutableStateFlow(
        PanelStatus(
            license = cachedLicenseStatus(),
            appConfig = cachedAppConfig(),
            serverCategories = cachedServerCategories(),
            starredServers = cachedStarredServers(),
        )
    )
    val status: StateFlow<PanelStatus> = _status.asStateFlow()

    /** The /api/config-lite shape — only the fields the app needs. */
    private class PanelConfig {
        var version: Int = 0
        var warp_enabled: Boolean = false
        var license: LicenseStatus? = null
        var online_users: Int = 0
        var free: List<JsonObject>? = null
        // Merged academic + volunteer list with per-server ports;
        // `free` stays port-443-only for older apps.
        var vpngate_all: List<JsonObject>? = null
        var premium: List<JsonObject>? = null
        var app_config: TartarusAppConfig? = null
        var freegate: JsonObject? = null
    }

    /**
     * Makes sure the two groups the Tartarus home uses exist, creating them
     * when they are missing. Idempotent; existing groups are left alone.
     *
     * - [PANEL_GROUP_ID]: the panel-fetched premium servers (Servers tab).
     * - [AppConfig.DEFAULT_SUBSCRIPTION_ID]: the manually-added servers
     *   (Custom Configs tab). This is the default group, so servers Matin
     *   already added by hand (e.g. his Sweden config) stay exactly where
     *   they are and show up in the Custom Configs tab.
     */
    fun ensureTartarusGroups() {
        if (MmkvManager.decodeSubscription(PANEL_GROUP_ID) == null) {
            MmkvManager.tryEncodeSubscription(
                PANEL_GROUP_ID,
                SubscriptionItem().apply { remarks = "Tartarus Portal" },
            )
        }
        if (MmkvManager.decodeSubscription(AppConfig.DEFAULT_SUBSCRIPTION_ID) == null) {
            MmkvManager.tryEncodeSubscription(
                AppConfig.DEFAULT_SUBSCRIPTION_ID,
                SubscriptionItem().apply { remarks = "Custom Configs" },
            )
        }
    }

    /** The stored license code, trimmed, or null when none is stored. */
    fun storedLicenseCode(): String? =
        MmkvManager.decodeTartarusLicenseCode()?.trim()?.takeIf { it.isNotEmpty() }

    /** Stores (or, with a blank code, clears) the license code. */
    fun storeLicenseCode(code: String) {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) {
            MmkvManager.clearTartarusLicenseCode()
        } else {
            MmkvManager.encodeTartarusLicenseCode(trimmed)
        }
    }

    /** The lite config URL, with the stored license code and this
     * device's anonymous id when a code exists — the panel binds the
     * code to the first device that presents it and rejects others.
     * Internal for unit tests. */
    internal fun panelConfigUrl(licenseCode: String?, device: String? = null): String {
        val code = licenseCode?.trim()?.takeIf { it.isNotEmpty() } ?: return PANEL_CONFIG_URL
        val dev = device?.trim()?.takeIf { it.isNotEmpty() }
        return if (dev == null) {
            "$PANEL_CONFIG_URL?license=${encode(code)}"
        } else {
            "$PANEL_CONFIG_URL?license=${encode(code)}&device=${encode(dev)}"
        }
    }

    /**
     * Fetches /api/config-lite (with the stored license code) and applies
     * it. Returns the result on a successful fetch, or null when the fetch
     * failed or the panel answered with something unusable — the caller
     * then keeps the cached list and shows a short "could not refresh"
     * state. Never throws, never wipes the stored servers on failure.
     */
    fun refreshFromPanel(): PanelSyncResult? {
        return try {
            val body = panelGet(panelConfigUrl(storedLicenseCode(), deviceId())) ?: return null
            val config = JsonUtil.fromJsonSafe(body, PanelConfig::class.java) ?: return null

            ensureTartarusGroups()

            // Premium: the panel serves each server's exact proxy URI in
            // `uri`; import those lines verbatim through the existing batch
            // import (replace the panel group with what the panel currently
            // lists; the panel is the source of truth). Entries without a
            // `uri` (raw sing-box JSON) fall back to the legacy outbound
            // conversion below.
            val uriLines = config.premium.orEmpty()
                .mapNotNull { entry -> premiumEntryToUriLine(entry) }
            val imported = if (uriLines.isNotEmpty()) {
                AngConfigManager.importBatchConfig(
                    uriLines.joinToString("\n"),
                    PANEL_GROUP_ID,
                    append = false,
                ).first
            } else {
                // The panel lists no premium servers. Do not wipe a
                // previously fetched list on an empty answer; the panel is
                // simply empty (Matin has not pasted a server yet) and the
                // cached servers stay until he adds one.
                MmkvManager.decodeServerList(PANEL_GROUP_ID).size
            }

            // Per-server panel options (FinalMask / ECH / dialMode) land on the
            // imported profiles; see applyPremiumOptions for the matching.
            applyPremiumOptions(config.premium.orEmpty())
            val serverCategories = premiumCategories(config.premium.orEmpty())
            MmkvManager.encodeTartarusServerCategories(JsonUtil.toJson(serverCategories))
            val starredServers = premiumStarred(config.premium.orEmpty())
            MmkvManager.encodeTartarusStarredServers(JsonUtil.toJson(starredServers))

            // Free: cache the raw list on device so the FreeGate tab works
            // offline; SoftEther connects to each entry's host.
            val freeList = config.vpngate_all?.takeIf { it.isNotEmpty() }
                ?: config.free.orEmpty()
            MmkvManager.encodeTartarusFreeServers(JsonUtil.toJson(freeList))

            // App remote-config: cache it so Settings can use the panel's
            // links offline and without an app update. Only overwrite when
            // the panel sent one; an absent block leaves the last value.
            config.app_config?.let {
                MmkvManager.encodeTartarusAppConfig(JsonUtil.toJson(it))
            }

            // FreeGate panel config (phase 3): cache the whole block
            // when sent. Overwriting unconditionally is the kill
            // switch: a withdrawn node arrives blanked and replaces
            // any cached endpoint/credential. Absent block (old
            // panel) leaves the last config, like app_config.
            config.freegate?.let {
                MmkvManager.encodeTartarusFreeGateConfig(JsonUtil.toJson(it))
            }

            // License verdict + online count + remote-config for the UI.
            val license = config.license ?: LicenseStatus()
            MmkvManager.encodeTartarusLicenseStatus(JsonUtil.toJson(license))
            _status.value = PanelStatus(
                license = license,
                onlineUsers = config.online_users,
                appConfig = config.app_config?.let { normalizeAppConfig(it) }
                    ?: _status.value.appConfig,
                serverCategories = serverCategories,
                starredServers = starredServers,
            )

            PanelSyncResult(premiumImported = imported, freeCount = freeList.size)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "TartarusPanelSync: panel refresh failed", e)
            null
        }
    }

    /** Extracts name -> category/source from premium entries, panel order kept. */
    internal fun premiumCategories(entries: List<JsonObject>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (entry in entries) {
            val name = entry.getString("name")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val category = entry.getString("category")?.trim()?.takeIf { it.isNotEmpty() }
                ?: entry.getString("source")?.trim()?.takeIf { it.isNotEmpty() }
                ?: "Tartarus Portal"
            out[name] = category
        }
        return out
    }

    /** Names of starred premium entries (own clean dedicated servers). */
    internal fun premiumStarred(entries: List<JsonObject>): Set<String> {
        val out = LinkedHashSet<String>()
        for (entry in entries) {
            val name = entry.getString("name")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val starred = try {
                entry.get("starred")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
            } catch (e: Exception) { false }
            if (starred) out.add(name)
        }
        return out
    }

    fun cachedStarredServers(): Set<String> {
        val json = MmkvManager.decodeTartarusStarredServers() ?: return emptySet()
        return parseStarredServers(json)
    }

    internal fun parseStarredServers(json: String): Set<String> {
        val parsed = JsonUtil.fromJsonSafe(json, List::class.java) ?: return emptySet()
        return parsed.mapNotNull { it?.toString()?.trim()?.takeIf { n -> n.isNotEmpty() } }
            .toCollection(LinkedHashSet())
    }

    fun cachedServerCategories(): Map<String, String> {
        val json = MmkvManager.decodeTartarusServerCategories() ?: return emptyMap()
        return parseServerCategories(json)
    }

    internal fun parseServerCategories(json: String): Map<String, String> {
        val parsed = JsonUtil.fromJsonSafe(json, Map::class.java) ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for ((k, v) in parsed) {
            val name = k?.toString()?.trim().orEmpty()
            val category = v?.toString()?.trim().orEmpty()
            if (name.isNotEmpty() && category.isNotEmpty()) out[name] = category
        }
        return out
    }

    /**
     * HTTP ports to try for a panel GET, in order. 0 means direct.
     * Android excludes this app from its own VPN tunnel, so direct
     * requests still use the local network. While Xray is connected,
     * try its loopback HTTP proxy first so Refresh works during an
     * internet shutdown; otherwise direct first, proxy as fallback.
     * Pure; internal for unit tests.
     */
    internal fun panelHttpPorts(coreRunning: Boolean, httpPort: Int): List<Int> {
        if (httpPort <= 0) return listOf(0)
        return if (coreRunning) listOf(httpPort, 0) else listOf(0, httpPort)
    }

    private fun panelGet(url: String): String? {
        val ports = panelHttpPorts(CoreServiceManager.isRunning(), SettingsManager.getHttpPort())
        for (port in ports) {
            val body = HttpUtil.getUrlContent(
                UrlContentRequest(
                    url = url,
                    timeout = 15000,
                    httpPort = port,
                    proxyUsername = if (port == 0) null else SettingsManager.getSocksUsername(),
                    proxyPassword = if (port == 0) null else SettingsManager.getSocksPassword(),
                ),
            )
            if (!body.isNullOrBlank()) return body
        }
        return null
    }

    /** The free servers cached on device (from the last successful fetch). */
    fun cachedFreeServers(): List<FreeServer> {
        val json = MmkvManager.decodeTartarusFreeServers()
        val feed = if (json == null) emptyList() else parseFreeServers(json)
        val config = cachedFreeGateConfig()
        if (!config.enabled) return emptyList()
        // Panel port rules also apply on device (a stale cached
        // list must not resurrect a blocked port). The Tartarus
        // node rides first; Auto ordering still decides attempts.
        val allowed = feed.filter { config.portAllowed(it.port ?: 443) }
        val node = tartarusNodeServer(config)
        return if (node == null) allowed
        else listOf(node) + allowed.filter { it.id != node.id }
    }

    /**
     * The app remote-config cached on device (from the last successful
     * fetch): the panel's links, e.g. the Telegram channel. Empty values
     * until Matin sets them in the admin panel. Settings and About read
     * this at tap time, so a panel change applies on the next refresh
     * with no app update.
     */
    fun cachedAppConfig(): TartarusAppConfig {
        val json = MmkvManager.decodeTartarusAppConfig() ?: return TartarusAppConfig()
        return parseAppConfig(json)
    }

    /**
     * Parses a cached `app_config` JSON object into [TartarusAppConfig].
     * Pure, so unit tests can cover it without storage. Missing or
     * malformed input yields the empty default. Internal for unit tests.
     */
    internal fun parseAppConfig(json: String): TartarusAppConfig {
        val parsed = JsonUtil.fromJsonSafe(json, TartarusAppConfig::class.java)
            ?: return TartarusAppConfig()
        return normalizeAppConfig(parsed)
    }

    /**
     * Gson bypasses Kotlin defaults for fields missing in an old cached
     * JSON and writes null into non-null String fields; normalize those
     * back to "" so callers can use the values safely. Internal for
     * unit tests.
     */
    internal fun normalizeAppConfig(config: TartarusAppConfig): TartarusAppConfig {
        return config.copy(
            telegram_channel = config.telegram_channel ?: "",
            support_url = config.support_url ?: "",
            announcement = config.announcement ?: "",
            update_url = config.update_url ?: "",
            latest_version = config.latest_version ?: "",
            update_mode = config.update_mode ?: "",
            update_changelog = config.update_changelog ?: "",
            update_apk_url = config.update_apk_url ?: "",
        )
    }

    /** The license status cached from the last successful fetch. */
    fun cachedLicenseStatus(): LicenseStatus {
        val json = MmkvManager.decodeTartarusLicenseStatus() ?: return LicenseStatus()
        return parseLicenseStatus(json)
    }

    /** Parses a `license` block JSON. Pure; internal for unit tests. */
    internal fun parseLicenseStatus(json: String): LicenseStatus {
        return JsonUtil.fromJsonSafe(json, LicenseStatus::class.java)
            ?: LicenseStatus()
    }

    /**
     * One premium entry's panel options: the raw FinalMask JSON, the
     * ECH config list and the dialMode (e.g. Decoy222.auto.chess.com
     * SNI-spoofing) Matin set in the panel. Null means "not set" —
     * applying clears the profile field, so removing an option in the
     * panel removes it in the app on the next refresh.
     */
    data class PremiumOptions(
        val finalMask: String? = null,
        val ech: String? = null,
        val dialMode: String? = null,
    )

    /** Extracts [PremiumOptions] from a premium entry. Pure; internal
     * for unit tests. Blank strings count as not set. */
    internal fun premiumOptions(entry: JsonObject): PremiumOptions {
        val options = entry.getObj("options") ?: return PremiumOptions()
        return PremiumOptions(
            finalMask = options.getString("finalMask")?.trim()?.takeIf { it.isNotEmpty() },
            ech = options.getString("ech")?.trim()?.takeIf { it.isNotEmpty() },
            dialMode = options.getString("dialMode")?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    /**
     * Applies each premium entry's [PremiumOptions] to its imported
     * profile. Profiles are matched by remarks == entry name (the panel
     * writes the name into the URI fragment, so the imported profile
     * carries it): importBatchConfig dedupes and processes lines in
     * reverse, skipping unparseable ones, so list position cannot be
     * trusted as identity. Edge: two panel servers with the same name
     * share the first matching profile and the second keeps no options
     * — names are Matin's own labels, kept unique in the panel.
     */
    private fun applyPremiumOptions(entries: List<JsonObject>) {
        if (entries.isEmpty()) return
        val guidsByRemarks = MmkvManager.decodeServerList(PANEL_GROUP_ID)
            .mapNotNull { guid ->
                MmkvManager.decodeServerConfig(guid)?.let { profile -> profile.remarks to guid }
            }
            .toMap()
        for (entry in entries) {
            val name = entry.getString("name") ?: continue
            val guid = guidsByRemarks[name] ?: continue
            val profile = MmkvManager.decodeServerConfig(guid) ?: continue
            val options = premiumOptions(entry)
            if (profile.finalMask != options.finalMask ||
                profile.echConfigList != options.ech ||
                profile.dialMode != options.dialMode
            ) {
                profile.finalMask = options.finalMask
                profile.echConfigList = options.ech
                profile.dialMode = options.dialMode
                MmkvManager.encodeServerConfig(guid, profile)
            }
        }
    }

    /**
     * True when [latest] is a newer dotted-numeric version than
     * [current] (e.g. "1.0.13" > "1.0.12"). Non-numeric or blank input
     * is never newer, so a malformed panel value shows no banner.
     * Pure; internal for unit tests.
     */
    internal fun isNewerVersion(latest: String, current: String): Boolean {
        fun parts(version: String): List<Int>? {
            val trimmed = version.trim().removePrefix("v")
            if (trimmed.isEmpty()) return null
            return trimmed.split(".").map { it.toIntOrNull() ?: return null }
        }
        val latestParts = parts(latest) ?: return false
        val currentParts = parts(current) ?: return false
        for (i in 0 until maxOf(latestParts.size, currentParts.size)) {
            val l = latestParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (l != c) return l > c
        }
        return false
    }

    /** The anonymous heartbeat device id, generated once and stored. */
    fun deviceId(): String {
        MmkvManager.decodeTartarusDeviceId()?.takeIf { it.isNotBlank() }?.let { return it }
        val id = UUID.randomUUID().toString()
        MmkvManager.encodeTartarusDeviceId(id)
        return id
    }

    /** Heartbeat request body JSON. Pure; internal for unit tests. The
     * license code itself is never logged anywhere — only sent here. */
    internal fun heartbeatBody(device: String, version: String, license: String?): String {
        return JsonObject().apply {
            addProperty("device", device)
            addProperty("version", version)
            addProperty("license", license ?: "")
        }.toString()
    }

    /** Parses a heartbeat response's online count. Pure; internal for
     * unit tests. Null when the body carries no usable count. */
    internal fun parseOnlineUsers(json: String): Int? {
        val obj = JsonUtil.fromJsonSafe(json, JsonObject::class.java) ?: return null
        return obj.getInt("online_users")
    }

    /**
     * Sends one presence heartbeat and folds the returned online count
     * into [status]. Blocking network — call off the main thread.
     * Never throws; a failed heartbeat leaves the last count in place.
     */
    fun sendHeartbeat(version: String) {
        try {
            val body = heartbeatBody(deviceId(), version, storedLicenseCode())
            val request = Request.Builder()
                .url(PANEL_HEARTBEAT_URL)
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            val client = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
            client.newCall(request).execute().use { response ->
                val text = response.body?.string() ?: return
                parseOnlineUsers(text)?.let { online ->
                    _status.value = _status.value.copy(onlineUsers = online)
                }
            }
        } catch (e: Exception) {
            LogUtil.d("TartarusPanelSync", "heartbeat failed: ${e.message}")
        }
    }

    const val PANEL_LICENSE_REMOVE_URL = "https://tartarus.cv/api/license/remove"

    /** Remove-license request body. Pure; internal for unit tests. */
    internal fun licenseRemoveBody(device: String, license: String): String {
        return JsonObject().apply {
            addProperty("device", device)
            addProperty("license", license)
        }.toString()
    }

    /**
     * Frees the one-device lock for the stored code on the panel, so it
     * can activate again (same or another device). Blocking network —
     * call off the main thread. False when the panel could not be
     * reached or refused; the caller still clears the local code and
     * the panel reset remains the fallback. Never throws.
     */
    fun removeLicenseOnPanel(): Boolean {
        val code = storedLicenseCode() ?: return true
        return try {
            val request = Request.Builder()
                .url(PANEL_LICENSE_REMOVE_URL)
                .post(licenseRemoveBody(deviceId(), code).toRequestBody("application/json".toMediaType()))
                .build()
            val client = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
            client.newCall(request).execute().use { it.isSuccessful }
        } catch (e: Exception) {
            LogUtil.d("TartarusPanelSync", "license remove failed: ${e.message}")
            false
        }
    }

    /**
     * Fetches one free server's .ovpn (base64) on demand — lite entries
     * do not carry it. Blocking network — call off the main thread.
     * Null on any failure. Internal parse helper below for unit tests.
     */
    fun fetchOvpnBase64(serverId: String): String? {
        return try {
            val body = panelGet("$PANEL_OVPN_URL?id=${encode(serverId)}") ?: return null
            parseOvpnResponse(body)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "TartarusPanelSync: .ovpn fetch failed for $serverId", e)
            null
        }
    }

    /** Extracts `ovpn_base64` from an /api/vpngate/ovpn response. Pure;
     * internal for unit tests. */
    internal fun parseOvpnResponse(json: String): String? {
        val obj = JsonUtil.fromJsonSafe(json, JsonObject::class.java) ?: return null
        return obj.getString("ovpn_base64")?.takeIf { it.isNotBlank() }
    }

    /**
     * Parses a cached /api/config-lite `free` list (a JSON array) into
     * [FreeServer]s. Pure, so unit tests can cover it without storage.
     * Entries without an `id` are skipped; `host` is the connect target
     * and `ovpn_base64` (only in older cached lists) is kept verbatim
     * for the OpenVPN engine. Internal for unit tests.
     */
    internal fun parseFreeServers(json: String): List<FreeServer> {
        val array = JsonUtil.fromJsonSafe(json, JsonArray::class.java) ?: return emptyList()
        return array.mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val obj = element.asJsonObject
            val id = obj.getString("id") ?: return@mapNotNull null
            FreeServer(
                id = id,
                host = obj.getString("host")?.takeIf { it.isNotBlank() },
                port = obj.getInt("port"),
                ddns = obj.getString("ddns")?.takeIf { it.isNotBlank() },
                name = obj.getString("name") ?: id,
                country = obj.getString("country") ?: "",
                countryCode = obj.getString("country_code") ?: "",
                ping = obj.getInt("ping"),
                score = obj.getInt("score"),
                speedMbps = runCatching {
                    obj.get("speed_mbps")?.takeIf { it.isJsonPrimitive }?.asDouble
                }.getOrNull()?.takeIf { it > 0 },
                proto = obj.getString("ovpn_proto"),
                ovpnBase64 = obj.getString("ovpn_base64"),
                kind = obj.getString("kind"),
                source = obj.getString("source"),
            )
        }
    }

    /**
     * One premium panel entry as a proxy URI line for the batch import.
     * Prefers the entry's verbatim `uri` (the exact link Matin pasted) —
     * that is the normal path and loses nothing. Only when an entry has no
     * `uri` (added as raw sing-box JSON) does it fall back to the legacy
     * [premiumEntryToUri] conversion. Internal for unit tests.
     */
    internal fun premiumEntryToUriLine(entry: JsonObject): String? {
        entry.getString("uri")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return premiumEntryToUri(entry)
    }

    /**
     * LEGACY fallback only: one premium panel entry (a sing-box outbound)
     * as a proxy URI the existing parsers understand, or null when the entry
     * has no usable server or its type has no URI form (e.g. WireGuard,
     * which needs a dedicated builder and is not a proxy URI). Used only
     * for entries without a `uri` field (added as raw sing-box JSON). The
     * round trip is lossy — fields the outbound does not carry (or carries
     * under another shape, e.g. an http transport host list, the TLS
     * insecure flag) do not survive it — so never use it when `uri` exists.
     * Internal for unit tests.
     */
    internal fun premiumEntryToUri(entry: JsonObject): String? {
        val outbound = entry.getObj("outbound") ?: return null
        val type = (entry.getString("type") ?: outbound.getString("type"))?.lowercase() ?: return null
        val server = outbound.getString("server") ?: return null
        val port = outbound.getInt("server_port") ?: return null
        val name = entry.getString("name") ?: server
        return when (type) {
            "vless" -> vlessUri(outbound, server, port, name)
            "trojan" -> trojanUri(outbound, server, port, name)
            "vmess" -> vmessUri(outbound, server, port, name)
            "shadowsocks" -> shadowsocksUri(outbound, server, port, name)
            "socks" -> socksUri(outbound, server, port, name)
            "http" -> httpUri(outbound, server, port, name)
            "hysteria2" -> hysteria2Uri(outbound, server, port, name)
            else -> null
        }
    }

    // ---- per-type URI builders (sing-box outbound -> proxy URI) ----

    private fun vlessUri(outbound: JsonObject, server: String, port: Int, name: String): String? {
        val uuid = outbound.getString("uuid") ?: return null
        val query = LinkedHashMap<String, String>()
        query["encryption"] = outbound.getString("encryption") ?: "none"
        addTlsParams(outbound, query)
        addTransportParams(outbound, query)
        outbound.getString("flow")?.let { query["flow"] = it }
        return "vless://${encodeUserInfo(uuid)}@$server:$port?${queryString(query)}#${encode(name)}"
    }

    private fun trojanUri(outbound: JsonObject, server: String, port: Int, name: String): String? {
        val password = outbound.getString("password") ?: return null
        val query = LinkedHashMap<String, String>()
        addTlsParams(outbound, query)
        addTransportParams(outbound, query)
        return "trojan://${encodeUserInfo(password)}@$server:$port?${queryString(query)}#${encode(name)}"
    }

    private fun vmessUri(outbound: JsonObject, server: String, port: Int, name: String): String? {
        val uuid = outbound.getString("uuid") ?: return null
        val vmess = JsonObject().apply {
            addProperty("v", "2")
            addProperty("ps", name)
            addProperty("add", server)
            addProperty("port", port)
            addProperty("id", uuid)
            addProperty("aid", outbound.getInt("alter_id") ?: 0)
            addProperty("scy", outbound.getString("security") ?: "auto")
            val transport = outbound.getObj("transport")
            addProperty("net", transport?.getString("type") ?: "tcp")
            addProperty("type", "none")
            addProperty("host", transportHost(transport) ?: "")
            addProperty("path", transport?.getString("path") ?: "")
            val tls = outbound.getObj("tls")
            val reality = tls?.getObj("reality")
            addProperty("tls", if (reality != null || tls?.getBool("enabled") == true) "tls" else "")
            addProperty("sni", tls?.getString("server_name") ?: "")
            addProperty("fp", tls?.getObj("utls")?.getString("fingerprint") ?: "")
            addProperty("alpn", tls?.getStringArray("alpn")?.joinToString(",") ?: "")
        }
        val base64 = Base64.getEncoder().encodeToString(JsonUtil.toJson(vmess).toByteArray(StandardCharsets.UTF_8))
        return "vmess://$base64"
    }

    private fun shadowsocksUri(outbound: JsonObject, server: String, port: Int, name: String): String? {
        val method = outbound.getString("method") ?: return null
        val password = outbound.getString("password") ?: return null
        val userInfo = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("$method:$password".toByteArray(StandardCharsets.UTF_8))
        return "ss://$userInfo@$server:$port#${encode(name)}"
    }

    private fun socksUri(outbound: JsonObject, server: String, port: Int, name: String): String? {
        val user = outbound.getString("username")
        val pass = outbound.getString("password")
        val userInfo = if (user != null) {
            encodeUserInfo(user) + if (pass != null) ":${encodeUserInfo(pass)}" else ""
        } else {
            ""
        }
        val prefix = if (userInfo.isNotEmpty()) "$userInfo@" else ""
        return "socks://$prefix$server:$port#${encode(name)}"
    }

    private fun httpUri(outbound: JsonObject, server: String, port: Int, name: String): String? {
        val user = outbound.getString("username")
        val pass = outbound.getString("password")
        val userInfo = if (user != null) {
            encodeUserInfo(user) + if (pass != null) ":${encodeUserInfo(pass)}" else ""
        } else {
            ""
        }
        val prefix = if (userInfo.isNotEmpty()) "$userInfo@" else ""
        return "http://$prefix$server:$port#${encode(name)}"
    }

    private fun hysteria2Uri(outbound: JsonObject, server: String, port: Int, name: String): String? {
        val password = outbound.getString("password") ?: return null
        val query = LinkedHashMap<String, String>()
        query["security"] = "tls"
        val tls = outbound.getObj("tls")
        tls?.getString("server_name")?.let { query["sni"] = it }
        tls?.getStringArray("alpn")?.joinToString(",")?.let { query["alpn"] = it }
        return "hysteria2://${encodeUserInfo(password)}@$server:$port?${queryString(query)}#${encode(name)}"
    }

    // ---- shared TLS / transport mapping ----

    /**
     * TLS + Reality of a sing-box outbound as the query params the existing
     * parsers read (security/sni/fp/alpn/pbk/sid/spx).
     */
    private fun addTlsParams(outbound: JsonObject, query: MutableMap<String, String>) {
        val tls = outbound.getObj("tls")
        val reality = tls?.getObj("reality")
        if (reality != null) {
            query["security"] = "reality"
            reality.getString("public_key")?.let { query["pbk"] = it }
            reality.getString("short_id")?.let { query["sid"] = it }
            reality.getString("spider_x")?.let { query["spx"] = it }
        } else if (tls?.getBool("enabled") == true) {
            query["security"] = "tls"
        } else {
            query["security"] = "none"
        }
        tls?.getString("server_name")?.let { query["sni"] = it }
        tls?.getObj("utls")?.getString("fingerprint")?.let { query["fp"] = it }
        tls?.getStringArray("alpn")?.joinToString(",")?.let { query["alpn"] = it }
    }

    /**
     * Transport of a sing-box outbound as the query params the existing
     * parsers read (type/host/path/serviceName).
     */
    private fun addTransportParams(outbound: JsonObject, query: MutableMap<String, String>) {
        val transport = outbound.getObj("transport") ?: return
        val type = transport.getString("type") ?: return
        query["type"] = type
        when (type.lowercase()) {
            "grpc" -> transport.getString("service_name")?.let { query["serviceName"] = it }
            else -> {
                transportHost(transport)?.let { query["host"] = it }
                transport.getString("path")?.let { query["path"] = it }
            }
        }
    }

    /** The Host header of a websocket/http transport, if it has one. */
    private fun transportHost(transport: JsonObject?): String? {
        if (transport == null) return null
        return transport.getObj("headers")?.getString("Host")
            ?: transport.getString("host")
    }

    // ---- small JSON / encoding helpers ----

    private fun JsonObject.getString(key: String): String? {
        val element = get(key) ?: return null
        if (!element.isJsonPrimitive) return null
        val primitive = element.asJsonPrimitive
        return if (primitive.isString) primitive.asString else null
    }

    private fun JsonObject.getInt(key: String): Int? {
        val element = get(key) ?: return null
        if (!element.isJsonPrimitive) return null
        val primitive = element.asJsonPrimitive
        return if (primitive.isNumber) primitive.asInt else null
    }

    private fun JsonObject.getBool(key: String): Boolean? {
        val element = get(key) ?: return null
        if (!element.isJsonPrimitive) return null
        val primitive = element.asJsonPrimitive
        return if (primitive.isBoolean) primitive.asBoolean else null
    }

    private fun JsonObject.getObj(key: String): JsonObject? {
        val element = get(key) ?: return null
        return if (element.isJsonObject) element.asJsonObject else null
    }

    private fun JsonObject.getStringArray(key: String): List<String>? {
        val element = get(key) ?: return null
        if (!element.isJsonArray) return null
        val array: JsonArray = element.asJsonArray
        return array.mapNotNull { item ->
            if (item.isJsonPrimitive && item.asJsonPrimitive.isString) item.asString else null
        }.ifEmpty { null }
    }

    private fun JsonObject.getIntArray(key: String): List<Int>? {
        val element = get(key) ?: return null
        if (!element.isJsonArray) return null
        return element.asJsonArray.mapNotNull { item ->
            if (item.isJsonPrimitive && item.asJsonPrimitive.isNumber) {
                item.asInt
            } else null
        }
    }

    private fun queryString(query: Map<String, String>): String =
        query.entries.joinToString("&") { (key, value) -> "$key=${encode(value)}" }

    /** URL-encodes a query/fragment value (spaces as %20, not +). */
    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

    /** URL-encodes a userinfo value (uuid / password). */
    private fun encodeUserInfo(value: String): String = encode(value)


    // ---- FreeGate panel config (phase 3 block in config-lite) ----

    /** The panel `freegate` config cached on device; defaults when
     * the panel/cache predates the block (today's behaviour). */
    fun cachedFreeGateConfig(): TartarusFreeGate.FreeGatePanelConfig {
        val json = MmkvManager.decodeTartarusFreeGateConfig()
            ?: return TartarusFreeGate.FreeGatePanelConfig()
        val obj = JsonUtil.fromJsonSafe(json, JsonObject::class.java)
            ?: return TartarusFreeGate.FreeGatePanelConfig()
        return parseFreeGateConfig(obj)
    }

    /**
     * Parses the config-lite `freegate` block. Pure; internal for
     * tests. Unknown/missing fields keep defaults. The Tartarus
     * node is kept ONLY when the panel marks it usable AND sends a
     * complete endpoint+credential — a kill switch / health-down /
     * expired node therefore purges the cached credential on the
     * next refresh (the blanked block overwrites the cache).
     * Experimental protocol capabilities are recorded as usable
     * flags only; no engine exists for them, so nothing renders.
     */
    internal fun parseFreeGateConfig(
        obj: JsonObject?,
    ): TartarusFreeGate.FreeGatePanelConfig {
        if (obj == null) return TartarusFreeGate.FreeGatePanelConfig()
        val timeouts = obj.getObj("timeouts")
        val protocols = obj.getObj("protocols")
        val dns = obj.getObj("dns")
        val stats = obj.getObj("stats")
        val caps = obj.getObj("capabilities")
        val capabilities = caps?.entrySet()?.mapNotNull { (key, value) ->
            if (!value.isJsonObject) return@mapNotNull null
            key to (value.asJsonObject.getBool("usable") == true)
        }?.toMap() ?: emptyMap()
        val nodeObj = obj.getObj("tartarus_node")
        val node = nodeObj?.takeIf { it.getBool("usable") == true }?.let { n ->
            TartarusFreeGate.TartarusNode(
                host = n.getString("host")?.trim().orEmpty(),
                port = n.getInt("port") ?: 8443,
                hub = n.getString("hub")?.trim().orEmpty(),
                username = n.getString("username")?.trim().orEmpty(),
                password = n.getString("password").orEmpty(),
                name = n.getString("name")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: "Tartarus Node",
                country = n.getString("country")?.trim().orEmpty(),
                countryCode = n.getString("country_code")?.trim()
                    ?.uppercase().orEmpty(),
                priority = n.getInt("priority") ?: 10,
            )
        }
        return TartarusFreeGate.FreeGatePanelConfig(
            enabled = obj.getBool("enabled") != false,
            configVersion = obj.getInt("config_version") ?: 1,
            preferredPorts = obj.getIntArray("preferred_ports") ?: listOf(443),
            allowedPorts = obj.getIntArray("allowed_ports") ?: emptyList(),
            blockedPorts = obj.getIntArray("blocked_ports") ?: emptyList(),
            softEtherTcp = protocols?.getBool("softether_tcp") != false,
            openVpnTcp = protocols?.getBool("openvpn_tcp") != false,
            openVpnUdp = protocols?.getBool("openvpn_udp") != false,
            capabilities = capabilities,
            connectTimeoutMs = timeouts?.getInt("connect_ms") ?: 25_000,
            handshakeTimeoutMs = timeouts?.getInt("handshake_ms") ?: 25_000,
            probeTimeoutMs = timeouts?.getInt("probe_ms") ?: 5_000,
            healthTimeoutMs = timeouts?.getInt("health_ms") ?: 8_000,
            maxAttempts = obj.getInt("max_attempts") ?: 8,
            minHealthScore = obj.getInt("min_health_score") ?: 0,
            mtu = obj.getInt("mtu") ?: 1400,
            dnsMode = dns?.getString("mode") ?: "system",
            dnsServers = dns?.getStringArray("servers") ?: emptyList(),
            statsEnabled = stats?.getBool("enabled") != false,
            statsSampleRate = runCatching {
                stats?.get("sample_rate")?.takeIf { it.isJsonPrimitive }?.asDouble
            }.getOrNull() ?: 1.0,
            statsEndpoint = obj.getString("stats_endpoint")
                ?: "/api/freegate/stats",
            node = node,
        ).normalized()
    }

    /**
     * The usable Tartarus node as a FreeGate row, or null. Built at
     * read time from the config cache — the credential never lands
     * in the cached free-server list. Internal for tests.
     */
    internal fun tartarusNodeServer(
        config: TartarusFreeGate.FreeGatePanelConfig,
    ): FreeServer? {
        val node = config.node ?: return null
        if (!config.enabled || !config.softEtherTcp) return null
        return FreeServer(
            id = TARTARUS_NODE_ID,
            host = node.host,
            port = node.port,
            name = node.name,
            country = node.country,
            countryCode = node.countryCode,
            ping = null,
            score = null,
            speedMbps = null,
            proto = "tcp",
            kind = "tartarus_node",
            source = "tartarus",
            username = node.username,
            password = node.password,
            hub = node.hub,
            priority = node.priority,
        )
    }

    /** Stats URL: panel endpoint path on the panel origin. Pure. */
    internal fun freeGateStatsUrl(
        config: TartarusFreeGate.FreeGatePanelConfig,
    ): String = "https://tartarus.cv" + config.statsEndpoint

    // ---- device-side ping for FreeGate servers ----

    /**
     * Measures a FreeGate server's latency FROM THIS DEVICE (not from the
     * panel/worker): a TCP connect to the server's endpoint (its lite
     * `host` on 443, or an older cached entry's .ovpn `remote`). The panel's `ping` comes from VPN Gate's
     * feed, measured on their network — it says nothing about Matin's
     * latency from Iran, so the FreeGate tab shows this measurement
     * instead whenever one exists.
     *
     * A refused connect still counts: the host answered with a RST, which
     * took about one RTT. A timeout (no answer at all) returns null.
     * Runs on [Dispatchers.IO]; never throws.
     */
    suspend fun measureFreeServerPing(server: FreeServer, timeoutMs: Int = 3000): Long? {
        val (host, port) = freeServerRemote(server) ?: return null
        return try {
            withContext(Dispatchers.IO) {
                val start = System.nanoTime()
                try {
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress(host, port), timeoutMs)
                    }
                } catch (e: ConnectException) {
                    // Refused: the host answered with a RST — that round
                    // trip is still a valid latency measurement.
                }
                (System.nanoTime() - start) / 1_000_000
            }
        } catch (e: Exception) {
            LogUtil.d("TartarusPanelSync", "TCP ping failed for ${server.id}: ${e.message}")
            null
        }
    }

    /**
     * A FreeGate server's endpoint (host, port): the lite entry's
     * `host` on its per-server SoftEther TCP `port` (volunteer rows;
     * 443 for academic relays and older cached entries), which is also
     * what the device ping measures; otherwise the first `remote` line
     * of an older cached entry's .ovpn. Internal for unit tests.
     */
    internal fun freeServerRemote(server: FreeServer): Pair<String, Int>? {
        server.host?.takeIf { it.isNotBlank() }?.let { host ->
            val port = server.port?.takeIf { it in 1..65535 } ?: 443
            return host to port
        }
        val b64 = server.ovpnBase64 ?: return null
        val config = try {
            String(Base64.getDecoder().decode(b64.replace("\\s".toRegex(), "")), StandardCharsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            return null
        }
        // The first `remote <host> <port>` line is the OpenVPN endpoint.
        val match = Regex("^remote\\s+(\\S+)\\s+(\\d+)", RegexOption.MULTILINE).find(config)
            ?: return null
        val port = match.groupValues[2].toIntOrNull() ?: return null
        return match.groupValues[1] to port
    }
}
