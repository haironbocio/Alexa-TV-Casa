package com.alexatv.controller.controllers

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.alexatv.controller.model.AppSlot
import com.alexatv.controller.model.CommandExecutionResult
import com.alexatv.controller.model.CommandStatus
import com.alexatv.controller.services.TvAccessibilityService
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Busca y reproduce contenido directamente en aplicaciones de streaming instaladas
 * (YouTube TV, Netflix, Disney+, Prime Video, Spotify) usando Intents públicos verificados.
 *
 * Comportamiento real verificado en TV Box:
 * - YouTube TV:
 *   - SEARCH_AND_PLAY: resuelve el primer videoId público de YouTube para la búsqueda y abre
 *     https://www.youtube.com/watch?v=<id> directamente en com.google.android.youtube.tv
 *     (inicia reproducción automática); si la resolución falla o tarda >2.5 s, abre
 *     https://www.youtube.com/results?search_query=<query> con los resultados listos.
 *   - SEARCH_CONTENT: abre https://www.youtube.com/results?search_query=<query> en YouTube TV.
 * - Netflix: abre https://www.netflix.com/search?q=<query> en el paquete Netflix instalado.
 * - Disney+: abre https://www.disneyplus.com/search?q=<query> en com.disney.disneyplus
 *   (si la app no abre la búsqueda directa, abre Disney+ en primer plano).
 * - Prime Video: abre https://watch.amazon.com/search?phrase=<query> en Prime Video.
 * - Spotify: abre spotify:search:<query> en Spotify.
 */
