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
    // 2026-12-13 phone evidence: core emitted need_captcha and timed
    // out 60s later unseen. Poll fast, give the working phase 180s,
    // and keep polling while waiting on the person (captcha/code)
    // until the core resolves or NEED_INPUT_TIMEOUT_MS passes.
    internal const val SIGN_IN_TIMEOUT_MS = 180_000L
    internal const val NEED_INPUT_TIMEOUT_MS = 300_000L
    internal const val UNKNOWN_STEP_GRACE_MS = 10_000L
    internal const val POLL_MS = 400L

    internal enum class StepAction { Working, NeedInput, Unsupported, Done, Failed, Unknown }

    /** Maps an upstream core sign-in step (signin_flow.go) to UI action.
     * need_captcha is answered like a code, with the core's CAPTCHA
     * image shown above the field (Arman shows it the same way);
     * need_email_link cannot be answered in-app. */
    internal fun stepAction(step: String): StepAction = when (step) {
        "working" -> StepAction.Working
        "need_email_code", "need_totp", "need_unblock_code", "need_captcha" -> StepAction.NeedInput
        "need_email_link" -> StepAction.Unsupported
        "done" -> StepAction.Done
        "failed", "cancelled" -> StepAction.Failed
        else -> StepAction.Unknown
    }

    /**
     * Upstream proxy for fxcore sign-in. The app bypasses its own TUN
     * (VpnService self-exclusion), so fxcore would always reach Mozilla
     * from the direct Iran IP and hit Fastly's bot check (HTTP 406).
     * When an Xray profile is connected, route fxcore through the
     * local Xray SOCKS inbound instead. Null = direct (disconnected,
     * or the Foxy profile itself is selected, which would loop
     * fxcore -> Xray -> fxcore). Address is host:port; the core takes
     * the kind separately (network.upstream_proxy_type).
     */
    internal fun upstreamAddress(
        xrayRunning: Boolean,
        selectedGuid: String?,
        socksPort: Int
    ): String? {
        if (!xrayRunning) return null
        if (selectedGuid == PROFILE_GUID) return null
        if (socksPort !in 1..65535 || socksPort == SOCKS_PORT) return null
        return "$SOCKS_HOST:$socksPort"
    }

    /** Mutates a core config JSON's network section for [address]
     * (null clears the upstream). Credentials are the local SOCKS
     * inbound's, only when both are set; never logged. */
    internal fun applyUpstreamToConfig(
        config: JSONObject,
        address: String?,
        username: String?,
        password: String?
    ): JSONObject {
        val network = config.optJSONObject("network") ?: JSONObject().also {
            config.put("network", it)
        }
        if (address == null) {
            network.put("upstream_proxy_enabled", false)
            network.put("upstream_proxy", "")
            network.put("upstream_proxy_type", "")
            network.put("upstream_proxy_username", "")
            network.put("upstream_proxy_password", "")
        } else {
            network.put("upstream_proxy_enabled", true)
            network.put("upstream_proxy", address)
            network.put("upstream_proxy_type", "socks5")
            val hasAuth = !username.isNullOrBlank() && !password.isNullOrBlank()
            network.put("upstream_proxy_username", if (hasAuth) username else "")
            network.put("upstream_proxy_password", if (hasAuth) password else "")
        }
        return config
    }

    sealed interface FoxyState {
        data object Idle : FoxyState
        data object Starting : FoxyState
        data class NeedsSignIn(val accountEmail: String = "") : FoxyState
        data class SigningIn(val step: String, val message: String = "") : FoxyState
        data class NeedCode(val signInId: String, val step: String, val message: String = "", val captchaImage: String = "") : FoxyState
        data class Ready(val email: String, val quotaText: String) : FoxyState
        data class Failed(val detail: String, val diagnostics: String = "") : FoxyState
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
    @Volatile private var activeSignInId: String? = null
    @Volatile private var pollGeneration = 0

    // fxcore stderr tail for diagnostics (never contains the password:
    // the core logs email masked and errors only).
    private val coreLog = ArrayDeque<String>()
    private fun logCore(line: String) {
        synchronized(coreLog) {
            coreLog.addLast(line.take(300))
            while (coreLog.size > 40) coreLog.removeFirst()
        }
    }
    fun diagnostics(): String = synchronized(coreLog) { coreLog.joinToString("\n") }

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
                    logCore(line)
                    // Also to logcat so TartarusDiagnostics (logcat
                    // filter) sees fxcore lines even after process death.
                    LogUtil.i(AppConfig.TAG, "[fxcore] ${line.take(300)}")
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
    fun signIn(email: String, password: String, upstream: String? = null) {
        scope.launch {
            _state.value = FoxyState.SigningIn("working", "Starting")
            // Route through the connected profile's SOCKS inbound when
            // there is one; clears any stale upstream otherwise.
            if (!applyUpstream(upstream) && upstream != null) {
                // Never silently fall back to the direct IP: that is
                // exactly what triggers Mozilla's bot check.
                _state.value = FoxyState.Failed(
                    "upstream proxy was not applied by the core; sign-in not started",
                    diagnostics()
                )
                return@launch
            }
            val body = JSONObject().put("email", email.trim()).put("password", password)
            val resp = call("POST", "/signin", body)
            val signIn = parseSignIn(resp)
            if (signIn == null) {
                _state.value = FoxyState.Failed(
                    resp?.optString("error")?.ifBlank { null } ?: "core did not answer sign-in",
                    diagnostics()
                )
                return@launch
            }
            activeSignInId = signIn.first()
            pollSignIn(signIn.first())
        }
    }

    /** Submits a 2FA / verification code for a pending sign-in. */
    fun submitCode(signInId: String, code: String) {
        pollGeneration++
        pollJob?.cancel()
        scope.launch {
            _state.value = FoxyState.SigningIn("working", "Checking")
            val resp = call("POST", "/signin/$signInId", JSONObject().put("value", code.trim()))
            if (resp == null) {
                _state.value = FoxyState.Failed("core did not answer code", diagnostics())
                return@launch
            }
            pollSignIn(signInId)
        }
    }

    /** Cancels a stuck sign-in: tells the core, then restarts it clean. */
    fun cancelSignIn(context: Context) {
        val id = activeSignInId
        pollJob?.cancel()
        scope.launch {
            if (id != null) call("DELETE", "/signin/$id")
            activeSignInId = null
            stopCore()
            ensureCore(context)
        }
    }

    /** Turns the core proxy on (it starts Off, like upstream Android,
     * so sign-in never fights a proxy connect loop with no account). */
    fun powerOn() {
        scope.launch {
            // Foxy traffic must not upstream through Xray: once Foxy
            // connects, Xray's outbound IS fxcore, so that would loop.
            applyUpstream(null)
            call("POST", "/power", JSONObject().put("on", true))
        }
    }

    /** Sets/clears the core's upstream proxy via its settings API
     * (GET config, mutate network, PUT back, GET to verify the core
     * kept it). Returns false when the core did not apply it. */
    private suspend fun applyUpstream(address: String?): Boolean {
        val settings = call("GET", "/settings") ?: return false
        val config = settings.optJSONObject("config") ?: return false
        applyUpstreamToConfig(
            config, address,
            SettingsManager.getSocksUsername(),
            SettingsManager.getSocksPassword()
        )
        val resp = call("PUT", "/settings", JSONObject().put("config", config))
        if (resp?.optBoolean("saved") != true) {
            LogUtil.w(AppConfig.TAG, "TartarusFoxy: upstream proxy not saved")
            return false
        }
        val verify = call("GET", "/settings")
            ?.optJSONObject("config")?.optJSONObject("network") ?: return false
        val applied = if (address == null) {
            !verify.optBoolean("upstream_proxy_enabled")
        } else {
            verify.optBoolean("upstream_proxy_enabled") &&
                verify.optString("upstream_proxy") == address
        }
        LogUtil.i(
            AppConfig.TAG,
            "TartarusFoxy: upstream " +
                (if (address == null) "cleared" else "set") +
                " applied=$applied"
        )
        return applied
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
        val generation = ++pollGeneration
        pollJob = scope.launch {
            var deadline = System.currentTimeMillis() + SIGN_IN_TIMEOUT_MS
            var unknownSince = 0L
            var needInputSince = 0L
            var lastStep = ""
            while (generation == pollGeneration &&
                System.currentTimeMillis() < deadline
            ) {
                val signIn = parseSignIn(call("GET", "/signin/$id"))
                if (signIn == null) {
                    delay(POLL_MS)
                    continue
                }
                val (_, step, message, error, captcha) = signIn
                if (step != lastStep) {
                    // Step only: never email/password/code/captcha value.
                    LogUtil.w(AppConfig.TAG, "TartarusFoxy: sign-in step=$step")
                    lastStep = step
                }
                when (val action = stepAction(step)) {
                    StepAction.Done -> {
                        activeSignInId = null
                        refreshAccountState()
                        return@launch
                    }
                    StepAction.Failed -> {
                        activeSignInId = null
                        _state.value = FoxyState.Failed(
                            error.ifBlank { message.ifBlank { step } }, diagnostics()
                        )
                        return@launch
                    }
                    StepAction.NeedInput -> {
                        // Surface immediately and KEEP polling: the
                        // core's captcha wait is finite, and the step
                        // can change (new image, done, failed) while
                        // the person types. StateFlow dedupes equal
                        // values, so the typed code is not disturbed.
                        if (needInputSince == 0L) {
                            needInputSince = System.currentTimeMillis()
                            deadline = maxOf(
                                deadline,
                                needInputSince + NEED_INPUT_TIMEOUT_MS
                            )
                        }
                        _state.value = FoxyState.NeedCode(id, step, message, captcha)
                    }
                    StepAction.Unsupported -> {
                        activeSignInId = null
                        _state.value = FoxyState.Failed(
                            "unsupported step: $step — $message", diagnostics()
                        )
                        return@launch
                    }
                    StepAction.Working -> {
                        unknownSince = 0L
                        needInputSince = 0L
                        _state.value = FoxyState.SigningIn(step, message)
                    }
                    StepAction.Unknown -> {
                        if (unknownSince == 0L) unknownSince = System.currentTimeMillis()
                        _state.value = FoxyState.SigningIn(step, message)
                        if (System.currentTimeMillis() - unknownSince > UNKNOWN_STEP_GRACE_MS) {
                            activeSignInId = null
                            _state.value = FoxyState.Failed(
                                "unknown step: $step — $message", diagnostics()
                            )
                            return@launch
                        }
                    }
                }
                delay(POLL_MS)
            }
            if (generation == pollGeneration) {
                activeSignInId = null
                _state.value = FoxyState.Failed(
                    "sign-in timed out at step '$lastStep' (network to Mozilla?)",
                    diagnostics()
                )
            }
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

    /** Returns (id, step, message, error, captchaImage) or null.
     * captchaImage is the core view.captcha data:image URI for
     * need_captcha, empty otherwise. */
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
                .let { e ->
                    val code = inner.optString("error_code")
                    if (code.isNotBlank() && e.isNotBlank()) "$e ($code)" else e.ifBlank { code }
                },
            inner.optString("captcha")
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
