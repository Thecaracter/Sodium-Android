package id.sodium.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import id.sodium.android.BuildConfig
import id.sodium.android.ui.theme.NaBg
import id.sodium.android.ui.theme.NaBorder
import id.sodium.android.ui.theme.NaChrome
import id.sodium.android.ui.theme.NaMuted
import id.sodium.android.ui.theme.NaRaised

/**
 * Sodium main layout (desktop parity, adapted for phone):
 * - Wide (tablet, >= 600dp): left rail 76px like desktop, topbar 44px.
 * - Phone: topbar 44px + bottom bar 64px (Sodium's mobile adaptation).
 * - No service selected (first run): the Welcome screen, never an
 *   auto-opened WhatsApp.
 */
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onRequestNotificationPermission: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val currentRoute = navController.currentBackStackEntryAsState().value?.destination?.route
    val context = LocalContext.current

    var showAdd by remember { mutableStateOf(false) }
    var showMute by remember { mutableStateOf(false) }
    var showInbox by remember { mutableStateOf(false) }
    var showDownloads by remember { mutableStateOf(false) }
    var showAgent by remember { mutableStateOf(false) }
    var showUpdate by remember { mutableStateOf(false) }
    val agentRunning by viewModel.agentEngine.running.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val updateAvailable = updateState is UpdateState.Available ||
        updateState is UpdateState.ReadyToInstall ||
        updateState is UpdateState.Downloading

    LaunchedEffect(
        uiState.notificationsEnabled,
        uiState.hasNotificationPermission,
        uiState.notificationPermissionAsked,
    ) {
        if (
            uiState.notificationsEnabled &&
            !uiState.hasNotificationPermission &&
            !uiState.notificationPermissionAsked
        ) {
            viewModel.markNotificationPermissionAsked()
            onRequestNotificationPermission()
        }
    }

    // Automatic check only surfaces when an update IS available:
    // show the dialog once per detected update, never when up to
    // date and never again until a new check runs.
    LaunchedEffect(updateState) {
        if (updateState is UpdateState.Available) showUpdate = true
    }

    // PIN lock gates everything until unlocked (cold start only).
    if (uiState.isLocked) {
        PinLockScreen(onUnlock = viewModel::unlock)
        return
    }

    val goHome: (String) -> Unit = { serviceId ->
        viewModel.selectService(serviceId)
        if (currentRoute != "home") {
            navController.navigate("home") {
                popUpTo("home") { inclusive = false }
                launchSingleTop = true
            }
        }
    }
    val goSettings: () -> Unit = {
        navController.navigate("settings") { launchSingleTop = true }
    }
    val topBar: @Composable () -> Unit = {
        SodiumTopBar(
            uiState = uiState,
            onReload = viewModel::reloadActive,
            onZoomIn = { viewModel.setZoomForCurrent(zoomStep(uiState.currentService?.zoom ?: 1f, up = true)) },
            onZoomOut = { viewModel.setZoomForCurrent(zoomStep(uiState.currentService?.zoom ?: 1f, up = false)) },
            onZoomReset = viewModel::resetZoomForCurrent,
            onMuteClick = { showMute = true },
            onInboxClick = { showInbox = true },
            onDownloadsClick = { showDownloads = true },
            onCheckUpdate = {
                viewModel.checkAppUpdate()
                showUpdate = true
            },
            versionName = BuildConfig.VERSION_NAME,
            onAgentClick = { showAgent = true },
            agentRunning = agentRunning,
            updateAvailable = updateAvailable,
        )
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(NaBg),
    ) {
        val wide = maxWidth >= 600.dp
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                SodiumRail(
                    uiState = uiState,
                    onSelect = goHome,
                    onAdd = { showAdd = true },
                    onSettings = goSettings,
                    currentRoute = currentRoute,
                )
                Column(Modifier.weight(1f)) {
                    topBar()
                    MainNavHost(
                        uiState = uiState,
                        viewModel = viewModel,
                        navController = navController,
                        onRequestNotificationPermission = onRequestNotificationPermission,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                topBar()
                MainNavHost(
                    uiState = uiState,
                    viewModel = viewModel,
                    navController = navController,
                    onRequestNotificationPermission = onRequestNotificationPermission,
                    modifier = Modifier.weight(1f),
                )
                SodiumBottomBar(
                    uiState = uiState,
                    onSelect = goHome,
                    onAdd = { showAdd = true },
                    onSettings = goSettings,
                    currentRoute = currentRoute,
                )
            }
        }
    }

    if (showAdd) {
        AddServiceDialog(
            onDismiss = { showAdd = false },
            onAdd = { service ->
                showAdd = false
                viewModel.addService(service)
            },
            onSkip = viewModel::markOnboardingComplete,
        )
    }
    if (showMute) {
        MuteDialog(
            isMuted = uiState.isMuted,
            muteUntilMs = uiState.muteUntilMs,
            onDismiss = { showMute = false },
            onSelect = viewModel::setMuteUntil,
        )
    }
    if (showInbox) {
        InboxDialog(
            items = uiState.inboxItems,
            onDismiss = { showInbox = false },
            onOpen = { viewModel.selectService(it) },
            onMarkRead = viewModel::markInboxRead,
        )
    }
    if (showDownloads) {
        DownloadsDialog(
            records = uiState.downloads,
            totalBytes = uiState.downloadStorageBytes,
            notice = viewModel.downloadNotice.collectAsStateWithLifecycle().value,
            onDismiss = {
                showDownloads = false
                viewModel.markDownloadsSeen()
            },
            onOpen = viewModel::openDownload,
            onShare = viewModel::shareDownload,
            onSaveToSystem = viewModel::saveDownloadToSystem,
            onDelete = viewModel::deleteDownload,
            onCancel = { viewModel.cancelDownload(it.id) },
            onRedownload = viewModel::redownload,
            onDeleteAll = viewModel::deleteAllDownloads,
            onClearNotice = viewModel::clearDownloadNotice,
        )
    }
    if (showAgent) {
        AgentPanel(
            viewModel = viewModel,
            onDismiss = { showAgent = false },
            onOpenSettings = {
                showAgent = false
                goSettings()
            },
        )
    }
    if (showUpdate) {
        UpdateDialog(
            state = updateState,
            currentVersion = BuildConfig.VERSION_NAME,
            onCheck = viewModel::checkAppUpdate,
            onDownload = viewModel::downloadAppUpdate,
            onCancelDownload = viewModel::cancelUpdateDownload,
            onInstall = viewModel::startAppUpdateInstall,
            onOpenInstallSettings = viewModel::openAppInstallSettings,
            onOpenReleasesPage = { viewModel.openReleasesPage(context) },
            onDismiss = {
                showUpdate = false
                // Dismissing the dialog keeps the topbar dot: the
                // update is still available until installed.
                if (updateState is UpdateState.UpToDate ||
                    updateState is UpdateState.Failed
                ) {
                    viewModel.dismissUpdate()
                }
            },
        )
    }
}

