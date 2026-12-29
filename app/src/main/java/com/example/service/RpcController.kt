package com.example.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.example.data.DiscordGatewayClient
import com.example.data.RpcPreferences
import com.example.model.ActivityKind
import com.example.model.ConnectionState
import com.example.model.ErrorKind
import com.example.model.RpcConfig
import com.example.model.RpcRuntimeState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Single lightweight process-wide coordinator shared by MainActivity,
 * SamsungRpcService, and SamsungRpcTileService.
 */
class RpcController(context: Context) {

    private val appContext = context.applicationContext
    val preferences = RpcPreferences(appContext)

    private val _runtimeState = MutableStateFlow(RpcRuntimeState())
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

        _runtimeState.value = RpcRuntimeState(
            connectionState = connectionState,
            isEnabled = enabled,
            activeSinceEpochMs = activeSince,
        )
        syncQuickSettingsTile()
        SamsungRpcService.refreshNotificationIfRunning(appContext, connectionState, config.value)
    }

    /**
     * Requests the foreground service to start broadcasting "samsung".
     * Returns false if no token is saved.
     */
    fun startRpc(): Boolean {
        val token = preferences.getToken()
        if (token.isNullOrBlank()) {
            _runtimeState.value = RpcRuntimeState(
                connectionState = ConnectionState.Error(ErrorKind.TOKEN_MISSING),
                isEnabled = false,
                activeSinceEpochMs = null,
            )
            syncQuickSettingsTile()
            return false
        }
        _runtimeState.value = RpcRuntimeState(
            connectionState = ConnectionState.Connecting,
            isEnabled = true,
            activeSinceEpochMs = System.currentTimeMillis(),
        )
        syncQuickSettingsTile()
        val intent = Intent(appContext, SamsungRpcService::class.java).apply {
            action = SamsungRpcService.ACTION_START
        }
        return try {
            ContextCompat.startForegroundService(appContext, intent)
            true
        } catch (_: Exception) {
            // Fall back to direct connect if FGS start was temporarily restricted
            connectGatewayInternal()
            true
        }
    }

    fun stopRpc() {
        gatewayClient.disconnect()
        _runtimeState.value = RpcRuntimeState(
            connectionState = ConnectionState.Offline,
            isEnabled = false,
            activeSinceEpochMs = null,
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

    fun dismissError() {
        if (_runtimeState.value.connectionState is ConnectionState.Error) {
            _runtimeState.value = _runtimeState.value.copy(connectionState = ConnectionState.Offline)
            syncQuickSettingsTile()
        }
    }

    fun saveToken(rawToken: String): Boolean {
        val saved = preferences.saveToken(rawToken)
        if (saved && _runtimeState.value.connectionState is ConnectionState.Error) {
            _runtimeState.value = RpcRuntimeState(connectionState = ConnectionState.Offline)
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
    ) {
        preferences.updatePresence(
            activityName = activityName,
            customStatus = customStatus,
            subline = subline,
            activityKind = activityKind,
            showElapsedTimer = showElapsedTimer,
            syncCustomBubble = syncCustomBubble,
        )
        val updated = preferences.config.value
        if (_runtimeState.value.isRunningOrConnecting) {
            gatewayClient.updatePresence(updated)
            SamsungRpcService.refreshNotificationIfRunning(
                appContext,
                _runtimeState.value.connectionState,
                updated,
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
            _runtimeState.value = RpcRuntimeState(
                connectionState = ConnectionState.Error(ErrorKind.TOKEN_MISSING),
                isEnabled = false,
                activeSinceEpochMs = null,
            )
            syncQuickSettingsTile()
            return
        }
        gatewayClient.connect(token, preferences.config.value)
    }

    internal fun disconnectGatewayInternal() {
        gatewayClient.disconnect()
    }

    internal fun handleServiceTimeout() {
        gatewayClient.disconnect()
        _runtimeState.value = RpcRuntimeState(
            connectionState = ConnectionState.Error(ErrorKind.SERVICE_TIMEOUT),
            isEnabled = false,
            activeSinceEpochMs = null,
        )
        syncQuickSettingsTile()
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
}
