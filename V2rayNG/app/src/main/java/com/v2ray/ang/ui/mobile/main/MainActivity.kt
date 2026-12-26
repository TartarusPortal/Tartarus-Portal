package com.v2ray.ang.ui.mobile.main

import android.content.Intent
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.telephony.TelephonyManager
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.enums.PermissionType
import com.v2ray.ang.extension.toast
import com.v2ray.ang.extension.toastSuccess
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsChangeManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.handler.TartarusChain
import com.v2ray.ang.handler.TartarusFoxy
import com.v2ray.ang.handler.TartarusFreeGate
import com.v2ray.ang.handler.TartarusFreeGateAuto
import com.v2ray.ang.handler.TartarusFreeGateStore
import com.v2ray.ang.handler.TartarusMasque
import com.v2ray.ang.handler.TartarusOpenVpn
import com.v2ray.ang.handler.TartarusPanelSync
import com.v2ray.ang.handler.TartarusSoftEther
import com.v2ray.ang.ui.mobile.AboutActivity
import com.v2ray.ang.ui.mobile.BackupActivity
import com.v2ray.ang.ui.mobile.CheckUpdateActivity
import com.v2ray.ang.ui.mobile.LogcatActivity
import com.v2ray.ang.ui.mobile.PerAppProxyActivity
import com.v2ray.ang.ui.mobile.RoutingSettingActivity
import com.v2ray.ang.ui.mobile.SettingsActivity
import com.v2ray.ang.ui.mobile.SubSettingActivity
import com.v2ray.ang.ui.mobile.UserAssetActivity
import com.v2ray.ang.ui.mobile.base.HelperBaseComponentActivity
import com.v2ray.ang.ui.mobile.main.component.MainDestination
import com.v2ray.ang.ui.mobile.main.component.TartarusHomeScreen
import com.v2ray.ang.ui.mobile.server.ProfileEditorResult
import com.v2ray.ang.ui.mobile.server.ServerAetherActivity
import com.v2ray.ang.ui.mobile.server.ServerCustomConfigActivity
import com.v2ray.ang.ui.mobile.server.ServerGroupActivity
import com.v2ray.ang.ui.mobile.server.ServerHttpActivity
import com.v2ray.ang.ui.mobile.server.ServerHysteria2Activity
import com.v2ray.ang.ui.mobile.server.ServerMasqueActivity
import com.v2ray.ang.ui.mobile.server.ServerProxyChainActivity
import com.v2ray.ang.ui.mobile.server.ServerShadowsocksActivity
import com.v2ray.ang.ui.mobile.server.ServerSocksActivity
import com.v2ray.ang.ui.mobile.server.ServerTrojanActivity
import com.v2ray.ang.ui.mobile.server.ServerVlessActivity
import com.v2ray.ang.ui.mobile.server.ServerVmessActivity
import com.v2ray.ang.ui.mobile.server.ServerWireguardActivity
import com.v2ray.ang.ui.tv.main.TvMainActivity
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import com.v2ray.ang.vm.MainViewModel
import vn.unlimit.softether.SoftEtherVpnService
import androidx.lifecycle.lifecycleScope
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

open class MainActivity : HelperBaseComponentActivity() {

    /** PattNG: whether this screen hands over to the TV screen, see [televisionDestination]. */
    private var forwardingToTv = false

    /**
     * PattNG: the TV screen, when the phone's main screen opens on a TV, as from the notification, after an import or
     * from the scanner shortcut (upstream opens it from the TV launcher alone), with the intent's extras, so that an
     * import's refresh (EXTRA_REFRESH_AFTER_IMPORT) reaches it too; null on other devices, and for [TvMainActivity].
     */
    private fun televisionDestination(): Intent? {
        if (this is TvMainActivity) return null
        val isTelevision = resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION
        return if (isTelevision) Intent(this, TvMainActivity::class.java).putExtras(intent) else null
    }

    protected val mainViewModel: MainViewModel by viewModels {
        MainViewModel.Factory(application)
    }

