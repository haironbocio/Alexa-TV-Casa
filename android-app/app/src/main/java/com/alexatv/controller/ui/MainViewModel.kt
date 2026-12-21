package com.alexatv.controller.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.alexatv.controller.AlexaTvApplication
import com.alexatv.controller.BuildConfig
import com.alexatv.controller.model.AlexaIntegrationState
import com.alexatv.controller.model.AppSlot
import com.alexatv.controller.model.AppSlotMapping
import com.alexatv.controller.model.CommandExecutionResult
import com.alexatv.controller.model.CommandLogEntry
import com.alexatv.controller.model.ConnectionConfig
import com.alexatv.controller.model.ConnectionState
import com.alexatv.controller.model.IncomingCommandRequest
import com.alexatv.controller.model.InstalledAppInfo
import com.alexatv.controller.model.PermissionDiagnostics
import com.alexatv.controller.model.ReleaseUpdateInfo
import com.alexatv.controller.model.ServerHealthState
import com.alexatv.controller.model.TvCommand
import com.alexatv.controller.model.UpdateCheckInterval
import com.alexatv.controller.model.UpdateConfig
import com.alexatv.controller.model.UpdateUiState
import com.alexatv.controller.network.RegisterDeviceOutcome
import com.alexatv.controller.remote.RemoteControlStatus
import com.alexatv.controller.services.ControllerForegroundService
import com.alexatv.controller.services.TvAccessibilityService
import com.alexatv.controller.services.TvMediaNotificationListenerService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class MainUiState(
    val serviceRunning: Boolean = false,
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val serverHealth: ServerHealthState = ServerHealthState(),
    val alexaState: AlexaIntegrationState = AlexaIntegrationState(),
    val commandLogs: List<CommandLogEntry> = emptyList(),
    val config: ConnectionConfig = ConnectionConfig(),
    val diagnostics: PermissionDiagnostics = PermissionDiagnostics(),
    val appMappings: List<AppSlotMapping> = emptyList(),
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val isTestingConnection: Boolean = false,
    val isRegisteringDevice: Boolean = false,
    val accessibilityConnected: Boolean = false,
    val mediaListenerConnected: Boolean = false,
    val remoteControlStatus: RemoteControlStatus = RemoteControlStatus(),
    val lastCommandResult: CommandExecutionResult? = null,
    val updateConfig: UpdateConfig = UpdateConfig(),
    val updateState: UpdateUiState = UpdateUiState(
        currentVersionCode = BuildConfig.VERSION_CODE,
        currentVersionName = BuildConfig.VERSION_NAME
    ),
    val userMessage: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as AlexaTvApplication
    private val configStore = app.configStore
    private val stateStore = app.stateStore
    private val diagnosticsProvider = app.diagnosticsProvider
    private val appDiscovery = app.appDiscoveryController
    private val connectionTester = app.connectionTester
    private val deviceApiClient = app.deviceApiClient
    private val remoteClient = app.remoteClient
    private val commandDispatcher = app.commandDispatcher
    private val updateManager = app.updateManager
    private val updateScheduler = app.updateScheduler

    private val _config = MutableStateFlow(configStore.loadConfig())
    private val _updateConfig = MutableStateFlow(configStore.loadUpdateConfig())
    private val _diagnostics = MutableStateFlow(diagnosticsProvider.collect())
    private val _appMappings = MutableStateFlow<List<AppSlotMapping>>(emptyList())
    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    private val _isTestingConnection = MutableStateFlow(false)
    private val _isRegisteringDevice = MutableStateFlow(false)
    private val _lastCommandResult = MutableStateFlow<CommandExecutionResult?>(null)
    private val _userMessage = MutableStateFlow<String?>(null)

    private val serviceFlow = combine(
        stateStore.serviceRunning,
        stateStore.connectionState,
        stateStore.serverHealth,
        stateStore.alexaState,
        stateStore.commandLogs
    ) { running, conn, server, alexa, logs ->
        ServiceSlice(running, conn, server, alexa, logs)
    }

    private val localFlow = combine(
        _config,
        _diagnostics,
        _appMappings,
        _installedApps,
        combine(_isTestingConnection, _isRegisteringDevice) { testing, registering -> testing to registering }
    ) { cfg, diag, mappings, installed, flags ->
        LocalSlice(cfg, diag, mappings, installed, flags.first, flags.second)
    }

    private val phase3Flow = combine(
        TvAccessibilityService.isConnected,
        TvMediaNotificationListenerService.isConnected,
        remoteClient.status,
        _lastCommandResult,
        combine(_updateConfig, stateStore.updateState) { cfg, st -> cfg to st }
    ) { a11y, media, remoteSt, lastCmd, upd ->
        Phase3Slice(a11y, media, remoteSt, lastCmd, upd.first, upd.second)
    }

    val uiState: StateFlow<MainUiState> = combine(
        serviceFlow,
        localFlow,
        phase3Flow,
        _userMessage
    ) { svc, loc, p3, msg ->
        MainUiState(
            serviceRunning = svc.running,
            connectionState = svc.connectionState,
            serverHealth = svc.serverHealth,
            alexaState = svc.alexaState,
            commandLogs = svc.logs,
            config = loc.config,
            diagnostics = loc.diagnostics,
            appMappings = loc.appMappings,
            installedApps = loc.installedApps,
            isTestingConnection = loc.isTestingConnection,
            isRegisteringDevice = loc.isRegisteringDevice,
            accessibilityConnected = p3.accessibilityConnected,
            mediaListenerConnected = p3.mediaListenerConnected,
            remoteControlStatus = p3.remoteControlStatus,
            lastCommandResult = p3.lastCommandResult,
            updateConfig = p3.updateConfig,
            updateState = p3.updateState,
            userMessage = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MainUiState(
            config = _config.value,
            diagnostics = _diagnostics.value,
            updateConfig = _updateConfig.value
        )
    )

    init {
        refreshDiagnosticsAndApps()
        runSilentStartupUpdateCheck()
    }

    private fun runSilentStartupUpdateCheck() {
        val updCfg = configStore.loadUpdateConfig()
        if (!updCfg.autoCheckEnabled) return
        viewModelScope.launch {
            updateManager.checkForUpdates(source = "Inicio")
            _updateConfig.value = configStore.loadUpdateConfig()
        }
    }

    fun startRemotePairing() {
        viewModelScope.launch {
            val res = remoteClient.startPairing()
            _userMessage.value = res.fold(
                onSuccess = { it },
                onFailure = { it.message ?: "No se pudo iniciar el emparejamiento del control nativo." }
            )
        }
    }

    fun confirmRemotePairingPin(pin: String) {
        viewModelScope.launch {
            val res = remoteClient.confirmPairingPin(pin)
            _userMessage.value = res.fold(
                onSuccess = { it },
                onFailure = { it.message ?: "PIN incorrecto o sesión expirada." }
            )
        }
    }

    fun unpairRemoteControl() {
        remoteClient.unpair()
        _userMessage.value = "Control remoto nativo desvinculado."
    }

    fun refreshDiagnosticsAndApps() {
        viewModelScope.launch {
            val diag = withContext(Dispatchers.IO) { diagnosticsProvider.collect() }
            val installed = withContext(Dispatchers.IO) { appDiscovery.getInstalledLaunchableApps() }
            val mappings = withContext(Dispatchers.IO) { appDiscovery.resolveAllSlotMappings(installed) }
            _diagnostics.value = diag
            _installedApps.value = installed
            _appMappings.value = mappings
            _config.value = configStore.loadConfig()
            _updateConfig.value = configStore.loadUpdateConfig()
        }
    }

    fun toggleService() {
        val currentlyRunning = stateStore.serviceRunning.value
        if (currentlyRunning) {
            ControllerForegroundService.stop(app)
            _userMessage.value = "Servicio detenido."
        } else {
            ControllerForegroundService.start(app)
            _userMessage.value = "Servicio en segundo plano iniciado."
        }
    }

    fun executeLocalCommand(command: TvCommand, payload: Map<String, String> = emptyMap()) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                commandDispatcher.dispatch(
                    request = IncomingCommandRequest(
                        commandId = UUID.randomUUID().toString(),
                        command = command.name,
                        source = "Prueba Local",
                        payload = payload
                    ),
                    fromBackground = false
                )
            }
            _lastCommandResult.value = result
            _userMessage.value = "${result.status.name}: ${result.message}"
        }
    }

    fun testConnection() {
        if (_isTestingConnection.value) return
        val currentConfig = configStore.loadConfig()
        _config.value = currentConfig

        viewModelScope.launch {
            _isTestingConnection.value = true
            stateStore.setConnectionState(ConnectionState.CONNECTING)

            val result = connectionTester.testServerStatus(
                baseUrl = currentConfig.serverBaseUrl,
                bearerToken = configStore.getDeviceToken()
            )
            val now = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

            stateStore.updateServerHealth(
                ServerHealthState(
                    reachable = result.success,
                    statusText = result.statusText,
                    latencyMs = result.latencyMs,
                    lastCheckedAt = now
                )
            )
            stateStore.updateAlexaState(
                AlexaIntegrationState(
                    configured = result.alexaConfigured,
                    statusText = result.alexaStatusText
                )
            )
            stateStore.setConnectionState(
                if (result.success) ConnectionState.CONNECTED else ConnectionState.ERROR
            )
            stateStore.appendLog(
                CommandLogEntry(
                    command = "TEST_CONNECTION",
                    source = "Panel",
                    success = result.success,
                    detail = buildString {
                        append(result.statusText)
                        result.latencyMs?.let { append(" (${it} ms)") }
                    }
                )
            )

            _userMessage.value = result.statusText
            _isTestingConnection.value = false
        }
    }

    fun saveConnectionSettings(
        serverBaseUrl: String,
        deviceName: String,
        autoStartOnBoot: Boolean
    ) {
        val trimmed = serverBaseUrl.trim()
        if (trimmed.isNotEmpty() && !trimmed.startsWith("https://")) {
            _userMessage.value = "Por seguridad, la URL del backend debe comenzar con https://"
            return
        }
        val updated = configStore.saveConnectionSettings(
            serverBaseUrl = trimmed,
            deviceName = deviceName,
            autoStartOnBoot = autoStartOnBoot
        )
        _config.value = updated
        stateStore.appendLog(
            CommandLogEntry(
                command = "CONFIG_UPDATED",
                source = "Configuración",
                success = true,
                detail = "Configuración guardada (${updated.deviceName}, URL: ${updated.serverBaseUrl.ifBlank { "sin definir" }})."
            )
        )
        if (stateStore.serviceRunning.value && updated.isRegistered) {
            ControllerForegroundService.reconnect(app)
        }
        _userMessage.value = "Configuración guardada de forma segura."
    }

    fun registerDevice(
        serverBaseUrl: String,
        deviceName: String,
        autoStartOnBoot: Boolean,
        pairingKey: String
    ) {
        if (_isRegisteringDevice.value) return
        val trimmedUrl = serverBaseUrl.trim()
        if (!trimmedUrl.startsWith("https://")) {
            _userMessage.value = "Introduce una URL HTTPS válida del backend antes de registrar."
            return
        }
        val updatedConfig = configStore.saveConnectionSettings(
            serverBaseUrl = trimmedUrl,
            deviceName = deviceName,
            autoStartOnBoot = autoStartOnBoot
        )
        _config.value = updatedConfig

        viewModelScope.launch {
            _isRegisteringDevice.value = true
            val diag = withContext(Dispatchers.IO) { diagnosticsProvider.collect() }
            val outcome = deviceApiClient.registerDevice(
                baseUrl = updatedConfig.serverBaseUrl,
                pairingKey = pairingKey,
                deviceId = updatedConfig.deviceId,
                deviceName = updatedConfig.deviceName,
                diagnostics = diag,
                appVersion = BuildConfig.VERSION_NAME
            )
            when (outcome) {
                is RegisterDeviceOutcome.Success -> {
                    configStore.saveRegistration(outcome.deviceId, outcome.deviceToken)
                    _config.value = configStore.loadConfig()
                    stateStore.appendLog(
                        CommandLogEntry(
                            command = "DEVICE_REGISTERED",
                            source = "Seguridad",
                            success = true,
                            detail = "TV Box '${outcome.deviceName}' registrado (ID: ${outcome.deviceId}). Token guardado cifrado."
                        )
                    )
                    ControllerForegroundService.reconnect(app)
                    _userMessage.value = "Dispositivo registrado y conectando por WSS."
                }
                is RegisterDeviceOutcome.Failure -> {
                    stateStore.appendLog(
                        CommandLogEntry(
                            command = "DEVICE_REGISTER_FAILED",
                            source = "Seguridad",
                            success = false,
                            detail = outcome.message
                        )
                    )
                    _userMessage.value = outcome.message
                }
            }
            _isRegisteringDevice.value = false
        }
    }

    fun unregisterDevice() {
        configStore.clearRegistration()
        _config.value = configStore.loadConfig()
        if (stateStore.serviceRunning.value) {
            ControllerForegroundService.stop(app)
        }
        stateStore.appendLog(
            CommandLogEntry(
                command = "DEVICE_UNREGISTERED",
                source = "Seguridad",
                success = true,
                detail = "Token local eliminado. El TV Box deberá volver a registrarse."
            )
        )
        _userMessage.value = "Dispositivo desvinculado."
    }

    fun saveUpdateSettings(
        autoCheckEnabled: Boolean,
        interval: UpdateCheckInterval,
        customManifestUrl: String
    ) {
        val trimmed = customManifestUrl.trim()
        if (trimmed.isNotEmpty() && !trimmed.startsWith("https://")) {
            _userMessage.value = "La URL de manifiesto de actualizaciones debe comenzar con https://"
            return
        }
        val updated = configStore.saveUpdateConfig(
            autoCheckEnabled = autoCheckEnabled,
            interval = interval,
            customManifestUrl = trimmed
        )
        _updateConfig.value = updated
        updateScheduler.applySchedule(updated)
        stateStore.appendLog(
            CommandLogEntry(
                command = "UPDATE_SCHEDULE_SAVED",
                source = "Actualizaciones",
                success = true,
                detail = if (updated.autoCheckEnabled) {
                    "Comprobación automática activada (${updated.interval.label})."
                } else {
                    "Comprobación automática desactivada."
                }
            )
        )
        _userMessage.value = if (updated.autoCheckEnabled) {
            "Actualizaciones automáticas programadas (${updated.interval.label})."
        } else {
            "Actualizaciones automáticas desactivadas."
        }
    }

    fun checkForUpdatesNow() {
        viewModelScope.launch {
            val result = updateManager.checkForUpdates(source = "Manual")
            _updateConfig.value = configStore.loadUpdateConfig()
            _userMessage.value = result.statusMessage
        }
    }

    fun downloadUpdate(release: ReleaseUpdateInfo) {
        viewModelScope.launch {
            val result = updateManager.downloadAndVerifyUpdate(release)
            _userMessage.value = result.statusMessage
        }
    }

    fun buildUpdateInstallIntent(apkPath: String): Intent? = updateManager.buildInstallIntent(apkPath)

    fun setManualAppMapping(slot: AppSlot, packageName: String?) {
        configStore.setManualAppPackage(slot, packageName)
        refreshDiagnosticsAndApps()
        val msg = if (packageName == null) {
            "${slot.displayName} restablecido a detección automática."
        } else {
            "${slot.displayName} asignado a $packageName."
        }
        stateStore.appendLog(
            CommandLogEntry(
                command = "APP_MAPPING_UPDATED",
                source = "Apps",
                success = true,
                detail = msg
            )
        )
        _userMessage.value = msg
    }

    fun clearLogs() {
        stateStore.clearLogs()
        _userMessage.value = "Registro de comandos limpiado."
    }

    fun notifyMessage(message: String) {
        _userMessage.value = message
    }

    fun consumeMessage() {
        _userMessage.value = null
    }

    private data class ServiceSlice(
        val running: Boolean,
        val connectionState: ConnectionState,
        val serverHealth: ServerHealthState,
        val alexaState: AlexaIntegrationState,
        val logs: List<CommandLogEntry>
    )

    private data class LocalSlice(
        val config: ConnectionConfig,
        val diagnostics: PermissionDiagnostics,
        val appMappings: List<AppSlotMapping>,
        val installedApps: List<InstalledAppInfo>,
        val isTestingConnection: Boolean,
        val isRegisteringDevice: Boolean
    )

    private data class Phase3Slice(
        val accessibilityConnected: Boolean,
        val mediaListenerConnected: Boolean,
        val remoteControlStatus: RemoteControlStatus,
        val lastCommandResult: CommandExecutionResult?,
        val updateConfig: UpdateConfig,
        val updateState: UpdateUiState
    )
}
