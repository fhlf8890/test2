package com.example.data

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.example.model.DetectedGame
import com.example.model.LaunchableApp

/**
 * Detects the currently active foreground game using UsageStatsManager.
 * Uses a <queries> LAUNCHER intent instead of QUERY_ALL_PACKAGES to keep permissions minimal.
 */
class GameDetector(private val context: Context) {

    private val appContext = context.applicationContext
    private val pm: PackageManager = appContext.packageManager
    private val usageStatsManager: UsageStatsManager?
        get() = appContext.getSystemService(UsageStatsManager::class.java)

    @Volatile
    private var cachedLauncherPackages: Set<String> = emptySet()

    fun hasUsageAccess(): Boolean {
        val appOps = appContext.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                appContext.packageName,
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                appContext.packageName,
            )
        }
        if (mode == AppOpsManager.MODE_ALLOWED) return true
        if (mode != AppOpsManager.MODE_DEFAULT) return false

        // On some ROMs MODE_DEFAULT falls back to checking actual usage stats availability
        return try {
            val end = System.currentTimeMillis()
            val stats = usageStatsManager?.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                end - 1000L * 60L * 60L,
                end,
            )
            !stats.isNullOrEmpty()
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Returns the foreground game if one is currently active.
     * Returns [ForegroundResult.KeepPrevious] when SystemUI/overlay briefly covers the screen
     * so pulling down the notification shade doesn't flicker Discord status.
     */
    fun checkForegroundGame(customGamePackages: Set<String>): ForegroundResult {
        if (!hasUsageAccess()) return ForegroundResult.NoPermission
        val foregroundPkg = queryForegroundPackage() ?: return ForegroundResult.NoGame

        if (foregroundPkg in IGNORED_TRANSIENT_PACKAGES) {
            return ForegroundResult.KeepPrevious
        }
        if (foregroundPkg == appContext.packageName) {
            return ForegroundResult.KeepPrevious
        }
        if (isHomeLauncher(foregroundPkg)) {
            return ForegroundResult.NoGame
        }

        val appInfo = getAppInfoOrNull(foregroundPkg) ?: return ForegroundResult.NoGame
        val isAutoGame = isLikelyGame(appInfo, foregroundPkg)
        val isCustomGame = foregroundPkg in customGamePackages
        if (!isAutoGame && !isCustomGame) {
            return ForegroundResult.NoGame
        }

        val label = resolveAppLabel(appInfo)
        return ForegroundResult.Playing(
            DetectedGame(
                packageName = foregroundPkg,
                displayName = label,
            )
        )
    }

    fun listLaunchableApps(customGamePackages: Set<String>): List<LaunchableApp> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
        } catch (_: Exception) {
            emptyList()
        }

        val seen = HashSet<String>()
        return activities.mapNotNull { resolveInfo ->
            val pkg = resolveInfo.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == appContext.packageName || !seen.add(pkg)) return@mapNotNull null
            val appInfo = resolveInfo.activityInfo.applicationInfo ?: return@mapNotNull null
            val label = resolveInfo.loadLabel(pm)?.toString()?.trim()
                ?.ifEmpty { resolveAppLabel(appInfo) }
                ?: resolveAppLabel(appInfo)
            LaunchableApp(
                packageName = pkg,
                label = label,
                isAutoDetectedGame = isLikelyGame(appInfo, pkg),
                isCustomEnabled = pkg in customGamePackages,
            )
        }.sortedWith(
            compareByDescending<LaunchableApp> { it.isAutoDetectedGame || it.isCustomEnabled }
                .thenBy { it.label.lowercase() }
        )
    }

    private fun queryForegroundPackage(): String? {
        val manager = usageStatsManager ?: return null
        val now = System.currentTimeMillis()

        // 1. Check recent exact transition events (most accurate and instant)
        val eventPkg = try {
            val events = manager.queryEvents(now - EVENT_LOOKBACK_MS, now)
            val event = UsageEvents.Event()
            var latestPkg: String? = null
            var latestTime = 0L
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val isForegroundEvent = event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                    @Suppress("DEPRECATION")
                    (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND)
                if (isForegroundEvent && event.timeStamp >= latestTime && !event.packageName.isNullOrBlank()) {
                    latestTime = event.timeStamp
                    latestPkg = event.packageName
                }
            }
            latestPkg
        } catch (_: Exception) {
            null
        }
        if (eventPkg != null) return eventPkg

        // 2. Fallback to most recently used app (handles long uninterrupted gaming sessions)
        return try {
            val stats = manager.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                now - STATS_LOOKBACK_MS,
                now,
            )
            stats.orEmpty()
                .filter { !it.packageName.isNullOrBlank() && it.lastTimeUsed > 0L }
                .maxByOrNull { it.lastTimeUsed }
                ?.packageName
        } catch (_: Exception) {
            null
        }
    }

    private fun isHomeLauncher(packageName: String): Boolean {
        if (cachedLauncherPackages.isEmpty()) {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val launchers = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(homeIntent, PackageManager.ResolveInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(homeIntent, 0)
                }
            } catch (_: Exception) {
                emptyList()
            }
            cachedLauncherPackages = launchers.mapNotNull { it.activityInfo?.packageName }.toSet()
        }
        return packageName in cachedLauncherPackages
    }

    private fun getAppInfoOrNull(packageName: String): ApplicationInfo? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveAppLabel(appInfo: ApplicationInfo): String {
        return try {
            pm.getApplicationLabel(appInfo).toString().trim()
                .ifEmpty { appInfo.packageName.substringAfterLast('.') }
        } catch (_: Exception) {
            appInfo.packageName.substringAfterLast('.')
        }
    }

    private fun isLikelyGame(appInfo: ApplicationInfo, packageName: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            appInfo.category == ApplicationInfo.CATEGORY_GAME
        ) {
            return true
        }
        @Suppress("DEPRECATION")
        if ((appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0) {
            return true
        }
        val lower = packageName.lowercase()
        return KNOWN_GAME_PREFIXES.any { lower.startsWith(it) }
    }

    sealed interface ForegroundResult {
        data object NoPermission : ForegroundResult
        data object KeepPrevious : ForegroundResult
        data object NoGame : ForegroundResult
        data class Playing(val game: DetectedGame) : ForegroundResult
    }

    companion object {
        private const val EVENT_LOOKBACK_MS = 1000L * 60L * 2L
        private const val STATS_LOOKBACK_MS = 1000L * 60L * 30L

        private val IGNORED_TRANSIENT_PACKAGES = setOf(
            "com.android.systemui",
            "com.samsung.android.app.cocktailbarservice",
            "com.samsung.android.game.gametools",
            "com.samsung.android.game.gos",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "android",
        )

        // Fallback hints for popular mobile games that omit CATEGORY_GAME in their manifest
        private val KNOWN_GAME_PREFIXES = listOf(
            "com.mobile.legends",
            "com.tencent.ig",
            "com.pubg.",
            "com.dts.freefire",
            "com.mihoyo.",
            "com.hoyoverse.",
            "com.roblox.",
            "com.mojang.minecraft",
            "com.supercell.",
            "com.activision.callofduty",
            "com.garena.game.",
            "com.riotgames.",
            "com.epicgames.fortnite",
            "com.netease.",
            "jp.konami.pesam",
            "com.ea.gp.",
            "com.innersloth.spacemafia",
            "com.kiloo.subwaysurf",
            "com.kurogame.",
            "com.levelinfinite.",
            "com.nianticlabs.",
            "com.valvesoftware.",
            "com.king.",
            "com.gameloft.",
        )
    }
}