class ContentSearchController(
    context: Context,
    private val appDiscovery: AppDiscoveryController,
    private val appLauncher: AppLauncherController,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(1500, TimeUnit.MILLISECONDS)
        .callTimeout(2000, TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .build()
) {
    private val appContext = context.applicationContext

    fun searchAndPlay(
        query: String,
        appHint: String = "",
        videoIdHint: String = "",
        fromBackground: Boolean = false
    ): CommandExecutionResult {
        return executeSearch(
            commandName = "SEARCH_AND_PLAY",
            query = query,
            appHint = appHint,
            videoIdHint = videoIdHint,
            autoPlayBestMatch = true,
            fromBackground = fromBackground
        )
    }

    fun searchContent(
        query: String,
        appHint: String = "",
        fromBackground: Boolean = false
    ): CommandExecutionResult {
        return executeSearch(
            commandName = "SEARCH_CONTENT",
            query = query,
            appHint = appHint,
            videoIdHint = "",
            autoPlayBestMatch = false,
            fromBackground = fromBackground
        )
    }

    private fun executeSearch(
        commandName: String,
        query: String,
        appHint: String,
        videoIdHint: String,
        autoPlayBestMatch: Boolean,
        fromBackground: Boolean
    ): CommandExecutionResult {
        val cleanQuery = query.trim()
        val cleanVideoId = videoIdHint.trim()
        if (cleanQuery.isEmpty() && cleanVideoId.isEmpty()) {
            return CommandExecutionResult(
                command = commandName,
                status = CommandStatus.INVALID_COMMAND,
                message = "No indicaste qué contenido buscar o reproducir",
                detail = "Se requiere payload['query'] o payload['video_id']."
            )
        }

        if (fromBackground && !Settings.canDrawOverlays(appContext)) {
            return CommandExecutionResult(
                command = commandName,
                status = CommandStatus.PERMISSION_MISSING,
                message = "Falta permiso 'Mostrar sobre otras apps' para buscar contenido desde segundo plano",
                detail = "Habilita SYSTEM_ALERT_WINDOW en la pestaña Permisos."
            )
        }

        val targetSlot = resolveStreamingSlot(appHint)
        val mappings = appDiscovery.resolveAllSlotMappings()
        val mapping = mappings.firstOrNull { it.slot == targetSlot }
        val targetPackage = mapping?.resolvedPackage
        if (targetPackage.isNullOrBlank() || !mapping.isInstalled) {
            return CommandExecutionResult(
                command = commandName,
                status = CommandStatus.APP_NOT_INSTALLED,
                message = "${targetSlot.displayName} no está instalado en el TV Box",
                detail = "No se encontró un paquete instalado para ${targetSlot.displayName}."
            )
        }

        return when (targetSlot) {
            AppSlot.YOUTUBE -> handleYoutubeSearch(
                commandName = commandName,
                query = cleanQuery,
                videoIdHint = cleanVideoId,
                autoPlay = autoPlayBestMatch,
                targetPackage = targetPackage
            )
            AppSlot.NETFLIX -> launchDeepLinkOrApp(
                commandName = commandName,
                slot = targetSlot,
                targetPackage = targetPackage,
                uri = "https://www.netflix.com/search?q=${urlEncode(cleanQuery)}",
                successMsg = "Buscando '$cleanQuery' en Netflix",
                fromBackground = fromBackground
            )
            AppSlot.DISNEY -> handleDisneySearch(
                commandName = commandName,
                query = cleanQuery,
                autoPlay = autoPlayBestMatch,
                targetPackage = targetPackage,
                fromBackground = fromBackground
            )
            AppSlot.PRIME_VIDEO -> launchDeepLinkOrApp(
                commandName = commandName,
                slot = targetSlot,
                targetPackage = targetPackage,
                uri = "https://watch.amazon.com/search?phrase=${urlEncode(cleanQuery)}",
                successMsg = "Buscando '$cleanQuery' en Prime Video",
                fromBackground = fromBackground
            )
            AppSlot.SPOTIFY -> launchDeepLinkOrApp(
                commandName = commandName,
                slot = targetSlot,
                targetPackage = targetPackage,
                uri = "spotify:search:${urlEncode(cleanQuery)}",
                successMsg = "Buscando '$cleanQuery' en Spotify",
                fromBackground = fromBackground
            )
            else -> appLauncher.launchAppSlot(targetSlot, fromBackground)
        }
    }

    private fun handleYoutubeSearch(
        commandName: String,
        query: String,
        videoIdHint: String,
        autoPlay: Boolean,
        targetPackage: String
    ): CommandExecutionResult {
        val resolvedVideoId = when {
            isValidYoutubeVideoId(videoIdHint) -> videoIdHint
            autoPlay && query.isNotEmpty() -> resolveFirstYoutubeVideoId(query)
            else -> null
        }

        if (resolvedVideoId != null) {
            val watchUrl = "https://www.youtube.com/watch?v=$resolvedVideoId"
            val launched = startViewIntent(watchUrl, targetPackage)
            if (launched) {
                return CommandExecutionResult(
                    command = commandName,
                    status = CommandStatus.OK,
                    message = if (query.isNotEmpty()) {
                        "Reproduciendo '$query' en YouTube"
                    } else {
                        "Reproduciendo video en YouTube"
                    },
                    detail = "Deep link directo lanzado: $watchUrl ($targetPackage)."
                )
            }
        }

        val searchUrl = "https://www.youtube.com/results?search_query=${urlEncode(query)}"
        val launchedSearch = startViewIntent(searchUrl, targetPackage)
        return if (launchedSearch) {
            CommandExecutionResult(
                command = commandName,
                status = CommandStatus.OK,
                message = "Buscando '$query' en YouTube",
                detail = "Resultados abiertos mediante $searchUrl ($targetPackage)."
            )
        } else {
            CommandExecutionResult(
                command = commandName,
                status = CommandStatus.ERROR,
                message = "No se pudo abrir la búsqueda en YouTube",
                detail = "Intent ACTION_VIEW rechazado para $targetPackage."
            )
        }
    }

    private fun handleDisneySearch(
        commandName: String,
        query: String,
        autoPlay: Boolean,
        targetPackage: String,
        fromBackground: Boolean
    ): CommandExecutionResult {
        val searchUri = "https://www.disneyplus.com/search"
        val launched = startViewIntent(searchUri, targetPackage)
        if (!launched) {
            val fallback = appLauncher.launchAppSlot(AppSlot.DISNEY, fromBackground)
            return fallback.copy(
                command = commandName,
                detail = "${fallback.detail} (Disney+ no resolvió $searchUri)."
            )
        }

        val accessibility = TvAccessibilityService.activeInstance
        if (accessibility != null && query.isNotBlank()) {
            accessibility.scheduleDisneyPlusSearch(query = query, autoPlay = autoPlay)
            val actionMsg = if (autoPlay) {
                "Buscando y reproduciendo '$query' en Disney+"
            } else {
                "Buscando '$query' en Disney+"
            }
            return CommandExecutionResult(
                command = commandName,
                status = CommandStatus.OK,
                message = actionMsg,
                detail = "Buscador de Disney+ abierto + automatización de escritura en pantalla para '$query' (autoPlay=$autoPlay)."
            )
        }

        return CommandExecutionResult(
            command = commandName,
            status = CommandStatus.OK,
            message = "Buscador de Disney+ abierto (activa Accesibilidad para escribir '$query' automáticamente)",
            detail = "Deep link lanzado: $searchUri ($targetPackage). TvAccessibilityService no estaba activo."
        )
    }

    private fun launchDeepLinkOrApp(
        commandName: String,
        slot: AppSlot,
        targetPackage: String,
        uri: String,
        successMsg: String,
        fromBackground: Boolean
    ): CommandExecutionResult {
        if (startViewIntent(uri, targetPackage)) {
            return CommandExecutionResult(
                command = commandName,
                status = CommandStatus.OK,
                message = successMsg,
                detail = "Deep link lanzado: $uri ($targetPackage)."
            )
        }
        val fallback = appLauncher.launchAppSlot(slot, fromBackground)
        return fallback.copy(
            command = commandName,
            detail = "${fallback.detail} (la app no resolvió el enlace directo $uri)."
        )
    }

    private fun startViewIntent(uriString: String, targetPackage: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString)).apply {
            setPackage(targetPackage)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return runCatching {
            appContext.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /**
     * Extrae el primer videoId válido de la página pública de resultados de YouTube
     * para iniciar reproducción directa cuando el usuario dice "pon X en YouTube".
     */
    internal fun resolveFirstYoutubeVideoId(query: String): String? {
        val searchUrl = "https://www.youtube.com/results?search_query=${urlEncode(query)}"
        val request = Request.Builder()
            .url(searchUrl)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120.0.0.0 Safari/537.36")
            .header("Accept-Language", "es-MX,es;q=0.9,en;q=0.8")
            .get()
            .build()

        return runCatching {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val stream = response.body?.byteStream() ?: return null
                val buf = ByteArray(16 * 1024)
                val sb = StringBuilder()
                var totalRead = 0
                while (totalRead < 350_000) {
                    val n = stream.read(buf)
                    if (n <= 0) break
                    totalRead += n
                    sb.append(String(buf, 0, n, Charsets.UTF_8))
                    val primary = VIDEO_ID_REGEX.find(sb)?.groupValues?.getOrNull(1)
                    if (!primary.isNullOrBlank()) return primary
                    if (sb.length > 8192) {
                        sb.delete(0, sb.length - 2048)
                    }
                }
                extractFirstYoutubeVideoId(sb.toString())
            }
        }.getOrNull()
    }

    companion object {
        private val VIDEO_ID_REGEX = Regex(""""videoRenderer":\{"videoId":"([A-Za-z0-9_-]{11})"""")
        private val FALLBACK_VIDEO_ID_REGEX = Regex(""""videoId":"([A-Za-z0-9_-]{11})"""")
        private val VALID_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

        fun isValidYoutubeVideoId(candidate: String): Boolean = VALID_ID_REGEX.matches(candidate)

        fun extractFirstYoutubeVideoId(html: String): String? {
            if (html.isBlank()) return null
            val primary = VIDEO_ID_REGEX.find(html)?.groupValues?.getOrNull(1)
            if (!primary.isNullOrBlank()) return primary
            return FALLBACK_VIDEO_ID_REGEX.find(html)?.groupValues?.getOrNull(1)
        }

        fun resolveStreamingSlot(rawHint: String): AppSlot {
            val norm = rawHint.trim().lowercase(Locale.ROOT)
                .replace("á", "a").replace("é", "e").replace("í", "i")
                .replace("ó", "o").replace("ú", "u")
            return when {
                norm.isEmpty() || "youtube" in norm || "you tube" in norm || norm == "yt" -> AppSlot.YOUTUBE
                "netflix" in norm -> AppSlot.NETFLIX
                "disney" in norm -> AppSlot.DISNEY
                "prime" in norm || "amazon" in norm -> AppSlot.PRIME_VIDEO
                "spotify" in norm -> AppSlot.SPOTIFY
                else -> AppSlot.YOUTUBE
            }
        }

        private fun urlEncode(raw: String): String =
            URLEncoder.encode(raw, "UTF-8").replace("+", "%20")
    }
}
