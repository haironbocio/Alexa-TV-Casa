package com.alexatv.controller.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.alexatv.controller.AlexaTvApplication
import com.alexatv.controller.services.ControllerForegroundService

/**
 * Reinicia el servicio receptor automáticamente tras encender el TV Box o actualizar la APK,
 * siempre que el usuario mantenga activado "Iniciar al arrancar".
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        val app = context.applicationContext as? AlexaTvApplication ?: return
        val config = app.configStore.loadConfig()
        if (!config.autoStartOnBoot) {
            Log.i(TAG, "Inicio automático desactivado por el usuario.")
            return
        }

        runCatching {
            ControllerForegroundService.start(context.applicationContext)
        }.onFailure { ex ->
            Log.e(TAG, "No se pudo iniciar el ForegroundService en $action: ${ex.message}")
        }
    }

    companion object {
        private const val TAG = "BootReceiver"
    }
}
