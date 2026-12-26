package com.v2ray.ang.handler

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.telephony.TelephonyManager
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Tartarus Portal: FreeGate on-device memory + real-traffic health
 * + anonymous stats (phases 1-3, test draft).
 *
 * Memory (favorites / recent / per-server and per-network history /
 * last success / Auto profile) persists in MMKV via [MmkvManager] —
 * the same store every other Tartarus value uses. The network key
 * is a hash of transport + carrier + gateway; no SSID, location,
 * device id or IP is stored or sent. Stats events carry only
 * result / country / protocol / latency / public server id, at the
 * panel's sample rate, to the panel's stats endpoint.
 */
object TartarusFreeGateStore {

    private val lock = Any()

    fun load(): TartarusFreeGate.FreeGateMemory {
        val json = MmkvManager.decodeTartarusFreeGateMemory()
            ?: return TartarusFreeGate.FreeGateMemory()
        return decodeMemory(json)
    }

    fun save(memory: TartarusFreeGate.FreeGateMemory) {
        synchronized(lock) {
            MmkvManager.encodeTartarusFreeGateMemory(encodeMemory(prune(memory)))
        }
    }

    /** Load-modify-save under one lock; returns the new memory. */
    fun update(
        change: (TartarusFreeGate.FreeGateMemory) -> TartarusFreeGate.FreeGateMemory,
    ): TartarusFreeGate.FreeGateMemory = synchronized(lock) {
        val next = prune(change(load()))
        MmkvManager.encodeTartarusFreeGateMemory(encodeMemory(next))
        next
    }

    /** Records one finished Auto/manual attempt. */
    fun recordOutcome(
        serverId: String,
        success: Boolean,
        latencyMs: Long?,
        networkKey: String?,
        now: Long = System.currentTimeMillis(),
    ): TartarusFreeGate.FreeGateMemory =
        update { it.recorded(serverId, success, now, latencyMs, networkKey) }

    /** Caps growth: newest networks/servers win. Pure. */
    internal fun prune(
        memory: TartarusFreeGate.FreeGateMemory,
    ): TartarusFreeGate.FreeGateMemory {
        fun capHistory(
            map: Map<String, TartarusFreeGate.ServerHistory>,
            cap: Int,
        ): Map<String, TartarusFreeGate.ServerHistory> =
            if (map.size <= cap) map else map.entries
                .sortedByDescending { it.value.lastAttemptAt }
                .take(cap).associate { it.key to it.value }
        val networks = if (memory.networkHistory.size <= 12) {
            memory.networkHistory
        } else {
            memory.networkHistory.entries
                .sortedByDescending { (_, bucket) ->
                    bucket.values.maxOfOrNull { it.lastAttemptAt } ?: 0
                }
                .take(12).associate { it.key to it.value }
        }
        return memory.copy(
            recent = memory.recent.distinct().take(12),
            history = capHistory(memory.history, 300),
            networkHistory = networks.mapValues { capHistory(it.value, 100) },
        )
    }

    // ---- memory JSON (explicit, so old/partial JSON never crashes) ----

