package com.alexatv.controller.controllers

import android.content.Context
import android.media.AudioManager
import com.alexatv.controller.model.CommandExecutionResult
import com.alexatv.controller.model.CommandStatus

/**
 * Controla el volumen multimedia de Android mediante la API pública AudioManager.
 * Nota: ajusta el volumen interno del TV Box (STREAM_MUSIC); el volumen de la TV por
 * HDMI passthrough depende del televisor y del firmware del equipo.
 */
class AudioController(context: Context) {

    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    fun volumeUp(): CommandExecutionResult = adjustVolume(
        command = "VOLUME_UP",
        direction = AudioManager.ADJUST_RAISE,
        actionMessage = "Subiendo el volumen"
    )

    fun volumeDown(): CommandExecutionResult = adjustVolume(
        command = "VOLUME_DOWN",
        direction = AudioManager.ADJUST_LOWER,
        actionMessage = "Bajando el volumen"
    )

    fun toggleMute(): CommandExecutionResult {
        val manager = audioManager ?: return CommandExecutionResult(
            command = "MUTE",
            status = CommandStatus.ERROR,
            message = "AudioManager no está disponible en este dispositivo",
            detail = "getSystemService(AUDIO_SERVICE) devolvió null."
        )

        return runCatching {
            manager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                AudioManager.ADJUST_TOGGLE_MUTE,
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
                message = "No se pudo silenciar el audio",
                detail = ex.message ?: "Error al invocar AudioManager"
            )
        }
    }

    private fun adjustVolume(
        command: String,
        direction: Int,
        actionMessage: String
    ): CommandExecutionResult {
        val manager = audioManager ?: return CommandExecutionResult(
            command = command,
            status = CommandStatus.ERROR,
            message = "AudioManager no está disponible en este dispositivo",
            detail = "getSystemService(AUDIO_SERVICE) devolvió null."
        )

        return runCatching {
            val before = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
            manager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                direction,
                AudioManager.FLAG_SHOW_UI
            )
            val after = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val percent = (after * 100) / max
            val extraNote = if (before == after && manager.isVolumeFixed) {
                " Aviso: el sistema reporta volumen fijo (isVolumeFixed=true)."
            } else {
                ""
            }
            CommandExecutionResult(
                command = command,
                status = CommandStatus.OK,
                message = "$actionMessage ($percent%)",
                detail = "STREAM_MUSIC $before -> $after / $max.$extraNote"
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
}