@Composable
private fun MainNavHost(
    uiState: MainUiState,
    viewModel: MainViewModel,
    navController: NavHostController,
    onRequestNotificationPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize()) {
        NavHost(navController = navController, startDestination = "home") {
            composable("home") {
                if (uiState.isReady && uiState.currentServiceId.isNotEmpty()) {
                    ServiceWebViews(
                        uiState = uiState,
                        viewModel = viewModel,
                        visible = true,
                    )
                } else if (uiState.isReady) {
                    WelcomeScreen(
                        onAddService = viewModel::addService,
                        onSkip = viewModel::markOnboardingComplete,
                    )
                }
            }
            composable("settings") {
                SettingsScreen(
                    uiState = uiState,
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onRequestNotificationPermission = onRequestNotificationPermission,
                )
            }
        }
    }
}

/** Desktop sidebar: 76px vertical rail, services, + button, settings gear at the bottom. */
@Composable
private fun SodiumRail(
    uiState: MainUiState,
    onSelect: (String) -> Unit,
    onAdd: () -> Unit,
    onSettings: () -> Unit,
    currentRoute: String?,
) {
    Column(
        modifier = Modifier
            .width(76.dp)
            .fillMaxHeight()
            .background(NaChrome)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            for (service in uiState.enabledServices) {
                ServiceTile(
                    service = service,
                    unreadCount = uiState.unread[service.id] ?: 0,
                    active = currentRoute == "home" && uiState.currentServiceId == service.id,
                    showName = uiState.showNames,
                    iconSizePx = uiState.iconSizePx,
                    pillHorizontal = false,
                    onClick = { onSelect(service.id) },
                )
                Spacer(Modifier.height(8.dp))
            }
            AddButton(onClick = onAdd)
        }
        Spacer(Modifier.height(8.dp))
        IconButton(
            onClick = onSettings,
            modifier = Modifier
                .size(44.dp)
                .background(NaRaised, RoundedCornerShape(14.dp))
                .border(1.dp, NaBorder, RoundedCornerShape(14.dp)),
        ) {
            Icon(Icons.Default.Settings, contentDescription = "Pengaturan", tint = NaMuted)
        }
    }
}

