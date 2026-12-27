package com.v2ray.ang.ui.mobile.main.component

import android.content.Intent
import android.graphics.BitmapFactory
import android.util.Base64
import android.net.Uri
import android.widget.Toast
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.v2ray.ang.AppConfig
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.R
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.handler.TartarusChain
import com.v2ray.ang.handler.TartarusDiagnostics
import com.v2ray.ang.handler.TartarusFreeGate
import com.v2ray.ang.handler.TartarusFreeGateAuto
import com.v2ray.ang.handler.TartarusFreeGate.FreeGateRegion
import com.v2ray.ang.handler.TartarusFoxy
import com.v2ray.ang.handler.TartarusInAppUpdate
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.TartarusMasque
import com.v2ray.ang.handler.TartarusSoftEther
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.handler.TartarusPanelSync
import com.v2ray.ang.ui.mobile.compose.LocalDarkTheme
import com.v2ray.ang.ui.mobile.main.MainAction
import com.v2ray.ang.vm.MainViewModel
import com.v2ray.ang.vm.PanelSyncState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Tartarus Portal (Design 3, the mockup Matin picked): a deep navy header
// with the white wordmark + shield only (the status line moved next to
// the connect button), a clean WHITE body with simple server rows
// (v2rayNG's Config screen style, ping at the far right of each row:
// green up to 230 ms, red above it), a round floating connect button like stock v2rayNG/PattNG
// (a grey-blue circle at the bottom-right, play triangle / stop square
// — NOT a big round button in the middle) with the connection status
// pill beside it, and a standard Android bottom navigation bar.
// Palette follows the app theme (Settings > Dark Mode, via
// LocalDarkTheme): light values are the original Design 3 colors,
// dark values keep the navy header / gold selection / ping colors
// on dark surfaces. Getters are @Composable so every existing call
// site recomposes when the setting flips; all call sites are inside
// composables. TartarusNavy stays the header/pill/chip background in
// both modes; navy used as text/icon color goes through
// TartarusAccent, which lightens in dark mode.
private val TartarusNavy = Color(0xFF1E2A4A)
private val TartarusAccent: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF9DB8E8) else TartarusNavy
private val TartarusSurface: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF14171C) else Color.White
private val TartarusCardBg: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF1D2129) else Color(0xFFF9FAFB)
private val TartarusInk: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFFE8EAED) else Color(0xFF1A1D21)
private val TartarusMuted: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF9AA3B2) else Color(0xFF6B7280)
private val TartarusDivider: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF2E333D) else Color(0xFFE5E7EB)
private val TartarusOrange: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFFE09A3E) else Color(0xFFC77414)
private val TartarusGreen: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF3ECF6E) else Color(0xFF1E9E4A)
private val TartarusFab: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF5B6B85) else Color(0xFF7C8DA6)
private val TartarusSelectedBg: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF3D3418) else Color(0xFFFFF3D6)
private val TartarusSearchBg: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF232833) else Color(0xFFF3F4F6)
private val TartarusSectionBg: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF232833) else Color(0xFFF3F4F6)
private val TartarusAlert: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFFF28B82) else Color(0xFFB3261E)
private val TartarusDotOff = Color(0xFF9AA3B2)

private const val TAB_SERVERS = 0
private const val TAB_FREEGATE = 1
private const val TAB_MASQUE = 2
private const val TAB_FOXY = 3
private const val TAB_CUSTOM = 4
private const val TAB_SETTINGS = 5

/**
 * Tartarus Portal home (Design 3).
 *
 * - Servers: the panel-fetched premium servers (the admin panel is the
 *   source of truth; [MainViewModel.refreshPanelServers] fetches it on
 *   launch). The panel serves each server's exact proxy URI, imported
 *   verbatim — no conversion.
 * - FreeGate: the panel's free VPN Gate servers, grouped by country with
 *   search and region filters. Tapping a row SELECTS it as the SoftEther
 *   connect target; the floating button connects it (see
 *   [TartarusSoftEther]; the native SoftEther protocol, over HTTPS/TLS
 *   on 443, is the FreeGate engine now — OpenVPN stays in the build as
 *   a fallback until SoftEther is verified on Matin's phone).
 * - Masque (TEST): Aether gool, foreign NAT64 exit (see
 *   [TartarusMasque]); gated by the panel show_masque toggle.
 * - Foxy (TEST): Firefox VPN with the user's own account; always
 *   visible in the test build.
 * - Custom Configs: the manually-added servers (the default group, so
 *   servers added by hand before this change stay here), with the stock
 *   add/import flow.
 * - Settings: every PattNG settings screen, reused as-is.
 *
 * Connect (stock PattNG model): the small floating button always acts on
 * the globally selected server — the Xray server on the Servers/Custom
 * tabs, the FreeGate server on the FreeGate tab — and stops whichever
 * engine is running. Only one engine runs at a time (MainActivity stops
 * Xray before SoftEther starts, and SoftEther before Xray starts).
 * Tapping a server row SELECTS it (highlighted, becomes the connect
 * target); the pencil icon opens the stock profile editor; the share
 * icon copies the server link. The status pill next to the connect
 * button shows the live state: Xray status + selected server + ping,
 * or the SoftEther state while FreeGate is the active engine. Tapping
 * the pill checks the connection (pings the selected server). Each
 * Xray tab also has a Test action that runs the stock delay test and
 * shows the latency in ms (green up to 230 ms, red above it, at the
 * far right of each row). The FreeGate tab has its own Test action
 * that measures every free server's ping FROM THIS DEVICE (a TCP
 * connect to each server's own endpoint) — the panel's ping comes from
 * VPN Gate's feed and says nothing about latency from Matin's phone.
 *
 * This screen only reads [MainViewModel] state and dispatches the same
 * [MainAction]s the stock main screen uses; the VPN/core path is
 * untouched. The stock [MainScreen] is kept intact (hidden, not deleted)
 * and still backs the TV launcher through [TvMainActivity].
 */
/** Compact density for the four tall tabs (Matin, 2026-12-24): Aether,
 * FreeGate, Foxy and Settings were much larger than Servers/Custom and
 * scrolled on his phone. Scaling only these tab bodies keeps every
 * control on one phone screen; header, status row, FAB, bottom nav,
 * Servers and Custom keep their current size. */
@Composable
private fun TartarusCompactTab(scale: Float, content: @Composable () -> Unit) {
    val baseDensity = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(
            density = baseDensity.density * scale,
            fontScale = baseDensity.fontScale
        )
    ) { content() }
}

@Composable
fun TartarusHomeScreen(
    mainViewModel: MainViewModel,
    onAction: (MainAction) -> Unit,
    onNavigate: (MainDestination) -> Unit,
) {
    val uiState by mainViewModel.uiState.collectAsStateWithLifecycle()
    val panelStateFlow = remember {
        mainViewModel.serverGroupState(TartarusPanelSync.PANEL_GROUP_ID)
    }
    val panelState by panelStateFlow.collectAsStateWithLifecycle()
    val customStateFlow = remember {
        mainViewModel.serverGroupState(AppConfig.DEFAULT_SUBSCRIPTION_ID)
    }
    val customState by customStateFlow.collectAsStateWithLifecycle()
    val freeServers by mainViewModel.freeServers.collectAsStateWithLifecycle()
    val freeServerDevicePing by mainViewModel.freeServerDevicePing.collectAsStateWithLifecycle()
    val freeGateMemory by mainViewModel.freeGateMemory.collectAsStateWithLifecycle()
    val freeGateConfig by mainViewModel.freeGateConfig.collectAsStateWithLifecycle()
    val panelSyncState by mainViewModel.panelSyncState.collectAsStateWithLifecycle()
    val panelStatus by mainViewModel.panelStatus.collectAsStateWithLifecycle()
    val softEtherState by mainViewModel.softEtherState.collectAsStateWithLifecycle()
    val selectedFreeServerId by mainViewModel.selectedFreeServerId.collectAsStateWithLifecycle()
    val displayText = mainViewModel.formatStatus(uiState.status)
    // 2026-12-17 (Matin): free engines first — Aether/Masque is the
    // landing tab, Servers/Premium sits after Foxy so free users are
    // pushed to Aether/FreeGate/Foxy before the paid servers.
    var selectedTab by rememberSaveable { mutableIntStateOf(TAB_MASQUE) }
    // Masque country/transport live here, not in the tab, so the
    // round FAB connects with the same choice as the tab button
    // (2026-12-13: FAB sent Auto, exit always NL).
    var masqueCountry by rememberSaveable { mutableStateOf<String?>(null) }
    var masqueTransport by rememberSaveable {
        mutableStateOf(TartarusMasque.Transport.AUTO.name)
    }
    // FreeGate inner tabs: Auto Connection (fastest-by-speed) /
    // Manual Connection (the exact previous list). Lifted here so
    // the round FAB acts on the visible inner tab, like Masque.
    var freeGateAutoMode by rememberSaveable { mutableStateOf(true) }
    var freeGateAutoCountry by rememberSaveable { mutableStateOf<String?>(null) }

    // Panel tab visibility: when the panel hides the tab the user is
    // on, fall back along the free-first order (Masque, then FreeGate,
    // then Servers which is always visible).
    val showFreeGateTab = panelStatus.appConfig.showFreeGate
    val showMasqueTab = panelStatus.appConfig.showMasque
    LaunchedEffect(showFreeGateTab, showMasqueTab) {
        if ((selectedTab == TAB_FREEGATE && !showFreeGateTab) ||
            (selectedTab == TAB_MASQUE && !showMasqueTab)
        ) {
            selectedTab = when {
                showMasqueTab -> TAB_MASQUE
                showFreeGateTab -> TAB_FREEGATE
                else -> TAB_SERVERS
            }
        }
    }

    val isSoftEtherActive = softEtherState is TartarusSoftEther.SoftEtherState.Connecting ||
        softEtherState is TartarusSoftEther.SoftEtherState.Connected
    val isAnyRunning = uiState.isRunning || isSoftEtherActive

    // Status pill text (shown next to the connect button, not in the
    // header): the SoftEther state while FreeGate is the active engine,
    // otherwise the Xray status + selected server + ping.
    val selectedRow = (panelState.rows + customState.rows)
        .firstOrNull { it.guid == uiState.selectedGuid }
    val statusText = when (val se = softEtherState) {
        is TartarusSoftEther.SoftEtherState.Connecting ->
            // Show the live SoftEther stage (TLS_HANDSHAKE /
            // PROTOCOL_HANDSHAKE / AUTHENTICATING / SESSION_SETUP / …)
            // after the server name: when a connect sticks, the stage
            // says where it is stuck instead of a bare "Connecting…".
            // The initial "CONNECTING" detail is the same word, so it
            // is not repeated.
            stringResource(R.string.tartarus_softether_connecting, se.serverName) +
                if (se.detail != "CONNECTING") {
                    " · ${TartarusSoftEther.stageLabel(se.detail)}"
                } else ""
        is TartarusSoftEther.SoftEtherState.Connected ->
            stringResource(R.string.tartarus_softether_connected, se.serverName)
        is TartarusSoftEther.SoftEtherState.Failed ->
            // The failure reason (error:<stage>, timeout:<stage>,
            // start-failed, …) is the diagnostic Matin reports.
            stringResource(R.string.tartarus_softether_failed) +
                " · ${TartarusSoftEther.failureLabel(se.detail)}"
        else -> {
            val ping = selectedRow?.testDelayMillis?.takeIf { it > 0 }?.let {
                stringResource(R.string.server_test_delay_value, it)
            }
            listOfNotNull(displayText, selectedRow?.remarks, ping).joinToString(" • ")
        }
    }

    // When the VPN connects and the last panel refresh failed, retry the
    // fetch: tartarus.cv is usually reachable direct, but a filtered
    // line may only reach it once the VPN is up. Keyed
    // only on isAnyRunning, so a failed retry does not loop — it runs
    // once per connect, and the user can still tap Refresh by hand.
    LaunchedEffect(isAnyRunning) {
        if (isAnyRunning && panelSyncState == PanelSyncState.Failed) {
            mainViewModel.refreshPanelServers()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TartarusSurface)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Navy header: shield + wordmark only (the status line moved
        // next to the connect button, so the header stays clean and
        // the title is never clipped by the status bar).
        TartarusNavyHeader(onlineUsers = panelStatus.onlineUsers)

        // Panel announcement + update banners under the header.
        TartarusPanelBanners(appConfig = panelStatus.appConfig)

        // Tartarus Portal test (2026-12-24): scale every tab BODY to the
        // phone width around the 390dp design width, so narrow and wide
        // Android phones keep the same proportions. Header, banners and
        // bottom navigation stay outside this provider and do not change.
        val baseDensity = LocalDensity.current
        val screenWidthDp = LocalConfiguration.current.screenWidthDp
        val bodyScale = (screenWidthDp / 390f).coerceIn(0.82f, 1.12f)
        // Tab content fills the space above the bottom navigation; the
        // floating connect button sits at its bottom-right corner.
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
        CompositionLocalProvider(
            LocalDensity provides Density(
                density = baseDensity.density * bodyScale,
                fontScale = baseDensity.fontScale
            )
        ) {
        Box(modifier = Modifier.fillMaxSize()) {
          // The global status pill/FAB float over a transparent area:
          // tab content continues underneath them with no white reserved
          // strip. Scrollable tabs keep bottom content padding so their
          // last card/credit can still scroll clear of the controls.
          Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Transparent)
          ) {
            when (selectedTab) {
                TAB_FREEGATE -> TartarusCompactTab(0.82f) { TartarusFreeGateTab(
                    freeServers = freeServers,
                    selectedId = selectedFreeServerId,
                    panelSyncState = panelSyncState,
                    devicePing = freeServerDevicePing,
                    softEtherState = softEtherState,
                    autoMode = freeGateAutoMode,
                    autoCountry = freeGateAutoCountry,
                    onAutoModeChange = { freeGateAutoMode = it },
                    onAutoCountryChange = { freeGateAutoCountry = it },
                    onAutoConnect = {
                        onAction(MainAction.ToggleFreeGateAuto(freeGateAutoCountry))
                    },
                    memory = freeGateMemory,
                    panelConfig = freeGateConfig,
                    onProfileChange = { mainViewModel.setFreeGateAutoProfile(it) },
                    onToggleFavorite = { mainViewModel.toggleFreeGateFavorite(it) },
                    onSelect = { id -> mainViewModel.selectFreeServer(id) },
                    onRefresh = { mainViewModel.refreshPanelServers() },
                    onTest = { mainViewModel.testAllFreeServers() }
                ) }
                TAB_MASQUE -> TartarusCompactTab(0.80f) { TartarusMasqueTab(
                    onAction = onAction,
                    country = masqueCountry,
                    transport = masqueTransport,
                    masqueRunning = uiState.isRunning &&
                        uiState.selectedGuid == TartarusMasque.PROFILE_GUID,
                    onCountryChange = { masqueCountry = it },
                    onTransportChange = { masqueTransport = it }
                ) }
                TAB_FOXY -> TartarusCompactTab(0.80f) { TartarusFoxyTab(
                    onAction = onAction,
                    xrayRunning = uiState.isRunning,
                    selectedGuid = uiState.selectedGuid
                ) }
                TAB_CUSTOM -> TartarusCustomTab(
                    rows = customState.rows,
                    selectedGuid = uiState.selectedGuid,
                    onAction = onAction,
                    onTest = {
                        mainViewModel.testAllRealPing(
                            groupId = AppConfig.DEFAULT_SUBSCRIPTION_ID
                        )
                    }
                )
                TAB_SETTINGS -> TartarusCompactTab(0.78f) { TartarusSettingsTab(onNavigate = onNavigate) }
                else -> TartarusServersTab(
                    rows = panelState.rows,
                    selectedGuid = uiState.selectedGuid,
                    panelSyncState = panelSyncState,
                    licenseStatus = panelStatus.license,
                    serverCategories = panelStatus.serverCategories,
                    starredServers = panelStatus.starredServers,
                    supportUrl = panelStatus.appConfig.support_url.ifBlank { panelStatus.appConfig.telegram_channel },
                    onAction = onAction,
                    onTest = {
                        mainViewModel.testAllRealPing(
                            groupId = TartarusPanelSync.PANEL_GROUP_ID
                        )
                    },
                    onRefresh = { mainViewModel.refreshPanelServers() },
                    onActivateLicense = { code -> mainViewModel.activateLicense(code) },
                    onRemoveLicense = { mainViewModel.removeLicense() }
                )
            }
          }

            // Bottom row: the status pill (connection state + server +
            // ping, Matin's call — it lives here, next to the connect
            // button, so the ping is visible and never truncated away
            // in the header) and the small floating connect button,
            // like stock v2rayNG: a rounded square at the bottom-right,
            // above the bottom navigation. It always acts on the
            // globally selected server — stopping whichever engine is
            // running first.
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TartarusStatusPill(
                    statusText = statusText,
                    isRunning = isAnyRunning,
                    onClick = {
                        // "Tap to check connection": ping the selected
                        // server. FreeGate servers get the device TCP
                        // ping; Xray servers get the stock delay test.
                        if (selectedTab == TAB_FREEGATE) {
                            selectedFreeServerId?.let { mainViewModel.testFreeServerPing(it) }
                        } else {
                            onAction(MainAction.TestCurrentServer)
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                TartarusFab(
                    isRunning = isAnyRunning,
                    onClick = {
                        when {
                            isSoftEtherActive -> onAction(MainAction.ToggleFreeGate)
                            uiState.isRunning -> onAction(MainAction.ToggleService)
                            selectedTab == TAB_FREEGATE && freeGateAutoMode ->
                                onAction(MainAction.ToggleFreeGateAuto(freeGateAutoCountry))
                            selectedTab == TAB_FREEGATE -> onAction(MainAction.ToggleFreeGate)
                            selectedTab == TAB_MASQUE -> onAction(MainAction.ToggleMasque(masqueCountry, masqueTransport))
                            selectedTab == TAB_FOXY -> onAction(MainAction.ToggleFoxy)
                            else -> onAction(MainAction.ToggleService)
                        }
                    }
                )
            }
        }
        }
        }

        // Android bottom navigation: Masque (Aether) / FreeGate / Foxy /
        // Servers / Custom / Settings. Switching to Servers/Custom also points
        // the selected group at that tab's servers (the Test action
        // tests the selected group's servers).
        TartarusBottomNav(
            selectedTab = selectedTab,
            showFreeGateTab = showFreeGateTab,
            showMasqueTab = showMasqueTab,
            onSelect = { tab ->
                selectedTab = tab
                when (tab) {
                    TAB_SERVERS -> onAction(MainAction.SelectGroup(TartarusPanelSync.PANEL_GROUP_ID))
                    TAB_CUSTOM -> onAction(MainAction.SelectGroup(AppConfig.DEFAULT_SUBSCRIPTION_ID))
                }
            }
        )
    }
}

