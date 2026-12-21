package com.alexatv.controller.model

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class TvCommand(val displayName: String) {
    OPEN_YOUTUBE("Abrir YouTube"),
    OPEN_NETFLIX("Abrir Netflix"),
    OPEN_DISNEY("Abrir Disney+"),
    OPEN_PRIME_VIDEO("Abrir Prime Video"),
    OPEN_SPOTIFY("Abrir Spotify"),
    GO_HOME("Ir al inicio"),
    GO_BACK("Volver atrás"),
    OPEN_SETTINGS("Abrir ajustes"),
    VOLUME_UP("Subir volumen"),
    VOLUME_DOWN("Bajar volumen"),
    MUTE("Silenciar / Reactivar audio"),
    PLAY_PAUSE("Reproducir / Pausar"),
    NAVIGATE_UP("Navegar arriba"),
    NAVIGATE_DOWN("Navegar abajo"),
    NAVIGATE_LEFT("Navegar izquierda"),
    NAVIGATE_RIGHT("Navegar derecha"),
    SELECT("Seleccionar (OK)"),
    POWER_OFF("Suspender / Apagar"),
    OPEN_APP("Abrir aplicación por nombre"),
    CLOSE_CURRENT_APP("Cerrar app actual"),
    CLOSE_APP("Cerrar aplicación específica"),
    CLOSE_ALL_APPS("Cerrar todas las apps"),
    SEARCH_AND_PLAY("Buscar y reproducir"),
    SEARCH_CONTENT("Buscar contenido"),
    SET_VOLUME("Fijar volumen"),
    FAST_FORWARD("Adelantar"),
    REWIND("Retroceder");

    companion object {
        fun fromWireName(raw: String): TvCommand? =
            entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
    }
}

enum class AppSlot(
    val displayName: String,
    val command: TvCommand,
    val defaultCandidatePackages: List<String>
) {
    YOUTUBE(
        displayName = "YouTube",
        command = TvCommand.OPEN_YOUTUBE,
        defaultCandidatePackages = listOf(
            "com.google.android.youtube.tv",
            "com.google.android.youtube",
            "com.teamsmart.videomanager.tv"
        )
    ),
    NETFLIX(
        displayName = "Netflix",
        command = TvCommand.OPEN_NETFLIX,
        defaultCandidatePackages = listOf(
            "com.netflix.ninja",
            "com.netflix.mediaclient"
        )
    ),
    DISNEY(
        displayName = "Disney+",
        command = TvCommand.OPEN_DISNEY,
        defaultCandidatePackages = listOf(
            "com.disney.disneyplus"
        )
    ),
    PRIME_VIDEO(
        displayName = "Prime Video",
        command = TvCommand.OPEN_PRIME_VIDEO,
        defaultCandidatePackages = listOf(
            "com.amazon.amazonvideo.livingroom",
            "com.amazon.avod.thirdpartyclient"
        )
    ),
    SPOTIFY(
        displayName = "Spotify",
        command = TvCommand.OPEN_SPOTIFY,
        defaultCandidatePackages = listOf(
            "com.spotify.tv.android",
            "com.spotify.music"
        )
    ),
    KODI(
        displayName = "Kodi",
        command = TvCommand.OPEN_APP,
        defaultCandidatePackages = listOf("org.xbmc.kodi")
    ),
    CHROME(
        displayName = "Chrome",
        command = TvCommand.OPEN_APP,
        defaultCandidatePackages = listOf("com.android.chrome")
    ),
    HBO_MAX(
        displayName = "Max (HBO)",
        command = TvCommand.OPEN_APP,
        defaultCandidatePackages = listOf("com.wbd.stream", "com.hbo.hbonow")
    ),
    TWITCH(
        displayName = "Twitch",
        command = TvCommand.OPEN_APP,
        defaultCandidatePackages = listOf("tv.twitch.android.app")
    ),
    PLUTO_TV(
        displayName = "Pluto TV",
        command = TvCommand.OPEN_APP,
        defaultCandidatePackages = listOf("tv.pluto.android")
    ),
    MAGIS_TV(
        displayName = "Magis TV",
        command = TvCommand.OPEN_APP,
        defaultCandidatePackages = listOf("com.android.mgstv", "com.magistv.app")
    ),
    AIRSCREEN(
        displayName = "AirScreen",
        command = TvCommand.OPEN_APP,
        defaultCandidatePackages = listOf("com.ionitech.airscreen")
    ),
    YOUTV(
        displayName = "YouTV",
        command = TvCommand.OPEN_APP,
        defaultCandidatePackages = listOf("com.tvcode.youtv")
    ),
    ZAPPTV(
        displayName = "ZappTV",
        command = TvCommand.OPEN_APP,
        defaultCandidatePackages = listOf("com.yyt.zapptv")
    )
}

enum class ConnectionState(val label: String) {
    DISCONNECTED("Desconectado"),
    CONNECTING("Conectando"),
    CONNECTED("Conectado"),
    ERROR("Error de conexión")
}

data class ServerHealthState(
    val reachable: Boolean? = null,
    val statusText: String = "Sin comprobar",
    val latencyMs: Long? = null,
    val lastCheckedAt: String? = null
)

data class AlexaIntegrationState(
    val configured: Boolean? = null,
    val statusText: String = "Pendiente de conexión con el backend"
)

data class ConnectionConfig(
    val serverBaseUrl: String = "",
    val deviceId: String = "",
    val deviceName: String = "TVR3 Box S",
    val isRegistered: Boolean = false,
    val autoStartOnBoot: Boolean = true,
    val usingEncryptedStorage: Boolean = true
)

data class InstalledAppInfo(
    val label: String,
    val packageName: String,
    val isLeanback: Boolean
)

data class AppSlotMapping(
    val slot: AppSlot,
    val resolvedPackage: String?,
    val resolvedAppLabel: String?,
    val isManualOverride: Boolean,
    val isInstalled: Boolean
)

data class PermissionDiagnostics(
    val postNotificationsGranted: Boolean = false,
    val drawOverlaysGranted: Boolean = false,
    val ignoringBatteryOptimizations: Boolean = false,
    val accessibilityServiceEnabled: Boolean = false,
    val notificationListenerEnabled: Boolean = false,
    val canRequestPackageInstalls: Boolean = false,
    val androidRelease: String = "",
    val sdkInt: Int = 0,
    val deviceModel: String = "",
    val localIpAddress: String = "No disponible"
) {
    val supportsApi33DpadActions: Boolean
        get() = sdkInt >= 33
}

data class CommandLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date()),
    val command: String,
    val source: String,
    val success: Boolean,
    val detail: String
)
