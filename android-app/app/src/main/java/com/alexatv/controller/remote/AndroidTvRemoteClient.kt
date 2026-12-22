package com.alexatv.controller.remote

import android.content.Context
import android.util.Log
import com.alexatv.controller.model.CommandLogEntry
import com.alexatv.controller.network.DeviceConfigStore
import com.alexatv.controller.services.ControllerStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.InetSocketAddress
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket

enum class RemoteControlPhase(val label: String) {
    UNPAIRED("Sin emparejar"),
    PAIRING_CONNECTING("Iniciando emparejamiento..."),
    PAIRING_WAITING_PIN("Esperando PIN en pantalla"),
    PAIRING_VERIFYING("Verificando PIN..."),
    CONNECTING("Conectando control nativo..."),
    CONNECTED("Control nativo activo"),
    ERROR("Error de emparejamiento/conexión")
}

data class RemoteControlStatus(
    val phase: RemoteControlPhase = RemoteControlPhase.UNPAIRED,
    val isPaired: Boolean = false,
    val isConnected: Boolean = false,
    val detail: String = "Empareja una sola vez con el PIN de 6 dígitos para navegar dentro de YouTube, Netflix, Disney+ y todas las apps."
)

/**
 * Cliente oficial del protocolo Android TV Remote v2 sobre mTLS local (127.0.0.1:6467 emparejamiento,
 * 127.0.0.1:6466 control). Permite inyectar teclas reales de control remoto (D-pad, OK, Back, Home,
 * Play/Pause, Adelantar, Retroceder, Volumen, Mute, Power) en cualquier aplicación incluso en API 29,
 * sin root y sin depender de AccessibilityService.
 */