/** The navy header: a white shield, the wordmark, and the credit line
 * under it. The status line used to live here; it moved next to the
 * connect button ([TartarusStatusPill]) so the header stays clean and
 * the title is never clipped by the status bar (see
 * `statusBarsPadding` above). The credit line is Matin's promise to
 * Patterniha, the PattNG creator: Tartarus Portal is never published
 * without citing its source, so the credit sits always-visible under
 * the title on every tab. */
@Composable
private fun TartarusNavyHeader(
    onlineUsers: Int = 0,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(TartarusNavy)
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(R.drawable.tartarus_logo_lava),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .size(46.dp)
                .offset(y = 5.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.app_name).uppercase(Locale.ROOT),
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp,
                maxLines = 1
            )
            Text(
                text = stringResource(R.string.tartarus_based_on),
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 11.sp,
                maxLines = 1
            )
        }
        // Online-users count from the panel heartbeat, small at the
        // header's far side; hidden until the first count arrives.
        if (onlineUsers > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(TartarusGreen)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.tartarus_online_users, onlineUsers),
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * True when [text] reads right-to-left: Arabic-script letters (Persian,
 * Arabic, Hebrew) at least match Latin letters. Panel text mixes scripts
 * freely — a Persian announcement carrying "Aether", "1.0.15", an emoji
 * and "@handle" — and under the app's LTR layout direction the bidi
 * algorithm orders those runs jumbled against how Matin wrote them in
 * the panel. A mostly-Latin name with one Persian word ("Muse Ai -
 * موقت") stays LTR, as written.
 */
internal fun tartarusTextIsRtl(text: String): Boolean {
    var rtl = 0
    var ltr = 0
    for (ch in text) {
        when {
            ch in '\u0590'..'\u08FF' || ch in '\uFB1D'..'\uFDFF' ||
                ch in '\uFE70'..'\uFEFF' -> rtl++
            ch.isLetter() -> ltr++
        }
    }
    return rtl > 0 && rtl >= ltr
}

/**
 * Text whose layout direction follows its own script (see
 * [tartarusTextIsRtl]): RTL text renders right-aligned from the start
 * edge with its embedded Latin/number/@handle runs in written order;
 * LTR text is the plain [Text] it always was. Line breaks in the text
 * are preserved either way.
 */
@Composable
private fun TartarusBidiText(
    text: String,
    color: Color,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip
) {
    if (tartarusTextIsRtl(text)) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Text(
                text = text,
                color = color,
                fontSize = fontSize,
                fontWeight = fontWeight,
                maxLines = maxLines,
                overflow = overflow,
                textAlign = TextAlign.Start,
                modifier = modifier
            )
        }
    } else {
        Text(
            text = text,
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight,
            maxLines = maxLines,
            overflow = overflow,
            modifier = modifier
        )
    }
}

/**
 * Panel banners under the header: the announcement Matin set in the
 * panel (plain text), and an update prompt when the panel's
 * latest_version is newer than this build — tapping it opens the
 * panel's update_url. Both hide themselves when unset.
 */
@Composable
private fun TartarusPanelBanners(appConfig: TartarusPanelSync.TartarusAppConfig) {
    val context = LocalContext.current
    // Announcement shows mandatorily once after each update (keyed by
    // app version + announcement content); tap or swipe/slide up
    // dismisses it with a slide-up animation and it stays dismissed
    // until a new announcement or a new app version arrives.
    val announcementKey = BuildConfig.VERSION_NAME + "|" +
        appConfig.announcement.hashCode().toString()
    var announcementDismissed by remember(announcementKey) {
        mutableStateOf(
            MmkvManager.decodeSettingsString(
                "pref_tartarus_announcement_dismissed"
            ) == announcementKey
        )
    }
    var announcementDragY by remember(announcementKey) { mutableStateOf(0f) }
    AnimatedVisibility(
        visible = appConfig.announcement.isNotBlank() && !announcementDismissed,
        enter = slideInVertically { -it } + expandVertically(),
        exit = slideOutVertically { -it } + shrinkVertically()
    ) {
        TartarusBidiText(
            text = appConfig.announcement,
            color = TartarusInk,
            fontSize = 13.sp,
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(0, announcementDragY.toInt()) }
                .background(TartarusSelectedBg)
                .pointerInput(announcementKey) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            if (announcementDragY < -40f) {
                                MmkvManager.encodeSettings(
                                    "pref_tartarus_announcement_dismissed",
                                    announcementKey
                                )
                                announcementDismissed = true
                            }
                            announcementDragY = 0f
                        },
                        onDragCancel = { announcementDragY = 0f }
                    ) { _, dragAmount ->
                        announcementDragY =
                            (announcementDragY + dragAmount).coerceAtMost(0f)
                    }
                }
                .clickable {
                    MmkvManager.encodeSettings(
                        "pref_tartarus_announcement_dismissed",
                        announcementKey
                    )
                    announcementDismissed = true
                }
                .padding(horizontal = 20.dp, vertical = 10.dp)
        )
    }
    // In-app update (panel-controlled mode: off / optional / forced).
    // Optional shows the sheet once per new version (Later dismisses,
    // the banner below reopens it); forced cannot be dismissed.
    val updateForced = TartarusInAppUpdate.isForced(appConfig)
    val updateAvailable = TartarusInAppUpdate.shouldShow(
        appConfig,
        BuildConfig.VERSION_NAME
    ) && (appConfig.update_apk_url.isNotBlank() ||
        appConfig.update_url.isNotBlank())
    var showUpdateSheet by remember(
        appConfig.latest_version,
        appConfig.updateMode
    ) {
        mutableStateOf(
            updateAvailable && (updateForced ||
                MmkvManager.decodeSettingsString(
                    "pref_tartarus_update_dismissed"
                ) != appConfig.latest_version)
        )
    }
    if (updateAvailable) {
        Text(
            text = stringResource(
                R.string.tartarus_update_available,
                appConfig.latest_version
            ),
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .fillMaxWidth()
                .background(TartarusOrange)
                .clickable { showUpdateSheet = true }
                .padding(horizontal = 20.dp, vertical = 10.dp)
        )
    }
    if (updateAvailable && showUpdateSheet) {
        TartarusUpdateSheet(
            appConfig = appConfig,
            forced = updateForced,
            onDismiss = {
                MmkvManager.encodeSettings(
                    "pref_tartarus_update_dismissed",
                    appConfig.latest_version
                )
                showUpdateSheet = false
            }
        )
    }
}

/**
 * In-app update sheet: version + changelog from the panel, download
 * with progress inside the app, then the Android installer. Forced
 * mode (panel) removes Later and blocks dismissal. Without a direct
 * APK link it falls back to opening the panel update_url.
 */
