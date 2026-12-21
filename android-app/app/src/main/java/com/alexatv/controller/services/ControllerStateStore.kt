package com.alexatv.controller.services

import com.alexatv.controller.BuildConfig
import com.alexatv.controller.model.AlexaIntegrationState
import com.alexatv.controller.model.CommandLogEntry
import com.alexatv.controller.model.ConnectionState
import com.alexatv.controller.model.ServerHealthState
import com.alexatv.controller.model.UpdateUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Estado reactivo compartido entre ForegroundService, CommandDispatcher, AppUpdateManager y UI.
 */
class ControllerStateStore {

    private val _serviceRunning = MutableStateFlow(false)
    val serviceRunning: StateFlow<Boolean> = _serviceRunning.asStateFlow()

    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _serverHealth = MutableStateFlow(ServerHealthState())
    val serverHealth: StateFlow<ServerHealthState> = _serverHealth.asStateFlow()

    private val _alexaState = MutableStateFlow(AlexaIntegrationState())
    val alexaState: StateFlow<AlexaIntegrationState> = _alexaState.asStateFlow()

    private val _commandLogs = MutableStateFlow<List<CommandLogEntry>>(emptyList())
    val commandLogs: StateFlow<List<CommandLogEntry>> = _commandLogs.asStateFlow()

    private val _updateState = MutableStateFlow(
        UpdateUiState(
            currentVersionCode = BuildConfig.VERSION_CODE,
            currentVersionName = BuildConfig.VERSION_NAME
        )
    )
    val updateState: StateFlow<UpdateUiState> = _updateState.asStateFlow()

    fun setServiceRunning(running: Boolean) {
        _serviceRunning.value = running
        if (!running) {
            _connectionState.value = ConnectionState.DISCONNECTED
        }
    }

    fun setConnectionState(state: ConnectionState) {
        _connectionState.value = state
    }

    fun updateServerHealth(health: ServerHealthState) {
        _serverHealth.value = health
    }

    fun updateAlexaState(alexa: AlexaIntegrationState) {
        _alexaState.value = alexa
    }

    fun updateAppUpdateState(state: UpdateUiState) {
        _updateState.value = state
    }

    fun appendLog(entry: CommandLogEntry) {
        _commandLogs.update { current ->
            (listOf(entry) + current).take(MAX_LOG_ENTRIES)
        }
    }

    fun clearLogs() {
        _commandLogs.value = emptyList()
    }

    companion object {
        private const val MAX_LOG_ENTRIES = 100
    }
}