/** Phone adaptation: 64px bottom bar, services scroll horizontally. */
@Composable
private fun SodiumBottomBar(
    uiState: MainUiState,
    onSelect: (String) -> Unit,
    onAdd: () -> Unit,
    onSettings: () -> Unit,
    currentRoute: String?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(NaChrome)
            // Release blocker (user report 2026-12-06, itel P661N,
            // 3-button nav): with enableEdgeToEdge() the window draws
            // behind the system bars, so without this the bar — and
            // its tiles — sat under the Android navigation buttons,
            // cut in half and untappable. navigationBarsPadding lifts
            // the whole bar above the system navigation, on 3-button
            // nav and on gesture nav (where the inset is 0 / small).
            // It sits inside the background so the inset strip keeps
            // the chrome colour; the 64dp height is the bar itself.
            .navigationBarsPadding()
            .height(64.dp)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (service in uiState.enabledServices) {
                ServiceTile(
                    service = service,
                    unreadCount = uiState.unread[service.id] ?: 0,
                    active = currentRoute == "home" && uiState.currentServiceId == service.id,
                    showName = false,
                    iconSizePx = uiState.iconSizePx,
                    pillHorizontal = true,
                    onClick = { onSelect(service.id) },
                )
                Spacer(Modifier.width(8.dp))
            }
            AddButton(onClick = onAdd)
        }
        Spacer(Modifier.width(8.dp))
        IconButton(
            onClick = onSettings,
            modifier = Modifier
                .size(44.dp)
                .background(NaRaised, RoundedCornerShape(14.dp))
                .border(1.dp, NaBorder, RoundedCornerShape(14.dp)),
        ) {
            Icon(Icons.Default.Settings, contentDescription = "Pengaturan", tint = NaMuted)
        }
    }
}

/** Desktop "+" button: 44px, dashed border, muted "+" — opens the picker. */
@Composable
private fun AddButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .dashedBorder(NaMuted, 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        IconButton(onClick = onClick, modifier = Modifier.size(44.dp)) {
            Text("+", color = NaMuted, fontSize = 22.sp)
        }
    }
}

private fun Modifier.dashedBorder(color: Color, cornerRadius: Dp): Modifier =
    drawBehind {
        val stroke = Stroke(
            width = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f), 0f),
        )
        drawRoundRect(
            color = color,
            style = stroke,
            cornerRadius = CornerRadius(cornerRadius.toPx()),
        )
    }