@Composable
private fun TartarusUpdateSheet(
    appConfig: TartarusPanelSync.TartarusAppConfig,
    forced: Boolean,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember(appConfig.latest_version) {
        mutableStateOf<TartarusInAppUpdate.State>(
            TartarusInAppUpdate.State.Available
        )
    }
    var downloadedApk by remember(appConfig.latest_version) {
        mutableStateOf<java.io.File?>(null)
    }
    Dialog(
        onDismissRequest = { if (!forced) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !forced,
            dismissOnClickOutside = !forced,
            usePlatformDefaultWidth = false
        )
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.BottomCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    .background(TartarusSurface)
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 20.dp)
            ) {
                Text(
                    text = stringResource(
                        if (forced) {
                            R.string.tartarus_update_forced_title
                        } else {
                            R.string.tartarus_update_title
                        },
                        appConfig.latest_version
                    ),
                    color = TartarusInk,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        R.string.tartarus_update_current,
                        BuildConfig.VERSION_NAME
                    ),
                    color = TartarusMuted,
                    fontSize = 13.sp
                )
                if (appConfig.update_changelog.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    TartarusBidiText(
                        text = appConfig.update_changelog,
                        color = TartarusInk,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .verticalScroll(rememberScrollState())
                    )
                }
                Spacer(Modifier.height(16.dp))
                when (val current = state) {
                    is TartarusInAppUpdate.State.Downloading -> {
                        if (current.percent >= 0) {
                            LinearProgressIndicator(
                                progress = { current.percent / 100f },
                                color = TartarusOrange,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = stringResource(
                                    R.string.tartarus_update_downloading,
                                    current.percent
                                ),
                                color = TartarusMuted,
                                fontSize = 13.sp
                            )
                        } else {
                            LinearProgressIndicator(
                                color = TartarusOrange,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        TextButton(onClick = {
                            TartarusInAppUpdate.cancelDownload()
                            state = TartarusInAppUpdate.State.Available
                        }) {
                            Text(
                                text = stringResource(
                                    R.string.tartarus_update_cancel
                                ),
                                color = TartarusMuted
                            )
                        }
                    }
                    TartarusInAppUpdate.State.ReadyToInstall -> {
                        Text(
                            text = stringResource(
                                R.string.tartarus_update_ready
                            ),
                            color = TartarusInk,
                            fontSize = 14.sp
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                val apk = downloadedApk
                                if (apk != null) {
                                    if (TartarusInAppUpdate.canInstall(context)) {
                                        TartarusInAppUpdate.installApk(context, apk)
                                    } else {
                                        TartarusInAppUpdate
                                            .openInstallPermissionSettings(context)
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = TartarusNavy
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.tartarus_update_install
                                ),
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    else -> {
                        if (current == TartarusInAppUpdate.State.Failed) {
                            Text(
                                text = stringResource(
                                    R.string.tartarus_update_failed
                                ),
                                color = TartarusAlert,
                                fontSize = 14.sp
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                        Button(
                            onClick = {
                                if (appConfig.update_apk_url.isBlank()) {
                                    runCatching {
                                        context.startActivity(
                                            Intent(
                                                Intent.ACTION_VIEW,
                                                Uri.parse(appConfig.update_url)
                                            )
                                        )
                                    }
                                } else {
                                    state = TartarusInAppUpdate.State
                                        .Downloading(0)
                                    scope.launch {
                                        val apk = TartarusInAppUpdate
                                            .downloadApk(
                                                context,
                                                appConfig.update_apk_url
                                            ) { percent ->
                                                state = TartarusInAppUpdate
                                                    .State.Downloading(percent)
                                            }
                                        if (apk != null) {
                                            downloadedApk = apk
                                            state = TartarusInAppUpdate.State
                                                .ReadyToInstall
                                        } else if (
                                            state is TartarusInAppUpdate.State
                                                .Downloading
                                        ) {
                                            state = TartarusInAppUpdate.State
                                                .Failed
                                        }
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = TartarusNavy
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(
                                    if (current ==
                                        TartarusInAppUpdate.State.Failed
                                    ) {
                                        R.string.tartarus_update_retry
                                    } else {
                                        R.string.tartarus_update_download
                                    }
                                ),
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (!forced) {
                            TextButton(
                                onClick = onDismiss,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.tartarus_update_later
                                    ),
                                    color = TartarusMuted
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The connection status next to the connect button (Matin's call): a
 * dark pill with the live state — dot + status + server + ping — so
 * the ping is visible and never truncated away in the header. Tapping
 * it checks the connection: it runs the ping test on the selected
 * server (the stock delay test for Xray servers, the device TCP ping
 * for a FreeGate server).
 */
@Composable
private fun TartarusStatusPill(
    statusText: String,
    isRunning: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(TartarusNavy)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(if (isRunning) TartarusGreen else TartarusDotOff)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = statusText,
            color = Color.White.copy(alpha = 0.9f),
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * The floating connect button: round, like stock v2rayNG (and the
 * reference fork Matin showed) — a grey-blue circle with a white play
 * triangle when disconnected and the stop square when connected.
 */
@Composable
private fun TartarusFab(
    isRunning: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    FloatingActionButton(
        onClick = onClick,
        modifier = modifier.size(64.dp),
        shape = CircleShape,
        containerColor = TartarusFab,
        contentColor = Color.White,
        elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 6.dp)
    ) {
        Icon(
            painter = painterResource(
                if (isRunning) R.drawable.ic_stop_24dp else R.drawable.ic_play_24dp
            ),
            contentDescription = stringResource(
                if (isRunning) R.string.acc_stop else R.string.acc_start
            ),
            tint = Color.White,
            modifier = Modifier.size(28.dp)
        )
    }
}

/** The Android bottom navigation bar with the five Tartarus tabs. */
@Composable
private fun TartarusBottomNav(
    selectedTab: Int,
    onSelect: (Int) -> Unit,
    showFreeGateTab: Boolean = true,
    showMasqueTab: Boolean = true,
    modifier: Modifier = Modifier
) {
    // Plain Row bottom nav (not Material3 NavigationBar): NavigationBarItem
    // does not resolve against this project's Material3 setup, so the five
    // tabs are plain weighted items with the same look.
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(TartarusSurface),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        if (showMasqueTab) {
            TartarusNavItem(
                tab = TAB_MASQUE,
                labelRes = R.string.tartarus_tab_masque,
                iconRes = R.drawable.ic_lock_24dp,
                selectedTab = selectedTab,
                onSelect = onSelect
            )
        }
        if (showFreeGateTab) {
            TartarusNavItem(
                tab = TAB_FREEGATE,
                labelRes = R.string.tartarus_tab_freegate,
                iconRes = R.drawable.ic_privacy_24dp,
                selectedTab = selectedTab,
                onSelect = onSelect
            )
        }
        // TEST build: Foxy stays visible regardless of panel toggles.
        TartarusNavItem(
            tab = TAB_FOXY,
            labelRes = R.string.tartarus_tab_foxy,
            iconRes = R.drawable.ic_privacy_24dp,
            selectedTab = selectedTab,
            onSelect = onSelect
        )
        TartarusNavItem(
            tab = TAB_SERVERS,
            labelRes = R.string.tartarus_tab_servers,
            iconRes = R.drawable.ic_subscriptions_24dp,
            selectedTab = selectedTab,
            onSelect = onSelect
        )
        TartarusNavItem(
            tab = TAB_CUSTOM,
            labelRes = R.string.tartarus_tab_custom,
            iconRes = R.drawable.ic_edit_24dp,
            selectedTab = selectedTab,
            onSelect = onSelect
        )
        TartarusNavItem(
            tab = TAB_SETTINGS,
            labelRes = R.string.title_settings,
            iconRes = R.drawable.ic_settings_24dp,
            selectedTab = selectedTab,
            onSelect = onSelect
        )
    }
}

@Composable
private fun RowScope.TartarusNavItem(
    tab: Int,
    labelRes: Int,
    iconRes: Int,
    selectedTab: Int,
    onSelect: (Int) -> Unit
) {
    val selected = selectedTab == tab
    val color = if (selected) TartarusAccent else TartarusMuted
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .weight(1f)
            .clickable { onSelect(tab) }
            .padding(vertical = 8.dp)
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = color
        )
        Text(
            text = stringResource(labelRes),
            fontSize = 12.sp,
            color = color
        )
    }
}

/**
 * Servers tab: the panel (premium) server list in white rows. Tapping a
 * row SELECTS that server (the connect target) — nothing more: premium
 * servers are private, so their address and protocol are never shown
 * and there is no edit or share button (sharing would leak the
 * config). Test runs the stock delay test on this tab's servers and
 * shows the latency in ms on each row.
 */
@Composable
private fun TartarusServersTab(
    rows: List<ServerRowUiModel>,
    selectedGuid: String?,
    panelSyncState: PanelSyncState,
    licenseStatus: TartarusPanelSync.LicenseStatus,
    serverCategories: Map<String, String>,
    starredServers: Set<String>,
    supportUrl: String,
    onAction: (MainAction) -> Unit,
    onTest: () -> Unit,
    onRefresh: () -> Unit,
    onActivateLicense: (String) -> Unit,
    onRemoveLicense: () -> Unit
) {
    var showLicense by rememberSaveable { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 13.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.tartarus_tab_servers),
                color = TartarusInk,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            // Small Royal Hellfire license button (Matin, 2026-12-18):
            // servers stay visible; tap opens activation sheet/dialog.
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF2A1450))
                    .border(1.dp, Color(0xFFF59E0B), RoundedCornerShape(50))
                    .clickable { showLicense = true }
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Canvas(modifier = Modifier.size(13.dp)) {
                    val w = size.width; val h = size.height
                    // Portal shield: gold shield outline + orange portal ring.
                    drawLine(Color(0xFFFBBF24), Offset(w*0.5f, h*0.05f), Offset(w*0.9f, h*0.2f), strokeWidth = 2f)
                    drawLine(Color(0xFFFBBF24), Offset(w*0.9f, h*0.2f), Offset(w*0.9f, h*0.55f), strokeWidth = 2f)
                    drawLine(Color(0xFFFBBF24), Offset(w*0.9f, h*0.55f), Offset(w*0.5f, h*0.95f), strokeWidth = 2f)
                    drawLine(Color(0xFFFBBF24), Offset(w*0.5f, h*0.95f), Offset(w*0.1f, h*0.55f), strokeWidth = 2f)
                    drawLine(Color(0xFFFBBF24), Offset(w*0.1f, h*0.55f), Offset(w*0.1f, h*0.2f), strokeWidth = 2f)
                    drawLine(Color(0xFFFBBF24), Offset(w*0.1f, h*0.2f), Offset(w*0.5f, h*0.05f), strokeWidth = 2f)
                    drawCircle(Color(0xFFFF6B35), radius = w*0.22f, center = center, style = Stroke(width = 2.5f))
                    drawCircle(Color(0xFFEF4444), radius = w*0.08f, center = center)
                }
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = stringResource(R.string.tartarus_license_button),
                    color = Color(0xFFFFE9C7),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.width(11.dp))
            Text(
                text = stringResource(R.string.tartarus_test),
                color = TartarusAccent,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clickable(onClick = onTest)
                    .padding(end = 13.dp)
            )
            if (panelSyncState == PanelSyncState.Refreshing) {
                Text(
                    text = stringResource(R.string.tartarus_panel_refreshing),
                    color = TartarusMuted,
                    fontSize = 10.sp
                )
            } else {
                Text(
                    text = stringResource(R.string.tartarus_refresh),
                    color = TartarusAccent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(onClick = onRefresh).padding(top = 3.dp, bottom = 3.dp)
                )
            }
        }
        if (panelSyncState == PanelSyncState.Failed) {
            Text(
                text = stringResource(R.string.tartarus_panel_refresh_failed),
                color = TartarusAlert,
                fontSize = 10.sp,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp)
            )
        }

        if (showLicense) {
            Dialog(onDismissRequest = { showLicense = false }) {
                TartarusLicenseCard(
                    licenseStatus = licenseStatus,
                    supportUrl = supportUrl,
                    onActivateLicense = onActivateLicense,
                    onRemoveLicense = onRemoveLicense
                )
            }
        }

        if (rows.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.tartarus_no_servers),
                    color = TartarusMuted,
                    fontSize = 12.sp
                )
            }
        } else {
            // Design E (Matin, 2026-12-17): all servers visible in
            // one scroll, grouped by subscription/category inside
            // this page, color band per group, 2-column cards with
            // full (untruncated) names. Premium privacy unchanged.
            val categoryOrder = serverCategories.values.distinct()
            val grouped = rows.groupBy { serverCategories[it.remarks] ?: "Tartarus Portal" }
                .entries.sortedBy { (category, _) ->
                    categoryOrder.indexOf(category).let { if (it < 0) Int.MAX_VALUE else it }
                }
            val bandColors = listOf(
                Color(0xFF2563EB), Color(0xFF06AED5), Color(0xFFF59E0B),
                Color(0xFFEF4444), Color(0xFF8B5CF6), Color(0xFF10B981)
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(
                    start = 10.dp, end = 10.dp, top = 3.dp, bottom = 96.dp
                ),
                verticalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                grouped.forEachIndexed { index, (category, groupRows) ->
                    val band = bandColors[index % bandColors.size]
                    item(key = "cat:$category") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(4.dp).height(18.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(band)
                            )
                            TartarusBidiText(
                                text = category,
                                color = TartarusInk,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f).padding(start = 6.dp)
                            )
                            Text(
                                text = groupRows.size.toString(),
                                color = band,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    items(groupRows.chunked(2), key = { chunk -> chunk.first().guid }) { chunk ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            chunk.forEach { row ->
                                Box(modifier = Modifier.weight(1f)) {
                                    TartarusServerCardE(
                                        row = row,
                                        isSelected = row.guid == selectedGuid,
                                        isStarred = row.remarks in starredServers,
                                        onSelect = { guid -> onAction(MainAction.SelectServer(guid)) }
                                    )
                                }
                            }
                            if (chunk.size == 1) Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

/**
 * The Premium tab's license card. Invalid/no code: explains that only
 * the free servers are visible and offers a code field + Activate
 * (saving the code refreshes from the panel, whose verdict then shows
 * here). Valid: shows the license label/expiry and a remove action.
 */
@Composable
private fun TartarusLicenseCard(
    licenseStatus: TartarusPanelSync.LicenseStatus,
    supportUrl: String,
    onActivateLicense: (String) -> Unit,
    onRemoveLicense: () -> Unit
) {
    var code by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(TartarusCardBg)
            .border(1.dp, TartarusDivider, RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        if (licenseStatus.valid) {
            val label = licenseStatus.label?.takeIf { it.isNotBlank() }
            Text(
                text = if (label != null) {
                    stringResource(R.string.tartarus_license_active_named, label)
                } else {
                    stringResource(R.string.tartarus_license_active)
                },
                color = TartarusGreen,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            licenseStatus.expiresAt?.let { expiresAt ->
                val date = remember(expiresAt) {
                    SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(expiresAt))
                }
                Text(
                    text = stringResource(R.string.tartarus_license_expires, date),
                    color = TartarusMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            Text(
                text = stringResource(R.string.tartarus_license_remove),
                color = TartarusAlert,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clickable(onClick = onRemoveLicense)
                    .padding(top = 8.dp)
            )
        } else {
            Text(
                text = stringResource(R.string.tartarus_license_locked_title),
                color = TartarusInk,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(R.string.tartarus_license_locked_hint),
                color = TartarusMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp)
            )
            if (licenseStatus.reason == "device_mismatch") {
                Text(
                    text = stringResource(R.string.tartarus_license_device_mismatch),
                    color = TartarusAlert,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    value = code,
                    onValueChange = { code = it },
                    placeholder = {
                        Text(text = stringResource(R.string.tartarus_license_code_hint))
                    },
                    singleLine = true,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = TartarusSearchBg,
                        unfocusedContainerColor = TartarusSearchBg,
                        disabledContainerColor = TartarusSearchBg,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        cursorColor = TartarusAccent
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.tartarus_license_activate),
                    color = if (code.isBlank()) TartarusMuted else TartarusAccent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clickable(enabled = code.isNotBlank()) {
                            onActivateLicense(code)
                        }
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                )
            }
        }
        if (supportUrl.isNotBlank()) {
            Text(
                text = stringResource(R.string.tartarus_license_buy),
                color = TartarusAccent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clickable {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(supportUrl))
                            )
                        }
                    }
                    .padding(top = 10.dp)
            )
        }
    }
}


/**
 * FreeGate inner tabs (Matin): Auto Connection / Manual Connection.
 * Manual is the exact previous FreeGate page, unchanged. Auto picks
 * the fastest server by SPEED (never ping), skips dead/-1 servers,
 * tries Japan public-vpn-* relays first, retries the next server on
 * failure, and shows a live connection log box.
 */
@Composable
private fun TartarusFreeGateTab(
    freeServers: List<TartarusPanelSync.FreeServer>,
    selectedId: String?,
    panelSyncState: PanelSyncState,
    devicePing: Map<String, Long>,
    softEtherState: TartarusSoftEther.SoftEtherState,
    autoMode: Boolean,
    autoCountry: String?,
    onAutoModeChange: (Boolean) -> Unit,
    onAutoCountryChange: (String?) -> Unit,
    onAutoConnect: () -> Unit,
    memory: TartarusFreeGate.FreeGateMemory,
    panelConfig: TartarusFreeGate.FreeGatePanelConfig,
    onProfileChange: (TartarusFreeGate.AutoProfile) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onSelect: (String) -> Unit,
    onRefresh: () -> Unit,
    onTest: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // Segmented inner tabs, same navy/white identity as the app.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, top = 10.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(TartarusSearchBg)
                .border(1.dp, TartarusDivider, RoundedCornerShape(12.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(
                true to R.string.tartarus_freegate_auto_connection,
                false to R.string.tartarus_freegate_manual_connection
            ).forEach { (isAuto, labelRes) ->
                val selected = autoMode == isAuto
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (selected) TartarusNavy else Color.Transparent)
                        .clickable { onAutoModeChange(isAuto) }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(labelRes),
                        color = if (selected) Color.White else TartarusInk,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (autoMode) {
                TartarusFreeGateAutoTab(
                    freeServers = freeServers,
                    selectedId = selectedId,
                    devicePing = devicePing,
                    panelSyncState = panelSyncState,
                    softEtherState = softEtherState,
                    autoCountry = autoCountry,
                    onAutoCountryChange = onAutoCountryChange,
                    onAutoConnect = onAutoConnect,
                    memory = memory,
                    panelConfig = panelConfig,
                    onProfileChange = onProfileChange,
                    onToggleFavorite = onToggleFavorite,
                    onSelect = onSelect,
                    onRefresh = onRefresh
                )
            } else {
                TartarusFreeGateManualTab(
                    freeServers = freeServers,
                    selectedId = selectedId,
                    panelSyncState = panelSyncState,
                    devicePing = devicePing,
                    softEtherState = softEtherState,
                    memory = memory,
                    panelConfig = panelConfig,
                    onToggleFavorite = onToggleFavorite,
                    onSelect = onSelect,
                    onRefresh = onRefresh,
                    onTest = onTest
                )
            }
        }
        // FreeGate credit footer: unlike the other tabs' credits, this
        // one sits OUTSIDE the scroll area (shared by Auto and Manual),
        // so it needs bottom padding that clears the floating status
        // pill/FAB row (64dp FAB + 16dp bottom padding, in unscaled
        // units; this tab renders at 0.82 compact scale). Without it
        // the credit slides under the pill (Matin's 1.0.25 bug report).
        Text(
            text = stringResource(R.string.tartarus_softether_credit),
            color = TartarusMuted,
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 104.dp)
        )
    }
}

@Composable
private fun TartarusFreeGateAutoTab(
    freeServers: List<TartarusPanelSync.FreeServer>,
    selectedId: String?,
    devicePing: Map<String, Long>,
    panelSyncState: PanelSyncState,
    softEtherState: TartarusSoftEther.SoftEtherState,
    autoCountry: String?,
    onAutoCountryChange: (String?) -> Unit,
    onAutoConnect: () -> Unit,
    memory: TartarusFreeGate.FreeGateMemory,
    panelConfig: TartarusFreeGate.FreeGatePanelConfig,
    onProfileChange: (TartarusFreeGate.AutoProfile) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onSelect: (String) -> Unit,
    onRefresh: () -> Unit
) {
    // Tartarus-owned node: its own clearly labelled card on top of
    // Auto (never buried in the country tiles). Present only when
    // the panel sent it usable for this user (license visibility).
    val tartarusNode = remember(freeServers) {
        TartarusFreeGate.pinnedNode(freeServers)
    }
    val countries = remember(freeServers, devicePing) {
        TartarusFreeGate.autoCountries(freeServers, devicePing)
    }
    val totalAvailable = countries.sumOf { it.count }
    val fastest = remember(freeServers, devicePing, autoCountry, memory, panelConfig) {
        TartarusFreeGate.autoCandidates(
            freeServers, autoCountry, devicePing, memory.profile,
            memory, null, panelConfig.preferredPorts,
            panelConfig.minHealthScore,
        ).firstOrNull()
    }
    val autoLog by TartarusFreeGateAuto.log.collectAsStateWithLifecycle()
    val autoRunning by TartarusFreeGateAuto.running.collectAsStateWithLifecycle()
    val isActive = autoRunning ||
        softEtherState is TartarusSoftEther.SoftEtherState.Connecting ||
        softEtherState is TartarusSoftEther.SoftEtherState.Connected
    val gold = Color(0xFFE8B33D)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 96.dp)
    ) {
        Text(
            text = stringResource(R.string.tartarus_freegate_auto_hint),
            color = TartarusMuted,
            fontSize = 12.sp,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                TartarusFreeGate.AutoProfile.STABLE to
                    R.string.tartarus_freegate_profile_stable,
                TartarusFreeGate.AutoProfile.FAST to
                    R.string.tartarus_freegate_profile_fast,
                TartarusFreeGate.AutoProfile.LOW_PING to
                    R.string.tartarus_freegate_profile_low_ping,
                TartarusFreeGate.AutoProfile.LAST_SUCCESS to
                    R.string.tartarus_freegate_profile_last_success,
            ).forEach { (profile, labelRes) ->
                TartarusChip(
                    labelRes = labelRes,
                    selected = memory.profile == profile,
                    onClick = { onProfileChange(profile) }
                )
            }
        }
        tartarusNode?.let { node ->
            TartarusNodeCard(
                server = node,
                isSelected = node.id == selectedId,
                devicePingMs = devicePing[node.id],
                isFavorite = node.id in memory.favorites,
                healthScore = TartarusFreeGate.healthScore(
                    node, devicePing[node.id], memory.history[node.id],
                    panelConfig.preferredPorts,
                ).total,
                onToggleFavorite = onToggleFavorite,
                onSelect = {
                    // Selecting the card also aims Auto at its
                    // country, so Connect tries this server first
                    // (panel priority) instead of another location.
                    onSelect(node.id)
                    onAutoCountryChange(
                        node.countryCode.trim().uppercase()
                            .takeIf { it.isNotEmpty() }
                    )
                }
            )
        }
        if (countries.isEmpty()) {
            Text(
                text = stringResource(R.string.tartarus_no_servers),
                color = TartarusMuted,
                fontSize = 15.sp,
                modifier = Modifier.padding(vertical = 24.dp)
            )
            Text(
                text = if (panelSyncState == PanelSyncState.Refreshing) {
                    stringResource(R.string.tartarus_panel_refreshing)
                } else {
                    stringResource(R.string.tartarus_refresh)
                },
                color = TartarusAccent,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(onClick = onRefresh).padding(8.dp)
            )
        } else {
            // Auto country first, then every available location with
            // its exact available count. 3 columns, scrolls — scales
            // from 6 to 15+ locations without changing shape.
            val tiles = listOf<TartarusFreeGate.AutoCountry?>(null) + countries
            tiles.chunked(3).forEach { chunk ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    chunk.forEach { country ->
                        val selected = autoCountry == country?.countryCode
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 68.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) TartarusSelectedBg else TartarusCardBg)
                                .border(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) gold else TartarusDivider,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable { onAutoCountryChange(country?.countryCode) }
                                .padding(horizontal = 4.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = if (country == null) "🌍" else {
                                    TartarusFreeGate.countryFlagEmoji(country.countryCode)
                                        .ifEmpty { "🌍" }
                                },
                                fontSize = 22.sp,
                                maxLines = 1
                            )
                            Text(
                                text = if (country == null) {
                                    stringResource(R.string.tartarus_freegate_auto_country)
                                } else {
                                    country.country
                                },
                                color = TartarusInk,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 3.dp)
                            )
                            Text(
                                text = stringResource(
                                    R.string.tartarus_freegate_count,
                                    country?.count ?: totalAvailable
                                ),
                                color = TartarusMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                    repeat(3 - chunk.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }
            fastest?.let { server ->
                Text(
                    text = "Best: ${server.name}" +
                        " • " + stringResource(
                            R.string.tartarus_freegate_health,
                            TartarusFreeGate.healthScore(
                                server, devicePing[server.id],
                                memory.history[server.id],
                                panelConfig.preferredPorts,
                            ).total,
                        ) +
                        (server.speedMbps?.let { " • ${"%.0f".format(it)} Mbps" } ?: ""),
                    color = TartarusMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
                )
            }
        }

        // Boxed navy Connect/Disconnect, like Aether/Foxy.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(TartarusNavy)
                .clickable(onClick = onAutoConnect),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(
                    if (isActive) R.string.tartarus_disconnect else R.string.tartarus_connect
                ),
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // Connection log box: lines appear as stages really happen.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(TartarusCardBg)
                .border(1.dp, TartarusDivider, RoundedCornerShape(12.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Text(
                text = stringResource(R.string.tartarus_freegate_auto_log),
                color = TartarusInk,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 6.dp)
            )
            if (autoLog.isEmpty()) {
                Text(
                    text = stringResource(R.string.tartarus_freegate_auto_log_empty),
                    color = TartarusMuted,
                    fontSize = 12.sp
                )
            } else {
                autoLog.forEach { line ->
                    Text(
                        text = line,
                        color = when {
                            line.startsWith("Connected") -> TartarusGreen
                            line.startsWith("Failed") -> TartarusAlert
                            else -> TartarusInk
                        },
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(vertical = 1.dp)
                    )
                }
            }
        }
    }
}

/**
 * FreeGate tab: the panel's free VPN Gate servers, categorized by
 * country (تفکیک سازی) with a search field and region filters. Each
 * country is a section (flag + country name + count), fastest server
 * first. Tapping a row SELECTS it as the OpenVPN connect target — the
 * rows never open an editor (free servers have nothing to edit).
 */
@Composable
private fun TartarusFreeGateManualTab(
    freeServers: List<TartarusPanelSync.FreeServer>,
    selectedId: String?,
    panelSyncState: PanelSyncState,
    devicePing: Map<String, Long>,
    softEtherState: TartarusSoftEther.SoftEtherState,
    memory: TartarusFreeGate.FreeGateMemory,
    panelConfig: TartarusFreeGate.FreeGatePanelConfig,
    onToggleFavorite: (String) -> Unit,
    onSelect: (String) -> Unit,
    onRefresh: () -> Unit,
    onTest: () -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var sortOrdinal by rememberSaveable { mutableIntStateOf(0) }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    val sort = TartarusFreeGate.ManualSort.entries
        .getOrElse(sortOrdinal) { TartarusFreeGate.ManualSort.RECOMMENDED }
    // -1 = all regions; otherwise the FreeGateRegion ordinal.
    var regionOrdinal by rememberSaveable { mutableIntStateOf(-1) }
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }
    val region = FreeGateRegion.entries.getOrNull(regionOrdinal)
    val groups = remember(
        freeServers, query, region, sort, memory, devicePing,
        favoritesOnly, panelConfig,
    ) {
        TartarusFreeGate.groupFreeServers(
            freeServers, query, region, sort, memory, devicePing,
            favoritesOnly, panelConfig.preferredPorts,
        )
    }
    // Tartarus node pinned above every country group (it is not
    // inside groups, so it can never be buried or duplicated).
    val pinnedNode = remember(
        freeServers, query, region, favoritesOnly, memory,
    ) {
        TartarusFreeGate.pinnedNode(
            freeServers, query, region, favoritesOnly, memory,
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(text = stringResource(R.string.tartarus_freegate_search), fontSize = 14.sp) },
            textStyle = LocalTextStyle.current.copy(fontSize = 14.sp),
            leadingIcon = {
                Icon(
                    painter = painterResource(R.drawable.ic_search_24dp),
                    contentDescription = null,
                    tint = TartarusMuted,
                    modifier = Modifier.size(20.dp)
                )
            },
            singleLine = true,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = TartarusSearchBg,
                unfocusedContainerColor = TartarusSearchBg,
                disabledContainerColor = TartarusSearchBg,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                cursorColor = TartarusAccent
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, top = 8.dp)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 12.dp, end = 12.dp, top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            TartarusChip(
                labelRes = R.string.tartarus_freegate_all,
                selected = region == null,
                onClick = { regionOrdinal = -1 }
            )
            FreeGateRegion.entries.forEach { entry ->
                TartarusChip(
                    labelRes = tartarusRegionLabelRes(entry),
                    selected = region == entry,
                    onClick = { regionOrdinal = entry.ordinal }
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 12.dp, end = 12.dp, top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            TartarusChip(
                labelRes = R.string.tartarus_freegate_favorites,
                selected = favoritesOnly,
                onClick = { favoritesOnly = !favoritesOnly }
            )
            listOf(
                TartarusFreeGate.ManualSort.RECOMMENDED to
                    R.string.tartarus_freegate_sort_recommended,
                TartarusFreeGate.ManualSort.PING to
                    R.string.tartarus_freegate_sort_ping,
                TartarusFreeGate.ManualSort.SPEED to
                    R.string.tartarus_freegate_sort_speed,
                TartarusFreeGate.ManualSort.SCORE to
                    R.string.tartarus_freegate_sort_score,
                TartarusFreeGate.ManualSort.RECENT to
                    R.string.tartarus_freegate_sort_recent,
                TartarusFreeGate.ManualSort.NAME to
                    R.string.tartarus_freegate_sort_name,
            ).forEach { (entry, labelRes) ->
                TartarusChip(
                    labelRes = labelRes,
                    selected = sort == entry,
                    onClick = { sortOrdinal = entry.ordinal }
                )
            }
        }

        // Chain UI hidden 2026-12-13 (Matin: shelved, keep code
        // aside). Force OFF so a mode picked in the test build
        // cannot stay active with no way to turn it off.
        LaunchedEffect(Unit) { TartarusChain.setMode(TartarusChain.Mode.OFF) }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.tartarus_tab_freegate),
                color = TartarusInk,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            // Test measures every FreeGate server's ping FROM THIS DEVICE
            // (a TCP connect to each server's own endpoint) — the panel's
            // ping comes from VPN Gate's feed and says nothing about
            // latency from Matin's phone.
            Text(
                text = stringResource(R.string.tartarus_test_tcp),
                color = TartarusAccent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clickable(onClick = onTest)
                    .padding(end = 14.dp, top = 4.dp, bottom = 4.dp)
            )
            // Diagnostics opens the SoftEther log screen (build 26):
            // build 25 (full-duplex) did NOT fix the stall, so instead
            // of another blind fix Matin copies the module's own log
            // lines from here and sends them to Muse.
            Text(
                text = stringResource(R.string.tartarus_diagnostics),
                color = TartarusAccent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clickable(onClick = { showDiagnostics = true })
                    .padding(end = 14.dp, top = 4.dp, bottom = 4.dp)
            )
            if (panelSyncState == PanelSyncState.Refreshing) {
                Text(
                    text = stringResource(R.string.tartarus_panel_refreshing),
                    color = TartarusMuted,
                    fontSize = 12.sp
                )
            } else {
                Text(
                    text = stringResource(R.string.tartarus_refresh),
                    color = TartarusAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(onClick = onRefresh).padding(top = 4.dp, bottom = 4.dp)
                )
            }
        }
        if (panelSyncState == PanelSyncState.Failed) {
            Text(
                text = stringResource(R.string.tartarus_panel_refresh_failed),
                color = TartarusAlert,
                fontSize = 12.sp,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp)
            )
        }

        if (groups.isEmpty() && pinnedNode == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(
                        if (freeServers.isEmpty()) R.string.tartarus_no_servers
                        else R.string.tartarus_freegate_no_match
                    ),
                    color = TartarusMuted,
                    fontSize = 15.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                // The floating button covers the bottom-right corner;
                // the padding lets the last row scroll above it.
                contentPadding = PaddingValues(bottom = 96.dp)
            ) {
                pinnedNode?.let { node ->
                    item(key = "pinned-" + node.id) {
                        TartarusNodeCard(
                            server = node,
                            isSelected = node.id == selectedId,
                            devicePingMs = devicePing[node.id],
                            isFavorite = node.id in memory.favorites,
                            healthScore = TartarusFreeGate.healthScore(
                                node, devicePing[node.id],
                                memory.history[node.id],
                                panelConfig.preferredPorts,
                            ).total,
                            onToggleFavorite = onToggleFavorite,
                            onSelect = onSelect
                        )
                    }
                }
                groups.forEach { group ->
                    stickyHeader(key = group.countryCode) {
                        TartarusCountryHeader(group = group)
                    }
                    items(group.servers, key = { it.id }) { server ->
                        TartarusFreeServerRow(
                            server = server,
                            isSelected = server.id == selectedId,
                            devicePingMs = devicePing[server.id],
                            isFavorite = server.id in memory.favorites,
                            healthScore = TartarusFreeGate.healthScore(
                                server, devicePing[server.id],
                                memory.history[server.id],
                                panelConfig.preferredPorts,
                            ).total,
                            onToggleFavorite = onToggleFavorite,
                            onSelect = onSelect
                        )
                    }
                }
            }
        }
    }
    if (showDiagnostics) {
        TartarusDiagnosticsDialog(
            softEtherState = softEtherState,
            onClose = { showDiagnostics = false }
        )
    }
}