class AndroidTvRemoteClient(
    context: Context,
    private val configStore: DeviceConfigStore,
    private val stateStore: ControllerStateStore
) {
    private val pairingOverlay = RemotePairingOverlay(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "AndroidTvRemoteWriter").apply { isDaemon = true }
    }

    private val _status = MutableStateFlow(
        if (configStore.isRemotePaired()) {
            RemoteControlStatus(
                phase = RemoteControlPhase.CONNECTING,
                isPaired = true,
                isConnected = false,
                detail = "Emparejado. Conectando con Android TV Remote Service local..."
            )
        } else {
            RemoteControlStatus()
        }
    )
    val status: StateFlow<RemoteControlStatus> = _status.asStateFlow()

    @Volatile
    private var pairingSocket: SSLSocket? = null

    @Volatile
    private var pairingServerCert: X509Certificate? = null

    @Volatile
    private var controlSocket: SSLSocket? = null

    @Volatile
    private var controlOut: BufferedOutputStream? = null

    @Volatile
    private var controlReady: Boolean = false

    @Volatile
    private var controlLoopJob: Job? = null

    fun isConnected(): Boolean = controlReady && controlSocket?.isClosed == false

    fun isPaired(): Boolean = configStore.isRemotePaired()

    private fun getOrCreateIdentity(): ClientIdentity {
        val savedKey = configStore.getRemoteClientKeyBase64()
        val savedCert = configStore.getRemoteClientCertBase64()
        if (!savedKey.isNullOrBlank() && !savedCert.isNullOrBlank()) {
            val restored = SelfSignedCertGenerator.restore(savedKey, savedCert)
            if (restored != null) return restored
        }
        val fresh = SelfSignedCertGenerator.generate("AlexaTVController")
        configStore.saveRemoteClientIdentity(fresh.privateKeyBase64, fresh.certificateBase64)
        return fresh
    }

    /**
     * Inicia la fase 1 del emparejamiento (127.0.0.1:6467). Al completarse, Android TV
     * mostrará en pantalla el diálogo oficial con el código PIN hexadecimal de 6 caracteres.
     */
    suspend fun startPairing(): Result<String> = withContext(Dispatchers.IO) {
        closePairingSocket()
        stopControlLoop()

        _status.value = RemoteControlStatus(
            phase = RemoteControlPhase.PAIRING_CONNECTING,
            isPaired = false,
            isConnected = false,
            detail = "Conectando al servicio local Android TV Remote (puerto 6467)..."
        )

        runCatching {
            val identity = getOrCreateIdentity()
            var capturedServerCert: X509Certificate? = null
            val sslCtx = SelfSignedCertGenerator.createLocalMtlsContext(identity) { cert ->
                capturedServerCert = cert
            }

            val socket = (sslCtx.socketFactory.createSocket() as SSLSocket).apply {
                connect(InetSocketAddress(LOCALHOST, PAIRING_PORT), 5_000)
                soTimeout = 12_000
                startHandshake()
            }

            val peerCert = capturedServerCert
                ?: (socket.session.peerCertificates.firstOrNull() as? X509Certificate)
                ?: throw IllegalStateException("No se pudo obtener el certificado TLS del TV Box.")

            pairingSocket = socket
            pairingServerCert = peerCert

            val input = BufferedInputStream(socket.inputStream)
            val output = BufferedOutputStream(socket.outputStream)

            // 1. PairingRequest
            RemoteProtoCodec.writeFramedMessage(
                output,
                RemoteProtoCodec.encodePairingRequest("Alexa TV Controller")
            )

            // 2. Bucle de negociación hasta ConfigurationAck (PIN visible en pantalla)
            var waitingForPin = false
            while (!waitingForPin) {
                val raw = RemoteProtoCodec.readFramedMessage(input)
                val frame = RemoteProtoCodec.decodePairingOuter(raw)
                if (frame.status != RemoteProtoCodec.PAIRING_STATUS_OK) {
                    throw IllegalStateException("Android TV Remote rechazó el emparejamiento (status=${frame.status}).")
                }
                when {
                    frame.hasPairingRequestAck -> {
                        RemoteProtoCodec.writeFramedMessage(output, RemoteProtoCodec.encodePairingOptions())
                    }
                    frame.hasOptions -> {
                        RemoteProtoCodec.writeFramedMessage(output, RemoteProtoCodec.encodePairingConfiguration())
                    }
                    frame.hasConfigurationAck -> {
                        waitingForPin = true
                    }
                    else -> {
                        throw IllegalStateException("Respuesta inesperada durante la negociación de emparejamiento.")
                    }
                }
            }

            // Dejamos timeout amplio para que el usuario ingrese el PIN tranquilamente
            socket.soTimeout = 90_000

            val msg = "Código PIN mostrado en la TV. Introdúcelo en la barra inferior (6 caracteres) y pulsa Confirmar PIN."
            _status.value = RemoteControlStatus(
                phase = RemoteControlPhase.PAIRING_WAITING_PIN,
                isPaired = false,
                isConnected = false,
                detail = msg
            )
            pairingOverlay.show(
                onConfirmPin = { enteredPin ->
                    scope.launch {
                        confirmPairingPin(enteredPin)
                    }
                },
                onCancel = {
                    closePairingSocket()
                    _status.value = RemoteControlStatus(
                        phase = RemoteControlPhase.UNPAIRED,
                        isPaired = configStore.isRemotePaired(),
                        isConnected = false,
                        detail = "Emparejamiento cancelado."
                    )
                }
            )
            stateStore.appendLog(
                CommandLogEntry(
                    command = "REMOTE_PAIR_START",
                    source = "Control Nativo",
                    success = true,
                    detail = "Emparejamiento iniciado en 127.0.0.1:6467. Esperando código PIN."
                )
            )
            msg
        }.onFailure { ex ->
            Log.w(TAG, "Fallo iniciando emparejamiento Remote v2: ${ex.message}", ex)
            closePairingSocket()
            val reason = ex.message ?: "No se pudo conectar con 127.0.0.1:6467"
            _status.value = RemoteControlStatus(
                phase = RemoteControlPhase.ERROR,
                isPaired = configStore.isRemotePaired(),
                isConnected = false,
                detail = "Error al iniciar emparejamiento: $reason"
            )
            stateStore.appendLog(
                CommandLogEntry(
                    command = "REMOTE_PAIR_START",
                    source = "Control Nativo",
                    success = false,
                    detail = reason
                )
            )
        }
    }

    /**
     * Completa el emparejamiento enviando el hash SHA-256 calculado con el PIN de 6 caracteres.
     */
    suspend fun confirmPairingPin(pin: String): Result<String> = withContext(Dispatchers.IO) {
        val socket = pairingSocket
        val serverCert = pairingServerCert
        if (socket == null || socket.isClosed || serverCert == null) {
            return@withContext Result.failure(
                IllegalStateException("La sesión de emparejamiento expiró. Pulsa 'Iniciar emparejamiento' de nuevo.")
            )
        }

        _status.value = RemoteControlStatus(
            phase = RemoteControlPhase.PAIRING_VERIFYING,
            isPaired = false,
            isConnected = false,
            detail = "Verificando código PIN..."
        )

        runCatching {
            val identity = getOrCreateIdentity()
            val secretDigest = SelfSignedCertGenerator.computeAndVerifyPairingSecret(
                clientCert = identity.certificate,
                serverCert = serverCert,
                hexPin = pin
            )

            socket.soTimeout = 10_000
            val input = BufferedInputStream(socket.inputStream)
            val output = BufferedOutputStream(socket.outputStream)
            RemoteProtoCodec.writeFramedMessage(output, RemoteProtoCodec.encodePairingSecret(secretDigest))

            val raw = RemoteProtoCodec.readFramedMessage(input)
            val frame = RemoteProtoCodec.decodePairingOuter(raw)
            if (frame.status != RemoteProtoCodec.PAIRING_STATUS_OK || !frame.hasSecretAck) {
                throw IllegalStateException("Android TV rechazó el código PIN (status=${frame.status}).")
            }

            closePairingSocket()
            pairingOverlay.dismiss()
            configStore.setRemotePaired(true)

            val okMsg = "Control remoto nativo emparejado correctamente. Conectando canal de control..."
            _status.value = RemoteControlStatus(
                phase = RemoteControlPhase.CONNECTING,
                isPaired = true,
                isConnected = false,
                detail = okMsg
            )
            stateStore.appendLog(
                CommandLogEntry(
                    command = "REMOTE_PAIRED",
                    source = "Control Nativo",
                    success = true,
                    detail = "Emparejamiento mTLS completado con Android TV Remote Service."
                )
            )

            // Dar 800ms a Android TV Remote Service para guardar y recargar el truststore del puerto 6466.
            delay(800L)
            connectIfPaired()
            okMsg
        }.onFailure { ex ->
            Log.w(TAG, "Fallo confirmando PIN Remote v2: ${ex.message}", ex)
            val isBadPinFormat = ex is IllegalArgumentException
            val reason = ex.message ?: "Error verificando el PIN"
            if (!isBadPinFormat) {
                closePairingSocket()
                pairingOverlay.dismiss()
            } else {
                pairingOverlay.updateStatus(reason, isError = true)
            }
            _status.value = RemoteControlStatus(
                phase = if (isBadPinFormat) RemoteControlPhase.PAIRING_WAITING_PIN else RemoteControlPhase.ERROR,
                isPaired = configStore.isRemotePaired(),
                isConnected = false,
                detail = reason
            )
            stateStore.appendLog(
                CommandLogEntry(
                    command = "REMOTE_PAIR_PIN",
                    source = "Control Nativo",
                    success = false,
                    detail = reason
                )
            )
        }
    }

    fun connectIfPaired() {
        if (!configStore.isRemotePaired()) {
            _status.value = RemoteControlStatus(
                phase = RemoteControlPhase.UNPAIRED,
                isPaired = false,
                isConnected = false
            )
            return
        }
        if (controlLoopJob?.isActive == true) return

        controlLoopJob = scope.launch {
            var retryDelayMs = 1_000L
            var consecutiveAuthFailures = 0
            while (isActive && configStore.isRemotePaired()) {
                val result = runControlSession()
                if (!configStore.isRemotePaired()) break

                if (result.connectedOnce) {
                    consecutiveAuthFailures = 0
                    retryDelayMs = 1_000L
                }

                if (result.authRejected) {
                    consecutiveAuthFailures++
                    if (consecutiveAuthFailures >= 3) {
                        configStore.setRemotePaired(false)
                        _status.value = RemoteControlStatus(
                            phase = RemoteControlPhase.UNPAIRED,
                            isPaired = false,
                            isConnected = false,
                            detail = "El TV Box rechazó el certificado en el puerto 6466 tras 3 intentos. Pulsa Iniciar emparejamiento."
                        )
                        break
                    }
                }

                _status.value = RemoteControlStatus(
                    phase = RemoteControlPhase.CONNECTING,
                    isPaired = true,
                    isConnected = false,
                    detail = "Reconectando control remoto nativo en ${retryDelayMs / 1000}s..."
                )
                delay(retryDelayMs)
                retryDelayMs = (retryDelayMs * 2).coerceAtMost(15_000L)
            }
        }
    }

    fun unpair() {
        pairingOverlay.dismiss()
        closePairingSocket()
        stopControlLoop()
        configStore.clearRemotePairing()
        _status.value = RemoteControlStatus(
            phase = RemoteControlPhase.UNPAIRED,
            isPaired = false,
            isConnected = false,
            detail = "Control remoto nativo desvinculado. Puedes volver a emparejarlo cuando quieras."
        )
    }

    fun stopControlLoop() {
        controlLoopJob?.cancel()
        controlLoopJob = null
        closeControlSocket()
    }

    /**
     * Envía una tecla nativa de Android TV (DPAD_UP, DPAD_CENTER, BACK, HOME, MEDIA_PLAY_PAUSE, etc.)
     * usando el executor dedicado para no bloquear nunca el hilo principal.
     */
    fun sendKey(keyCode: Int, direction: Int = RemoteProtoCodec.DIRECTION_SHORT): Boolean {
        if (!isConnected()) return false
        val frame = RemoteProtoCodec.encodeRemoteKeyInject(keyCode, direction)
        return sendFrameSync(frame)
    }

    fun launchAppLink(appLink: String): Boolean {
        if (!isConnected() || appLink.isBlank()) return false
        val frame = RemoteProtoCodec.encodeRemoteAppLinkLaunch(appLink)
        return sendFrameSync(frame)
    }

    private fun sendFrameSync(payload: ByteArray): Boolean {
        return runCatching {
            val future = writeExecutor.submit<Boolean> {
                val out = controlOut ?: return@submit false
                synchronized(out) {
                    RemoteProtoCodec.writeFramedMessage(out, payload)
                }
                true
            }
            future.get(2_500, TimeUnit.MILLISECONDS)
        }.getOrElse { ex ->
            Log.w(TAG, "Error enviando trama Remote v2: ${ex.message}")
            closeControlSocket()
            false
        }
    }

    private data class SessionExit(
        val authRejected: Boolean = false,
        val connectedOnce: Boolean = false
    )

    private fun runControlSession(): SessionExit {
        var authRejected = false
        var connectedOnce = false
        try {
            val identity = getOrCreateIdentity()
            val sslCtx = SelfSignedCertGenerator.createLocalMtlsContext(identity)
            val socket = (sslCtx.socketFactory.createSocket() as SSLSocket).apply {
                connect(InetSocketAddress(LOCALHOST, CONTROL_PORT), 5_000)
                // El servidor envía PingRequest cada ~5 s; 20 s detecta sockets colgados rápido.
                soTimeout = 20_000
                startHandshake()
            }
            controlSocket = socket
            val input = BufferedInputStream(socket.inputStream)
            val output = BufferedOutputStream(socket.outputStream)
            controlOut = output

            var negotiatedFeatures = RemoteProtoCodec.DEFAULT_CLIENT_FEATURES

            while (!socket.isClosed) {
                val raw = RemoteProtoCodec.readFramedMessage(input)
                when (val frame = RemoteProtoCodec.decodeRemoteMessage(raw)) {
                    is RemoteProtoCodec.RemoteServerFrame.Configure -> {
                        negotiatedFeatures =
                            RemoteProtoCodec.DEFAULT_CLIENT_FEATURES and frame.supportedFeatures
                        if (negotiatedFeatures == 0) {
                            negotiatedFeatures = RemoteProtoCodec.DEFAULT_CLIENT_FEATURES
                        }
                        val resp = RemoteProtoCodec.encodeRemoteConfigure(negotiatedFeatures)
                        synchronized(output) { RemoteProtoCodec.writeFramedMessage(output, resp) }
                    }
                    is RemoteProtoCodec.RemoteServerFrame.SetActive -> {
                        val resp = RemoteProtoCodec.encodeRemoteSetActive(negotiatedFeatures)
                        synchronized(output) { RemoteProtoCodec.writeFramedMessage(output, resp) }
                    }
                    is RemoteProtoCodec.RemoteServerFrame.PingRequest -> {
                        val pong = RemoteProtoCodec.encodeRemotePingResponse(frame.val1)
                        synchronized(output) { RemoteProtoCodec.writeFramedMessage(output, pong) }
                    }
                    is RemoteProtoCodec.RemoteServerFrame.Start -> {
                        if (!controlReady) {
                            controlReady = true
                            connectedOnce = true
                            _status.value = RemoteControlStatus(
                                phase = RemoteControlPhase.CONNECTED,
                                isPaired = true,
                                isConnected = true,
                                detail = "Conectado a Android TV Remote Service (127.0.0.1:6466). Navegación completa activa en todas las apps."
                            )
                            stateStore.appendLog(
                                CommandLogEntry(
                                    command = "REMOTE_CONNECTED",
                                    source = "Control Nativo",
                                    success = true,
                                    detail = "Canal mTLS activo en 127.0.0.1:6466 (teclas hardware reales)."
                                )
                            )
                        }
                    }
                    is RemoteProtoCodec.RemoteServerFrame.Error -> {
                        Log.w(TAG, "Android TV Remote devolvió RemoteError(value=${frame.value})")
                    }
                    else -> Unit
                }
            }
        } catch (ex: javax.net.ssl.SSLHandshakeException) {
            Log.w(TAG, "Handshake mTLS rechazado en puerto 6466: ${ex.message}")
            authRejected = true
        } catch (ex: Exception) {
            Log.d(TAG, "Sesión Remote v2 finalizada: ${ex.message}")
        } finally {
            closeControlSocket()
        }
        return SessionExit(authRejected = authRejected, connectedOnce = connectedOnce)
    }

    private fun closePairingSocket() {
        runCatching { pairingSocket?.close() }
        pairingSocket = null
        pairingServerCert = null
    }

    private fun closeControlSocket() {
        controlReady = false
        controlOut = null
        runCatching { controlSocket?.close() }
        controlSocket = null
    }

    companion object {
        private const val TAG = "AndroidTvRemoteClient"
        private const val LOCALHOST = "127.0.0.1"
        const val CONTROL_PORT = 6466
        const val PAIRING_PORT = 6467
    }
}
