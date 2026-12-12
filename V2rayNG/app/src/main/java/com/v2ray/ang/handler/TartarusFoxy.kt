package com.v2ray.ang.handler

import android.content.Context
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Tartarus Portal TEST build (foxy-test branch): Foxy / Firefox VPN.
 *
 * The engine is the arman-vpn-client core (armanlife, GPL-3.0 — same
 * license as this app), built in CI from the pinned upstream tag as
 * `libfxcore.so` and run as a child process, like Psiphon. Each user
 * signs in with their OWN Firefox account; the core persists the
 * session itself (its data dir), so the app never stores the password.
 *
 * Data path: TUN -> Xray (SOCKS outbound) -> fxcore SOCKS5 on
 * [SOCKS_ADDRESS] -> Mozilla/Fastly edge over HTTP/2. Connecting Foxy
 * therefore selects a synthetic SOCKS profile and starts the normal
 * Xray service; one-engine-at-a-time arbitration lives in MainActivity.
 *
 * The core's private API (loopback, token in its data dir) manages
 * sign-in/accounts/status; this object is its client.
 */
object TartarusFoxy {

    const val SOCKS_HOST = "127.0.0.1"
    const val SOCKS_PORT = 1819
    const val PROFILE_GUID = "tartarus-foxy-socks"
    private const val BINARY_NAME = "libfxcore.so"

    sealed interface FoxyState {
        data object Idle : FoxyState
        data object Starting : FoxyState
        data class NeedsSignIn(val accountEmail: String = "") : FoxyState
        data class SigningIn(val step: String, val message: String = "") : FoxyState
        data class NeedCode(val signInId: String, val message: String = "") : FoxyState
        data class Ready(val email: String, val quotaText: String) : FoxyState
        data class Failed(val detail: String) : FoxyState
    }

    data class FoxyAccount(
        val id: String,
        val email: String,
        val status: String,
        val remainingBytes: Long,
        val limitBytes: Long,
        val resetDate: String
    )

    private val _state = MutableStateFlow<FoxyState>(FoxyState.Idle)
    val state: StateFlow<FoxyState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var process: Process? = null
    @Volatile private var apiAddress: String? = null
    @Volatile private var apiToken: String? = null
    private var pollJob: Job? = null

    val isCoreRunning: Boolean get() = process?.isAlive == true

    fun isEngineAvailable(context: Context): Boolean =
        File(context.applicationInfo.nativeLibraryDir, BINARY_NAME).exists()