/**
 * SoftEther diagnostics dialog (build 26): shows the module's own log
 * lines plus the exact config this build uses, so Matin can copy the
 * whole text and send it to Muse. Build 25 (full-duplex) did NOT fix
 * the stall, so this is the diagnostic step, not another blind fix.
 * Collection runs on Dispatchers.IO (logcat is a subprocess read);
 * the dialog re-collects when the SoftEther state changes or Refresh
 * is tapped. Copy puts the text on the clipboard and toasts.
 */
@Composable
private fun TartarusDiagnosticsDialog(
    softEtherState: TartarusSoftEther.SoftEtherState,
    onClose: () -> Unit
) {
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var refreshKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(softEtherState, refreshKey) {
        text = withContext(Dispatchers.IO) {
            TartarusDiagnostics.collect(softEtherState)
        }
    }
    Dialog(onDismissRequest = onClose) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(520.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(TartarusSurface)
                .padding(16.dp)
        ) {
            Text(
                text = stringResource(R.string.tartarus_diagnostics_title),
                color = TartarusInk,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(TartarusSearchBg)
                    .verticalScroll(rememberScrollState())
                    .padding(8.dp)
            ) {
                Text(
                    text = text,
                    color = TartarusInk,
                    fontSize = 11.sp
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(
                    onClick = {
                        clipboardManager.setText(AnnotatedString(text))
                        Toast.makeText(
                            context,
                            context.getString(R.string.tartarus_diagnostics_copied),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                ) {
                    Text(
                        text = stringResource(R.string.tartarus_diagnostics_copy),
                        color = TartarusAccent,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                TextButton(onClick = { refreshKey++ }) {
                    Text(
                        text = stringResource(R.string.tartarus_diagnostics_refresh),
                        color = TartarusAccent,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) {
                    Text(
                        text = stringResource(R.string.tartarus_diagnostics_close),
                        color = TartarusAccent,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

private fun tartarusRegionLabelRes(region: FreeGateRegion): Int = when (region) {
    FreeGateRegion.EUROPE -> R.string.tartarus_region_europe
    FreeGateRegion.ASIA -> R.string.tartarus_region_asia
    FreeGateRegion.AMERICAS -> R.string.tartarus_region_americas
    FreeGateRegion.AFRICA -> R.string.tartarus_region_africa
    FreeGateRegion.OCEANIA -> R.string.tartarus_region_oceania
    FreeGateRegion.OTHER -> R.string.tartarus_region_other
}

@Composable
private fun TartarusChip(
    labelRes: Int,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) TartarusNavy else TartarusSurface)
            .border(
                1.dp,
                if (selected) TartarusNavy else TartarusDivider,
                RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = stringResource(labelRes),
            color = if (selected) Color.White else TartarusInk,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

/** One FreeGate country section header: flag + country name + count. */
@Composable
private fun TartarusCountryHeader(group: TartarusFreeGate.FreeGateCountryGroup) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(TartarusSectionBg)
            .padding(start = 12.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = TartarusFreeGate.countryFlagEmoji(group.countryCode),
            fontSize = 15.sp,
            modifier = Modifier.padding(end = 6.dp)
        )
        Text(
            text = group.country,
            color = TartarusInk,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = stringResource(R.string.tartarus_freegate_count, group.servers.size),
            color = TartarusMuted,
            fontSize = 12.sp
        )
    }
}

/**
 * Custom Configs tab: the manually-added servers (the default group).
 * The + button opens the stock add/import flow. Tapping a row SELECTS
 * that server, so it can be connected with the floating button. The
 * pencil icon opens the stock profile editor, so every PattNG
 * per-server option is available. Test runs the stock delay test on
 * this tab's servers.
 */
@Composable
private fun TartarusCustomTab(
    rows: List<ServerRowUiModel>,
    selectedGuid: String?,
    onAction: (MainAction) -> Unit,
    onTest: () -> Unit
) {
    var showImportMenu by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.tartarus_tab_custom),
                color = TartarusInk,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = stringResource(R.string.tartarus_test),
                color = TartarusAccent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clickable(onClick = onTest)
                    .padding(end = 16.dp)
            )
            Box(modifier = Modifier.wrapContentSize(Alignment.TopEnd)) {
                IconButton(onClick = { showImportMenu = true }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_add_24dp),
                        contentDescription = stringResource(R.string.acc_add),
                        tint = TartarusAccent
                    )
                }
                DropdownMenu(
                    expanded = showImportMenu,
                    onDismissRequest = { showImportMenu = false }
                ) {
                    ImportMenuContent(
                        onAction = { action ->
                            showImportMenu = false
                            onAction(action)
                        }
                    )
                }
            }
        }

        if (rows.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = stringResource(R.string.tartarus_no_servers),
                        color = TartarusMuted,
                        fontSize = 15.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.tartarus_custom_empty_hint),
                        color = TartarusMuted,
                        fontSize = 13.sp
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                // The floating button covers the bottom-right corner;
                // the padding lets the last row scroll above it.
                contentPadding = PaddingValues(bottom = 96.dp)
            ) {
                items(rows, key = { it.guid }) { row ->
                    TartarusServerRow(
                        row = row,
                        isSelected = row.guid == selectedGuid,
                        onSelect = { guid -> onAction(MainAction.SelectServer(guid)) },
                        onEdit = { guid, profile -> onAction(MainAction.EditServer(guid, profile)) },
                        onShare = { guid -> onAction(MainAction.ShareClipboard(guid)) }
                    )
                }
            }
        }
    }
}

/**
 * Settings tab: every PattNG settings screen, reused as-is through the
 * stock [MainDestination]s. Tapping a row opens that screen; nothing
 * here is rebuilt.
 */
@Composable
private fun TartarusSettingsTab(onNavigate: (MainDestination) -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = stringResource(R.string.title_settings),
            color = TartarusInk,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 10.dp)
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 96.dp)
        ) {
            items(drawerItems, key = { it.name }) { destination ->
                TartarusSettingsRow(
                    destination = destination,
                    onClick = { onNavigate(destination) }
                )
            }
        }
    }
}

