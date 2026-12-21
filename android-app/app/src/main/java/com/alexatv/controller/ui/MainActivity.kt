package com.alexatv.controller.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alexatv.controller.model.AppSlot
import com.alexatv.controller.model.ReleaseUpdateInfo
import com.alexatv.controller.model.TvCommand
import com.alexatv.controller.model.UpdateCheckInterval
import com.alexatv.controller.model.UpdatePhase
import com.alexatv.controller.ui.screens.AppsMappingScreen
import com.alexatv.controller.ui.screens.CommandsTestScreen
import com.alexatv.controller.ui.screens.ConnectionConfigScreen
import com.alexatv.controller.ui.screens.DashboardScreen
import com.alexatv.controller.ui.screens.PermissionsScreen
import com.alexatv.controller.ui.screens.UpdatesScreen
import com.alexatv.controller.ui.theme.AlexaTvTheme
import com.alexatv.controller.ui.theme.TvBackground
import com.alexatv.controller.ui.theme.TvSurface

enum class AppTab(val label: String, val icon: ImageVector) {
    DASHBOARD("Panel", Icons.Rounded.Dashboard),
    COMMANDS("Comandos", Icons.Rounded.SettingsRemote),
    APPS("Apps", Icons.Rounded.Apps),
    PERMISSIONS("Permisos", Icons.Rounded.Security),
    CONNECTION("Conexión", Icons.Rounded.Settings),
    UPDATES("Updates", Icons.Rounded.SystemUpdate)
}

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private val requestedTabState = mutableStateOf(AppTab.DASHBOARD)

    private val requestNotificationsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshDiagnosticsAndApps()
        viewModel.notifyMessage(
            if (granted) "Permiso de notificaciones concedido."
            else "Permiso de notificaciones denegado. Puedes activarlo en Ajustes."
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyTabFromIntent(intent)

        setContent {
            AlexaTvTheme {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                val requestedTab by requestedTabState
                AlexaTvControllerApp(
                    state = state,
                    selectedTab = requestedTab,
                    onSelectTab = { requestedTabState.value = it },
                    onToggleService = { handleToggleService(state) },
                    onTestConnection = { viewModel.testConnection() },
                    onRefresh = { viewModel.refreshDiagnosticsAndApps() },
                    onClearLogs = { viewModel.clearLogs() },
                    onRunCommand = { cmd, payload -> viewModel.executeLocalCommand(cmd, payload) },
                    onSaveConfig = { url, name, boot ->
                        viewModel.saveConnectionSettings(url, name, boot)
                    },
                    onRegisterDevice = { url, name, boot, pairing ->
                        viewModel.registerDevice(url, name, boot, pairing)
                    },
                    onUnregisterDevice = { viewModel.unregisterDevice() },
                    onSelectAppPackage = { slot, pkg ->
                        viewModel.setManualAppMapping(slot, pkg)
                    },
                    onRequestNotifications = { requestNotificationPermission() },
                    onOpenOverlaySettings = { openOverlaySettings() },
                    onOpenBatterySettings = { openBatteryOptimizationSettings() },
                    onOpenAccessibilitySettings = {
                        launchSettingsIntent(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                            "No se pudo abrir Accesibilidad en este firmware."
                        )
                    },
                    onOpenNotificationListenerSettings = {
                        launchSettingsIntent(
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                            "Este firmware no expone el menú de Acceso a Notificaciones."
                        )
                    },
                    onOpenInstallUnknownAppsSettings = { openInstallUnknownAppsSettings() },
                    onOpenAppInfoSettings = { openAppInfoSettings() },
                    onStartRemotePairing = { viewModel.startRemotePairing() },
                    onConfirmRemotePairingPin = { pin -> viewModel.confirmRemotePairingPin(pin) },
                    onUnpairRemote = { viewModel.unpairRemoteControl() },
                    onCheckUpdatesNow = { viewModel.checkForUpdatesNow() },
                    onDownloadUpdate = { release -> viewModel.downloadUpdate(release) },
                    onInstallDownloadedUpdate = { apkPath -> installDownloadedApk(apkPath) },
                    onSaveUpdateSettings = { enabled, interval, url ->
                        viewModel.saveUpdateSettings(enabled, interval, url)
                    },
                    onConsumeMessage = { viewModel.consumeMessage() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        applyTabFromIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshDiagnosticsAndApps()
    }

    private fun applyTabFromIntent(intent: Intent?) {
        val target = intent?.getStringExtra(EXTRA_OPEN_TAB) ?: return
        AppTab.entries.firstOrNull { it.name.equals(target, ignoreCase = true) }?.let {
            requestedTabState.value = it
        }
    }

    private fun handleToggleService(state: MainUiState) {
        if (!state.serviceRunning &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !state.diagnostics.postNotificationsGranted
        ) {
            requestNotificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        viewModel.toggleService()
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestNotificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openAppInfoSettings()
        }
    }

    private fun openOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        launchSettingsIntent(
            intent,
            "No se pudo abrir 'Mostrar sobre otras apps'. Revisa Ajustes → Aplicaciones.",
            fallbackIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        )
    }

    @SuppressLint("BatteryLife")
    private fun openBatteryOptimizationSettings() {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName")
        )
        launchSettingsIntent(
            intent,
            "No se pudo abrir la exención de batería en este firmware.",
            fallbackIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        )
    }

    private fun openInstallUnknownAppsSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:$packageName")
        )
        launchSettingsIntent(
            intent,
            "No se pudo abrir 'Instalar apps desconocidas'. Revisa Ajustes → Aplicaciones.",
            fallbackIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        )
    }

    private fun installDownloadedApk(apkPath: String) {
        if (!packageManager.canRequestPackageInstalls()) {
            viewModel.notifyMessage("Primero autoriza 'Instalar apps desconocidas' para esta aplicación.")
            openInstallUnknownAppsSettings()
            return
        }
        val installIntent = viewModel.buildUpdateInstallIntent(apkPath)
        if (installIntent == null) {
            viewModel.notifyMessage("El archivo APK descargado ya no existe. Descárgalo de nuevo.")
            return
        }
        launchSettingsIntent(
            installIntent,
            "No se pudo abrir el instalador de paquetes de Android."
        )
    }

    private fun openAppInfoSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$packageName")
        )
        launchSettingsIntent(intent, "No se pudo abrir Información de la aplicación.")
    }

    private fun launchSettingsIntent(
        primaryIntent: Intent,
        errorMessage: String,
        fallbackIntent: Intent? = null
    ) {
        runCatching { startActivity(primaryIntent) }
            .recoverCatching {
                if (fallbackIntent != null) startActivity(fallbackIntent) else throw it
            }
            .onFailure {
                viewModel.notifyMessage(errorMessage)
            }
    }

    companion object {
        const val EXTRA_OPEN_TAB = "extra_open_tab"
    }
}

