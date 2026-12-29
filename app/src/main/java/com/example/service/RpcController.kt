package com.example.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.example.data.DiscordGameCatalog
import com.example.data.DiscordGatewayClient
import com.example.data.GameDetector
import com.example.data.RpcPreferences
import com.example.model.ActivityKind
import com.example.model.ConnectionState
import com.example.model.DetectedGame
import com.example.model.ErrorKind
import com.example.model.LaunchableApp
import com.example.model.RpcConfig
import com.example.model.RpcRuntimeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Single lightweight process-wide coordinator shared by MainActivity,
 * SamsungRpcService, and SamsungRpcTileService.
 */
class RpcController(context: Context) {

    private val appContext = context.applicationContext
    val preferences = RpcPreferences(appContext)
    val gameDetector = GameDetector(appContext)
    private val gameCatalog = DiscordGameCatalog(appContext)

    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var gamePollingJob: Job? = null
    private var catalogLookupJob: Job? = null
    private var serviceFallbackJob: Job? = null

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val _runtimeState = MutableStateFlow(
        RpcRuntimeState(
            hasUsageAccess = gameDetector.hasUsageAccess(),
            detectedGame = buildInitialPinnedGame(preferences.config.value),
        )
    )
    val runtimeState: StateFlow<RpcRuntimeState> = _runtimeState.asStateFlow()

    val config: StateFlow<RpcConfig> = preferences.config

    private val gatewayClient = DiscordGatewayClient(
        onStateChange = { connectionState ->
            val current = _runtimeState.value
            val activeSince = when (connectionState) {
                is ConnectionState.Live -> current.activeSinceEpochMs ?: connectionState.connectedAtEpochMs
                is ConnectionState.Connecting -> current.activeSinceEpochMs ?: System.currentTimeMillis()
                is ConnectionState.Reconnecting -> current.activeSinceEpochMs
                ConnectionState.Offline, is ConnectionState.Error -> null
            }
            val enabled = connectionState is ConnectionState.Live ||
                connectionState is ConnectionState.Connecting ||
                connectionState is ConnectionState.Reconnecting

            // Keep pinned fake game visible even while offline!
            val effectiveGame = when {
                config.value.hasPinnedGame -> current.detectedGame ?: buildInitialPinnedGame(config.value)
                enabled -> current.detectedGame
                else -> null
            }

            _runtimeState.value = current.copy(
                connectionState = connectionState,
                isEnabled = enabled,
                activeSinceEpochMs = activeSince,
                detectedGame = effectiveGame,
                hasUsageAccess = gameDetector.hasUsageAccess(),
            )

            if (enabled && config.value.autoDetectGames && !config.value.hasPinnedGame) {
                startGamePollingIfNeeded()
            } else {
                stopGamePolling()
            }

            syncQuickSettingsTile()
            SamsungRpcService.refreshNotificationIfRunning(
                appContext,
                connectionState,
                config.value,
                effectiveGame,
            )
        },
        onLog = ::appendLog,
    )

    fun startRpc(): Boolean {
        val token = preferences.getToken()
        if (token.isNullOrBlank()) {
            if (preferences.config.value.hasToken) {
                // Corrupt/invalidated Keystore entry — clear cleanly so user can re-save
                preferences.clearToken()
                appendLog("Saved token could not be decrypted; please paste again")
            }
            _runtimeState.value = _runtimeState.value.copy(
                connectionState = ConnectionState.Error(ErrorKind.TOKEN_MISSING),
                isEnabled = false,
                activeSinceEpochMs = null,
            )
            syncQuickSettingsTile()
            return false
        }

        appendLog("Starting RPC service…")
        val hasUsage = gameDetector.hasUsageAccess()
        _runtimeState.value = _runtimeState.value.copy(
            connectionState = ConnectionState.Connecting,
            isEnabled = true,
            activeSinceEpochMs = System.currentTimeMillis(),
            hasUsageAccess = hasUsage,
        )
        syncQuickSettingsTile()

        // Guard against aggressive ROMs (e.g., HyperOS/MIUI) delaying/blocking FGS start
        serviceFallbackJob?.cancel()
        serviceFallbackJob = controllerScope.launch {
            delay(1800L)
            if (!SamsungRpcService.isServiceRunning &&
                _runtimeState.value.connectionState is ConnectionState.Connecting
            ) {
                appendLog("Service delayed — connecting directly")
                connectGatewayInternal()
            }
        }

        val intent = Intent(appContext, SamsungRpcService::class.java).apply {
            action = SamsungRpcService.ACTION_START
        }
        return try {
            ContextCompat.startForegroundService(appContext, intent)
            true
        } catch (e: Exception) {
            appendLog("Service start fallback: ${e.javaClass.simpleName}")
            serviceFallbackJob?.cancel()
            connectGatewayInternal()
            true
        }
    }