    internal fun encodeMemory(memory: TartarusFreeGate.FreeGateMemory): String {
        fun historyJson(h: TartarusFreeGate.ServerHistory) = JsonObject().apply {
            addProperty("attempts", h.attempts)
            addProperty("successes", h.successes)
            addProperty("failures", h.failures)
            addProperty("consecutiveFailures", h.consecutiveFailures)
            addProperty("lastAttemptAt", h.lastAttemptAt)
            addProperty("lastSuccessAt", h.lastSuccessAt)
            addProperty("lastFailureAt", h.lastFailureAt)
            h.lastLatencyMs?.let { addProperty("lastLatencyMs", it) }
            h.avgHealthMs?.let { addProperty("avgHealthMs", it) }
        }
        fun historyMapJson(
            map: Map<String, TartarusFreeGate.ServerHistory>,
        ) = JsonObject().apply {
            map.forEach { (id, h) -> add(id, historyJson(h)) }
        }
        val obj = JsonObject().apply {
            add("favorites", JsonArray().apply {
                memory.favorites.forEach { add(it) }
            })
            add("recent", JsonArray().apply { memory.recent.forEach { add(it) } })
            add("history", historyMapJson(memory.history))
            add("networkHistory", JsonObject().apply {
                memory.networkHistory.forEach { (key, bucket) ->
                    add(key, historyMapJson(bucket))
                }
            })
            memory.lastSuccessId?.let { addProperty("lastSuccessId", it) }
            memory.lastSuccessNetwork?.let { addProperty("lastSuccessNetwork", it) }
            addProperty("lastSuccessAt", memory.lastSuccessAt)
            addProperty("profile", memory.profile.name)
        }
        return JsonUtil.toJson(obj)
    }

    internal fun decodeMemory(json: String): TartarusFreeGate.FreeGateMemory {
        val obj = JsonUtil.fromJsonSafe(json, JsonObject::class.java)
            ?: return TartarusFreeGate.FreeGateMemory()
        fun strList(key: String): List<String> =
            obj.get(key)?.takeIf { it.isJsonArray }?.asJsonArray
                ?.mapNotNull {
                    it.takeIf { e -> e.isJsonPrimitive }?.asString
                        ?.takeIf { s -> s.isNotBlank() }
                } ?: emptyList()
        fun historyOf(element: com.google.gson.JsonElement?):
            TartarusFreeGate.ServerHistory? {
            if (element == null || !element.isJsonObject) return null
            val h = element.asJsonObject
            fun int(key: String) = runCatching {
                h.get(key)?.takeIf { it.isJsonPrimitive }?.asInt
            }.getOrNull() ?: 0
            fun long(key: String) = runCatching {
                h.get(key)?.takeIf { it.isJsonPrimitive }?.asLong
            }.getOrNull() ?: 0L
            fun longOrNull(key: String) = runCatching {
                h.get(key)?.takeIf { it.isJsonPrimitive }?.asLong
            }.getOrNull()
            return TartarusFreeGate.ServerHistory(
                attempts = int("attempts"),
                successes = int("successes"),
                failures = int("failures"),
                consecutiveFailures = int("consecutiveFailures"),
                lastAttemptAt = long("lastAttemptAt"),
                lastSuccessAt = long("lastSuccessAt"),
                lastFailureAt = long("lastFailureAt"),
                lastLatencyMs = longOrNull("lastLatencyMs"),
                avgHealthMs = longOrNull("avgHealthMs"),
            )
        }
        fun historyMap(element: com.google.gson.JsonElement?):
            Map<String, TartarusFreeGate.ServerHistory> {
            if (element == null || !element.isJsonObject) return emptyMap()
            return element.asJsonObject.entrySet().mapNotNull { (id, value) ->
                historyOf(value)?.let { id to it }
            }.toMap()
        }
        val networks = obj.get("networkHistory")
            ?.takeIf { it.isJsonObject }?.asJsonObject
            ?.entrySet()?.associate { (key, bucket) -> key to historyMap(bucket) }
            ?: emptyMap()
        return prune(
            TartarusFreeGate.FreeGateMemory(
                favorites = strList("favorites").toSet(),
                recent = strList("recent"),
                history = historyMap(obj.get("history")),
                networkHistory = networks,
                lastSuccessId = obj.get("lastSuccessId")
                    ?.takeIf { it.isJsonPrimitive }?.asString,
                lastSuccessNetwork = obj.get("lastSuccessNetwork")
                    ?.takeIf { it.isJsonPrimitive }?.asString,
                lastSuccessAt = runCatching {
                    obj.get("lastSuccessAt")?.asLong
                }.getOrNull() ?: 0L,
                profile = runCatching {
                    TartarusFreeGate.AutoProfile.valueOf(
                        obj.get("profile")?.asString ?: "",
                    )
                }.getOrDefault(TartarusFreeGate.AutoProfile.STABLE),
            ),
        )
    }

