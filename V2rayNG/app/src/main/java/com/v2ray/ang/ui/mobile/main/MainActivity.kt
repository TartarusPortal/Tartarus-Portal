package com.v2ray.ang.ui.mobile.main

import android.content.Intent
import android.content.res.Configuration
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
        observeManualFreeGateOutcome()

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
            pendingManualServer = null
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
                val config = TartarusPanelSync.cachedFreeGateConfig()
                val memory = TartarusFreeGateStore.load()
                // Underlying network identity BEFORE the tunnel is
                // up: history/last-success are per-network.
                val networkKey = TartarusFreeGateStore.currentNetworkKey(
                    this@MainActivity,
                )
                val profile = memory.profile
                val where = countryCode?.let { code ->
                    mainViewModel.freeServers.value
                        .firstOrNull { it.countryCode.equals(code, ignoreCase = true) }
                        ?.country ?: code
                } ?: "Auto"
                val profileLabel = when (profile) {
                    TartarusFreeGate.AutoProfile.STABLE -> "stable"
                    TartarusFreeGate.AutoProfile.FAST -> "fastest"
                    TartarusFreeGate.AutoProfile.LOW_PING -> "lowest ping"
                    TartarusFreeGate.AutoProfile.LAST_SUCCESS -> "last success"
                }
                TartarusFreeGateAuto.add(
                    "Selecting server ($where, $profileLabel)...",
                )
                var candidates = TartarusFreeGate.autoCandidates(
                    mainViewModel.freeServers.value,
                    countryCode,
                    mainViewModel.freeServerDevicePing.value,
                    profile,
                    memory,
                    networkKey,
                    config.preferredPorts,
                    config.minHealthScore,
                )
                // Tartarus node: first only when usable (it is in
                // the list only then) and its panel priority says
                // so (<= 10, the default); otherwise it ranks with
                // the feed like any other server.
                val node = candidates.firstOrNull {
                    it.id == TartarusPanelSync.TARTARUS_NODE_ID &&
                        (it.priority ?: 10) <= 10
                }
                if (node != null) {
                    candidates = listOf(node) +
                        candidates.filter { it.id != node.id }
                }
                if (candidates.isEmpty()) {
                    TartarusFreeGateAuto.add("Failed: no available servers — tap Refresh")
                    return@launch
                }
                var attempts = 0
                for (server in candidates) {
                    ensureActive()
                    if (attempts >= config.maxAttempts) break
                    // Dead check: unreachable host = skip, no attempt spent.
                    val alive = TartarusPanelSync.measureFreeServerPing(
                        server, config.effectiveProbeMs,
                    )
                    ensureActive()
                    if (alive == null) {
                        TartarusFreeGateAuto.add("✕ ${server.name} unreachable — skipping")
                        continue
                    }
                    attempts++
                    val attemptStart = System.currentTimeMillis()
                    mainViewModel.selectFreeServer(server.id)
                    val speed = server.speedMbps?.let { " • ${"%.0f".format(it)} Mbps" } ?: ""
                    val health = TartarusFreeGate.healthScore(
                        server,
                        mainViewModel.freeServerDevicePing.value[server.id],
                        memory.historyFor(server.id, networkKey),
                        config.preferredPorts,
                    ).total
                    TartarusFreeGateAuto.add(
                        "Connecting to SoftEther • ${server.name} (${server.country})$speed • health $health"
                    )
                    if (!TartarusSoftEther.connect(this@MainActivity, server)) {
                        TartarusFreeGateAuto.add("✕ ${server.name} could not start — trying next server...")
                        recordFreeGateOutcome(
                            config, server, success = false,
                            result = "fail", latencyMs = null, networkKey,
                        )
                        continue
                    }
                    // Watch the real SoftEther stages for the log box.
                    var connected = false
                    var failed = false
                    val seenStages = mutableSetOf<String>()
                    val deadline = System.currentTimeMillis() +
                        config.effectiveHandshakeMs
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
                                    "SESSION_SETUP" ->
                                        "Auth OK — waiting for DHCP IP offer..."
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
                        TartarusFreeGateAuto.add(
                            if (failed) "✕ ${server.name} failed — trying next server..."
                            else "✕ ${server.name} timed out — trying next server..."
                        )
                        recordFreeGateOutcome(
                            config, server, success = false,
                            result = if (failed) "fail" else "timeout",
                            latencyMs = System.currentTimeMillis() - attemptStart,
                            networkKey,
                        )
                        TartarusSoftEther.disconnect(this@MainActivity)
                        delay(800)
                        continue
                    }
                    if (seenStages.none { it.startsWith("Auth OK") }) {
                        TartarusFreeGateAuto.add(
                            "Auth OK — DHCP IP assigned, establishing tunnel..."
                        )
                    }
                    // Real data both ways, fail-fast: download AND
                    // upload must move bytes inside the panel health
                    // budget, otherwise this server is rejected and
                    // Auto tries the next one.
                    TartarusFreeGateAuto.add("Checking real traffic (download + upload)...")
                    val traffic = TartarusFreeGateStore.checkHealth(
                        config.healthTimeoutMs,
                    )
                    ensureActive()
                    if (traffic.ok) {
                        TartarusFreeGateAuto.add(
                            "Traffic OK • ↓${traffic.downloadBytes / 1024} KB " +
                                "↑${traffic.uploadBytes / 1024} KB • ${traffic.latencyMs} ms",
                        )
                        recordFreeGateOutcome(
                            config, server, success = true,
                            result = "success",
                            latencyMs = System.currentTimeMillis() - attemptStart,
                            networkKey,
                        )
                        TartarusFreeGateAuto.add("Connected • ${server.name} (${server.country})")
                        return@launch
                    }
                    TartarusFreeGateAuto.add(
                        "✕ ${server.name} connected but ${traffic.reason} — trying next server...",
                    )
                    recordFreeGateOutcome(
                        config, server, success = false,
                        result = "fail",
                        latencyMs = System.currentTimeMillis() - attemptStart,
                        networkKey,
                    )
                    TartarusSoftEther.disconnect(this@MainActivity)
                    delay(800)
                }
                TartarusFreeGateAuto.add("Failed: no server passed — try again or pick another country")
            } finally {
                TartarusFreeGateAuto.finish()
                mainViewModel.reloadFreeGateState()
            }
        }
    }

    /**
     * Records one finished FreeGate attempt in on-device memory
     * (global + per-network + recent + last success) and sends the
     * sampled anonymous stats event. Stats run on IO and never
     * block or fail the connection flow.
     */
    private fun recordFreeGateOutcome(
        config: TartarusFreeGate.FreeGatePanelConfig,
        server: TartarusPanelSync.FreeServer,
        success: Boolean,
        result: String,
        latencyMs: Long?,
        networkKey: String?,
    ) {
        TartarusFreeGateStore.recordOutcome(
            server.id, success, latencyMs, networkKey,
        )
        lifecycleScope.launch(Dispatchers.IO) {
            TartarusFreeGateStore.sendStats(config, server, result, latencyMs)
        }
    }

    // Manual FreeGate attempt awaiting its real outcome, so its
    // success/failure lands in the same per-network memory Auto
    // ranks with. Chain attempts never set this (transport +
    // FreeGate success would pollute direct history).
    private var pendingManualServer: TartarusPanelSync.FreeServer? = null
    private var pendingManualNetwork: String? = null
    private var pendingManualStart: Long = 0

    private fun observeManualFreeGateOutcome() {
        lifecycleScope.launch {
            TartarusSoftEther.state.collect { state ->
                val server = pendingManualServer ?: return@collect
                when (state) {
                    is TartarusSoftEther.SoftEtherState.Connected -> {
                        pendingManualServer = null
                        recordFreeGateOutcome(
                            TartarusPanelSync.cachedFreeGateConfig(),
                            server, success = true, result = "success",
                            latencyMs = System.currentTimeMillis() -
                                pendingManualStart,
                            networkKey = pendingManualNetwork,
                        )
                        mainViewModel.reloadFreeGateState()
                    }
                    is TartarusSoftEther.SoftEtherState.Failed -> {
                        pendingManualServer = null
                        recordFreeGateOutcome(
                            TartarusPanelSync.cachedFreeGateConfig(),
                            server, success = false, result = "fail",
                            latencyMs = System.currentTimeMillis() -
                                pendingManualStart,
                            networkKey = pendingManualNetwork,
                        )
                        mainViewModel.reloadFreeGateState()
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun startFreeGateVpn() {
        val server = selectedFreeGateServer() ?: return
        if (pendingChainPort == null) {
            pendingManualServer = server
            pendingManualNetwork =
                TartarusFreeGateStore.currentNetworkKey(this)
            pendingManualStart = System.currentTimeMillis()
            TartarusFreeGateStore.update { it.withRecent(server.id) }
            mainViewModel.reloadFreeGateState()
        }
        // The SoftEther service opens this activity from its
        // notification; without it the module falls back to the
        // reference app's activity class, which does not exist here.
        SoftEtherVpnService.notificationTargetActivity = MainActivity::class.java
        // CHAIN: resuming after the VPN-permission dialog dials the
        // forwarder, not the FreeGate host directly.
        TartarusSoftEther.connect(this, server, chainPort = pendingChainPort)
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
            operator, TartarusMasque.transportOf(transport), lastGood,
            handshakeCountry = TartarusMasque.handshakeCountryOf(country) != null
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