    fun stopRpc() {
        serviceFallbackJob?.cancel()
        stopGamePolling()
        gatewayClient.disconnect()
        val pinned = buildInitialPinnedGame(config.value)
        _runtimeState.value = _runtimeState.value.copy(
            connectionState = ConnectionState.Offline,
            isEnabled = false,
            activeSinceEpochMs = null,
            detectedGame = pinned,
            hasUsageAccess = gameDetector.hasUsageAccess(),
        )
        syncQuickSettingsTile()
        try {
            appContext.stopService(Intent(appContext, SamsungRpcService::class.java))
        } catch (_: Exception) {
            // Service already stopped
        }
    }

    fun toggleRpc(): Boolean {
        return if (_runtimeState.value.isRunningOrConnecting) {
            stopRpc()
            true
        } else {
            startRpc()
        }
    }

    /**
     * Manually pin or unpin an installed game so Discord displays it as Playing
     * even when the game is NOT open ("fake playing").
     */
    fun togglePinnedGame(packageName: String, displayName: String) {
        val currentCfg = config.value
        if (currentCfg.pinnedGamePackage == packageName) {
            preferences.setPinnedGame(null, null)
            appendLog("Cleared pinned game")
            val fallback = if (_runtimeState.value.isRunningOrConnecting && currentCfg.autoDetectGames) {
                detectForegroundGameNow()
            } else {
                null
            }
            applyActiveGame(fallback)
            if (_runtimeState.value.isRunningOrConnecting && currentCfg.autoDetectGames) {
                startGamePollingIfNeeded()
            }
        } else {
            preferences.setPinnedGame(packageName, displayName)
            stopGamePolling()
            val fakeGame = DetectedGame(
                packageName = packageName,
                displayName = displayName,
                startedAtEpochMs = System.currentTimeMillis(),
                isManualFake = true,
            )
            appendLog("Pinned game (fake RPC): $displayName")
            applyActiveGame(fakeGame)
            resolveDiscordIconIdAsync(fakeGame)
        }
    }

    fun clearPinnedGame() {
        if (!config.value.hasPinnedGame) return
        preferences.setPinnedGame(null, null)
        appendLog("Cleared pinned game")
        val fallback = if (_runtimeState.value.isRunningOrConnecting && config.value.autoDetectGames) {
            detectForegroundGameNow()
        } else {
            null
        }
        applyActiveGame(fallback)
        if (_runtimeState.value.isRunningOrConnecting && config.value.autoDetectGames) {
            startGamePollingIfNeeded()
        }
    }

    fun refreshUsageAccess() {
        val granted = gameDetector.hasUsageAccess()
        val current = _runtimeState.value
        _runtimeState.value = current.copy(hasUsageAccess = granted)
        if (granted && current.isRunningOrConnecting && config.value.autoDetectGames && !config.value.hasPinnedGame) {
            startGamePollingIfNeeded()
        } else if (!granted && !config.value.hasPinnedGame) {
            stopGamePolling()
            if (current.detectedGame != null) {
                applyActiveGame(null)
            }
        }
    }

    fun listInstalledApps(): List<LaunchableApp> {
        return gameDetector.listLaunchableApps(config.value.customGamePackages)
    }

    fun toggleCustomGamePackage(packageName: String) {
        preferences.toggleCustomGamePackage(packageName)
        if (_runtimeState.value.isRunningOrConnecting &&
            config.value.autoDetectGames &&
            !config.value.hasPinnedGame
        ) {
            controllerScope.launch { pollForegroundGameOnce() }
        }
    }

    fun dismissError() {
        if (_runtimeState.value.connectionState is ConnectionState.Error) {
            _runtimeState.value = _runtimeState.value.copy(connectionState = ConnectionState.Offline)
            syncQuickSettingsTile()
        }
    }

