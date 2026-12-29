package com.example.model

enum class ActivityKind(val discordType: Int, val label: String) {
    PLAYING(0, "Playing"),
    LISTENING(2, "Listening"),
    WATCHING(3, "Watching"),
    COMPETING(5, "Competing");

    companion object {
        fun fromDiscordType(type: Int): ActivityKind =
            entries.firstOrNull { it.discordType == type } ?: PLAYING
    }
}

data class DetectedGame(
    val packageName: String,
    val displayName: String,
    val startedAtEpochMs: Long = System.currentTimeMillis(),
    val discordApplicationId: String? = null,
    val isManualFake: Boolean = false,
)

data class LaunchableApp(
    val packageName: String,
    val label: String,
    val isAutoDetectedGame: Boolean,
    val isCustomEnabled: Boolean,
)

sealed interface ConnectionState {
    data object Offline : ConnectionState
    data object Connecting : ConnectionState
    data class Reconnecting(
        val attempt: Int,
        val reason: String? = null,
    ) : ConnectionState
    data class Live(
        val username: String?,
        val latencyMs: Long?,
        val connectedAtEpochMs: Long,
    ) : ConnectionState

    data class Error(
        val kind: ErrorKind,
        val detail: String? = null,
    ) : ConnectionState
}

enum class ErrorKind {
    TOKEN_MISSING,
    AUTH_FAILED,
    NETWORK,
    SERVICE_TIMEOUT,
}

data class RpcConfig(
    val activityName: String = DEFAULT_ACTIVITY_NAME,
    val customStatus: String = "",
    val subline: String = "",
    val activityKind: ActivityKind = ActivityKind.PLAYING,
    val showElapsedTimer: Boolean = true,
    val syncCustomBubble: Boolean = true,
    val autoDetectGames: Boolean = true,
    val customGamePackages: Set<String> = emptySet(),
    val pinnedGamePackage: String? = null,
    val pinnedGameName: String? = null,
    val presets: List<String> = DEFAULT_PRESETS,
    val hasToken: Boolean = false,
) {
    val effectiveActivityName: String
        get() = activityName.trim().ifEmpty { DEFAULT_ACTIVITY_NAME }

    val hasPinnedGame: Boolean
        get() = !pinnedGamePackage.isNullOrBlank() && !pinnedGameName.isNullOrBlank()

    companion object {
        const val DEFAULT_ACTIVITY_NAME = "samsung"
        const val MAX_STATUS_LENGTH = 128
        val DEFAULT_PRESETS = listOf(
            "On Galaxy",
            "Busy coding",
            "Chilling",
            "Battery low",
        )
    }
}

data class RpcRuntimeState(
    val connectionState: ConnectionState = ConnectionState.Offline,
    val isEnabled: Boolean = false,
    val activeSinceEpochMs: Long? = null,
    val detectedGame: DetectedGame? = null,
    val hasUsageAccess: Boolean = false,
    val connectionLogs: List<String> = emptyList(),
) {
    val isRunningOrConnecting: Boolean
        get() = connectionState is ConnectionState.Live ||
            connectionState is ConnectionState.Connecting ||
            connectionState is ConnectionState.Reconnecting
}
