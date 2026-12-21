package com.alexatv.controller.updater

import com.alexatv.controller.model.ReleaseUpdateInfo
import org.json.JSONObject

sealed class ManifestParseResult {
    data class Valid(val release: ReleaseUpdateInfo) : ManifestParseResult()
    data class Invalid(val reason: String) : ManifestParseResult()
}

/**
 * Parsea y valida de forma estricta el manifiesto JSON HTTPS de actualizaciones.
 * Exige URL HTTPS y formato SHA-256 válido (si se informa) para prevenir descargas manipuladas.
 */
object UpdateManifestParser {

    private val SHA256_REGEX = Regex("^[a-fA-F0-9]{64}$")

    fun parse(rawJson: String): ManifestParseResult {
        val json = runCatching { JSONObject(rawJson) }.getOrElse {
            return ManifestParseResult.Invalid("Respuesta JSON de actualización inválida.")
        }

        val versionCode = json.optInt("version_code", -1)
        if (versionCode <= 0) {
            return ManifestParseResult.Invalid("El manifiesto no contiene un 'version_code' válido.")
        }

        val versionName = json.optString("version_name", "").trim()
        if (versionName.isEmpty()) {
            return ManifestParseResult.Invalid("El manifiesto no contiene 'version_name'.")
        }

        val apkUrl = json.optString("apk_url", "").trim()
        if (!apkUrl.startsWith("https://")) {
            return ManifestParseResult.Invalid("Por seguridad, 'apk_url' debe usar HTTPS.")
        }

        val sha256 = json.optString("sha256", "").trim().lowercase()
        if (sha256.isNotEmpty() && !SHA256_REGEX.matches(sha256)) {
            return ManifestParseResult.Invalid("El campo 'sha256' del manifiesto tiene formato inválido.")
        }

        val changelog = json.optString("changelog", "Mejoras de estabilidad y compatibilidad.").trim()
        val mandatory = json.optBoolean("mandatory", false)
        val publishedAt = json.optString("published_at", "").trim().takeIf { it.isNotEmpty() }

        return ManifestParseResult.Valid(
            ReleaseUpdateInfo(
                versionCode = versionCode,
                versionName = versionName,
                apkUrl = apkUrl,
                sha256 = sha256,
                changelog = changelog,
                mandatory = mandatory,
                publishedAt = publishedAt
            )
        )
    }

    fun isNewerVersion(remoteVersionCode: Int, currentVersionCode: Int): Boolean {
        return remoteVersionCode > currentVersionCode
    }
}
