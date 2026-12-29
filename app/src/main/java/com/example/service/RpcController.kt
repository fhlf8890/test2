package com.example.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Single lightweight process-wide coordinator shared by MainActivity,
 * SamsungRpcService, and SamsungRpcTileService.
 */
class RpcController(context: Context) {

    private val appContext = context.applicationContext
    val preferences = RpcPreferences(appContext)
    val gameDetector = GameDetector(appContext)

    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var gamePollingJob: Job? = null

    private val _runtimeState = MutableStateFlow(
        RpcRuntimeState(hasUsageAccess = gameDetector.hasUsageAccess())
    )
    val runtimeState: StateFlow<RpcRuntimeState> = _runtimeState.asStateFlow()

    val config: StateFlow<RpcConfig> = preferences.config

    private val gatewayClient = DiscordGatewayClient { connectionState ->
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

        val detected = if (enabled) current.detectedGame else null

        _runtimeState.value = current.copy(
            connectionState = connectionState,
            isEnabled = enabled,
            activeSinceEpochMs = activeSince,
            detectedGame = detected,
            hasUsageAccess = gameDetector.hasUsageAccess(),
        )

        if (enabled && config.value.autoDetectGames) {
            startGamePollingIfNeeded()
        } else {
            stopGamePolling()
        }

        syncQuickSettingsTile()
        SamsungRpcService.refreshNotificationIfRunning(
            appContext,
            connectionState,
            config.value,
            detected,
        )
    }

    fun startRpc(): Boolean {
        val token = preferences.getToken()
        if (token.isNullOrBlank()) {
            _runtimeState.value = _runtimeState.value.copy(
                connectionState = ConnectionState.Error(ErrorKind.TOKEN_MISSING),
                isEnabled = false,
                activeSinceEpochMs = null,
                detectedGame = null,
            )
            syncQuickSettingsTile()
            return false
        }
        val hasUsage = gameDetector.hasUsageAccess()
        _runtimeState.value = _runtimeState.value.copy(
            connectionState = ConnectionState.Connecting,
            isEnabled = true,
            activeSinceEpochMs = System.currentTimeMillis(),
            hasUsageAccess = hasUsage,
        )
        syncQuickSettingsTile()
        val intent = Intent(appContext, SamsungRpcService::class.java).apply {
            action = SamsungRpcService.ACTION_START
        }
        return try {
            ContextCompat.startForegroundService(appContext, intent)
            true
        } catch (_: Exception) {
            connectGatewayInternal()
            true
        }
    }

    fun stopRpc() {
        stopGamePolling()
        gatewayClient.disconnect()
        _runtimeState.value = _runtimeState.value.copy(
            connectionState = ConnectionState.Offline,
            isEnabled = false,
            activeSinceEpochMs = null,
            detectedGame = null,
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

    fun refreshUsageAccess() {
        val granted = gameDetector.hasUsageAccess()
        val current = _runtimeState.value
        _runtimeState.value = current.copy(hasUsageAccess = granted)
        if (granted && current.isRunningOrConnecting && config.value.autoDetectGames) {
            startGamePollingIfNeeded()
        } else if (!granted) {
            stopGamePolling()
            if (current.detectedGame != null) {
                updateDetectedGame(null)
            }
        }
    }

    fun listInstalledApps(): List<LaunchableApp> {
        return gameDetector.listLaunchableApps(config.value.customGamePackages)
    }

    fun toggleCustomGamePackage(packageName: String) {
        preferences.toggleCustomGamePackage(packageName)
        if (_runtimeState.value.isRunningOrConnecting && config.value.autoDetectGames) {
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
        if (saved && _runtimeState.value.connectionState is ConnectionState.Error) {
            _runtimeState.value = _runtimeState.value.copy(connectionState = ConnectionState.Offline)
        }
        syncQuickSettingsTile()
        return saved
    }

    fun clearToken() {
        if (_runtimeState.value.isRunningOrConnecting) {
            stopRpc()
        }
        preferences.clearToken()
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
        val activeGame = if (updated.autoDetectGames) {
            _runtimeState.value.detectedGame
        } else {
            null
        }
        if (!updated.autoDetectGames && _runtimeState.value.detectedGame != null) {
            _runtimeState.value = _runtimeState.value.copy(detectedGame = null)
        }

        if (_runtimeState.value.isRunningOrConnecting) {
            if (updated.autoDetectGames) {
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
        val token = preferences.getToken()
        if (token.isNullOrBlank()) {
            _runtimeState.value = _runtimeState.value.copy(
                connectionState = ConnectionState.Error(ErrorKind.TOKEN_MISSING),
                isEnabled = false,
                activeSinceEpochMs = null,
                detectedGame = null,
            )
            syncQuickSettingsTile()
            return
        }
        val initialGame = if (config.value.autoDetectGames && gameDetector.hasUsageAccess()) {
            when (val res = gameDetector.checkForegroundGame(config.value.customGamePackages)) {
                is GameDetector.ForegroundResult.Playing -> res.game
                else -> null
            }
        } else {
            null
        }
        _runtimeState.value = _runtimeState.value.copy(
            detectedGame = initialGame,
            hasUsageAccess = gameDetector.hasUsageAccess(),
        )
        gatewayClient.connect(token, preferences.config.value, initialGame)
        if (config.value.autoDetectGames) {
            startGamePollingIfNeeded()
        }
    }

    internal fun disconnectGatewayInternal() {
        stopGamePolling()
        gatewayClient.disconnect()
    }

    internal fun handleServiceTimeout() {
        stopGamePolling()
        gatewayClient.disconnect()
        _runtimeState.value = _runtimeState.value.copy(
            connectionState = ConnectionState.Error(ErrorKind.SERVICE_TIMEOUT),
            isEnabled = false,
            activeSinceEpochMs = null,
            detectedGame = null,
        )
        syncQuickSettingsTile()
    }

    private fun startGamePollingIfNeeded() {
        if (gamePollingJob?.isActive == true) return
        if (!config.value.autoDetectGames) return
        if (!gameDetector.hasUsageAccess()) return

        gamePollingJob = controllerScope.launch {
            while (isActive && _runtimeState.value.isRunningOrConnecting && config.value.autoDetectGames) {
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
        val result = gameDetector.checkForegroundGame(config.value.customGamePackages)
        when (result) {
            GameDetector.ForegroundResult.NoPermission -> {
                _runtimeState.value = _runtimeState.value.copy(hasUsageAccess = false)
                if (_runtimeState.value.detectedGame != null) {
                    updateDetectedGame(null)
                }
                stopGamePolling()
            }

            GameDetector.ForegroundResult.KeepPrevious -> {
                // Keep showing the active game while pulling down notification shade, etc.
            }

            GameDetector.ForegroundResult.NoGame -> {
                if (_runtimeState.value.detectedGame != null) {
                    updateDetectedGame(null)
                }
            }

            is GameDetector.ForegroundResult.Playing -> {
                val previous = _runtimeState.value.detectedGame
                if (previous?.packageName != result.game.packageName) {
                    updateDetectedGame(result.game)
                }
            }
        }
    }

    private fun updateDetectedGame(game: DetectedGame?) {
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
            syncQuickSettingsTile()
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
        private const val POLL_INTERVAL_MS = 4000L
    }
}
