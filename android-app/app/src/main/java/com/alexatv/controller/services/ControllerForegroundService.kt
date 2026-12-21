package com.alexatv.controller.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.alexatv.controller.AlexaTvApplication
import com.alexatv.controller.R
import com.alexatv.controller.model.CommandLogEntry
import com.alexatv.controller.model.ConnectionState
import com.alexatv.controller.network.BackendWebSocketClient
import com.alexatv.controller.ui.MainActivity

/**
 * Foreground Service persistente para Android 13.
 * Mantiene el túnel WebSocket (WSS) con el backend FastAPI en segundo plano,
 * despacha comandos entrantes incluso con la app cerrada y reconecta tras cortes de Wi-Fi.
 */
class ControllerForegroundService : Service() {

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var webSocketClient: BackendWebSocketClient? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private val appContainer
        get() = application as AlexaTvApplication

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        webSocketClient = BackendWebSocketClient(
            context = this,
            configStore = appContainer.configStore,
            stateStore = appContainer.stateStore,
            diagnosticsProvider = appContainer.diagnosticsProvider,
            commandDispatcher = appContainer.commandDispatcher,
            apiClient = appContainer.deviceApiClient,
            onStatusNotificationUpdate = { text -> updateNotification(text) }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForegroundService()
                return START_NOT_STICKY
            }
            ACTION_RECONNECT -> {
                startInForeground(getString(R.string.notification_text_standby))
                acquireWifiLock()
                registerNetworkMonitor()
                appContainer.stateStore.setServiceRunning(true)
                appContainer.remoteClient.connectIfPaired()
                webSocketClient?.start()
                webSocketClient?.reconnectNow()
            }
            else -> {
                startInForeground(getString(R.string.notification_text_standby))
                acquireWifiLock()
                registerNetworkMonitor()
                appContainer.stateStore.setServiceRunning(true)
                appContainer.remoteClient.connectIfPaired()
                appContainer.stateStore.appendLog(
                    CommandLogEntry(
                        command = "SERVICE_STARTED",
                        source = "Sistema",
                        success = true,
                        detail = "Foreground Service activo. Iniciando conexión WSS persistente."
                    )
                )
                webSocketClient?.start()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        releaseWifiLock()
        unregisterNetworkMonitor()
        webSocketClient?.shutdown()
        webSocketClient = null
        appContainer.stateStore.setServiceRunning(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startInForeground(text: String) {
        val notification = buildNotification(text)
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            manager.notify(NOTIFICATION_ID, buildNotification(text))
        }
    }

    private fun stopForegroundService() {
        releaseWifiLock()
        unregisterNetworkMonitor()
        webSocketClient?.stop()
        appContainer.stateStore.setServiceRunning(false)
        appContainer.stateStore.appendLog(
            CommandLogEntry(
                command = "SERVICE_STOPPED",
                source = "Usuario",
                success = true,
                detail = "Servicio en segundo plano detenido manualmente."
            )
        )
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun registerNetworkMonitor() {
        if (networkCallback != null) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val ip = appContainer.diagnosticsProvider.getLocalIpv4Address()
                appContainer.stateStore.appendLog(
                    CommandLogEntry(
                        command = "NETWORK_AVAILABLE",
                        source = "Red",
                        success = true,
                        detail = "Wi-Fi/red restaurada (IP: $ip). Reconectando al backend..."
                    )
                )
                webSocketClient?.notifyNetworkAvailable()
            }

            override fun onLost(network: Network) {
                appContainer.stateStore.setConnectionState(ConnectionState.DISCONNECTED)
                updateNotification("Sin conexión Wi-Fi · En espera de red")
                appContainer.stateStore.appendLog(
                    CommandLogEntry(
                        command = "NETWORK_LOST",
                        source = "Red",
                        success = false,
                        detail = "Se perdió la conectividad de red. Reconexión automática en espera."
                    )
                )
            }
        }
        runCatching {
            cm.registerNetworkCallback(request, callback)
            networkCallback = callback
        }
    }

    private fun unregisterNetworkMonitor() {
        val callback = networkCallback ?: return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        runCatching { cm?.unregisterNetworkCallback(callback) }
        networkCallback = null
    }

    @Suppress("DEPRECATION")
    private fun acquireWifiLock() {
        if (wifiLock?.isHeld == true) return
        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        runCatching {
            wifiLock = wifiManager.createWifiLock(mode, "AlexaTvController::WifiLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseWifiLock() {
        runCatching {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        }
        wifiLock = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_description)
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ControllerForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_tv)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "Detener", stopPendingIntent)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "alexa_tv_controller_service"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.alexatv.controller.action.START"
        const val ACTION_RECONNECT = "com.alexatv.controller.action.RECONNECT"
        const val ACTION_STOP = "com.alexatv.controller.action.STOP"

        fun start(context: Context) {
            val intent = Intent(context, ControllerForegroundService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun reconnect(context: Context) {
            val intent = Intent(context, ControllerForegroundService::class.java).apply {
                action = ACTION_RECONNECT
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, ControllerForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
