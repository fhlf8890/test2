package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.SamRpcApp
import com.example.model.ActivityKind
import com.example.model.LaunchableApp
import com.example.model.RpcConfig
import com.example.model.RpcRuntimeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SamRpcUiState(
    val draftStatus: String = "",
    val draftActivityName: String = RpcConfig.DEFAULT_ACTIVITY_NAME,
    val draftSubline: String = "",
    val showTokenSheet: Boolean = false,
    val showGamesSheet: Boolean = false,
    val showStatusSheet: Boolean = false,
    val installedApps: List<LaunchableApp> = emptyList(),
    val showOptionsExpanded: Boolean = false,
    val tokenInput: String = "",
    val tokenInputError: String? = null,
    val feedbackMessage: String? = null,
)

class SamRpcViewModel(application: Application) : AndroidViewModel(application) {

    private val controller = (application as SamRpcApp).rpcController

    val runtimeState: StateFlow<RpcRuntimeState> = controller.runtimeState
    val config: StateFlow<RpcConfig> = controller.config

    private val _uiState = MutableStateFlow(
        SamRpcUiState(
            draftStatus = controller.config.value.customStatus,
            draftActivityName = controller.config.value.activityName,
            draftSubline = controller.config.value.subline,
        )
    )
    val uiState: StateFlow<SamRpcUiState> = _uiState.asStateFlow()

    init {
        reloadInstalledApps()
    }

    fun refreshUsageAccess() {
        controller.refreshUsageAccess()
        reloadInstalledApps()
    }

    fun onTogglePower(): Boolean {
        val current = runtimeState.value
        if (current.isRunningOrConnecting) {
            controller.stopRpc()
            return true
        }
        if (!config.value.hasToken) {
            _uiState.update { it.copy(showTokenSheet = true, tokenInputError = null) }
            return false
        }
        applyPresenceDrafts(showFeedback = false)
        return controller.startRpc()
    }

    fun onToggleAutoDetectGames(enabled: Boolean) {
        controller.updatePresenceConfig(autoDetectGames = enabled)
    }

    fun openGamesSheet() {
        _uiState.update { it.copy(showGamesSheet = true) }
        reloadInstalledApps()
    }

    fun dismissGamesSheet() {
        _uiState.update { it.copy(showGamesSheet = false) }
    }

    fun openStatusSheet() {
        _uiState.update {
            it.copy(
                showStatusSheet = true,
                draftStatus = config.value.customStatus,
                draftActivityName = config.value.activityName,
                draftSubline = config.value.subline,
            )
        }
    }

    fun dismissStatusSheet() {
        _uiState.update { it.copy(showStatusSheet = false) }
    }

    fun toggleCustomGame(packageName: String) {
        controller.toggleCustomGamePackage(packageName)
        reloadInstalledApps()
    }

    fun togglePinnedGame(app: LaunchableApp) {
        val wasPinned = config.value.pinnedGamePackage == app.packageName
        controller.togglePinnedGame(app.packageName, app.label)
        val msg = if (wasPinned) {
            "Switched back to ${config.value.effectiveActivityName}"
        } else {
            "Fake playing ${app.label}"
        }
        _uiState.update { it.copy(feedbackMessage = msg) }
    }

    fun clearPinnedGame() {
        controller.clearPinnedGame()
        _uiState.update {
            it.copy(feedbackMessage = "Switched back to ${config.value.effectiveActivityName}")
        }
    }

    private fun reloadInstalledApps() {
        viewModelScope.launch {
            val apps = withContext(Dispatchers.IO) {
                controller.listInstalledApps()
            }
            _uiState.update { it.copy(installedApps = apps) }
        }
    }

    fun onDraftStatusChange(value: String) {
        _uiState.update { it.copy(draftStatus = value.take(RpcConfig.MAX_STATUS_LENGTH)) }
    }

    fun onDraftActivityNameChange(value: String) {
        _uiState.update { it.copy(draftActivityName = value.take(64)) }
    }

    fun onDraftSublineChange(value: String) {
        _uiState.update { it.copy(draftSubline = value.take(RpcConfig.MAX_STATUS_LENGTH)) }
    }

    fun applyPresenceDrafts(showFeedback: Boolean = true) {
        val draft = _uiState.value
        controller.updatePresenceConfig(
            activityName = draft.draftActivityName.ifBlank { RpcConfig.DEFAULT_ACTIVITY_NAME },
            customStatus = draft.draftStatus,
            subline = draft.draftSubline,
        )
        if (showFeedback && runtimeState.value.isRunningOrConnecting) {
            _uiState.update { it.copy(feedbackMessage = "Status updated live") }
        }
    }

    fun selectPreset(preset: String) {
        val newStatus = if (config.value.customStatus.trim().equals(preset, ignoreCase = true)) {
            ""
        } else {
            preset
        }
        _uiState.update { it.copy(draftStatus = newStatus) }
        controller.updatePresenceConfig(customStatus = newStatus)
        if (runtimeState.value.isRunningOrConnecting) {
            val msg = if (newStatus.isEmpty()) "Custom status cleared" else "Switched to \"$newStatus\""
            _uiState.update { it.copy(feedbackMessage = msg) }
        }
    }

    fun saveCurrentAsPreset() {
        val message = _uiState.value.draftStatus.trim()
        if (message.isEmpty()) return
        controller.addPreset(message)
        controller.updatePresenceConfig(customStatus = message)
        _uiState.update { it.copy(feedbackMessage = "Saved \"$message\"") }
    }

    fun removePreset(preset: String) {
        controller.removePreset(preset)
    }

    fun selectActivityKind(kind: ActivityKind) {
        controller.updatePresenceConfig(activityKind = kind)
    }

    fun toggleElapsedTimer() {
        controller.updatePresenceConfig(showElapsedTimer = !config.value.showElapsedTimer)
    }

    fun toggleCustomBubble() {
        controller.updatePresenceConfig(syncCustomBubble = !config.value.syncCustomBubble)
    }

    fun toggleOptionsExpanded() {
        _uiState.update { it.copy(showOptionsExpanded = !it.showOptionsExpanded) }
    }

    fun openTokenSheet() {
        _uiState.update { it.copy(showTokenSheet = true, tokenInputError = null) }
    }

    fun dismissTokenSheet() {
        _uiState.update { it.copy(showTokenSheet = false, tokenInput = "", tokenInputError = null) }
    }

    fun onTokenInputChange(value: String) {
        _uiState.update { it.copy(tokenInput = value, tokenInputError = null) }
    }

    fun saveToken(connectImmediately: Boolean) {
        val raw = _uiState.value.tokenInput.trim()
        if (raw.isEmpty()) {
            _uiState.update { it.copy(tokenInputError = "Please enter a Discord token first.") }
            return
        }
        val ok = controller.saveToken(raw)
        if (!ok) {
            _uiState.update { it.copy(tokenInputError = "Could not encrypt token on this device.") }
            return
        }
        _uiState.update {
            it.copy(
                showTokenSheet = false,
                tokenInput = "",
                tokenInputError = null,
                feedbackMessage = if (connectImmediately) null else "Token saved securely",
            )
        }
        if (connectImmediately) {
            applyPresenceDrafts(showFeedback = false)
            controller.startRpc()
        }
    }

    fun clearToken() {
        controller.clearToken()
        _uiState.update {
            it.copy(
                tokenInput = "",
                tokenInputError = null,
                feedbackMessage = "Token removed from device",
            )
        }
    }

    fun dismissError() {
        controller.dismissError()
    }

    fun showFeedback(message: String) {
        _uiState.update { it.copy(feedbackMessage = message) }
    }

    fun consumeFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }
}
