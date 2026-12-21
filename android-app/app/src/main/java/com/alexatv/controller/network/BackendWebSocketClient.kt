package com.alexatv.controller.network

import android.content.Context
import android.os.PowerManager
import android.util.Log
import com.alexatv.controller.BuildConfig
import com.alexatv.controller.controllers.CommandDispatcher
import com.alexatv.controller.controllers.DeviceDiagnosticsProvider
import com.alexatv.controller.model.CommandLogEntry
import com.alexatv.controller.model.ConnectionState
import com.alexatv.controller.model.IncomingCommandRequest
import com.alexatv.controller.model.ServerHealthState
import com.alexatv.controller.services.ControllerStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Cliente WebSocket persistente (WSS sobre TLS) entre Android 13 y FastAPI.
 * - Mantiene conexión saliente autenticada (Authorization: Bearer <device_token>).
 * - Ejecuta comandos reales mediante CommandDispatcher(fromBackground = true) y responde ACK.
 * - Reconexión automática con backoff exponencial (2s -> 60s) y recuperación inmediata ante Wi-Fi.
 */
class BackendWebSocketClient(
    context: Context,
    private val configStore: DeviceConfigStore,
    private val stateStore: ControllerStateStore,
    private val diagnosticsProvider: DeviceDiagnosticsProvider,
    private val commandDispatcher: CommandDispatcher,
    private val apiClient: DeviceApiClient,
    private val onStatusNotificationUpdate: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager

    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // Requerido para WebSocket persistente
        .writeTimeout(10, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)
    private val backoffMs = AtomicLong(INITIAL_BACKOFF_MS)

    @Volatile
    private var activeSocket: WebSocket? = null

    @Volatile
    private var reconnectJob: Job? = null

    @Volatile
    private var heartbeatJob: Job? = null

    fun start() {
        if (!running.compareAndSet(false, true)) {
            reconnectNow()
            return
        }
        backoffMs.set(INITIAL_BACKOFF_MS)
        openSocketIfConfigured()
    }

    fun stop() {
        running.set(false)
        reconnectJob?.cancel()
        reconnectJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        activeSocket?.close(1000, "Service stopped")
        activeSocket = null
        stateStore.setConnectionState(ConnectionState.DISCONNECTED)
    }

    fun reconnectNow() {
        if (!running.get()) return
        reconnectJob?.cancel()
        heartbeatJob?.cancel()
        activeSocket?.close(1000, "Reconnecting")
        activeSocket = null
        backoffMs.set(INITIAL_BACKOFF_MS)
        openSocketIfConfigured()
    }

    fun notifyNetworkAvailable() {
        if (!running.get()) return
        if (stateStore.connectionState.value != ConnectionState.CONNECTED) {
            backoffMs.set(INITIAL_BACKOFF_MS)
            reconnectJob?.cancel()
            openSocketIfConfigured()
        }
    }

    fun shutdown() {
        stop()
        scope.cancel()
        okHttpClient.dispatcher.executorService.shutdown()
    }

    private fun openSocketIfConfigured() {
        if (!running.get()) return

        val config = configStore.loadConfig()
        val token = configStore.getDeviceToken()

        if (config.serverBaseUrl.isBlank()) {
            stateStore.setConnectionState(ConnectionState.DISCONNECTED)
            onStatusNotificationUpdate("Configura la URL HTTPS del backend para conectar.")
            return
        }

        if (token.isNullOrBlank()) {
            stateStore.setConnectionState(ConnectionState.DISCONNECTED)
            onStatusNotificationUpdate("Registra el TV Box en la pestaña Conexión.")
            return
        }

        val wssUrl = ProtocolCodec.buildWebSocketUrl(config.serverBaseUrl, config.deviceId)
        if (wssUrl == null) {
            stateStore.setConnectionState(ConnectionState.ERROR)
            onStatusNotificationUpdate("URL del backend inválida (debe usar https://).")
            return
        }

        stateStore.setConnectionState(ConnectionState.CONNECTING)
        onStatusNotificationUpdate("Conectando con el backend seguro...")

        val request = Request.Builder()
            .url(wssUrl)
            .header("Authorization", "Bearer $token")
            .build()

        val socket = okHttpClient.newWebSocket(request, SocketListener(config.serverBaseUrl, config.deviceId, token))
        activeSocket = socket
    }

    private fun scheduleReconnect(reason: String) {
        if (!running.get()) return
        heartbeatJob?.cancel()
        reconnectJob?.cancel()

        val delayMs = backoffMs.get()
        val nextBackoff = (delayMs * 2).coerceAtMost(MAX_BACKOFF_MS)
        backoffMs.set(nextBackoff)

        onStatusNotificationUpdate("Reconectando en ${delayMs / 1000}s ($reason)")
        reconnectJob = scope.launch {
            delay(delayMs)
            if (isActive && running.get()) {
                openSocketIfConfigured()
            }
        }
    }

    private fun startPeriodicHeartbeat(baseUrl: String, deviceId: String, token: String) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive && running.get()) {
                val diag = diagnosticsProvider.collect()
                // Enviamos heartbeat ligero por WebSocket y también actualizamos /api/heartbeat
                activeSocket?.send(ProtocolCodec.encodeHeartbeat(diag, BuildConfig.VERSION_NAME))
                val hb = apiClient.sendHeartbeat(
                    baseUrl = baseUrl,
                    deviceToken = token,
                    deviceId = deviceId,
                    diagnostics = diag,
                    appVersion = BuildConfig.VERSION_NAME
                )
                if (hb.success) {
                    val now = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                    stateStore.updateServerHealth(
                        ServerHealthState(
                            reachable = true,
                            statusText = "Conectado (WSS activo)",
                            latencyMs = null,
                            lastCheckedAt = now
                        )
                    )
                }
                delay(HEARTBEAT_INTERVAL_MS)
            }
        }
    }

    private inner class SocketListener(
        private val baseUrl: String,
        private val deviceId: String,
        private val token: String
    ) : WebSocketListener() {

        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (webSocket !== activeSocket) {
                webSocket.close(1000, "Stale socket")
                return
            }
            backoffMs.set(INITIAL_BACKOFF_MS)
            stateStore.setConnectionState(ConnectionState.CONNECTED)
            onStatusNotificationUpdate("Conectado al backend · Listo para comandos de Alexa")
            stateStore.appendLog(
                CommandLogEntry(
                    command = "WSS_CONNECTED",
                    source = "Red",
                    success = true,
                    detail = "Túnel WebSocket seguro establecido con $baseUrl."
                )
            )
            startPeriodicHeartbeat(baseUrl, deviceId, token)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (webSocket !== activeSocket) return
            val frame = ProtocolCodec.decodeServerFrame(text) ?: return

            when (frame) {
                is ServerWsFrame.Welcome -> {
                    Log.i(TAG, "Bienvenida WSS recibida para ${frame.deviceId} (${frame.serverTime})")
                }
                is ServerWsFrame.Ping -> {
                    webSocket.send(ProtocolCodec.encodePong())
                }
                is ServerWsFrame.Pong -> {
                    Log.d(TAG, "Pong recibido (${frame.serverTime})")
                }
                is ServerWsFrame.Command -> {
                    scope.launch {
                        handleIncomingCommand(webSocket, frame)
                    }
                }
                is ServerWsFrame.Unknown -> {
                    Log.d(TAG, "Frame WSS ignorado: ${frame.type}")
                }
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (webSocket !== activeSocket) return
            activeSocket = null
            heartbeatJob?.cancel()

            if (code == 4401) {
                stateStore.setConnectionState(ConnectionState.ERROR)
                onStatusNotificationUpdate("Token rechazado (4401). Vuelve a registrar el TV Box.")
                stateStore.appendLog(
                    CommandLogEntry(
                        command = "WSS_AUTH_REJECTED",
                        source = "Seguridad",
                        success = false,
                        detail = "El servidor rechazó el token del dispositivo ($reason). Re-registra el TV Box."
                    )
                )
                return
            }

            if (running.get()) {
                stateStore.setConnectionState(ConnectionState.CONNECTING)
                scheduleReconnect("cierre $code")
            } else {
                stateStore.setConnectionState(ConnectionState.DISCONNECTED)
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (webSocket !== activeSocket) return
            activeSocket = null
            heartbeatJob?.cancel()

            val httpCode = response?.code
            Log.w(TAG, "Fallo WebSocket (HTTP $httpCode): ${t.message}")
            if (httpCode == 401 || httpCode == 403) {
                stateStore.setConnectionState(ConnectionState.ERROR)
                onStatusNotificationUpdate("Autenticación rechazada (HTTP $httpCode).")
                stateStore.appendLog(
                    CommandLogEntry(
                        command = "WSS_AUTH_ERROR",
                        source = "Seguridad",
                        success = false,
                        detail = "Conexión rechazada con HTTP $httpCode. Vuelve a registrar el dispositivo."
                    )
                )
                return
            }

            if (running.get()) {
                stateStore.setConnectionState(ConnectionState.ERROR)
                stateStore.appendLog(
                    CommandLogEntry(
                        command = "WSS_DISCONNECTED",
                        source = "Red",
                        success = false,
                        detail = "Conexión interrumpida: ${t.message ?: "error de red"}. Reconectando..."
                    )
                )
                scheduleReconnect("red")
            }
        }
    }

    private suspend fun handleIncomingCommand(
        webSocket: WebSocket,
        frame: ServerWsFrame.Command
    ) {
        val wakeLock = runCatching {
            powerManager?.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "AlexaTvController::CommandExecLock"
            )?.apply { acquire(10_000L) }
        }.getOrNull()

        try {
            val request = IncomingCommandRequest(
                commandId = frame.commandId,
                command = frame.command,
                source = frame.source,
                payload = frame.payload
            )
            // Ejecutamos en Dispatchers.IO para permitir tanto Android TV Remote v2 (socket mTLS)
            // y resolución rápida de búsqueda YouTube como Intents/Audio/MediaSession sin bloquear UI.
            val result = withContext(Dispatchers.IO) {
                commandDispatcher.dispatch(request = request, fromBackground = true)
            }
            val ackJson = ProtocolCodec.encodeAck(frame.commandId, result)
            webSocket.send(ackJson)
            onStatusNotificationUpdate("Conectado · Último: ${result.command} (${result.status.name})")
        } finally {
            runCatching {
                if (wakeLock?.isHeld == true) {
                    wakeLock.release()
                }
            }
        }
    }

    companion object {
        private const val TAG = "BackendWebSocketClient"
        private const val INITIAL_BACKOFF_MS = 500L
        private const val MAX_BACKOFF_MS = 30_000L
        private const val HEARTBEAT_INTERVAL_MS = 45_000L
    }
}