    // ---- per-network identity (hashed, no SSID/location) ----

    /**
     * Key of the underlying network (never the VPN itself): Wi-Fi
     * gateway/DHCP distinguishes home networks without reading the
     * SSID (which would need location permission); cellular uses
     * the carrier. Call BEFORE connecting. Null when unknown.
     */
    fun currentNetworkKey(context: Context): String? = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return null
        val network = cm.allNetworks.firstOrNull { candidate ->
            val caps = cm.getNetworkCapabilities(candidate)
            caps != null &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        } ?: cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(network)
        val transport = when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true ->
                "cellular"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true ->
                "ethernet"
            else -> "other"
        }
        val parts = mutableListOf(transport)
        if (transport == "cellular") {
            val tm = context.getSystemService(Context.TELEPHONY_SERVICE)
                as? TelephonyManager
            tm?.networkOperator?.takeIf { it.isNotBlank() }?.let { parts += it }
            tm?.networkOperatorName?.takeIf { it.isNotBlank() }?.let { parts += it }
        } else {
            val link = cm.getLinkProperties(network)
            link?.routes?.firstOrNull { it.isDefaultRoute }?.gateway
                ?.hostAddress?.let { parts += it }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                link?.dhcpServerAddress?.hostAddress?.let { parts += it }
            }
            // DNS servers of the underlying network further separate
            // two Wi-Fi networks behind the same gateway address.
            link?.dnsServers?.firstOrNull()?.hostAddress?.let { parts += it }
        }
        TartarusFreeGate.networkKey(parts)
    } catch (e: Exception) {
        LogUtil.d(AppConfig.TAG, "FreeGate network key failed: ${e.message}")
        null
    }

    // ---- real-traffic health: download AND upload must move ----

    data class HealthResult(
        val ok: Boolean,
        val reason: String,
        val latencyMs: Long,
        val downloadBytes: Int,
        val uploadBytes: Int,
    )

    /**
     * Fail-fast health gate through the tunnel: a real download
     * (bytes read) and a real upload (bytes posted) in parallel,
     * one overall budget ([timeoutMs], panel health timeout).
     * Either direction dead = fail, so Auto moves to the next
     * server instead of declaring a half-open tunnel connected.
     */
    suspend fun checkHealth(timeoutMs: Int): HealthResult {
        val budget = timeoutMs.coerceIn(2_000, 20_000).toLong()
        val start = System.currentTimeMillis()
        val result = withTimeoutOrNull(budget) {
            coroutineScope {
                val download = async(Dispatchers.IO) { downloadProbe(budget) }
                val upload = async(Dispatchers.IO) { uploadProbe(budget) }
                val downBytes = download.await()
                val upBytes = upload.await()
                val verdict = TartarusFreeGate.healthVerdict(
                    downBytes > 0, upBytes > 0,
                )
                HealthResult(
                    ok = verdict.ok,
                    reason = verdict.reason,
                    latencyMs = System.currentTimeMillis() - start,
                    downloadBytes = downBytes,
                    uploadBytes = upBytes,
                )
            }
        }
        return result ?: HealthResult(
            ok = false,
            reason = "health-timeout",
            latencyMs = System.currentTimeMillis() - start,
            downloadBytes = 0,
            uploadBytes = 0,
        )
    }

    private fun downloadProbe(budgetMs: Long): Int {
        // Real bytes first (Cloudflare speed endpoint), 204 as the
        // fallback proof of a working download path.
        val bytes = httpBytes(
            "https://speed.cloudflare.com/__down?bytes=65536",
            budgetMs, upload = null,
        )
        if (bytes > 0) return bytes
        return if (httpStatus(
                "https://www.gstatic.com/generate_204", budgetMs, null,
            ) in setOf(200, 204)
        ) 1 else 0
    }

    private fun uploadProbe(budgetMs: Long): Int {
        val payload = ByteArray(16_384) { 'x'.code.toByte() }
        val sent = httpBytes(
            "https://speed.cloudflare.com/__up", budgetMs, upload = payload,
        )
        if (sent > 0) return sent
        // A 405 here still proves the upload reached the server and
        // a response came back through the tunnel.
        return if (httpStatus(
                "https://cp.cloudflare.com/generate_204", budgetMs, payload,
            ) in setOf(200, 204, 405)
        ) payload.size else 0
    }

    /** GET (or POST [upload]) and count response bytes; 0 on fail. */
    private fun httpBytes(url: String, budgetMs: Long, upload: ByteArray?): Int {
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = budgetMs.toInt()
            conn.readTimeout = budgetMs.toInt()
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "TartarusPortal")
            if (upload != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/octet-stream")
                conn.outputStream.use { it.write(upload) }
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                return 0
            }
            var total = 0
            conn.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total >= 262_144) break
                }
            }
            conn.disconnect()
            if (upload != null && total == 0) upload.size else total
        } catch (e: Exception) {
            LogUtil.d(AppConfig.TAG, "FreeGate health probe failed: ${e.message}")
            0
        }
    }

    private fun httpStatus(url: String, budgetMs: Long, upload: ByteArray?): Int {
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = budgetMs.toInt()
            conn.readTimeout = budgetMs.toInt()
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "TartarusPortal")
            if (upload != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.outputStream.use { it.write(upload) }
            }
            val code = conn.responseCode
            conn.disconnect()
            code
        } catch (e: Exception) {
            LogUtil.d(AppConfig.TAG, "FreeGate health probe failed: ${e.message}")
            -1
        }
    }

    // ---- anonymous aggregate stats (sampled, panel-gated) ----

    /**
     * Stats request body: ONLY result/country/protocol/latency/
     * public server id. No device, license, IP or timestamp.
     * Pure; internal for tests.
     */
    internal fun statsBody(
        server: TartarusPanelSync.FreeServer,
        result: String,
        latencyMs: Long?,
    ): String {
        val event = JsonObject().apply {
            addProperty(
                "result",
                result.takeIf { it in setOf("success", "fail", "timeout") }
                    ?: "fail",
            )
            addProperty(
                "country_code",
                server.countryCode.trim().uppercase()
                    .takeIf { it.matches(Regex("^[A-Z]{2}$")) } ?: "ZZ",
            )
            addProperty("protocol", "softether_tcp")
            latencyMs?.let { addProperty("latency_ms", it) }
            addProperty("server_id", server.id)
        }
        return JsonUtil.toJson(
            JsonObject().apply {
                add("events", JsonArray().apply { add(event) })
            },
        )
    }

    /**
     * Sends one sampled stats event. Blocking network — call off
     * the main thread. Never throws; a lost event is fine.
     */
    suspend fun sendStats(
        config: TartarusFreeGate.FreeGatePanelConfig,
        server: TartarusPanelSync.FreeServer,
        result: String,
        latencyMs: Long?,
    ) {
        if (!TartarusFreeGate.shouldSample(
                config.statsEnabled, config.statsSampleRate, Random.nextDouble(),
            )
        ) return
        withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url(TartarusPanelSync.freeGateStatsUrl(config))
                    .post(
                        statsBody(server, result, latencyMs)
                            .toRequestBody("application/json".toMediaType()),
                    )
                    .build()
                val client = OkHttpClient.Builder()
                    .connectTimeout(6, TimeUnit.SECONDS)
                    .readTimeout(6, TimeUnit.SECONDS)
                    .build()
                client.newCall(request).execute().use { /* aggregate only */ }
            } catch (e: Exception) {
                LogUtil.d(AppConfig.TAG, "FreeGate stats send failed: ${e.message}")
            }
        }
    }
}