    fun saveToken(rawToken: String): Boolean {
        val saved = preferences.saveToken(rawToken)
        if (saved) {
            appendLog("Token saved securely")
            if (_runtimeState.value.connectionState is ConnectionState.Error) {
                _runtimeState.value = _runtimeState.value.copy(connectionState = ConnectionState.Offline)
            }
        }
        syncQuickSettingsTile()
        return saved
    }

    fun clearToken() {
        if (_runtimeState.value.isRunningOrConnecting) {
            stopRpc()
        }
        preferences.clearToken()
        appendLog("Token removed")
        syncQuickSettingsTile()
    }

    fun updatePresenceConfig(
        activityName: String = config.value.activityName,
        customStatus: String = config.value.customStatus,
        subline: String = config.value.subline,
        activityKind: ActivityKind = config.value.activityKind,
        showElapsedTimer: Boolean = config.value.showElapsedTimer,
        syncCustomBubble: Boolean = config.value.syncCustomBubble,
        autoDetectGames: Boolean = config.value.autoDetectGames,
    ) {
        preferences.updatePresence(
            activityName = activityName,
            customStatus = customStatus,
            subline = subline,
            activityKind = activityKind,
            showElapsedTimer = showElapsedTimer,
            syncCustomBubble = syncCustomBubble,
            autoDetectGames = autoDetectGames,
        )
        val updated = preferences.config.value
        val activeGame = when {
            updated.hasPinnedGame -> _runtimeState.value.detectedGame ?: buildInitialPinnedGame(updated)
            updated.autoDetectGames -> _runtimeState.value.detectedGame
            else -> null
        }
        if (!updated.autoDetectGames && !updated.hasPinnedGame && _runtimeState.value.detectedGame != null) {
            _runtimeState.value = _runtimeState.value.copy(detectedGame = null)
        }

        if (_runtimeState.value.isRunningOrConnecting) {
            if (updated.autoDetectGames && !updated.hasPinnedGame) {
                startGamePollingIfNeeded()
            } else {
                stopGamePolling()
            }
            gatewayClient.updatePresence(updated, activeGame)
            SamsungRpcService.refreshNotificationIfRunning(
                appContext,
                _runtimeState.value.connectionState,
                updated,
                activeGame,
            )
            syncQuickSettingsTile()
        }
    }

    fun addPreset(message: String) {
        preferences.addPreset(message)
    }

    fun removePreset(message: String) {
        preferences.removePreset(message)
    }

    internal fun connectGatewayInternal() {
        serviceFallbackJob?.cancel()
        if (gatewayClient.isActiveOrConnecting()) {
            return
        }
        val token = preferences.getToken()
        if (token.isNullOrBlank()) {
            _runtimeState.value = _runtimeState.value.copy(
                connectionState = ConnectionState.Error(ErrorKind.TOKEN_MISSING),
                isEnabled = false,
                activeSinceEpochMs = null,
            )
            syncQuickSettingsTile()
            return
        }
        val cfg = preferences.config.value
        val initialGame = when {
            cfg.hasPinnedGame -> buildInitialPinnedGame(cfg)
            cfg.autoDetectGames && gameDetector.hasUsageAccess() -> detectForegroundGameNow()
            else -> null
        }
        _runtimeState.value = _runtimeState.value.copy(
            detectedGame = initialGame,
            hasUsageAccess = gameDetector.hasUsageAccess(),
        )
        gatewayClient.connect(token, cfg, initialGame)
        if (initialGame != null) {
            resolveDiscordIconIdAsync(initialGame)
        }
        if (cfg.autoDetectGames && !cfg.hasPinnedGame) {
            startGamePollingIfNeeded()
        }
    }

    internal fun disconnectGatewayInternal() {
        serviceFallbackJob?.cancel()
        stopGamePolling()
        gatewayClient.disconnect()
    }

    internal fun handleServiceTimeout() {
        serviceFallbackJob?.cancel()
        stopGamePolling()
        gatewayClient.disconnect()
        _runtimeState.value = _runtimeState.value.copy(
            connectionState = ConnectionState.Error(ErrorKind.SERVICE_TIMEOUT),
            isEnabled = false,
            activeSinceEpochMs = null,
            detectedGame = buildInitialPinnedGame(config.value),
        )
        syncQuickSettingsTile()
    }

