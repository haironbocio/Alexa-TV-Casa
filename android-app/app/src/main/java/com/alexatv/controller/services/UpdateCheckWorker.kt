package com.alexatv.controller.services

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.alexatv.controller.AlexaTvApplication
import com.alexatv.controller.R
import com.alexatv.controller.model.UpdatePhase
import com.alexatv.controller.ui.MainActivity

/**
 * Worker periódico en segundo plano (WorkManager) que consulta automáticamente si existe
 * una nueva versión del APK según el intervalo configurado por el usuario.
 */
class UpdateCheckWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? AlexaTvApplication ?: return Result.success()
        val updateConfig = app.configStore.loadUpdateConfig()
        if (!updateConfig.autoCheckEnabled) {
            return Result.success()
        }

        // Si no hay ninguna URL configurada todavía, finalizamos sin reintentar en bucle.
        if (app.updateManager.resolveManifestUrl().isNullOrBlank()) {
            return Result.success()
        }

        val state = app.updateManager.checkForUpdates(source = "Auto-Update")
        if (state.phase == UpdatePhase.UPDATE_AVAILABLE && state.availableRelease != null) {
            notifyUpdateAvailable(
                versionName = state.availableRelease.versionName,
                changelog = state.availableRelease.changelog
            )
        }
        return Result.success()
    }

    private fun notifyUpdateAvailable(versionName: String, changelog: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val manager = applicationContext.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                UPDATE_CHANNEL_ID,
                applicationContext.getString(R.string.update_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = applicationContext.getString(R.string.update_channel_description)
            }
            manager.createNotificationChannel(channel)
        }

        val openUpdatesIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, "UPDATES")
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            2001,
            openUpdatesIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(applicationContext, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_tv)
            .setContentTitle("Nueva actualización disponible (v$versionName)")
            .setContentText(changelog)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        manager.notify(UPDATE_NOTIFICATION_ID, notification)
    }

    companion object {
        private const val UPDATE_CHANNEL_ID = "alexa_tv_updates_channel"
        private const val UPDATE_NOTIFICATION_ID = 2002
    }
}