    private val requestVpnPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == RESULT_OK) startV2Ray()
        }

    // Tartarus Portal: the VPN-permission request for the FreeGate
    // (SoftEther) engine — separate from the Xray one above, so each
    // engine resumes its own start after the user grants permission.
    private val requestVpnPermissionForFreeGate =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == RESULT_OK) {
                if (pendingAutoStart) {
                    pendingAutoStart = false
                    startFreeGateAuto(pendingAutoCountry)
                } else {
                    startFreeGateVpn()
                }
            } else {
                pendingAutoStart = false
            }
        }

    private val profileEditorLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) return@registerForActivityResult
            val data = result.data ?: return@registerForActivityResult
            val action = data.getStringExtra(ProfileEditorResult.EXTRA_ACTION)
                ?: return@registerForActivityResult
            if (action != ProfileEditorResult.ACTION_SAVED &&
                action != ProfileEditorResult.ACTION_DELETED
            ) return@registerForActivityResult
            val restartService = data.getBooleanExtra(
                ProfileEditorResult.EXTRA_RESTART_SERVICE, false
            )
            val selectedProfileSaved = action == ProfileEditorResult.ACTION_SAVED &&
                    data.getStringExtra(ProfileEditorResult.EXTRA_GUID) == mainViewModel.uiState.value.selectedGuid
            mainViewModel.onAction(MainAction.RefreshGroups)
            if (restartService || selectedProfileSaved) LauncherManager.restartService(this)
        }

    private val settingsActivityLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            val restartService = SettingsChangeManager.consumeRestartService()
            val refreshGroups = SettingsChangeManager.consumeSetupGroupTab()
            mainViewModel.refreshUiSettings()
            if (refreshGroups) mainViewModel.onAction(MainAction.RefreshGroups)
            if (restartService) LauncherManager.restartService(this)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        val destination = televisionDestination()
        forwardingToTv = destination != null
        super.onCreate(savedInstanceState)
        if (destination != null) {
            startActivity(destination)
            finish()
            return
        }
        mainViewModel.onAction(MainAction.Initialize)

        checkAndRequestPermission(PermissionType.POST_NOTIFICATIONS) {}
    }

    override fun onStart() {
        super.onStart()
        // The service can have gone away while the screen was not shown, without a word if its process died.
        mainViewModel.onAction(MainAction.RefreshServiceState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(AppConfig.EXTRA_REFRESH_AFTER_IMPORT, false)) {
            mainViewModel.onAction(MainAction.RefreshGroups)
        }
    }

    @Composable
    override fun ScreenContent() {
        if (forwardingToTv) return
        BackHandler { moveTaskToBack(false) }
        MainContent(mainViewModel, ::handleMainAction, ::navigateTo)
    }

    @Composable
    protected open fun MainContent(
        mainViewModel: MainViewModel,
        onAction: (MainAction) -> Unit,
        onNavigate: (MainDestination) -> Unit
    ) {
        // Tartarus Portal: the Design 3 home (navy header + white server
        // list, a small floating connect button like stock v2rayNG, and an
        // Android bottom navigation bar for Servers / FreeGate / Masque /
        // Custom / Settings). The stock MainScreen is kept intact (hidden,
        // not deleted); the TV launcher still uses it through
        // TvMainActivity's own MainContent override. onNavigate opens the
        // stock settings screens from the Settings tab.
        TartarusHomeScreen(mainViewModel, onAction, onNavigate)
    }

    private fun handleMainAction(action: MainAction) {
        when (action) {
            MainAction.ToggleService -> handleFabAction()
            MainAction.ToggleFreeGate -> handleFreeGateToggle()
            is MainAction.ToggleFreeGateAuto -> handleFreeGateAutoToggle(action.countryCode)
            MainAction.ToggleFoxy -> handleFoxyToggle()
            is MainAction.ToggleMasque -> handleMasqueToggle(action.country, action.transport, action.forceRestart)
            MainAction.TestCurrentServer -> handleLayoutTestClick()
            MainAction.ImportQRcode -> importQRcode()
            MainAction.ImportConfigLocal -> importConfigLocal()
            is MainAction.ImportManually -> importManually(action.type)
            MainAction.RestartService -> LauncherManager.restartServiceOrStart(this, ::requestServiceStart)
            MainAction.LocateSelectedServer -> mainViewModel.triggerLocateSelectedServer()
            MainAction.Exit -> {
                LauncherManager.stopService(this)
                finishAndRemoveTask()
            }

            is MainAction.SelectServer -> setSelectServer(action.guid)
            is MainAction.EditServer -> editServer(action.guid, action.profile)
            is MainAction.CopyDonationAddress -> copyDonationAddress(action.address)
            MainAction.OpenAuthorTelegram -> Utils.openUri(this, AppConfig.AUTHOR_TELEGRAM_URL)
            else -> mainViewModel.onAction(action)
        }
    }

    /** PattNG: puts a donation address on the clipboard just as the Donate dialog shows it. */
    private fun copyDonationAddress(address: String) {
        Utils.setClipboard(this, address)
        toastSuccess(R.string.toast_success)
    }

    private fun navigateTo(destination: MainDestination) {
        val intent = when (destination) {
            MainDestination.Subscriptions -> Intent(this, SubSettingActivity::class.java)
            MainDestination.PerAppProxy -> Intent(this, PerAppProxyActivity::class.java)
            MainDestination.Routing -> Intent(this, RoutingSettingActivity::class.java)
            MainDestination.UserAssets -> Intent(this, UserAssetActivity::class.java)
            MainDestination.Settings -> Intent(this, SettingsActivity::class.java)
            MainDestination.Logcat -> Intent(this, LogcatActivity::class.java)
            MainDestination.CheckUpdate -> Intent(this, CheckUpdateActivity::class.java)
            MainDestination.BackupRestore -> Intent(this, BackupActivity::class.java)
            MainDestination.About -> Intent(this, AboutActivity::class.java)
            MainDestination.TelegramChannel -> {
                // Tartarus Portal: the channel comes from the admin
                // panel (remote config) so Matin can change it without
                // an app update; the hardcoded fallback is empty (see
                // AppConfig.TG_CHANNEL_URL). Nothing opens until he
                // sets it in the panel.
                val url = TartarusPanelSync.cachedAppConfig().telegram_channel
                    .ifBlank { AppConfig.TG_CHANNEL_URL }
                if (url.isNotBlank()) Utils.openUri(this, url)
                return
            }
            MainDestination.Support -> {
                // Tartarus Portal: support URL from the admin panel
                // (remote config); nothing opens until Matin sets it.
                val url = TartarusPanelSync.cachedAppConfig().support_url
                if (url.isNotBlank()) Utils.openUri(this, url)
                return
            }
        }
        settingsActivityLauncher.launch(intent)
    }

    private fun handleFabAction() {
        if (mainViewModel.uiState.value.isRunning) {
            LauncherManager.stopService(this)
            // A service whose process died takes no stop and answers nothing; asking for its state right
            // after lets that silence show the screen as stopped instead of leaving it connected.
            mainViewModel.onAction(MainAction.RefreshServiceState)
        } else {
            // One engine at a time: an Xray start must stop SoftEther
            // and OpenVPN first, or the tunnels would fight over the TUN.
            stopChain()
            if (TartarusSoftEther.isRunning) { cancelFreeGateAuto(); TartarusSoftEther.disconnect(this) }
            if (TartarusOpenVpn.isRunning) TartarusOpenVpn.disconnect(this)
            if (TartarusFoxy.isCoreRunning) TartarusFoxy.stopCore()
            requestServiceStart()
        }
    }

    /**
     * Tartarus Portal: toggles the FreeGate (SoftEther) engine. When it
     * is running, disconnects. Otherwise connects the selected FreeGate
     * server — stopping Xray (and OpenVPN, the fallback engine) first
     * (one engine at a time) and asking for the VPN permission when
     * Android has not granted it yet. The selected server is read from
     * the ViewModel here (not kept in a field), so a recreation during
     * the permission dialog loses nothing.
     */
    // CHAIN (1.0.16 test): true while a chain (transport proxy-only +
    // forwarder + SoftEther TUN) is up or starting; [chainSavedMode]
    // is the user's PREF_MODE to restore when the chain stops, since
    // the transport must run proxy-only regardless of their setting.
    private var chainActive = false
    private var chainSavedMode: String? = null

    private fun handleFreeGateToggle() {
        if (TartarusSoftEther.isRunning || chainActive) {
            cancelFreeGateAuto()
            stopChain()
            TartarusSoftEther.disconnect(this)
            return
        }
        val chainMode = TartarusChain.mode()
        if (chainMode != TartarusChain.Mode.OFF) {
            startChain(chainMode)
            return
        }
        val server = selectedFreeGateServer() ?: run {
            toast(R.string.title_file_chooser)
            return
        }
        if (!TartarusSoftEther.isEngineAvailable) {
            toast(R.string.tartarus_softether_not_installed)
            return
        }
        // One engine at a time: stop Xray before SoftEther takes the
        // TUN, and stop OpenVPN too if the fallback is running.
        if (mainViewModel.uiState.value.isRunning) {
            LauncherManager.stopService(this)
            mainViewModel.onAction(MainAction.RefreshServiceState)
        }
        if (TartarusOpenVpn.isRunning) TartarusOpenVpn.disconnect(this)
        if (TartarusFoxy.isCoreRunning) TartarusFoxy.stopCore()
        val intent = VpnService.prepare(this)
        if (intent == null) startFreeGateVpn() else requestVpnPermissionForFreeGate.launch(intent)
    }


    // ---------- FreeGate Auto Connection ----------
    private var autoJob: Job? = null
    private var pendingAutoStart = false
    private var pendingAutoCountry: String? = null

    private fun cancelFreeGateAuto() {
        autoJob?.cancel()
        autoJob = null
        TartarusFreeGateAuto.finish()
    }

    /**
     * Auto Connection toggle: disconnect when SoftEther/auto is
     * running, otherwise run the fastest-by-speed attempt sequence
     * for [countryCode] (null = Auto country).
     */
    private fun handleFreeGateAutoToggle(countryCode: String?) {
        if (TartarusFreeGateAuto.running.value || TartarusSoftEther.isRunning) {
            cancelFreeGateAuto()
            stopChain()
            TartarusSoftEther.disconnect(this)
            TartarusFreeGateAuto.add("Disconnected")
            return
        }
        if (!TartarusSoftEther.isEngineAvailable) {
            toast(R.string.tartarus_softether_not_installed)
            return
        }
        // One engine at a time, same arbitration as Manual.
        if (mainViewModel.uiState.value.isRunning) {
            LauncherManager.stopService(this)
            mainViewModel.onAction(MainAction.RefreshServiceState)
        }
        if (TartarusOpenVpn.isRunning) TartarusOpenVpn.disconnect(this)
        if (TartarusFoxy.isCoreRunning) TartarusFoxy.stopCore()
        val intent = VpnService.prepare(this)
        if (intent == null) {
            startFreeGateAuto(countryCode)
        } else {
            pendingAutoStart = true
            pendingAutoCountry = countryCode
            requestVpnPermissionForFreeGate.launch(intent)
        }
    }

    /**
     * The Auto attempt sequence. Ranking is by SPEED (VPN Gate Mbps),
     * never ping; dead/-1 servers are excluded up front and a quick
     * TCP liveness probe skips unreachable hosts without a full
     * SoftEther attempt. Japan public-vpn-* relays go first. Each
     * stage is written to the log box as it really happens; success
     * requires real traffic through the tunnel, otherwise the next
     * server is tried (max 8 SoftEther attempts).
     */
    private fun startFreeGateAuto(countryCode: String?) {
        cancelFreeGateAuto()
        SoftEtherVpnService.notificationTargetActivity = MainActivity::class.java
        autoJob = lifecycleScope.launch {
            TartarusFreeGateAuto.begin()
            try {
                val where = countryCode?.let { code ->
                    mainViewModel.freeServers.value
                        .firstOrNull { it.countryCode.equals(code, ignoreCase = true) }
                        ?.country ?: code
                } ?: "Auto"
                val settings = TartarusPanelSync.status.value.appConfig.freeGateSettings
                val profile = runCatching { TartarusFreeGate.AutoProfile.valueOf(TartarusFreeGateStore.state.value.profile.uppercase()) }.getOrDefault(TartarusFreeGate.AutoProfile.STABLE)
                val networkKey = freeGateNetworkKey()
                TartarusFreeGateAuto.add("Selecting best server ($where, ${profile.name.lowercase().replace('_', ' ')})...")
                val candidates = TartarusFreeGate.smartCandidates(
                    mainViewModel.freeServers.value,
                    countryCode,
                    mainViewModel.freeServerDevicePing.value,
                    profile,
                    settings,
                    TartarusFreeGateStore.state.value,
                    networkKey,
                )
                if (candidates.isEmpty()) {
                    TartarusFreeGateAuto.add("Failed: no available servers — tap Refresh")
                    return@launch
                }
                var attempts = 0
                for (scored in candidates) {
                    val server = scored.server
                    ensureActive()
                    if (attempts >= settings.maxAttempts) break
                    // Dead check: unreachable host = skip, no attempt spent.
                    val alive = TartarusPanelSync.measureFreeServerPing(server, minOf(2500, settings.connectTimeoutMs))
                    ensureActive()
                    if (alive == null) {
                        TartarusFreeGateAuto.add("✕ ${server.name} unreachable — skipping")
                        continue
                    }
                    attempts++
                    mainViewModel.selectFreeServer(server.id)
                    val speed = server.speedMbps?.let { " • ${"%.0f".format(it)} Mbps" } ?: ""
                    TartarusFreeGateAuto.add(
                        "Connecting to SoftEther • ${server.name} (${server.country})$speed • health ${scored.score}/100"
                    )
                    TartarusFreeGateAuto.add("Why: ${scored.reason}")
                    if (!TartarusSoftEther.connect(this@MainActivity, server, settings = settings)) {
                        TartarusFreeGateAuto.add("✕ ${server.name} could not start — trying next server...")
                        continue
                    }
                    // Watch the real SoftEther stages for the log box.
                    var connected = false
                    var failed = false
                    val seenStages = mutableSetOf<String>()
                    val deadline = System.currentTimeMillis() + settings.connectTimeoutMs + 5_000L
                    while (System.currentTimeMillis() < deadline) {
                        ensureActive()
                        when (val state = TartarusSoftEther.state.value) {
                            is TartarusSoftEther.SoftEtherState.Connected -> {
                                connected = true
                                break
                            }
                            is TartarusSoftEther.SoftEtherState.Failed -> {
                                failed = true
                                break
                            }
                            is TartarusSoftEther.SoftEtherState.Connecting -> {
                                val line = when (state.detail) {
                                    "TLS_HANDSHAKE", "PROTOCOL_HANDSHAKE" -> "TLS Handshake..."
                                    "AUTHENTICATING" -> "Authenticating..."
                                    "SESSION_SETUP" -> "Establishing tunnel..."
                                    else -> null
                                }
                                if (line != null && seenStages.add(line)) {
                                    TartarusFreeGateAuto.add(line)
                                }
                            }
                            else -> Unit
                        }
                        delay(300)
                    }
                    if (!connected) {
                        recordFreeGateAttempt(server, networkKey, false, alive, if (failed) "handshake" else "timeout")
                        TartarusFreeGateAuto.add(
                            if (failed) "✕ ${server.name} failed — trying next server..."
                            else "✕ ${server.name} timed out — trying next server..."
                        )
                        TartarusSoftEther.disconnect(this@MainActivity)
                        delay(800)
                        continue
                    }
                    if (seenStages.none { it.startsWith("Establishing") }) {
                        TartarusFreeGateAuto.add("Establishing tunnel...")
                    }
                    TartarusFreeGateAuto.add("Checking real traffic...")
                    val health = withContext(Dispatchers.IO) { checkFreeGateHealth(settings.healthTimeoutMs) }
                    val trafficOk = health.ok
                    ensureActive()
                    if (trafficOk) {
                        recordFreeGateAttempt(server, networkKey, true, health.latencyMs)
                        TartarusFreeGateAuto.add("Health OK • DNS ${health.dnsMs}ms • download ${health.downloadMs}ms • upload ${health.uploadMs}ms")
                        TartarusFreeGateAuto.add("Connected • ${server.name} (${server.country})")
                        return@launch
                    }
                    recordFreeGateAttempt(server, networkKey, false, health.latencyMs, health.reason)
                    TartarusFreeGateAuto.add("✕ ${server.name} ${health.reason} — trying next server...")
                    TartarusSoftEther.disconnect(this@MainActivity)
                    delay(800)
                }
                TartarusFreeGateAuto.add("Failed: no server passed — try again or pick another country")
            } finally {
                TartarusFreeGateAuto.finish()
            }
        }
    }

    private data class FreeGateHealth(
        val ok: Boolean,
        val dnsMs: Long = -1,
        val downloadMs: Long = -1,
        val uploadMs: Long = -1,
        val latencyMs: Long? = null,
        val reason: String = "connected but no traffic",
    )

    private fun freeGateNetworkKey(): String {
        return try {
            val cm = getSystemService(ConnectivityManager::class.java)
            val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
            val transport = when {
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "cellular"
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "ethernet"
                else -> "other"
            }
            val operator = if (transport == "cellular") {
                getSystemService(TelephonyManager::class.java)?.networkOperatorName?.trim()?.lowercase().orEmpty()
            } else ""
            listOf(transport, operator).filter { it.isNotEmpty() }.joinToString(":")
        } catch (_: Exception) { "unknown" }
    }

    /** Real health gate: DNS + HTTPS download + HTTPS upload through tunnel. */
    private fun checkFreeGateHealth(timeoutMs: Int): FreeGateHealth {
        val started = System.currentTimeMillis()
        var dnsMs = -1L
        try {
            val t = System.currentTimeMillis()
            InetAddress.getByName("cp.cloudflare.com")
            dnsMs = System.currentTimeMillis() - t
        } catch (e: Exception) {
            LogUtil.d(AppConfig.TAG, "FreeGate health DNS failed: ${e.message}")
            return FreeGateHealth(false, reason = "DNS failed")
        }
        var downloadMs = -1L
        for (endpoint in listOf("https://www.gstatic.com/generate_204", "https://cp.cloudflare.com/generate_204")) {
            try {
                val t = System.currentTimeMillis()
                val conn = URL(endpoint).openConnection() as HttpURLConnection
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", "TartarusPortal")
                val code = conn.responseCode
                conn.disconnect()
                if (code == 204 || code == 200) { downloadMs = System.currentTimeMillis() - t; break }
            } catch (e: Exception) {
                LogUtil.d(AppConfig.TAG, "FreeGate health download failed: ${e.message}")
            }
        }
        if (downloadMs < 0) return FreeGateHealth(false, dnsMs = dnsMs, reason = "connected but no download traffic")
        var uploadMs = -1L
        try {
            val t = System.currentTimeMillis()
            val conn = URL("https://cp.cloudflare.com/generate_204").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "TartarusPortal")
            conn.setRequestProperty("Content-Type", "application/octet-stream")
            conn.outputStream.use { it.write(ByteArray(8192)) }
            val code = conn.responseCode
            conn.disconnect()
            if (code in 200..499) uploadMs = System.currentTimeMillis() - t
        } catch (e: Exception) {
            LogUtil.d(AppConfig.TAG, "FreeGate health upload failed: ${e.message}")
        }
        if (uploadMs < 0) return FreeGateHealth(false, dnsMs, downloadMs, reason = "connected but upload failed")
        return FreeGateHealth(true, dnsMs, downloadMs, uploadMs, System.currentTimeMillis() - started, "healthy")
    }



    private fun recordFreeGateAttempt(server: TartarusPanelSync.FreeServer, networkKey: String, success: Boolean, latencyMs: Long? = null, reason: String? = null) {
        TartarusFreeGateStore.record(server.id, networkKey, success, latencyMs, reason)
        val settings = TartarusPanelSync.status.value.appConfig.freeGateSettings
        if (settings.statsEnabled) {
            lifecycleScope.launch(Dispatchers.IO) {
                TartarusPanelSync.sendFreeGateStats(server.countryCode, server.protocols.firstOrNull() ?: "ssl-vpn", success, reason, latencyMs, networkKey)
            }
        }
    }

    private fun verifyManualFreeGate(server: TartarusPanelSync.FreeServer, settings: TartarusPanelSync.FreeGateSettings) {
        lifecycleScope.launch {
            val deadline = System.currentTimeMillis() + settings.connectTimeoutMs + 5_000L
            while (System.currentTimeMillis() < deadline) {
                when (TartarusSoftEther.state.value) {
                    is TartarusSoftEther.SoftEtherState.Connected -> {
                        val health = withContext(Dispatchers.IO) { checkFreeGateHealth(settings.healthTimeoutMs) }
                        recordFreeGateAttempt(server, freeGateNetworkKey(), health.ok, health.latencyMs, if (health.ok) null else health.reason)
                        if (!health.ok) {
                            TartarusFreeGateAuto.add("✕ ${server.name} ${health.reason}")
                            TartarusSoftEther.disconnect(this@MainActivity)
                            toast(health.reason)
                        }
                        return@launch
                    }
                    is TartarusSoftEther.SoftEtherState.Failed -> {
                        recordFreeGateAttempt(server, freeGateNetworkKey(), false, reason = "handshake")
                        return@launch
                    }
                    else -> delay(300)
                }
            }
        }
    }

    private fun startFreeGateVpn() {
        val server = selectedFreeGateServer() ?: return
        // The SoftEther service opens this activity from its
        // notification; without it the module falls back to the
        // reference app's activity class, which does not exist here.
        SoftEtherVpnService.notificationTargetActivity = MainActivity::class.java
        // CHAIN: resuming after the VPN-permission dialog dials the
        // forwarder, not the FreeGate host directly.
        val settings = TartarusPanelSync.status.value.appConfig.freeGateSettings
        if (TartarusSoftEther.connect(this, server, chainPort = pendingChainPort, settings = settings)) {
            verifyManualFreeGate(server, settings)
        }
        pendingChainPort = null
    }

    /**
     * CHAIN (1.0.16 test): transport » SoftEther/FreeGate.
     *
     * Order is the whole design (engines must not interfere):
     * 1. Transport profile (selected Servers profile, or Aether gool)
     *    starts in PROXY-ONLY mode — Xray core, no TUN, SOCKS loopback.
     * 2. Wait for its SOCKS, start the TartarusChain forwarder
     *    (127.0.0.1:ephemeral » SOCKS » FreeGate host:443).
     * 3. SoftEther dials the forwarder and alone owns the TUN, with
     *    this app excluded so transport sockets bypass the TUN.
     * Any failure tears the whole chain down — never a direct fallback.
     */
    private fun startChain(mode: TartarusChain.Mode) {
        val server = selectedFreeGateServer() ?: run {
            toast(R.string.title_file_chooser)
            return
        }
        if (!TartarusSoftEther.isEngineAvailable) {
            toast(R.string.tartarus_softether_not_installed)
            return
        }
        val remote = TartarusPanelSync.freeServerRemote(server)
        val host = remote?.first
        val targetPort = remote?.second ?: 443
        if (host.isNullOrBlank()) {
            toast(R.string.tartarus_chain_no_server)
            return
        }
        when (mode) {
            TartarusChain.Mode.VIA_AETHER -> {
                TartarusMasque.ensureProfile(null)
                mainViewModel.onAction(MainAction.RefreshGroups)
            }
            TartarusChain.Mode.VIA_SERVER -> {
                val guid = mainViewModel.uiState.value.selectedGuid
                if (guid.isNullOrEmpty() || guid == TartarusMasque.PROFILE_GUID ||
                    guid == TartarusFoxy.PROFILE_GUID
                ) {
                    toast(R.string.tartarus_chain_pick_server)
                    return
                }
            }
            TartarusChain.Mode.OFF -> return
        }
        if (TartarusOpenVpn.isRunning) TartarusOpenVpn.disconnect(this)
        if (TartarusFoxy.isCoreRunning) TartarusFoxy.stopCore()
        if (mainViewModel.uiState.value.isRunning) LauncherManager.stopService(this)

        chainActive = true
        chainSavedMode = MmkvManager.decodeSettingsString(AppConfig.PREF_MODE)
        MmkvManager.encodeSettings(AppConfig.PREF_MODE, "Proxy only")
        LogUtil.w(AppConfig.TAG, "TartarusChain: starting $mode transport (proxy-only) for ${server.name}")
        LauncherManager.startService(this)

        val socksPort = SettingsManager.getSocksPort()
        Thread {
            val up = TartarusChain.probeTarget(socksPort, host, targetPort, 45_000)
            runOnUiThread {
                if (!chainActive) return@runOnUiThread
                if (!up) {
                    toast(R.string.tartarus_chain_transport_failed)
                    stopChain()
                    return@runOnUiThread
                }
                val forwarderPort = TartarusChain.startForwarder(host, targetPort, socksPort)
                if (forwarderPort < 0) {
                    toast(R.string.tartarus_chain_transport_failed)
                    stopChain()
                    return@runOnUiThread
                }
                val intent = VpnService.prepare(this)
                if (intent == null) {
                    SoftEtherVpnService.notificationTargetActivity = MainActivity::class.java
                    TartarusSoftEther.connect(this, server, chainPort = forwarderPort)
                } else {
                    // Permission dialog: resume via startFreeGateVpn,
                    // which re-reads the chain forwarder below.
                    pendingChainPort = forwarderPort
                    requestVpnPermissionForFreeGate.launch(intent)
                }
            }
        }.start()
    }

    private var pendingChainPort: Int? = null

    /** CHAIN teardown, reverse order: forwarder, transport, mode restore. */
    private fun stopChain() {
        if (!chainActive && !TartarusChain.isForwarderRunning) return
        chainActive = false
        pendingChainPort = null
        TartarusChain.stopForwarder()
        LauncherManager.stopService(this)
        chainSavedMode?.let { MmkvManager.encodeSettings(AppConfig.PREF_MODE, it) }
        chainSavedMode = null
        mainViewModel.onAction(MainAction.RefreshServiceState)
        LogUtil.w(AppConfig.TAG, "TartarusChain: stopped, mode restored")
    }

    /** The selected FreeGate server, or the first one when nothing is selected yet. */
    private fun selectedFreeGateServer(): TartarusPanelSync.FreeServer? {
        val selectedId = mainViewModel.selectedFreeServerId.value
        return mainViewModel.freeServers.value.firstOrNull { it.id == selectedId }
            ?: mainViewModel.freeServers.value.firstOrNull()
    }

    /**
     * TEST (foxy-test): toggles Foxy. Foxy traffic rides the normal
     * Xray service with a SOCKS outbound to the fxcore process, so
     * connecting stops SoftEther/OpenVPN, starts fxcore, selects the
     * synthetic Foxy profile and starts Xray. Disconnecting stops
     * both Xray and fxcore.
     */
    private fun handleFoxyToggle() {
        val foxySelected = mainViewModel.uiState.value.selectedGuid == TartarusFoxy.PROFILE_GUID
        if (mainViewModel.uiState.value.isRunning && foxySelected) {
            LauncherManager.stopService(this)
            TartarusFoxy.stopCore()
            mainViewModel.onAction(MainAction.RefreshServiceState)
            return
        }
        if (!TartarusFoxy.isEngineAvailable(this)) {
            toast(R.string.tartarus_foxy_not_installed)
            return
        }
        stopChain()
        if (TartarusSoftEther.isRunning) { cancelFreeGateAuto(); TartarusSoftEther.disconnect(this) }
        if (TartarusOpenVpn.isRunning) TartarusOpenVpn.disconnect(this)
        if (mainViewModel.uiState.value.isRunning) LauncherManager.stopService(this)
        TartarusFoxy.ensureCore(this)
        TartarusFoxy.powerOn()
        TartarusFoxy.ensureSocksProfile()
        mainViewModel.onAction(MainAction.RefreshGroups)
        requestServiceStart()
    }

    /**
     * TEST (foxy-test): toggles Masque (Aether gool). The synthetic
     * AETHER profile rides the normal service (CoreServiceManager runs
     * libaether, Xray dials its SOCKS5), so connecting stops
     * SoftEther/OpenVPN/Foxy first — one engine at a time.
     */
    /** TartarusPortal: generation counter cancelling a running Masque fallback walk. */
    @Volatile
    private var masqueFallbackGeneration = 0

    private fun handleMasqueToggle(country: String?, transport: String? = null, forceRestart: Boolean = false) {
        val masqueSelected = mainViewModel.uiState.value.selectedGuid == TartarusMasque.PROFILE_GUID
        if (TartarusMasque.toggleDecision(
                mainViewModel.uiState.value.isRunning, masqueSelected, forceRestart
            ) == TartarusMasque.ToggleDecision.STOP
        ) {
            masqueFallbackGeneration++
            LauncherManager.stopService(this)
            mainViewModel.onAction(MainAction.RefreshServiceState)
            return
        }
        stopChain()
        if (TartarusSoftEther.isRunning) { cancelFreeGateAuto(); TartarusSoftEther.disconnect(this) }
        if (TartarusOpenVpn.isRunning) TartarusOpenVpn.disconnect(this)
        if (TartarusFoxy.isCoreRunning) TartarusFoxy.stopCore()
        if (mainViewModel.uiState.value.isRunning) LauncherManager.stopService(this)
        // VPN permission dialog first: one plain start, fallback walk
        // from the next tap once permission exists.
        if (SettingsManager.isVpnMode() && VpnService.prepare(this) != null) {
            TartarusMasque.ensureProfile(country, transport)
            mainViewModel.onAction(MainAction.RefreshGroups)
            requestServiceStart()
            return
        }
        startMasqueFallback(country, transport)
    }

    /**
     * TartarusPortal 2026-12-15: sequential MASQUE fallback. Walks
     * the operator-ordered SNI plan (H3 STUN first, then H2, then
     * next SNI), each attempt gated on real traffic (upload +
     * response through the tunnel), remembers the last good combo
     * per operator, and logs operator/transport/SNI/failure stage
     * for Diagnostics. Capped plan, short per-attempt deadline.
     */
    private fun startMasqueFallback(country: String?, transport: String?) {
        val generation = ++masqueFallbackGeneration
        val telephony = getSystemService(TelephonyManager::class.java)
        val operator = TartarusMasque.operatorOf(
            telephony?.networkOperatorName, telephony?.networkOperator
        )
        val lastGood = TartarusMasque.decodeAttempt(
            MmkvManager.decodeSettingsString(
                AppConfig.PREF_MASQUE_LAST_GOOD + operator.name
            )
        )
        val plan = TartarusMasque.attemptPlan(
            operator, TartarusMasque.transportOf(transport), lastGood
        )
        LogUtil.w(
            AppConfig.TAG,
            "TartarusMasque: fallback start operator=$operator " +
                "plan=${plan.joinToString { TartarusMasque.encodeAttempt(it) }}"
        )
        Thread {
            for ((index, attempt) in plan.withIndex()) {
                if (generation != masqueFallbackGeneration) return@Thread
                LogUtil.w(
                    AppConfig.TAG,
                    "TartarusMasque: attempt ${index + 1}/${plan.size} " +
                        "operator=$operator transport=${attempt.transport} sni=${attempt.sni}"
                )
                runOnUiThread {
                    TartarusMasque.ensureProfile(country, attempt.transport.name, attempt.sni)
                    mainViewModel.onAction(MainAction.RefreshGroups)
                    requestServiceStart()
                }
                val deadline = System.currentTimeMillis() + 30_000
                var stage = "timeout"
                while (System.currentTimeMillis() < deadline &&
                    generation == masqueFallbackGeneration
                ) {
                    Thread.sleep(3_000)
                    val probe = TartarusMasque.probeTraffic(SettingsManager.getSocksPort())
                    stage = probe.stage
                    if (probe.ok) {
                        MmkvManager.encodeSettings(
                            AppConfig.PREF_MASQUE_LAST_GOOD + operator.name,
                            TartarusMasque.encodeAttempt(attempt)
                        )
                        LogUtil.w(
                            AppConfig.TAG,
                            "TartarusMasque: success operator=$operator " +
                                "transport=${attempt.transport} sni=${attempt.sni} stage=$stage"
                        )
                        return@Thread
                    }
                }
                LogUtil.w(
                    AppConfig.TAG,
                    "TartarusMasque: failed operator=$operator " +
                        "transport=${attempt.transport} sni=${attempt.sni} stage=$stage"
                )
                if (generation != masqueFallbackGeneration) return@Thread
                runOnUiThread { LauncherManager.stopService(this) }
                Thread.sleep(1_500)
            }
            if (generation == masqueFallbackGeneration) {
                LogUtil.e(AppConfig.TAG, "TartarusMasque: all attempts failed operator=$operator")
                runOnUiThread { toast(R.string.tartarus_masque_timeout) }
            }
        }.start()
    }

    private fun requestServiceStart() {
        if (!SettingsManager.isVpnMode()) {
            startV2Ray()
            return
        }
        val intent = VpnService.prepare(this)
        if (intent == null) startV2Ray() else requestVpnPermission.launch(intent)
    }

    private fun handleLayoutTestClick() {
        if (mainViewModel.uiState.value.isRunning) {
            mainViewModel.testCurrentServerRealPing()
        }
    }

    private fun startV2Ray() {
        if (mainViewModel.uiState.value.selectedGuid.isNullOrEmpty()) {
            toast(R.string.title_file_chooser)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN
        ) {
            checkAndRequestPermission(PermissionType.ACCESS_LOCAL_NETWORK) {}
        }
        LauncherManager.startService(this)
    }

    private fun importManually(createConfigType: Int) {
        val intent = when (createConfigType) {
            EConfigType.POLICYGROUP.value -> Intent(this, ServerGroupActivity::class.java)
            EConfigType.PROXYCHAIN.value -> Intent(this, ServerProxyChainActivity::class.java)
            EConfigType.VMESS.value -> Intent(this, ServerVmessActivity::class.java)
            EConfigType.VLESS.value -> Intent(this, ServerVlessActivity::class.java)
            EConfigType.SHADOWSOCKS.value -> Intent(this, ServerShadowsocksActivity::class.java)
            EConfigType.SOCKS.value -> Intent(this, ServerSocksActivity::class.java)
            EConfigType.HTTP.value -> Intent(this, ServerHttpActivity::class.java)
            EConfigType.TROJAN.value -> Intent(this, ServerTrojanActivity::class.java)
            EConfigType.WIREGUARD.value -> Intent(this, ServerWireguardActivity::class.java)
            EConfigType.HYSTERIA2.value -> Intent(this, ServerHysteria2Activity::class.java)
            EConfigType.MASQUE.value -> Intent(this, ServerMasqueActivity::class.java)
            EConfigType.AETHER.value -> Intent(this, ServerAetherActivity::class.java)
            else -> Intent(this, ServerHttpActivity::class.java).apply {
                putExtra("createConfigType", createConfigType)
            }
        }.apply {
            putExtra("subscriptionId", mainViewModel.uiState.value.selectedGroupId)
        }
        profileEditorLauncher.launch(intent)
    }

    private fun importQRcode() {
        launchQRCodeScanner { scanResult ->
            if (scanResult != null) {
                mainViewModel.onAction(MainAction.ImportBatchConfig(scanResult))
            }
        }
    }

    private fun importConfigLocal() {
        launchFileChooser { uri ->
            if (uri == null) return@launchFileChooser
            try {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                    mainViewModel.onAction(MainAction.ImportBatchConfig(reader.readText()))
                }
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to read content from URI", e)
            }
        }
    }

    private fun editServer(guid: String, profile: ProfileItem) {
        val activityClass = when (profile.configType) {
            EConfigType.CUSTOM, EConfigType.CUSTOM_OUTBOUND -> ServerCustomConfigActivity::class.java
            EConfigType.POLICYGROUP -> ServerGroupActivity::class.java
            EConfigType.PROXYCHAIN -> ServerProxyChainActivity::class.java
            EConfigType.VMESS -> ServerVmessActivity::class.java
            EConfigType.VLESS -> ServerVlessActivity::class.java
            EConfigType.SHADOWSOCKS -> ServerShadowsocksActivity::class.java
            EConfigType.SOCKS -> ServerSocksActivity::class.java
            EConfigType.HTTP -> ServerHttpActivity::class.java
            EConfigType.TROJAN -> ServerTrojanActivity::class.java
            EConfigType.WIREGUARD -> ServerWireguardActivity::class.java
            EConfigType.HYSTERIA2 -> ServerHysteria2Activity::class.java
            EConfigType.MASQUE -> ServerMasqueActivity::class.java
            EConfigType.AETHER -> ServerAetherActivity::class.java
            else -> ServerHttpActivity::class.java
        }
        val intent = Intent(this, activityClass).apply {
            putExtra("guid", guid)
            putExtra("isRunning", mainViewModel.uiState.value.isRunning)
            putExtra("createConfigType", profile.configType.value)
            putExtra("subscriptionId", mainViewModel.uiState.value.selectedGroupId)
        }
        profileEditorLauncher.launch(intent)
    }

    private fun setSelectServer(guid: String) {
        val selected = mainViewModel.uiState.value.selectedGuid
        if (guid != selected) {
            mainViewModel.updateSelectedGuid(guid)
            LauncherManager.restartService(this)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BUTTON_B) {
            moveTaskToBack(false)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}