@Composable
private fun AlexaTvControllerApp(
    state: MainUiState,
    selectedTab: AppTab,
    onSelectTab: (AppTab) -> Unit,
    onToggleService: () -> Unit,
    onTestConnection: () -> Unit,
    onRefresh: () -> Unit,
    onClearLogs: () -> Unit,
    onRunCommand: (TvCommand, Map<String, String>) -> Unit,
    onSaveConfig: (String, String, Boolean) -> Unit,
    onRegisterDevice: (String, String, Boolean, String) -> Unit,
    onUnregisterDevice: () -> Unit,
    onSelectAppPackage: (AppSlot, String?) -> Unit,
    onRequestNotifications: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenNotificationListenerSettings: () -> Unit,
    onOpenInstallUnknownAppsSettings: () -> Unit,
    onOpenAppInfoSettings: () -> Unit,
    onStartRemotePairing: () -> Unit,
    onConfirmRemotePairingPin: (String) -> Unit,
    onUnpairRemote: () -> Unit,
    onCheckUpdatesNow: () -> Unit,
    onDownloadUpdate: (ReleaseUpdateInfo) -> Unit,
    onInstallDownloadedUpdate: (String) -> Unit,
    onSaveUpdateSettings: (Boolean, UpdateCheckInterval, String) -> Unit,
    onConsumeMessage: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val hasPendingUpdate = state.updateState.phase == UpdatePhase.UPDATE_AVAILABLE ||
        state.updateState.phase == UpdatePhase.READY_TO_INSTALL

    LaunchedEffect(state.userMessage) {
        val message = state.userMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        onConsumeMessage()
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWideScreen = maxWidth >= 700.dp

        Scaffold(
            containerColor = TvBackground,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                if (!isWideScreen) {
                    ScrollableTabRow(
                        selectedTabIndex = selectedTab.ordinal,
                        containerColor = TvSurface,
                        edgePadding = 8.dp
                    ) {
                        AppTab.entries.forEach { tab ->
                            Tab(
                                selected = selectedTab == tab,
                                onClick = { onSelectTab(tab) },
                                text = { Text(tab.label) },
                                icon = {
                                    TabIconWithUpdateBadge(
                                        tab = tab,
                                        showBadge = tab == AppTab.UPDATES && hasPendingUpdate
                                    )
                                }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (isWideScreen) {
                    NavigationRail(containerColor = TvSurface) {
                        AppTab.entries.forEach { tab ->
                            NavigationRailItem(
                                selected = selectedTab == tab,
                                onClick = { onSelectTab(tab) },
                                icon = {
                                    TabIconWithUpdateBadge(
                                        tab = tab,
                                        showBadge = tab == AppTab.UPDATES && hasPendingUpdate
                                    )
                                },
                                label = { Text(tab.label) }
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (selectedTab) {
                        AppTab.DASHBOARD -> DashboardScreen(
                            state = state,
                            onToggleService = onToggleService,
                            onTestConnection = onTestConnection,
                            onRefresh = onRefresh,
                            onClearLogs = onClearLogs,
                            onOpenPermissions = { onSelectTab(AppTab.PERMISSIONS) },
                            onOpenUpdates = { onSelectTab(AppTab.UPDATES) }
                        )
                        AppTab.COMMANDS -> CommandsTestScreen(
                            state = state,
                            onRunCommand = onRunCommand
                        )
                        AppTab.APPS -> AppsMappingScreen(
                            state = state,
                            onSelectPackage = onSelectAppPackage,
                            onRefresh = onRefresh
                        )
                        AppTab.PERMISSIONS -> PermissionsScreen(
                            state = state,
                            onRequestNotifications = onRequestNotifications,
                            onOpenOverlaySettings = onOpenOverlaySettings,
                            onOpenBatterySettings = onOpenBatterySettings,
                            onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                            onOpenNotificationListenerSettings = onOpenNotificationListenerSettings,
                            onOpenInstallUnknownAppsSettings = onOpenInstallUnknownAppsSettings,
                            onOpenAppInfoSettings = onOpenAppInfoSettings,
                            onStartRemotePairing = onStartRemotePairing,
                            onConfirmRemotePairingPin = onConfirmRemotePairingPin,
                            onUnpairRemote = onUnpairRemote,
                            onRefresh = onRefresh
                        )
                        AppTab.CONNECTION -> ConnectionConfigScreen(
                            state = state,
                            onSaveConfig = onSaveConfig,
                            onRegisterDevice = onRegisterDevice,
                            onUnregisterDevice = onUnregisterDevice,
                            onTestConnection = onTestConnection
                        )
                        AppTab.UPDATES -> UpdatesScreen(
                            state = state,
                            onCheckNow = onCheckUpdatesNow,
                            onDownloadUpdate = onDownloadUpdate,
                            onInstallDownloaded = onInstallDownloadedUpdate,
                            onSaveUpdateSettings = onSaveUpdateSettings,
                            onOpenInstallPermissionSettings = onOpenInstallUnknownAppsSettings
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TabIconWithUpdateBadge(tab: AppTab, showBadge: Boolean) {
    if (showBadge) {
        BadgedBox(badge = { Badge() }) {
            Icon(tab.icon, contentDescription = tab.label)
        }
    } else {
        Icon(tab.icon, contentDescription = tab.label)
    }
}