@Composable
private fun TartarusSettingsRow(
    destination: MainDestination,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(TartarusCardBg)
            .border(1.dp, TartarusDivider, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(destination.iconRes),
                contentDescription = null,
                tint = TartarusAccent,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = stringResource(destination.labelRes),
                color = TartarusInk,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "›",
                color = TartarusAccent,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}



/** Framed card (approved 2026-12-13 design): tidy bordered box on
 * the card background, dark-mode palette. */
@Composable
private fun TartarusFramedCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(TartarusCardBg)
            .border(1.dp, TartarusDivider, RoundedCornerShape(16.dp))
            .padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) { content() }
}

/** Connect/Disconnect as a prominent rounded navy button inside a
 * small card box (approved design), replacing the plain text link. */
@Composable
private fun TartarusConnectBox(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(TartarusCardBg)
            .border(1.dp, TartarusDivider, RoundedCornerShape(16.dp))
            .padding(10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(TartarusNavy)
                .clickable { onClick() }
                .padding(vertical = 12.dp)
        )
    }
}

/**
 * Aether tab (design B "Centered Minimal", picked by Matin
 * 2026-12-17): only this page body changed — header, announcement
 * and bottom nav stay as they are. Aether gool exits through a
 * NAT64 abroad (NL/GB/FI/US); flag tiles pick the exit, Auto leaves
 * the choice to the core. The status ring and the big button both
 * toggle through MainAction.ToggleMasque (see [TartarusMasque]).
 */
