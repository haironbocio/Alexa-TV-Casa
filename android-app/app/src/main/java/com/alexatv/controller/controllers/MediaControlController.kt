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
import com.alexatv.controller.remote.AndroidTvRemoteClient
import com.alexatv.controller.services.TvMediaNotificationListenerService

/**
 * Control multimedia para PLAY_PAUSE (play/pause explícito o toggle), FAST_FORWARD y REWIND:
 * 1) Primario: MediaSessionManager.getActiveSessions() mediante TvMediaNotificationListenerService.
 * 2) Secundario: Android TV Remote v2 (KEYCODE_MEDIA_PLAY_PAUSE / PLAY / PAUSE / FAST_FORWARD / REWIND).
 * 3) Fallback: AudioManager.dispatchMediaKeyEvent().
 */
class MediaControlController(
    context: Context,
    private val remoteClient: AndroidTvRemoteClient? = null
) {

    private val appContext = context.applicationContext
    private val mediaSessionManager =
        appContext.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    fun playPause(mode: String = "toggle"): CommandExecutionResult {
        val cleanMode = mode.trim().lowercase()
        val sessionResult = tryControlViaMediaSession(cleanMode)
        if (sessionResult != null) {
            return sessionResult
        }

        val remoteKey = when (cleanMode) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        if (remoteClient?.isConnected() == true && remoteClient.sendKey(remoteKey)) {
            val msg = when (cleanMode) {
                "play" -> "Reproducción reanudada"
                "pause" -> "Reproducción pausada"
                "stop" -> "Reproducción detenida"
                else -> "Comando reproducir/pausar enviado"
            }
            return CommandExecutionResult(
                command = "PLAY_PAUSE",
                status = CommandStatus.OK,
                message = msg,
                detail = "Enviado vía Android TV Remote v2 (keycode=$remoteKey)."
            )
        }

        return dispatchMediaKeyFallback("PLAY_PAUSE", remoteKey, "Comando reproducir/pausar enviado")
    }

    fun fastForward(): CommandExecutionResult {
        val active = findPrimaryMediaController()
        if (active != null) {
            val handled = runCatching {
                val state = active.playbackState
                if (state != null && (state.actions and PlaybackState.ACTION_SEEK_TO) != 0L) {
                    active.transportControls.seekTo(state.position + 30_000L)
                } else {
                    active.transportControls.fastForward()
                }
                true
            }.getOrDefault(false)
            if (handled) {
                return CommandExecutionResult(
                    command = "FAST_FORWARD",
                    status = CommandStatus.OK,
                    message = "Adelantando reproducción",
                    detail = "Enviado a MediaSession (${active.packageName})."
                )
            }
        }
        if (remoteClient?.isConnected() == true && remoteClient.sendKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)) {
            return CommandExecutionResult(
                command = "FAST_FORWARD",
                status = CommandStatus.OK,
                message = "Adelantando reproducción",
                detail = "Enviado vía Android TV Remote v2 (KEYCODE_MEDIA_FAST_FORWARD)."
            )
        }
        return dispatchMediaKeyFallback(
            command = "FAST_FORWARD",
            keyCode = KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            okMessage = "Adelantando reproducción"
        )
    }

    fun rewind(): CommandExecutionResult {
        val active = findPrimaryMediaController()
        if (active != null) {
            val handled = runCatching {
                val state = active.playbackState
                if (state != null && (state.actions and PlaybackState.ACTION_SEEK_TO) != 0L) {
                    active.transportControls.seekTo((state.position - 30_000L).coerceAtLeast(0L))
                } else {
                    active.transportControls.rewind()
                }
                true
            }.getOrDefault(false)
            if (handled) {
                return CommandExecutionResult(
                    command = "REWIND",
                    status = CommandStatus.OK,
                    message = "Retrocediendo reproducción",
                    detail = "Enviado a MediaSession (${active.packageName})."
                )
            }
        }
        if (remoteClient?.isConnected() == true && remoteClient.sendKey(KeyEvent.KEYCODE_MEDIA_REWIND)) {
            return CommandExecutionResult(
                command = "REWIND",
                status = CommandStatus.OK,
                message = "Retrocediendo reproducción",
                detail = "Enviado vía Android TV Remote v2 (KEYCODE_MEDIA_REWIND)."
            )
        }
        return dispatchMediaKeyFallback(
            command = "REWIND",
            keyCode = KeyEvent.KEYCODE_MEDIA_REWIND,
            okMessage = "Retrocediendo reproducción"
        )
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

    private fun findPrimaryMediaController(): MediaController? {
        val manager = mediaSessionManager ?: return null
        val component = TvMediaNotificationListenerService.componentName(appContext)
        val controllers = runCatching { manager.getActiveSessions(component) }.getOrNull() ?: return null
        if (controllers.isEmpty()) return null

        return controllers.firstOrNull { controller ->
            val st = controller.playbackState?.state
            st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
        } ?: controllers.first()
    }

    private fun tryControlViaMediaSession(mode: String): CommandExecutionResult? {
        val target = findPrimaryMediaController() ?: return null
        val currentState = target.playbackState?.state
        val isPlaying = currentState == PlaybackState.STATE_PLAYING ||
            currentState == PlaybackState.STATE_BUFFERING

        return runCatching {
            when (mode) {
                "play" -> {
                    target.transportControls.play()
                    CommandExecutionResult(
                        command = "PLAY_PAUSE",
                        status = CommandStatus.OK,
                        message = "Reproducción reanudada",
                        detail = "MediaSession.play() enviado a ${target.packageName}."
                    )
                }
                "pause" -> {
                    target.transportControls.pause()
                    CommandExecutionResult(
                        command = "PLAY_PAUSE",
                        status = CommandStatus.OK,
                        message = "Reproducción pausada",
                        detail = "MediaSession.pause() enviado a ${target.packageName}."
                    )
                }
                "stop" -> {
                    target.transportControls.stop()
                    CommandExecutionResult(
                        command = "PLAY_PAUSE",
                        status = CommandStatus.OK,
                        message = "Reproducción detenida",
                        detail = "MediaSession.stop() enviado a ${target.packageName}."
                    )
                }
                else -> {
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
                }
            }
        }.getOrNull()
    }

    private fun dispatchMediaKeyFallback(
        command: String,
        keyCode: Int,
        okMessage: String
    ): CommandExecutionResult {
        val manager = audioManager ?: return CommandExecutionResult(
            command = command,
            status = CommandStatus.ERROR,
            message = "No hay controlador multimedia disponible",
            detail = "MediaSession sin sesiones activas, Remote v2 desconectado y AudioManager nulo."
        )

        return runCatching {
            val now = SystemClock.uptimeMillis()
            val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0)
            val up = KeyEvent(now, now + 40, KeyEvent.ACTION_UP, keyCode, 0)
            manager.dispatchMediaKeyEvent(down)
            manager.dispatchMediaKeyEvent(up)

            val listenerHint = if (!TvMediaNotificationListenerService.isConnected.value) {
                " Recomendación: empareja el Control Remoto Nativo o activa 'Acceso a notificaciones'."
            } else {
                " No se detectó una MediaSession activa; se envió evento global."
            }
            CommandExecutionResult(
                command = command,
                status = CommandStatus.OK,
                message = okMessage,
                detail = "Enviado mediante fallback AudioManager.dispatchMediaKeyEvent.$listenerHint"
            )
        }.getOrElse { ex ->
            CommandExecutionResult(
                command = command,
                status = CommandStatus.ERROR,
                message = "No se pudo controlar la reproducción",
                detail = ex.message ?: "Error al enviar evento multimedia"
            )
        }
    }
}
