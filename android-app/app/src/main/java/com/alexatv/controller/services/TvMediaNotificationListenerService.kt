package com.alexatv.controller.services

import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Listener oficial de notificaciones requerido por MediaSessionManager.getActiveSessions()
 * para controlar PLAY_PAUSE mediante APIs públicas en Android 13 sin permisos de sistema.
 */
class TvMediaNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        _isConnected.value = true
        Log.i(TAG, "TvMediaNotificationListenerService conectado")
    }

    override fun onListenerDisconnected() {
        _isConnected.value = false
        Log.i(TAG, "TvMediaNotificationListenerService desconectado")
        super.onListenerDisconnected()
    }

    companion object {
        private const val TAG = "TvMediaNotifListener"

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun componentName(context: Context): ComponentName =
            ComponentName(context.applicationContext, TvMediaNotificationListenerService::class.java)
    }
}