    private fun resolveDiscordIconIdAsync(game: DetectedGame) {
        catalogLookupJob?.cancel()
        catalogLookupJob = controllerScope.launch {
            val match = gameCatalog.findApplicationId(game.displayName)
            val currentGame = _runtimeState.value.detectedGame
            if (match != null && currentGame?.packageName == game.packageName) {
                val enriched = currentGame.copy(
                    discordApplicationId = match.id,
                    displayName = currentGame.displayName,
                )
                appendLog("Matched Discord icon ID for ${game.displayName}")
                _runtimeState.value = _runtimeState.value.copy(detectedGame = enriched)
                if (_runtimeState.value.isRunningOrConnecting) {
                    gatewayClient.updatePresence(config.value, enriched)
                }
            }
        }
    }

    private fun detectForegroundGameNow(): DetectedGame? {
        return when (val res = gameDetector.checkForegroundGame(config.value.customGamePackages)) {
            is GameDetector.ForegroundResult.Playing -> res.game
            else -> null
        }
    }

    private fun buildInitialPinnedGame(cfg: RpcConfig): DetectedGame? {
        val pkg = cfg.pinnedGamePackage
        val name = cfg.pinnedGameName
        return if (!pkg.isNullOrBlank() && !name.isNullOrBlank()) {
            DetectedGame(
                packageName = pkg,
                displayName = name,
                startedAtEpochMs = System.currentTimeMillis(),
                isManualFake = true,
            )
        } else {
            null
        }
    }

    private fun startGamePollingIfNeeded() {
        if (gamePollingJob?.isActive == true) return
        if (!config.value.autoDetectGames || config.value.hasPinnedGame) return
        if (!gameDetector.hasUsageAccess()) return

        gamePollingJob = controllerScope.launch {
            while (isActive && _runtimeState.value.isRunningOrConnecting &&
                config.value.autoDetectGames && !config.value.hasPinnedGame
            ) {
                pollForegroundGameOnce()
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    private fun stopGamePolling() {
        gamePollingJob?.cancel()
        gamePollingJob = null
    }

    private fun pollForegroundGameOnce() {
        if (config.value.hasPinnedGame) return
        val result = gameDetector.checkForegroundGame(config.value.customGamePackages)
        when (result) {
            GameDetector.ForegroundResult.NoPermission -> {
                _runtimeState.value = _runtimeState.value.copy(hasUsageAccess = false)
                if (_runtimeState.value.detectedGame != null) {
                    applyActiveGame(null)
                }
                stopGamePolling()
            }

            GameDetector.ForegroundResult.KeepPrevious -> Unit

            GameDetector.ForegroundResult.NoGame -> {
                if (_runtimeState.value.detectedGame != null) {
                    applyActiveGame(null)
                }
            }

            is GameDetector.ForegroundResult.Playing -> {
                val previous = _runtimeState.value.detectedGame
                if (previous?.packageName != result.game.packageName) {
                    appendLog("Detected game: ${result.game.displayName}")
                    applyActiveGame(result.game)
                    resolveDiscordIconIdAsync(result.game)
                }
            }
        }
    }

    private fun applyActiveGame(game: DetectedGame?) {
        val current = _runtimeState.value
        _runtimeState.value = current.copy(detectedGame = game)
        if (current.isRunningOrConnecting) {
            gatewayClient.updatePresence(config.value, game)
            SamsungRpcService.refreshNotificationIfRunning(
                appContext,
                current.connectionState,
                config.value,
                game,
            )
        }
        syncQuickSettingsTile()
    }

    private fun appendLog(message: String) {
        val stamped = synchronized(timeFormat) { "${timeFormat.format(Date())}  $message" }
        _runtimeState.update { state ->
            state.copy(connectionLogs = (state.connectionLogs + stamped).takeLast(MAX_LOG_LINES))
        }
    }

    fun syncQuickSettingsTile() {
        try {
            TileService.requestListeningState(
                appContext,
                ComponentName(appContext, SamsungRpcTileService::class.java),
            )
        } catch (_: Exception) {
            // Ignored if tile hasn't been added yet
        }
    }

    companion object {
        private const val POLL_INTERVAL_MS = 8000L
        private const val MAX_LOG_LINES = 20
    }
}