@Composable
private fun TartarusMasqueTab(
    onAction: (MainAction) -> Unit,
    country: String?,
    transport: String,
    masqueRunning: Boolean,
    onCountryChange: (String?) -> Unit,
    onTransportChange: (String) -> Unit
) {
    var showDiagnostics by remember { mutableStateOf(false) }
    var showMoreCountries by remember { mutableStateOf(false) }
    val gold = Color(0xFFE8B33D)
    val transportLabel = when (transport) {
        TartarusMasque.Transport.H3.name -> "H3"
        TartarusMasque.Transport.H2.name -> "H2"
        else -> stringResource(R.string.tartarus_masque_auto)
    }
    val countryName = when (country) {
        "NL" -> stringResource(R.string.tartarus_masque_country_nl)
        "GB" -> stringResource(R.string.tartarus_masque_country_gb)
        "FI" -> stringResource(R.string.tartarus_masque_country_fi)
        "US" -> stringResource(R.string.tartarus_masque_country_us)
        else -> TartarusMasque.MORE_COUNTRIES.firstOrNull { it.first == country }?.second
            ?: stringResource(R.string.tartarus_masque_auto)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 112.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = stringResource(R.string.tartarus_masque_title),
            color = TartarusAccent,
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Text(
            text = stringResource(R.string.tartarus_masque_hint),
            color = TartarusMuted,
            fontSize = 14.sp,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(2.dp))
        // Status ring: green arc + power mark when connected, quiet
        // grey ring when not. Tapping it toggles, like the button.
        val ringColor = if (masqueRunning) TartarusGreen else TartarusDivider
        val powerColor = TartarusAccent
        Canvas(
            modifier = Modifier
                .size(124.dp)
                .clip(CircleShape)
                .clickable { onAction(MainAction.ToggleMasque(country, transport)) }
        ) {
            val stroke = 10.dp.toPx()
            val inset = stroke / 2
            drawArc(
                color = ringColor,
                startAngle = -55f,
                sweepAngle = 290f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(size.width - stroke, size.height - stroke),
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            // Power mark: vertical bar + open arc under it.
            drawLine(
                color = powerColor,
                start = Offset(size.width / 2, size.height * 0.30f),
                end = Offset(size.width / 2, size.height * 0.52f),
                strokeWidth = 9.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawArc(
                color = powerColor,
                startAngle = -35f,
                sweepAngle = 250f,
                useCenter = false,
                topLeft = Offset(size.width * 0.32f, size.height * 0.34f),
                size = Size(size.width * 0.36f, size.height * 0.36f),
                style = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round)
            )
        }
        Text(
            text = stringResource(
                if (masqueRunning) R.string.tartarus_masque_connected
                else R.string.tartarus_masque_disconnected
            ),
            color = TartarusAccent,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Text(
            text = "$countryName · $transportLabel",
            color = TartarusMuted,
            fontSize = 14.sp,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = stringResource(R.string.tartarus_masque_country),
            color = TartarusMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            TartarusMasque.COUNTRIES.forEach { choice ->
                val selected = country == choice
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(TartarusCardBg)
                        .border(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) gold else TartarusDivider,
                            shape = RoundedCornerShape(14.dp)
                        )
                        .clickable {
                            onCountryChange(choice)
                            if (masqueRunning && choice != country) {
                                onAction(
                                    MainAction.ToggleMasque(
                                        choice, transport, forceRestart = true
                                    )
                                )
                            }
                        }
                        .padding(vertical = 8.dp)
                ) {
                    Text(
                        text = if (choice == null) "🌍"
                        else TartarusFreeGate.countryFlagEmoji(choice),
                        fontSize = 24.sp
                    )
                    Text(
                        text = choice ?: stringResource(R.string.tartarus_masque_auto),
                        color = if (selected) TartarusAccent else TartarusMuted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        Text(
            text = stringResource(R.string.tartarus_more_country),
            color = TartarusAccent,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(TartarusCardBg)
                .border(1.dp, TartarusDivider, RoundedCornerShape(14.dp))
                .clickable { showMoreCountries = true }
                .padding(vertical = 11.dp)
        )
        if (showMoreCountries) {
            TartarusMoreCountrySheet(
                country = country,
                transport = transport,
                onDismiss = { showMoreCountries = false },
                onSelect = { choice ->
                    showMoreCountries = false
                    onCountryChange(choice)
                    if (masqueRunning && choice != country) {
                        onAction(
                            MainAction.ToggleMasque(
                                choice, transport, forceRestart = true
                            )
                        )
                    }
                }
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.tartarus_masque_transport),
                color = TartarusMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(TartarusSectionBg)
                    .padding(4.dp)
            ) {
                TartarusMasque.Transport.entries.forEach { choice ->
                    val selected = transport == choice.name
                    Text(
                        text = when (choice) {
                            TartarusMasque.Transport.AUTO ->
                                stringResource(R.string.tartarus_masque_auto)
                            TartarusMasque.Transport.H3 -> "H3"
                            TartarusMasque.Transport.H2 -> "H2"
                        },
                        color = if (selected) Color.White else TartarusMuted,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (selected) TartarusNavy else Color.Transparent)
                            .clickable {
                                onTransportChange(choice.name)
                                if (masqueRunning && choice.name != transport) {
                                    onAction(
                                        MainAction.ToggleMasque(
                                            country, choice.name, forceRestart = true
                                        )
                                    )
                                }
                            }
                            .padding(vertical = 8.dp)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = stringResource(
                if (masqueRunning) R.string.tartarus_disconnect
                else R.string.tartarus_connect
            ),
            color = Color.White,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(TartarusNavy)
                .clickable { onAction(MainAction.ToggleMasque(country, transport)) }
                .padding(vertical = 14.dp)
        )
        TextButton(onClick = { showDiagnostics = true }) {
            Text(stringResource(R.string.tartarus_masque_diagnostics))
        }
        if (showDiagnostics) {
            TartarusDiagnosticsDialog(
                softEtherState = TartarusSoftEther.SoftEtherState.Idle,
                onClose = { showDiagnostics = false }
            )
        }
        Text(
            text = stringResource(R.string.tartarus_masque_credit),
            color = TartarusMuted,
            fontSize = 12.sp,
            textAlign = TextAlign.Center
        )
    }
}


/** More Country bottom sheet: main NAT64 countries first, then the
 * Psiphon handshake countries. The latter need H3 connection
 * migration, so they are disabled while H2 is selected. */
@Composable
private fun TartarusMoreCountrySheet(
    country: String?,
    transport: String,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit
) {
    val gold = Color(0xFFE8B33D)
    val h2Selected = transport == TartarusMasque.Transport.H2.name
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 16.dp, bottomEnd = 16.dp))
                .background(TartarusSurface)
                .padding(horizontal = 18.dp, vertical = 16.dp)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = 44.dp, height = 5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(TartarusDivider)
            )
            Text(
                text = stringResource(R.string.tartarus_more_countries),
                color = TartarusAccent,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 14.dp, bottom = 10.dp)
            )
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                item {
                    Text(
                        text = stringResource(R.string.tartarus_main_countries),
                        color = TartarusMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                }
                items(TartarusMasque.COUNTRIES) { choice ->
                    val selected = country == choice
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (selected) TartarusSelectedBg else TartarusCardBg)
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) gold else TartarusDivider,
                                shape = RoundedCornerShape(14.dp)
                            )
                            .clickable { onSelect(choice) }
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Text(
                            text = if (choice == null) "🌍"
                            else TartarusFreeGate.countryFlagEmoji(choice),
                            fontSize = 24.sp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = choice ?: stringResource(R.string.tartarus_masque_auto),
                            color = TartarusInk,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        if (selected) Text(text = "✓", color = TartarusOrange, fontWeight = FontWeight.Bold)
                    }
                }
                item {
                    Text(
                        text = stringResource(R.string.tartarus_more_countries),
                        color = TartarusMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 14.dp, bottom = 6.dp)
                    )
                    if (h2Selected) {
                        Text(
                            text = stringResource(R.string.tartarus_more_country_h3_note),
                            color = TartarusMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(bottom = 6.dp)
                        )
                    }
                }
                items(TartarusMasque.MORE_COUNTRIES, key = { it.first }) { (code, name) ->
                    val selected = country == code
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (selected) TartarusSelectedBg else TartarusCardBg)
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) gold else TartarusDivider,
                                shape = RoundedCornerShape(14.dp)
                            )
                            .clickable(enabled = !h2Selected) { onSelect(code) }
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Text(
                            text = TartarusFreeGate.countryFlagEmoji(code),
                            fontSize = 24.sp,
                            color = if (h2Selected) TartarusMuted else TartarusInk
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = name,
                            color = if (h2Selected) TartarusMuted else TartarusInk,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Text(text = code, color = TartarusMuted, fontSize = 12.sp)
                        if (selected) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = "✓", color = TartarusOrange, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Foxy tab (TEST build, foxy-test branch): Firefox VPN via the
 * arman-vpn-client core. Sits beside the Masque tab in this test
 * build and stays visible regardless of panel toggles. Each user
 * signs in with their own Firefox account (50 GB/month free quota);
 * the core persists the session, the app never stores the password.
 * Connect goes through MainAction.ToggleFoxy (Xray SOCKS outbound to
 * the fxcore process).
 */
@Composable
private fun TartarusFoxyTab(
    onAction: (MainAction) -> Unit,
    xrayRunning: Boolean,
    selectedGuid: String?
) {
    val context = LocalContext.current
    val foxyState by TartarusFoxy.state.collectAsStateWithLifecycle()
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var showBrowserSignIn by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) { TartarusFoxy.ensureCore(context) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 112.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = stringResource(R.string.tartarus_foxy_title),
            color = TartarusAccent,
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Text(
            text = stringResource(R.string.tartarus_foxy_hint),
            color = TartarusMuted,
            fontSize = 14.sp,
            textAlign = TextAlign.Center
        )
        if (foxyState !is TartarusFoxy.FoxyState.Ready) {
            Text(
                text = stringResource(R.string.tartarus_foxy_sign_in_tip),
                color = TartarusMuted,
                fontSize = 13.sp,
                textAlign = TextAlign.Center
            )
        }
        if (foxyState !is TartarusFoxy.FoxyState.Ready &&
            foxyState !is TartarusFoxy.FoxyState.NeedCode
        ) {
            TextButton(onClick = { showBrowserSignIn = true }) {
                Text(stringResource(R.string.tartarus_foxy_sign_in_browser))
            }
        }
        if (showBrowserSignIn) {
            FoxyBrowserSignInDialog(
                email = email,
                upstream = TartarusFoxy.upstreamAddress(
                    xrayRunning, selectedGuid, SettingsManager.getSocksPort()
                ),
                foxyState = foxyState,
                onClose = { showBrowserSignIn = false }
            )
        }
        when (val state = foxyState) {
            is TartarusFoxy.FoxyState.Ready -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(TartarusCardBg)
                        .border(1.dp, TartarusDivider, RoundedCornerShape(16.dp))
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFFF7139))
                    ) {
                        Text(
                            text = "F",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.tartarus_foxy_account),
                            color = TartarusAccent,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = state.email,
                            color = TartarusMuted,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = "✓",
                        color = TartarusGreen,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                FoxyQuotaCard(state)
                FoxyLocationPicker()
                Text(
                    text = stringResource(R.string.tartarus_connect),
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(TartarusNavy)
                        .clickable { onAction(MainAction.ToggleFoxy) }
                        .padding(vertical = 16.dp)
                )
                TextButton(onClick = { TartarusFoxy.signOut() }) {
                    Text(stringResource(R.string.tartarus_foxy_sign_out))
                }
            }
            is TartarusFoxy.FoxyState.NeedCode -> {
                if (state.message.isNotBlank()) {
                    Text(text = state.message, color = TartarusMuted, fontSize = 14.sp)
                }
                // Fastly image CAPTCHA from the core (need_captcha):
                // Arman shows the image and the user types it back.
                if (state.captchaImage.startsWith("data:image/")) {
                    val bitmap = remember(state.captchaImage) {
                        runCatching {
                            val bytes = Base64.decode(
                                state.captchaImage.substringAfter("base64,", ""),
                                Base64.DEFAULT
                            )
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        }.getOrNull()
                    }
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = stringResource(R.string.tartarus_foxy_captcha),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 64.dp, max = 120.dp)
                        )
                    }
                }
                TextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text(stringResource(if (state.step == "need_captcha") R.string.tartarus_foxy_captcha else R.string.tartarus_foxy_code)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(
                    onClick = { TartarusFoxy.submitCode(state.signInId, code) },
                    enabled = code.isNotBlank()
                ) {
                    Text(stringResource(R.string.tartarus_foxy_submit_code))
                }
                TextButton(onClick = { TartarusFoxy.cancelSignIn(context) }) {
                    Text(stringResource(R.string.tartarus_foxy_cancel))
                }
            }
            is TartarusFoxy.FoxyState.SigningIn -> {
                Text(
                    text = stringResource(R.string.tartarus_foxy_signing_in) +
                        " · ${state.step}" +
                        if (state.message.isNotBlank()) " · ${state.message}" else "",
                    color = TartarusMuted,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center
                )
                TextButton(onClick = { TartarusFoxy.cancelSignIn(context) }) {
                    Text(stringResource(R.string.tartarus_foxy_cancel))
                }
            }
            is TartarusFoxy.FoxyState.Failed -> {
                Text(
                    text = stringResource(R.string.tartarus_foxy_failed) + " · ${state.detail}",
                    color = TartarusMuted,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center
                )
                if (state.diagnostics.isNotBlank()) {
                    var showLog by rememberSaveable { mutableStateOf(false) }
                    TextButton(onClick = { showLog = !showLog }) {
                        Text(stringResource(R.string.tartarus_foxy_diagnostics_toggle))
                    }
                    if (showLog) {
                        SelectionContainer {
                            Text(
                                text = stringResource(R.string.tartarus_foxy_diagnostics) +
                                    "\n" + state.diagnostics,
                                color = TartarusMuted,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
                FoxySignInForm(
                    email = email, password = password,
                    onEmail = { email = it }, onPassword = { password = it },
                    onSignIn = {
                        TartarusFoxy.signIn(
                            email, password,
                            TartarusFoxy.upstreamAddress(
                                xrayRunning, selectedGuid,
                                SettingsManager.getSocksPort()
                            )
                        )
                    }
                )
            }
            else -> FoxySignInForm(
                email = email, password = password,
                onEmail = { email = it }, onPassword = { password = it },
                onSignIn = {
                        TartarusFoxy.signIn(
                            email, password,
                            TartarusFoxy.upstreamAddress(
                                xrayRunning, selectedGuid,
                                SettingsManager.getSocksPort()
                            )
                        )
                    }
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.tartarus_foxy_credit),
            color = TartarusMuted,
            fontSize = 12.sp,
            textAlign = TextAlign.Center
        )
    }
}


/**
 * Foxy quota card: used / limit with a progress bar and remaining,
 * from the core account usage (remaining_bytes / limit_bytes).
 * Hidden when the core reports no limit.
 */
@Composable
private fun FoxyQuotaCard(state: TartarusFoxy.FoxyState.Ready) {
    if (state.limitBytes <= 0) return
    val usedBytes = (state.limitBytes - state.remainingBytes).coerceAtLeast(0)
    val fraction = (usedBytes.toFloat() / state.limitBytes.toFloat())
        .coerceIn(0f, 1f)
    fun gb(bytes: Long) = "%.1f".format(bytes / 1_000_000_000.0)
    TartarusFramedCard {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.tartarus_foxy_quota),
                color = TartarusAccent,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = stringResource(
                    R.string.tartarus_foxy_quota_used,
                    gb(usedBytes), gb(state.limitBytes)
                ),
                color = TartarusMuted,
                fontSize = 13.sp
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(TartarusSectionBg)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(
                        if (fraction >= 0.9f) TartarusAlert else TartarusGreen
                    )
            )
        }
        Text(
            text = stringResource(
                R.string.tartarus_foxy_quota_remaining, gb(state.remainingBytes)
            ) + if (state.resetDate.isNotBlank()) " · ${state.resetDate}" else "",
            color = TartarusMuted,
            fontSize = 13.sp
        )
    }
}

