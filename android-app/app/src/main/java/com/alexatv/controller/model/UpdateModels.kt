package com.alexatv.controller.model

enum class UpdateCheckInterval(val label: String, val hours: Long) {
    HOURS_6("Cada 6 horas", 6L),
    HOURS_12("Cada 12 horas", 12L),
    HOURS_24("Cada 24 horas", 24L),
    DAYS_7("Cada 7 días", 168L);

    companion object {
        fun fromHours(hours: Long): UpdateCheckInterval =
            entries.firstOrNull { it.hours == hours } ?: HOURS_24
    }
}

data class UpdateConfig(
    val autoCheckEnabled: Boolean = true,
    val interval: UpdateCheckInterval = UpdateCheckInterval.HOURS_24,
    val customManifestUrl: String = "",
    val lastCheckedAt: String? = null
)

data class ReleaseUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val changelog: String,
    val mandatory: Boolean = false,
    val publishedAt: String? = null
)

enum class UpdatePhase {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    DOWNLOADING,
    VERIFYING,
    READY_TO_INSTALL,
    ERROR
}

data class UpdateUiState(
    val currentVersionCode: Int,
    val currentVersionName: String,
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val statusMessage: String = "Sin comprobaciones recientes",
    val availableRelease: ReleaseUpdateInfo? = null,
    val downloadProgress: Float = 0f,
    val downloadedApkPath: String? = null,
    val lastCheckedAt: String? = null
)
