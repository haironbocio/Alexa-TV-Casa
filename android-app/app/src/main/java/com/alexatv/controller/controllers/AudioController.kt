package com.alexatv.controller.controllers

import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import com.alexatv.controller.model.CommandExecutionResult
import com.alexatv.controller.model.CommandStatus
import com.alexatv.controller.remote.AndroidTvRemoteClient
import kotlin.math.roundToInt

/**
 * Controla el volumen multimedia de Android mediante AudioManager (con des-silenciado automático
 * al subir o fijar volumen) y respaldo vía Android TV Remote v2 en dispositivos con volumen fijo.
 */
class AudioController(
    context: Context,
    private val remoteClient: AndroidTvRemoteClient? = null
) {

    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    fun volumeUp(steps: Int = 1): CommandExecutionResult = adjustVolume(
        command = "VOLUME_UP",
        direction = AudioManager.ADJUST_RAISE,
        remoteKeyCode = KeyEvent.KEYCODE_VOLUME_UP,
        actionMessage = "Subiendo el volumen",
        steps = steps.coerceIn(1, 5),
        unmuteBefore = true
    )

    fun volumeDown(steps: Int = 1): CommandExecutionResult = adjustVolume(
        command = "VOLUME_DOWN",
        direction = AudioManager.ADJUST_LOWER,
        remoteKeyCode = KeyEvent.KEYCODE_VOLUME_DOWN,
        actionMessage = "Bajando el volumen",
        steps = steps.coerceIn(1, 5),
        unmuteBefore = false
    )

    fun setVolume(percent: Int): CommandExecutionResult {
        val manager = audioManager ?: return missingAudioManager("SET_VOLUME")
        val clampedPct = percent.coerceIn(0, 100)

        return runCatching {
            val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val targetIndex = ((clampedPct / 100.0) * max).roundToInt().coerceIn(0, max)
            if (clampedPct > 0 && manager.isStreamMute(AudioManager.STREAM_MUSIC)) {
                manager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_UNMUTE,
                    0
                )
            }
            manager.setStreamVolume(AudioManager.STREAM_MUSIC, targetIndex, AudioManager.FLAG_SHOW_UI)
            val after = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val actualPct = (after * 100) / max
            CommandExecutionResult(
                command = "SET_VOLUME",
                status = CommandStatus.OK,
                message = "Volumen ajustado al $actualPct%",
                detail = "STREAM_MUSIC=$after/$max (solicitado $clampedPct%)."
            )
        }.getOrElse { ex ->
            CommandExecutionResult(
                command = "SET_VOLUME",
                status = CommandStatus.ERROR,
                message = "No se pudo fijar el volumen",
                detail = ex.message ?: "Error al invocar AudioManager.setStreamVolume"
            )
        }
    }

    fun toggleMute(explicitMute: Boolean? = null): CommandExecutionResult {
        val manager = audioManager ?: return missingAudioManager("MUTE")

        return runCatching {
            val direction = when (explicitMute) {
                true -> AudioManager.ADJUST_MUTE
                false -> AudioManager.ADJUST_UNMUTE
                null -> AudioManager.ADJUST_TOGGLE_MUTE
            }
            manager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                direction,
                AudioManager.FLAG_SHOW_UI
            )
            val mutedNow = manager.isStreamMute(AudioManager.STREAM_MUSIC)
            val current = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            CommandExecutionResult(
                command = "MUTE",
                status = CommandStatus.OK,
                message = if (mutedNow) "Audio silenciado" else "Audio reactivado",
                detail = "STREAM_MUSIC mute=$mutedNow (nivel $current/$max)."
            )
        }.getOrElse { ex ->
            CommandExecutionResult(
                command = "MUTE",
                status = CommandStatus.ERROR,
                message = "No se pudo cambiar el estado de silencio",
                detail = ex.message ?: "Error al invocar AudioManager"
            )
        }
    }

    private fun adjustVolume(
        command: String,
        direction: Int,
        remoteKeyCode: Int,
        actionMessage: String,
        steps: Int,
        unmuteBefore: Boolean
    ): CommandExecutionResult {
        val manager = audioManager ?: return missingAudioManager(command)

        return runCatching {
            val before = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val wasMuted = manager.isStreamMute(AudioManager.STREAM_MUSIC)
            if (unmuteBefore && wasMuted) {
                manager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_UNMUTE,
                    0
                )
            }
            repeat(steps) {
                manager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    direction,
                    AudioManager.FLAG_SHOW_UI
                )
            }
            val after = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val percent = (after * 100) / max

            var extraNote = ""
            if (before == after && manager.isVolumeFixed && remoteClient?.isConnected() == true) {
                repeat(steps) { remoteClient.sendKey(remoteKeyCode) }
                extraNote = " Enviado también vía Android TV Remote v2 por isVolumeFixed=true."
            } else if (wasMuted && unmuteBefore) {
                extraNote = " Silencio desactivado automáticamente."
            }

            CommandExecutionResult(
                command = command,
                status = CommandStatus.OK,
                message = "$actionMessage ($percent%)",
                detail = "STREAM_MUSIC $before -> $after / $max (pasos=$steps).$extraNote"
            )
        }.getOrElse { ex ->
            CommandExecutionResult(
                command = command,
                status = CommandStatus.ERROR,
                message = "Error al ajustar el volumen",
                detail = ex.message ?: "Fallo en AudioManager"
            )
        }
    }

    private fun missingAudioManager(command: String) = CommandExecutionResult(
        command = command,
        status = CommandStatus.ERROR,
        message = "AudioManager no está disponible en este dispositivo",
        detail = "getSystemService(AUDIO_SERVICE) devolvió null."
    )
}