/**
 * Foxy location picker (approved 2026-12-13 design): framed card,
 * search field, Recommended/Fastest pinned chips, then a scrollable
 * compact country list (flag + name + ping, selected navy + check).
 * A tap persists the choice and POSTs it to the core, which
 * restarts its engine when changed.
 */
@Composable
private fun FoxyLocationPicker() {
    val locations by TartarusFoxy.locations.collectAsStateWithLifecycle()
    val selected by TartarusFoxy.location.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = remember(locations, query) {
        TartarusFoxy.filterLocations(locations.filter { !it.recommended }, query)
    }

    LaunchedEffect(Unit) { TartarusFoxy.loadLocations() }

    TartarusFramedCard {
        Text(
            text = stringResource(R.string.tartarus_foxy_location),
            color = TartarusAccent,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth()
        )
        TextField(
            value = query,
            onValueChange = { query = it },
            placeholder = {
                Text(
                    text = stringResource(R.string.tartarus_foxy_location_search),
                    fontSize = 14.sp
                )
            },
            textStyle = LocalTextStyle.current.copy(fontSize = 14.sp),
            leadingIcon = {
                Icon(
                    painter = painterResource(R.drawable.ic_search_24dp),
                    contentDescription = null,
                    tint = TartarusMuted,
                    modifier = Modifier.size(20.dp)
                )
            },
            singleLine = true,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = TartarusSearchBg,
                unfocusedContainerColor = TartarusSearchBg,
                disabledContainerColor = TartarusSearchBg,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                cursorColor = TartarusAccent
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FoxyLocationChip(
                label = stringResource(R.string.tartarus_foxy_location_recommended),
                selected = selected.isEmpty()
            ) { TartarusFoxy.setLocation("") }
            FoxyLocationChip(
                label = stringResource(R.string.tartarus_foxy_location_fastest),
                selected = selected == "fastest"
            ) { TartarusFoxy.setLocation("fastest") }
        }
        if (locations.isEmpty()) {
            Text(
                text = stringResource(R.string.tartarus_foxy_locations_loading),
                color = TartarusMuted,
                fontSize = 13.sp,
                textAlign = TextAlign.Center
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 248.dp)
            ) {
                items(filtered, key = { it.code }) { loc ->
                    val isSelected = selected.equals(loc.code, true)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (isSelected) TartarusSelectedBg else TartarusCardBg
                            )
                            .border(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) {
                                    Color(0xFFE8B33D)
                                } else {
                                    TartarusDivider
                                },
                                shape = RoundedCornerShape(14.dp)
                            )
                            .clickable { TartarusFoxy.setLocation(loc.code) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = TartarusFreeGate.countryFlagEmoji(loc.code),
                            fontSize = 24.sp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = loc.name,
                            color = TartarusInk,
                            fontSize = 15.sp,
                            fontWeight = if (isSelected) {
                                FontWeight.Bold
                            } else {
                                FontWeight.Normal
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (loc.pingMs > 0) {
                            Text(
                                text = "${loc.pingMs} ms",
                                color = TartarusMuted,
                                fontSize = 12.sp
                            )
                        }
                        if (isSelected) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "✓",
                                color = Color(0xFFC77414),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FoxyLocationChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        color = if (selected) Color.White else TartarusAccent,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) TartarusNavy else TartarusSectionBg)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp)
    )
}

/**
 * Browser sign-in (Arman v1.0.24 pattern): Mozilla's own page in a
 * WebView; its WebChannel fxaccounts:login message carries the
 * session token to the core. The page stays open while the core
 * waits for Mozilla to confirm (codes are entered in the page).
 * Traffic exits through the core's sign-in proxy, which follows the
 * applied upstream (connected Servers profile). The session token
 * is never logged or stored by the app.
 */
@Composable
private fun FoxyBrowserSignInDialog(
    email: String,
    upstream: String?,
    foxyState: TartarusFoxy.FoxyState,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    var webView by remember { mutableStateOf<WebView?>(null) }
    var proxySet by remember { mutableStateOf(false) }
    var lastToken by remember { mutableStateOf("") }

    fun clearProxy() {
        if (proxySet && WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            ProxyController.getInstance().clearProxyOverride(
                { it.run() }, { }
            )
        }
        proxySet = false
        TartarusFoxy.closeSignInProxy()
    }

    // Core finished (account ready or failed): close the page.
    LaunchedEffect(foxyState) {
        if (lastToken.isNotEmpty() &&
            (foxyState is TartarusFoxy.FoxyState.Ready ||
                foxyState is TartarusFoxy.FoxyState.Failed)
        ) {
            onClose()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            webView?.destroy()
            clearProxy()
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(TartarusSurface)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.tartarus_foxy_sign_in_browser),
                    color = TartarusAccent,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onClose) {
                    Text(stringResource(R.string.tartarus_foxy_cancel))
                }
            }
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        webView = this
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        // accounts.firefox.com only speaks WebChannel
                        // to what looks like Firefox.
                        settings.userAgentString =
                            "Mozilla/5.0 (Android 14; Mobile; rv:145.0) " +
                                "Gecko/145.0 Firefox/145.0"
                        addJavascriptInterface(
                            object {
                                @JavascriptInterface
                                fun postMessage(raw: String) {
                                    // Strict origin: only Mozilla's
                                    // account page may hand us a session.
                                    val host = runCatching {
                                        Uri.parse(url).host
                                    }.getOrNull()
                                    if (host != "accounts.firefox.com") return
                                    when (val action =
                                        TartarusFoxy.webChannelAction(raw)) {
                                        is TartarusFoxy.WebChannelAction.Reply ->
                                            post { evaluateJavascript(action.js, null) }
                                        is TartarusFoxy.WebChannelAction.Login -> {
                                            if (action.sessionToken == lastToken) return
                                            lastToken = action.sessionToken
                                            TartarusFoxy.browserSignIn(
                                                action.email.ifBlank { email },
                                                action.sessionToken,
                                                upstream
                                            )
                                        }
                                        null -> Unit
                                    }
                                }
                            },
                            "TartarusFxa"
                        )
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val host = request?.url?.host ?: return true
                                // Stay on Mozilla account pages.
                                return !(host == "accounts.firefox.com" ||
                                    host.endsWith(".firefox.com") ||
                                    host.endsWith(".mozilla.org") ||
                                    host.endsWith(".mozilla.com"))
                            }

                            override fun onPageStarted(
                                view: WebView?, url: String?,
                                favicon: android.graphics.Bitmap?
                            ) {
                                view?.evaluateJavascript(
                                    TartarusFoxy.WEB_CHANNEL_HOOK_JS, null
                                )
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                view?.evaluateJavascript(
                                    TartarusFoxy.WEB_CHANNEL_HOOK_JS, null
                                )
                            }
                        }
                    }
                }
            )
        }
    }

    // Open the core sign-in proxy and point the WebView at it BEFORE
    // the first page load, so the page exits via upstream (Sweden).
    LaunchedEffect(webView) {
        val view = webView ?: return@LaunchedEffect
        val address = TartarusFoxy.openSignInProxy(upstream)
        if (address != null &&
            WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
        ) {
            ProxyController.getInstance().setProxyOverride(
                ProxyConfig.Builder().addProxyRule(address).build(),
                { it.run() },
                {
                    proxySet = true
                    view.loadUrl(foxyBrowserSignInUrl(email))
                }
            )
        } else {
            view.loadUrl(foxyBrowserSignInUrl(email))
        }
    }
}

private fun foxyBrowserSignInUrl(email: String): String {
    val builder = Uri.parse("https://accounts.firefox.com/").buildUpon()
        .appendQueryParameter("context", "fx_desktop_v3")
        .appendQueryParameter("service", "sync")
        .appendQueryParameter("action", "email")
    if (email.isNotBlank()) builder.appendQueryParameter("email", email.trim())
    return builder.build().toString()
}

