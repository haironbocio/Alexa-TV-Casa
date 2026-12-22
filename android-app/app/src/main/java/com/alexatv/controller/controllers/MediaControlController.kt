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
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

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

    @Volatile
    private var pendingSeekStopTask: ScheduledFuture<*>? = null

    fun playPause(mode: String = "toggle"): CommandExecutionResult {
        cancelPendingSeekStop()
        val cleanMode = mode.trim().lowercase()
        val sessionResult = tryControlViaMediaSession(cleanMode)
        if (sessionResult != null) {
            return sessionResult
        }

        val remoteKey = when (cleanMode) {
            "play", "resume" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "start_over" -> KeyEvent.KEYCODE_MEDIA_REWIND
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        val okMsg = messageForPlaybackMode(cleanMode)
        if (remoteClient?.isConnected() == true && remoteClient.sendKey(remoteKey)) {
            return CommandExecutionResult(
                command = "PLAY_PAUSE",
                status = CommandStatus.OK,
                message = okMsg,
                detail = "Enviado vía Android TV Remote v2 (keycode=$remoteKey)."
            )
        }

        return dispatchMediaKeyFallback("PLAY_PAUSE", remoteKey, okMsg)
    }

    fun fastForward(deltaMs: Long = 30_000L): CommandExecutionResult {
        val safeDelta = deltaMs.coerceIn(5_000L, 600_000L)
        val active = findPrimaryMediaController()
        if (active != null) {
            val handled = runCatching {
                val state = active.playbackState
                if (state != null && (state.actions and PlaybackState.ACTION_SEEK_TO) != 0L) {
                    active.transportControls.seekTo(state.position + safeDelta)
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
                    detail = "Enviado a MediaSession (${active.packageName}, +${safeDelta / 1000}s)."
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
        return dispatchTimedSeekFallback(
            command = "FAST_FORWARD",
            seekKeyCode = KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            deltaMs = safeDelta,
            okMessage = "Adelantando ${safeDelta / 1000} segundos"
        )
    }

    fun rewind(deltaMs: Long = 30_000L): CommandExecutionResult {
        val safeDelta = deltaMs.coerceIn(5_000L, 600_000L)
        val active = findPrimaryMediaController()
        if (active != null) {
            val handled = runCatching {
                val state = active.playbackState
                if (state != null && (state.actions and PlaybackState.ACTION_SEEK_TO) != 0L) {
                    active.transportControls.seekTo((state.position - safeDelta).coerceAtLeast(0L))
                } else {
                    active.transportControls.rewind()
                }
                true
            }.getOrDefault(false)
            if (handled) {
                return CommandExecutionResult(
                    command = "REWIND",
                    status = CommandStatus.OK,
                    message = "Retrocediendo ${safeDelta / 1000} segundos",
                    detail = "Enviado a MediaSession (${active.packageName}, -${safeDelta / 1000}s)."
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
        return dispatchTimedSeekFallback(
            command = "REWIND",
            seekKeyCode = KeyEvent.KEYCODE_MEDIA_REWIND,
            deltaMs = safeDelta,
            okMessage = "Retrocediendo ${safeDelta / 1000} segundos"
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
                "play", "resume" -> {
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
                "next" -> {
                    target.transportControls.skipToNext()
                    CommandExecutionResult(
                        command = "PLAY_PAUSE",
                        status = CommandStatus.OK,
                        message = "Siguiente video",
                        detail = "MediaSession.skipToNext() enviado a ${target.packageName}."
                    )
                }
                "previous" -> {
                    target.transportControls.skipToPrevious()
                    CommandExecutionResult(
                        command = "PLAY_PAUSE",
                        status = CommandStatus.OK,
                        message = "Video anterior",
                        detail = "MediaSession.skipToPrevious() enviado a ${target.packageName}."
                    )
                }
                "start_over" -> {
                    target.transportControls.seekTo(0L)
                    CommandExecutionResult(
                        command = "PLAY_PAUSE",
                        status = CommandStatus.OK,
                        message = "Reiniciando reproducción desde el inicio",
                        detail = "MediaSession.seekTo(0) enviado a ${target.packageName}."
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

    private fun messageForPlaybackMode(mode: String): String = when (mode) {
        "play", "resume" -> "Reproducción reanudada"
        "pause" -> "Reproducción pausada"
        "stop" -> "Reproducción detenida"
        "next" -> "Siguiente video"
        "previous" -> "Video anterior"
        "start_over" -> "Reiniciando reproducción"
        else -> "Comando reproducir/pausar enviado"
    }

    /**
     * En reproductores TV como Disney+, KEYCODE_MEDIA_FAST_FORWARD / REWIND activan avance/retroceso
     * continuo (~18-20x) hasta recibir KEYCODE_MEDIA_PLAY. Enviamos el evento de salto y programamos
     * automáticamente KEYCODE_MEDIA_PLAY tras el tiempo proporcional a `deltaMs` para volver a 1x.
     */
    private fun dispatchTimedSeekFallback(
        command: String,
        seekKeyCode: Int,
        deltaMs: Long,
        okMessage: String
    ): CommandExecutionResult {
        val manager = audioManager ?: return CommandExecutionResult(
            command = command,
            status = CommandStatus.ERROR,
            message = "No hay controlador multimedia disponible",
            detail = "MediaSession sin sesiones activas y AudioManager nulo."
        )

        return runCatching {
            cancelPendingSeekStop()
            sendMediaKeyPair(manager, seekKeyCode)

            val holdMs = (deltaMs / 20L).coerceIn(350L, 4_500L)
            pendingSeekStopTask = seekStopScheduler.schedule({
                runCatching { sendMediaKeyPair(manager, KeyEvent.KEYCODE_MEDIA_PLAY) }
            }, holdMs, TimeUnit.MILLISECONDS)

            CommandExecutionResult(
                command = command,
                status = CommandStatus.OK,
                message = okMessage,
                detail = "Salto temporizado enviado (keycode=$seekKeyCode, pausa de avance=${holdMs}ms -> KEYCODE_MEDIA_PLAY)."
            )
        }.getOrElse { ex ->
            CommandExecutionResult(
                command = command,
                status = CommandStatus.ERROR,
                message = "No se pudo adelantar/retroceder la reproducción",
                detail = ex.message ?: "Error al enviar salto multimedia"
            )
        }
    }

    private fun cancelPendingSeekStop() {
        pendingSeekStopTask?.cancel(false)
        pendingSeekStopTask = null
    }

    private fun sendMediaKeyPair(manager: AudioManager, keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0)
        val up = KeyEvent(now, now + 40, KeyEvent.ACTION_UP, keyCode, 0)
        manager.dispatchMediaKeyEvent(down)
        manager.dispatchMediaKeyEvent(up)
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
            detail = "MediaSession sin sesiones activas y AudioManager nulo."
        )

        return runCatching {
            sendMediaKeyPair(manager, keyCode)

            CommandExecutionResult(
                command = command,
                status = CommandStatus.OK,
                message = okMessage,
                detail = "Evento multimedia enviado a la app activa (AudioManager.dispatchMediaKeyEvent, keycode=$keyCode)."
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

    companion object {
        private val seekStopScheduler = Executors.newSingleThreadScheduledExecutor()
    }
}
