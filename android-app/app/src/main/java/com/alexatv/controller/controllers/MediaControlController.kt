package com.alexatv.controller.controllers

import android.content.Context
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.view.KeyEvent
import com.alexatv.controller.model.CommandExecutionResult
import com.alexatv.controller.model.CommandStatus
import com.alexatv.controller.services.TvMediaNotificationListenerService

/**
 * Control multimedia oficial para PLAY_PAUSE en Android 13:
 * 1) Primario: MediaSessionManager.getActiveSessions() mediante TvMediaNotificationListenerService.
 * 2) Fallback: AudioManager.dispatchMediaKeyEvent(KEYCODE_MEDIA_PLAY_PAUSE).
 */
class MediaControlController(context: Context) {

    private val appContext = context.applicationContext
    private val mediaSessionManager =
        appContext.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    fun playPause(): CommandExecutionResult {
        // 1. Ruta oficial recomendada en Android 13: MediaSession activa vía NotificationListener
        val sessionResult = tryControlViaMediaSession()
        if (sessionResult != null) {
            return sessionResult
        }

        // 2. Fallback: evento multimedia vía AudioManager
        val manager = audioManager ?: return CommandExecutionResult(
            command = "PLAY_PAUSE",
            status = CommandStatus.ERROR,
            message = "No hay controlador multimedia disponible",
            detail = "MediaSession sin sesiones activas y AudioManager no disponible."
        )

        return runCatching {
            val now = SystemClock.uptimeMillis()
            val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0)
            val up = KeyEvent(now, now + 40, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0)
            manager.dispatchMediaKeyEvent(down)
            manager.dispatchMediaKeyEvent(up)

            val listenerHint = if (!TvMediaNotificationListenerService.isConnected.value) {
                " Recomendación: activa 'Acceso a notificaciones' en Permisos para usar MediaSession directamente en Android 13."
            } else {
                " No se detectó una MediaSession activa; se envió evento global."
            }
            CommandExecutionResult(
                command = "PLAY_PAUSE",
                status = CommandStatus.OK,
                message = "Comando reproducir/pausar enviado",
                detail = "Enviado mediante fallback AudioManager.dispatchMediaKeyEvent.$listenerHint"
            )
        }.getOrElse { ex ->
            CommandExecutionResult(
                command = "PLAY_PAUSE",
                status = CommandStatus.ERROR,
                message = "No se pudo pausar ni reanudar la reproducción",
                detail = ex.message ?: "Error al enviar evento multimedia"
            )
        }
    }

    /**
     * Detiene o pausa únicamente sesiones que estén reproduciendo activamente
     * antes de cerrar una aplicación, sin reanudar nada accidentalmente.
     */
    fun pauseActivePlayback(targetPackage: String? = null): Boolean {
        val manager = mediaSessionManager ?: return false
        val component = TvMediaNotificationListenerService.componentName(appContext)
        val controllers = runCatching { manager.getActiveSessions(component) }.getOrNull() ?: return false
        var stoppedAny = false

        for (controller in controllers) {
            if (!targetPackage.isNullOrBlank() && controller.packageName != targetPackage) {
                continue
            }
            val state = controller.playbackState?.state
            if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
                runCatching {
                    controller.transportControls.pause()
                    stoppedAny = true
                }
            }
        }
        return stoppedAny
    }

    private fun tryControlViaMediaSession(): CommandExecutionResult? {
        val manager = mediaSessionManager ?: return null
        val component = TvMediaNotificationListenerService.componentName(appContext)
        val controllers: List<MediaController> = runCatching {
            manager.getActiveSessions(component)
        }.getOrNull() ?: return null

        if (controllers.isEmpty()) return null

        val target = controllers.firstOrNull { controller ->
            val st = controller.playbackState?.state
            st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
        } ?: controllers.first()

        val currentState = target.playbackState?.state
        val isPlaying = currentState == PlaybackState.STATE_PLAYING ||
            currentState == PlaybackState.STATE_BUFFERING

        return runCatching {
            if (isPlaying) {
                target.transportControls.pause()
                CommandExecutionResult(
                    command = "PLAY_PAUSE",
                    status = CommandStatus.OK,
                    message = "Reproducción pausada",
                    detail = "MediaSession.pause() enviado a ${target.packageName}."
                )
            } else {
                target.transportControls.play()
                CommandExecutionResult(
                    command = "PLAY_PAUSE",
                    status = CommandStatus.OK,
                    message = "Reproducción reanudada",
                    detail = "MediaSession.play() enviado a ${target.packageName}."
                )
            }
        }.getOrNull()
    }
}