@Composable
private fun FoxySignInForm(
    email: String,
    password: String,
    onEmail: (String) -> Unit,
    onPassword: (String) -> Unit,
    onSignIn: () -> Unit
) {
    TextField(
        value = email,
        onValueChange = onEmail,
        label = { Text(stringResource(R.string.tartarus_foxy_email)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    TextField(
        value = password,
        onValueChange = onPassword,
        label = { Text(stringResource(R.string.tartarus_foxy_password)) },
        singleLine = true,
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth()
    )
    TextButton(
        onClick = onSignIn,
        enabled = email.isNotBlank() && password.isNotBlank()
    ) {
        Text(stringResource(R.string.tartarus_foxy_sign_in))
    }
}

/**
 * Split a leading flag emoji off a server name for the C2 tile
 * (flag on top, name below): "🇸🇪 Sweden ¹" -> ("🇸🇪", "Sweden ¹").
 * Names without a flag keep the full name and an empty flag.
 * Regional-indicator flags are two surrogate pairs (4 UTF-16 units).
 * Internal for unit tests.
 */
internal fun tartarusSplitFlagName(remarks: String): Pair<String, String> {
    val trimmed = remarks.trim()
    fun isRegionalIndicatorAt(index: Int): Boolean {
        if (index + 1 >= trimmed.length) return false
        val codePoint = Character.codePointAt(trimmed, index)
        return codePoint in 0x1F1E6..0x1F1FF
    }
    if (isRegionalIndicatorAt(0) && isRegionalIndicatorAt(2)) {
        val flag = trimmed.substring(0, 4)
        val name = trimmed.substring(4).trim()
        if (name.isNotEmpty()) return flag to name
    }
    return "" to trimmed
}


/** Design E server card at 80% scale (Matin, 2026-12-19): flag + full name (wraps, never ellipsized) + ping. */
@Composable
private fun TartarusServerCardE(
    row: ServerRowUiModel,
    isSelected: Boolean,
    isStarred: Boolean = false,
    onSelect: (String) -> Unit
) {
    val (flag, name) = tartarusSplitFlagName(row.remarks)
    val pingText = if (row.testDelayMillis == 0L) "— ms"
        else stringResource(R.string.server_test_delay_value, row.testDelayMillis)
    val gold = Color(0xFFE8B33D)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (isSelected) TartarusSelectedBg else TartarusCardBg)
            .border(
                width = if (isSelected) 2.dp else 1.dp,
                color = if (isSelected) gold else TartarusDivider,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable { onSelect(row.guid) }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = flag.ifEmpty { "🌍" }, fontSize = 16.sp, maxLines = 1)
        Column(modifier = Modifier.weight(1f).padding(start = 6.dp)) {
            if (isStarred) {
                Text(text = "⭐", fontSize = 10.sp, maxLines = 1)
            }
            TartarusBidiText(
                text = name,
                color = TartarusInk,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 3,
                overflow = TextOverflow.Visible
            )
            Text(
                text = if (isSelected) "✓ $pingText" else pingText,
                color = when {
                    row.testDelayMillis > 230 || row.testDelayMillis < 0 -> TartarusAlert
                    row.testDelayMillis > 0 -> TartarusGreen
                    isSelected -> gold
                    else -> TartarusMuted
                },
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.padding(top = 1.dp)
            )
        }
    }
}

/**
 * C2 mini square server tile (Servers tab, Matin's pick 2026-12-15,
 * test): flag on top, small bold name, tiny ping/status line.
 * Selected = gold border + gold-tinted background + check. Premium
 * privacy unchanged: name + ping only, tap selects, no edit/share.
 * Ping colors keep Matin's rule: green up to 230 ms, red above.
 */
@Composable
private fun TartarusServerTile(
    row: ServerRowUiModel,
    isSelected: Boolean,
    onSelect: (String) -> Unit
) {
    val (flag, name) = tartarusSplitFlagName(row.remarks)
    // Ping line is always rendered under the name so the tile never
    // jumps and the result is unmissable (Matin, 2026-12-15):
    // tested = '139 ms' (green <=230, red above, '-1 ms' on
    // failure), not tested yet = muted '— ms'.
    val pingText = if (row.testDelayMillis == 0L) {
        "— ms"
    } else {
        stringResource(R.string.server_test_delay_value, row.testDelayMillis)
    }
    val gold = Color(0xFFE8B33D)
    Column(
        modifier = Modifier
            .height(78.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (isSelected) TartarusSelectedBg else TartarusCardBg)
            .border(
                width = if (isSelected) 2.dp else 1.dp,
                color = if (isSelected) gold else TartarusDivider,
                shape = RoundedCornerShape(9.dp)
            )
            .clickable { onSelect(row.guid) }
            .padding(horizontal = 3.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = flag.ifEmpty { "🌍" },
            fontSize = 18.sp,
            lineHeight = 20.sp,
            maxLines = 1
        )
        TartarusBidiText(
            text = name,
            color = TartarusInk,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 3.dp)
        )
        Text(
            text = if (isSelected) "✓ $pingText" else pingText,
            color = when {
                row.testDelayMillis > 230 || row.testDelayMillis < 0 ->
                    TartarusAlert
                row.testDelayMillis > 0 -> TartarusGreen
                isSelected -> gold
                else -> TartarusMuted
            },
            fontSize = 9.5.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.padding(top = 2.dp)
        )
    }
}

/**
 * A white server row (Servers / Custom tabs), in the mockup's style:
 * name, address, then the protocol in orange with the ping in green on
 * the right; share and edit icons on the right. Tapping the row SELECTS
 * the server (the connect target); the pencil opens the stock profile
 * editor; the share icon copies the server link. No delete button: the
 * stock flow deletes only after a confirm dialog, which this screen
 * does not build — and panel servers are managed by the panel anyway.
 */
/**
 * A server row: name, then the address/description and the protocol +
 * ping. Tapping SELECTS it as the connect target; the pencil icon opens
 * the stock profile editor; the share icon copies the server link.
 * The selected row is unmistakable: a warm gold background plus a gold
 * check at the far right.
 *
 * [isPrivate] is for the panel (premium) servers: the user picks one,
 * but the address and protocol are never shown and the row cannot be
 * edited or shared (sharing would leak the config). Custom servers
 * keep the full detail + edit + share.
 */
@Composable
private fun TartarusServerRow(
    row: ServerRowUiModel,
    isSelected: Boolean,
    onSelect: ((String) -> Unit)?,
    onEdit: ((String, ProfileItem) -> Unit)? = null,
    onShare: ((String) -> Unit)? = null,
    isPrivate: Boolean = false
) {
    val pingText = if (row.testDelayMillis == 0L) {
        ""
    } else {
        stringResource(R.string.server_test_delay_value, row.testDelayMillis)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isSelected) TartarusSelectedBg else TartarusSurface)
            .then(
                if (onSelect != null) {
                    Modifier.clickable { onSelect(row.guid) }
                } else {
                    Modifier
                }
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                TartarusBidiText(
                    text = row.remarks,
                    color = TartarusInk,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!isPrivate && row.statistics.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = row.statistics,
                        color = TartarusMuted,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (row.typeDescription.isNotBlank() || pingText.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!isPrivate) {
                            Text(
                                text = row.typeDescription,
                                color = TartarusOrange,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                        if (pingText.isNotEmpty()) {
                            Text(
                                text = pingText,
                                // Matin's call: green up to 230 ms, red
                                // above it (no yellow — it reads badly).
                                color = if (row.testDelayMillis > 230) TartarusAlert else TartarusGreen,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
            if (!isPrivate && onShare != null) {
                IconButton(
                    onClick = { onShare(row.guid) },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_share_24dp),
                        contentDescription = stringResource(R.string.tartarus_share_server),
                        tint = TartarusMuted,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            if (!isPrivate && onEdit != null) {
                IconButton(
                    onClick = { onEdit(row.guid, row.profile) },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_edit_24dp),
                        contentDescription = stringResource(R.string.acc_edit),
                        tint = TartarusMuted,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            if (isSelected) {
                Icon(
                    painter = painterResource(R.drawable.ic_fab_check),
                    // Decorative: the gold background already marks the
                    // selection, and the pill names the selected server.
                    contentDescription = null,
                    tint = TartarusOrange,
                    modifier = Modifier
                        .size(36.dp)
                        .padding(7.dp)
                )
            }
        }
        HorizontalDivider(color = TartarusDivider, thickness = 1.dp)
    }
}


/**
 * The Tartarus-owned SoftEther node as one unmistakable card,
 * shared by Auto (top) and Manual (pinned above the country
 * groups): gold frame, clear "Tartarus Portal Server" label,
 * own-server hint, flag/country/health/ping, favorite star and
 * the gold selection check. Tapping selects it as the FreeGate
 * connect target, exactly like a Manual row.
 */
@Composable
private fun TartarusNodeCard(
    server: TartarusPanelSync.FreeServer,
    isSelected: Boolean,
    devicePingMs: Long?,
    isFavorite: Boolean = false,
    healthScore: Int? = null,
    onToggleFavorite: (String) -> Unit = {},
    onSelect: (String) -> Unit
) {
    val gold = Color(0xFFE8B33D)
    val pingMs = devicePingMs ?: server.ping?.toLong()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 10.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (isSelected) TartarusSelectedBg else TartarusCardBg)
            .border(
                width = if (isSelected) 2.dp else 1.dp,
                color = gold,
                shape = RoundedCornerShape(14.dp)
            )
            .clickable { onSelect(server.id) }
            .padding(horizontal = 14.dp, vertical = 11.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = TartarusFreeGate.countryFlagEmoji(server.countryCode)
                    .ifEmpty { "🌍" },
                fontSize = 24.sp,
                modifier = Modifier.padding(end = 10.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "★ " + stringResource(
                        R.string.tartarus_freegate_node_label
                    ),
                    color = TartarusInk,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = listOfNotNull(
                        server.name.takeIf {
                            it.isNotBlank() && it != "Tartarus Node"
                        },
                        server.country.takeIf { it.isNotBlank() },
                        "SoftEther TCP",
                        healthScore?.let {
                            stringResource(
                                R.string.tartarus_freegate_health, it
                            )
                        },
                    ).joinToString(" • "),
                    color = TartarusMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
                Text(
                    text = stringResource(
                        R.string.tartarus_freegate_node_hint
                    ),
                    color = TartarusMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp)
                )
            }
            Text(
                text = if (isFavorite) "★" else "☆",
                color = if (isFavorite) TartarusOrange else TartarusMuted,
                fontSize = 18.sp,
                modifier = Modifier
                    .clickable { onToggleFavorite(server.id) }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
            pingMs?.let { ms ->
                Text(
                    text = stringResource(
                        R.string.server_test_delay_value, ms
                    ),
                    color = if (ms > 230 || ms < 0) {
                        TartarusAlert
                    } else TartarusGreen,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 4.dp)
                )
            }
            if (isSelected) {
                Icon(
                    painter = painterResource(R.drawable.ic_fab_check),
                    contentDescription = null,
                    tint = TartarusOrange,
                    modifier = Modifier
                        .size(28.dp)
                        .padding(5.dp)
                )
            }
        }
    }
}

/**
 * A free VPN Gate server row: flag, name, country • OpenVPN transport,
 * then the score in orange with the ping on the right. The ping is the
 * device-measured one when a test ran (green up to 230 ms, red above),
 * otherwise the panel's ping from VPN Gate's feed. Tapping SELECTS it
 * as the OpenVPN connect target; there is no editor.
 */
@Composable
private fun TartarusFreeServerRow(
    server: TartarusPanelSync.FreeServer,
    isSelected: Boolean,
    devicePingMs: Long?,
    isFavorite: Boolean = false,
    healthScore: Int? = null,
    onToggleFavorite: (String) -> Unit = {},
    onSelect: (String) -> Unit
) {
    // Device-measured ping wins over the panel ping: the panel's value
    // comes from VPN Gate's feed (their network), not Matin's phone.
    val pingMs = devicePingMs ?: server.ping?.toLong()
    val pingText = pingMs?.let {
        stringResource(R.string.server_test_delay_value, it)
    }.orEmpty()
    val scoreText = server.score?.let {
        stringResource(R.string.tartarus_freegate_score, it)
    }.orEmpty()
    val transport = if (TartarusFreeGate.isTartarusNode(server)) {
        "SoftEther TCP"
    } else {
        listOfNotNull(
            "OpenVPN",
            server.proto?.takeIf { it.isNotBlank() }
        ).joinToString(" ")
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isSelected) TartarusSelectedBg else TartarusSurface)
            .clickable { onSelect(server.id) }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = TartarusFreeGate.countryFlagEmoji(server.countryCode),
                fontSize = 20.sp,
                modifier = Modifier.padding(end = 8.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                TartarusBidiText(
                    text = server.name,
                    color = TartarusInk,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = listOfNotNull(
                        server.country.takeIf { it.isNotBlank() },
                        transport,
                        healthScore?.let {
                            stringResource(R.string.tartarus_freegate_health, it)
                        },
                        scoreText.takeIf { it.isNotEmpty() }
                    ).joinToString(" • "),
                    color = TartarusMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = if (isFavorite) "★" else "☆",
                color = if (isFavorite) TartarusOrange else TartarusMuted,
                fontSize = 18.sp,
                modifier = Modifier
                    .clickable { onToggleFavorite(server.id) }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
            if (pingText.isNotEmpty()) {
                Text(
                    text = pingText,
                    // Matin's call: green up to 230 ms, red above it
                    // (no yellow — it reads badly).
                    color = if ((pingMs ?: 0) > 230 || (pingMs ?: 0) < 0) TartarusAlert else TartarusGreen,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
            if (isSelected) {
                Icon(
                    painter = painterResource(R.drawable.ic_fab_check),
                    contentDescription = null,
                    tint = TartarusOrange,
                    modifier = Modifier
                        .size(28.dp)
                        .padding(5.dp)
                )
            }
        }
        HorizontalDivider(color = TartarusDivider, thickness = 1.dp)
    }
}