    /** Starts fxcore (account management + proxy) if not running. */
    fun ensureCore(context: Context) {
        if (isCoreRunning) return
        if (!isEngineAvailable(context)) {
            _state.value = FoxyState.Failed("engine-missing")
            return
        }
        _state.value = FoxyState.Starting
        val dir = File(context.filesDir, "foxy").apply { mkdirs() }
        runCatching { File(dir, "local-api.token").delete() }
        val binary = File(context.applicationInfo.nativeLibraryDir, BINARY_NAME)
        val pb = ProcessBuilder(
            binary.absolutePath,
            "-data-dir", dir.path,
            "-listen", "$SOCKS_HOST:$SOCKS_PORT",
            "-country", "fastest",
            "-transport", "h2"
        ).directory(dir).redirectErrorStream(true)
        pb.environment().apply {
            put("HOME", dir.path)
            put("TMPDIR", context.cacheDir.path)
        }
        val proc = try {
            pb.start()
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "TartarusFoxy: core start failed: ${e.message}")
            _state.value = FoxyState.Failed("core-start")
            return
        }
        process = proc
        thread(isDaemon = true, name = "foxy-core-log") {
            runCatching {
                proc.inputStream.bufferedReader().forEachLine { line ->
                    if (line.startsWith("FXCORE_READY ")) {
                        apiAddress = line.removePrefix("FXCORE_READY ").trim()
                        apiToken = runCatching {
                            File(dir, "local-api.token").readText().trim()
                        }.getOrNull()
                        scope.launch { refreshAccountState() }
                    }
                }
            }
        }
    }

    fun stopCore() {
        pollJob?.cancel()
        process?.destroy()
        process = null
        apiAddress = null
        apiToken = null
        _state.value = FoxyState.Idle
    }

    /** Signs in with the user's own Firefox account. Password is sent
     * to the local core only and never logged or stored by the app. */
    fun signIn(email: String, password: String) {
        scope.launch {
            val body = JSONObject().put("email", email.trim()).put("password", password)
            val resp = call("POST", "/signin", body)
            val signIn = parseSignIn(resp)
            if (signIn == null) {
                _state.value = FoxyState.Failed("signin")
                return@launch
            }
            pollSignIn(signIn.first())
        }
    }

    /** Submits a 2FA / verification code for a pending sign-in. */
    fun submitCode(signInId: String, code: String) {
        scope.launch {
            call("POST", "/signin/$signInId", JSONObject().put("value", code.trim()))
            pollSignIn(signInId)
        }
    }

    fun signOut() {
        scope.launch {
            val accounts = fetchAccounts()
            accounts.firstOrNull()?.let { call("DELETE", "/accounts/${it.id}") }
            _state.value = FoxyState.NeedsSignIn()
        }
    }

    private suspend fun pollSignIn(id: String) {
        pollJob?.cancel()
        pollJob = scope.launch {
            repeat(120) {
                val signIn = parseSignIn(call("GET", "/signin/$id"))
                if (signIn == null) {
                    delay(2_000)
                    return@repeat
                }
                val (_, step, message, error) = signIn
                when {
                    step == "done" -> {
                        refreshAccountState()
                        return@launch
                    }
                    step == "failed" || step == "cancelled" -> {
                        _state.value = FoxyState.Failed(error.ifBlank { step })
                        return@launch
                    }
                    step.startsWith("need_") -> {
                        _state.value = FoxyState.NeedCode(id, message)
                        return@launch
                    }
                    else -> _state.value = FoxyState.SigningIn(step, message)
                }
                delay(2_000)
            }
            _state.value = FoxyState.Failed("signin-timeout")
        }
        pollJob?.join()
    }

    suspend fun refreshAccountState() {
        val accounts = fetchAccounts()
        val account = accounts.firstOrNull { it.status.contains("active", true) }
            ?: accounts.firstOrNull()
        _state.value = if (account == null || account.status.contains("reauth", true)) {
            FoxyState.NeedsSignIn(account?.email.orEmpty())
        } else {
            FoxyState.Ready(account.email, quotaText(account))
        }
    }

    private suspend fun fetchAccounts(): List<FoxyAccount> {
        val resp = call("GET", "/accounts") ?: return emptyList()
        return parseAccounts(resp)
    }

    /** The synthetic SOCKS profile Xray uses to reach fxcore. */
    fun ensureSocksProfile(): String {
        val profile = ProfileItem.create(EConfigType.SOCKS).apply {
            remarks = "Foxy (Firefox VPN)"
            server = SOCKS_HOST
            serverPort = SOCKS_PORT.toString()
            subscriptionId = AppConfig.DEFAULT_SUBSCRIPTION_ID
        }
        MmkvManager.encodeServerConfig(PROFILE_GUID, profile)
        MmkvManager.setSelectServer(PROFILE_GUID)
        return PROFILE_GUID
    }

    // ---- private API client (loopback socket, token header) ----

    private suspend fun call(method: String, path: String, body: JSONObject? = null): JSONObject? =
        withContext(Dispatchers.IO) {
            val address = apiAddress ?: return@withContext null
            val token = apiToken ?: return@withContext null
            val host = address.substringBefore(":")
            val port = address.substringAfter(":").toIntOrNull() ?: return@withContext null
            runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, port), 5_000)
                    socket.soTimeout = 30_000
                    val payload = body?.toString().orEmpty()
                    val request = buildString {
                        append("$method /api$path HTTP/1.1\r\n")
                        append("Host: $address\r\n")
                        append("X-Local-Token: $token\r\n")
                        append("Content-Type: application/json\r\n")
                        append("Content-Length: ${payload.toByteArray().size}\r\n")
                        append("Connection: close\r\n\r\n")
                        append(payload)
                    }
                    socket.getOutputStream().write(request.toByteArray())
                    val response = socket.getInputStream().readBytes().decodeToString()
                    val json = response.substringAfter("\r\n\r\n", "")
                    if (json.isBlank()) null else JSONObject(json)
                }
            }.getOrNull()
        }

    // ---- pure parsers (unit-tested) ----

    internal fun parseAccounts(resp: JSONObject): List<FoxyAccount> {
        val arr = resp.optJSONArray("accounts") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val usage = o.optJSONObject("usage")
            FoxyAccount(
                id = o.optString("id"),
                email = o.optString("email"),
                status = o.optString("status"),
                remainingBytes = usage?.optLong("remaining_bytes") ?: 0,
                limitBytes = usage?.optLong("limit_bytes") ?: 0,
                resetDate = usage?.optString("reset_at").orEmpty().take(10)
                    .takeIf { !it.startsWith("0001") }.orEmpty()
            )
        }
    }

    /** Returns (id, step, message, error) or null. */
    internal fun parseSignIn(resp: JSONObject?): List<String>? {
        val o = resp ?: return null
        val inner = o.optJSONObject("signin") ?: o
        val id = inner.optString("id")
        val step = inner.optString("step")
        if (id.isBlank() && step.isBlank()) return null
        return listOf(
            id,
            step,
            inner.optString("message"),
            inner.optString("error").ifBlank { o.optString("error") }
        )
    }

    internal fun quotaText(account: FoxyAccount): String {
        if (account.limitBytes <= 0) return ""
        val remainingGb = account.remainingBytes / 1_000_000_000.0
        val limitGb = account.limitBytes / 1_000_000_000.0
        val base = "%.1f / %.0f GB".format(remainingGb, limitGb)
        return if (account.resetDate.isNotBlank()) "$base · ${account.resetDate}" else base
    }
}
