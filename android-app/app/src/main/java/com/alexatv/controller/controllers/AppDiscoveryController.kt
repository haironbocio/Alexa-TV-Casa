package com.alexatv.controller.controllers

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.alexatv.controller.model.AppSlot
import com.alexatv.controller.model.AppSlotMapping
import com.alexatv.controller.model.InstalledAppInfo
import com.alexatv.controller.network.DeviceConfigStore
import java.text.Normalizer

/**
 * Descubre aplicaciones instaladas en el TV Box combinando CATEGORY_LEANBACK_LAUNCHER (Android TV)
 * y CATEGORY_LAUNCHER (AOSP estándar) sin asumir un único package name fijo.
 */
class AppDiscoveryController(
    context: Context,
    private val configStore: DeviceConfigStore
) {
    private val pm: PackageManager = context.applicationContext.packageManager
    private val selfPackage: String = context.packageName

    fun getInstalledLaunchableApps(): List<InstalledAppInfo> {
        val byPackage = linkedMapOf<String, InstalledAppInfo>()

        queryCategory(Intent.CATEGORY_LEANBACK_LAUNCHER, isLeanback = true, target = byPackage)
        queryCategory(Intent.CATEGORY_LAUNCHER, isLeanback = false, target = byPackage)

        return byPackage.values
            .filter { it.packageName != selfPackage }
            .sortedBy { it.label.lowercase() }
    }

    fun resolveAllSlotMappings(installedApps: List<InstalledAppInfo> = getInstalledLaunchableApps()): List<AppSlotMapping> {
        val installedByPackage = installedApps.associateBy { it.packageName }

        return AppSlot.entries.map { slot ->
            val manualPkg = configStore.getManualAppPackage(slot)
            if (manualPkg != null) {
                val installed = isPackageLaunchable(manualPkg)
                val label = installedByPackage[manualPkg]?.label ?: resolveAppLabel(manualPkg)
                AppSlotMapping(
                    slot = slot,
                    resolvedPackage = manualPkg,
                    resolvedAppLabel = label,
                    isManualOverride = true,
                    isInstalled = installed
                )
            } else {
                val detectedPkg = slot.defaultCandidatePackages.firstOrNull { isPackageLaunchable(it) }
                val label = detectedPkg?.let { installedByPackage[it]?.label ?: resolveAppLabel(it) }
                AppSlotMapping(
                    slot = slot,
                    resolvedPackage = detectedPkg,
                    resolvedAppLabel = label,
                    isManualOverride = false,
                    isInstalled = detectedPkg != null
                )
            }
        }
    }

    fun resolveLaunchIntent(packageName: String): Intent? {
        val leanbackIntent = pm.getLeanbackLaunchIntentForPackage(packageName)
        if (leanbackIntent != null) return leanbackIntent
        return pm.getLaunchIntentForPackage(packageName)
    }

    fun isPackageLaunchable(packageName: String): Boolean {
        return resolveLaunchIntent(packageName) != null
    }

    /**
     * Resuelve dinámicamente cualquier aplicación instalada a partir de un nombre hablado
     * (por ejemplo "kodi", "chrome", "magis tv", "youtube", "vlc") o de un packageName exacto.
     */
    fun resolveAppByQuery(rawQuery: String): InstalledAppInfo? {
        val normalizedQuery = normalizeText(rawQuery)
        if (normalizedQuery.isEmpty()) return null

        val installed = getInstalledLaunchableApps()

        // 1. Coincidencia exacta por packageName
        installed.firstOrNull { it.packageName.equals(rawQuery.trim(), ignoreCase = true) }?.let {
            return it
        }

        // 2. Coincidencia con slots conocidos (incluyendo mapeo manual del usuario)
        val matchedSlot = matchKnownSlot(normalizedQuery)
        if (matchedSlot != null) {
            val mapping = resolveAllSlotMappings(installed).firstOrNull { it.slot == matchedSlot }
            if (mapping != null && mapping.isInstalled && !mapping.resolvedPackage.isNullOrBlank()) {
                return InstalledAppInfo(
                    label = mapping.resolvedAppLabel ?: matchedSlot.displayName,
                    packageName = mapping.resolvedPackage,
                    isLeanback = true
                )
            }
        }

        // 3. Coincidencia exacta por etiqueta visible de la app
        installed.firstOrNull { normalizeText(it.label) == normalizedQuery }?.let { return it }

        // 4. Coincidencia parcial por etiqueta visible o segmento del packageName
        installed.firstOrNull {
            val labelNorm = normalizeText(it.label)
            labelNorm.contains(normalizedQuery) || normalizedQuery.contains(labelNorm)
        }?.let { return it }

        val compactQuery = normalizedQuery.replace(" ", "")
        return installed.firstOrNull {
            it.packageName.lowercase().contains(compactQuery)
        }
    }

    fun getCurrentLauncherPackage(): String? {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.resolveActivity(homeIntent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        return resolved?.activityInfo?.packageName
    }

    private fun matchKnownSlot(normalized: String): AppSlot? {
        return when (normalized) {
            "youtube", "you tube", "videos" -> AppSlot.YOUTUBE
            "netflix", "net flix" -> AppSlot.NETFLIX
            "disney", "disney plus", "disney mas", "disney+" -> AppSlot.DISNEY
            "prime", "prime video", "amazon prime", "amazon prime video", "amazon video" -> AppSlot.PRIME_VIDEO
            "spotify", "musica" -> AppSlot.SPOTIFY
            "kodi" -> AppSlot.KODI
            "chrome", "google chrome", "navegador" -> AppSlot.CHROME
            "max", "hbo", "hbo max" -> AppSlot.HBO_MAX
            "twitch" -> AppSlot.TWITCH
            "pluto", "pluto tv" -> AppSlot.PLUTO_TV
            "magis", "magis tv", "magistv" -> AppSlot.MAGIS_TV
            "airscreen", "air screen" -> AppSlot.AIRSCREEN
            "youtv", "you tv" -> AppSlot.YOUTV
            "zapptv", "zapp tv" -> AppSlot.ZAPPTV
            else -> AppSlot.entries.firstOrNull {
                normalizeText(it.name.replace("_", " ")) == normalized ||
                    normalizeText(it.displayName) == normalized
            }
        }
    }

    private fun normalizeText(input: String): String {
        val decomposed = Normalizer.normalize(input.trim().lowercase(), Normalizer.Form.NFD)
        return decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace("_", " ")
            .replace("+", " plus ")
            .replace(Regex("^(?:la\\s+)?(?:app|aplicacion)\\s+(?:de\\s+)?"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun resolveAppLabel(packageName: String): String? {
        return runCatching {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(appInfo).toString()
        }.getOrNull()
    }

    private fun queryCategory(
        category: String,
        isLeanback: Boolean,
        target: MutableMap<String, InstalledAppInfo>
    ) {
        val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(category) }
        val resolvedList = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }

        for (resolveInfo in resolvedList) {
            val pkg = resolveInfo.activityInfo?.packageName ?: continue
            if (target.containsKey(pkg)) continue
            val label = resolveInfo.loadLabel(pm)?.toString()?.trim().orEmpty().ifEmpty { pkg }
            target[pkg] = InstalledAppInfo(
                label = label,
                packageName = pkg,
                isLeanback = isLeanback
            )
        }
    }
}
