package com.example.data

import com.example.model.ConnectionState
import com.example.model.DetectedGame
import com.example.model.ErrorKind
import com.example.model.RpcConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight Discord Gateway v10 WebSocket client built directly on OkHttp and org.json.
 * Never logs user tokens.
 */
class DiscordGatewayClient(
    private val onStateChange: (ConnectionState) -> Unit,
) {
    private val httpClient = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    private var scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var heartbeatJob: Job? = null
    private var reconnectJob: Job? = null

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var currentToken: String? = null

    @Volatile
    private var currentConfig: RpcConfig = RpcConfig()

    @Volatile
    private var currentDetectedGame: DetectedGame? = null

    @Volatile
    private var currentUsername: String? = null

    private var connectedAtEpochMs: Long = 0L
    private val sessionStartedAtEpochMs = AtomicLong(0L)
    private val lastSequence = AtomicInteger(-1)
    private val lastHeartbeatSentMs = AtomicLong(0L)
    private val lastLatencyMs = AtomicLong(-1L)
    private val reconnectAttempt = AtomicInteger(0)
    private val awaitingHeartbeatAck = AtomicBoolean(false)
    private val intentionallyStopped = AtomicBoolean(true)

    fun connect(token: String, config: RpcConfig, detectedGame: DetectedGame? = null) {
        if (scope.coroutineContext[Job]?.isActive != true) {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        }
        intentionallyStopped.set(false)
        currentToken = token
        currentConfig = config
        currentDetectedGame = detectedGame
        currentUsername = null
        reconnectAttempt.set(0)
        sessionStartedAtEpochMs.set(System.currentTimeMillis())
        onStateChange(ConnectionState.Connecting)
        openSocket()
    }

    fun updatePresence(config: RpcConfig, detectedGame: DetectedGame? = currentDetectedGame) {
        currentConfig = config
        currentDetectedGame = detectedGame
        val socket = webSocket ?: return
        if (intentionallyStopped.get()) return
        val payload = buildPresencePayload(config, detectedGame)
        socket.send(payload.toString())
    }

    fun disconnect() {
        intentionallyStopped.set(true)
        reconnectJob?.cancel()
        reconnectJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        val socket = webSocket
        webSocket = null
        if (socket != null) {
            try {
                // Clear activity immediately before closing so "samsung" disappears promptly
                socket.send(buildClearPresencePayload().toString())
            } catch (_: Exception) {
                // Ignore send errors during teardown
            }
            socket.close(NORMAL_CLOSE_CODE, "User turned off")
        }
        currentToken = null
        currentUsername = null
        lastSequence.set(-1)
        lastLatencyMs.set(-1L)
        onStateChange(ConnectionState.Offline)
    }

    fun release() {
        disconnect()
        scope.cancel()
        httpClient.dispatcher.executorService.shutdown()
    }

    private fun openSocket() {
        if (intentionallyStopped.get()) return
        heartbeatJob?.cancel()
        webSocket?.cancel()

        val request = Request.Builder()
            .url(GATEWAY_URL)
            .build()

        webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                handleGatewayMessage(webSocket, text)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (webSocket !== this@DiscordGatewayClient.webSocket) return
                heartbeatJob?.cancel()
                if (intentionallyStopped.get()) return

                if (code == CLOSE_AUTH_FAILED) {
                    intentionallyStopped.set(true)
                    onStateChange(ConnectionState.Error(ErrorKind.AUTH_FAILED))
                } else {
                    scheduleReconnect()
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (webSocket !== this@DiscordGatewayClient.webSocket) return
                heartbeatJob?.cancel()
                if (intentionallyStopped.get()) return

                if (response?.code == 401 || response?.code == 403) {
                    intentionallyStopped.set(true)
                    onStateChange(ConnectionState.Error(ErrorKind.AUTH_FAILED))
                } else {
                    scheduleReconnect()
                }
            }
        })
    }

    private fun handleGatewayMessage(socket: WebSocket, raw: String) {
        val json = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return
        }

        if (!json.isNull("s")) {
            lastSequence.set(json.optInt("s", lastSequence.get()))
        }

        when (json.optInt("op", -1)) {
            OP_HELLO -> {
                val intervalMs = json.optJSONObject("d")
                    ?.optLong("heartbeat_interval", 41250L)
                    ?.coerceAtLeast(10000L)
                    ?: 41250L
                startHeartbeat(socket, intervalMs)
                sendIdentify(socket)
            }

            OP_HEARTBEAT -> {
                sendHeartbeat(socket)
            }

            OP_HEARTBEAT_ACK -> {
                awaitingHeartbeatAck.set(false)
                val sent = lastHeartbeatSentMs.get()
                if (sent > 0L) {
                    val latency = (System.currentTimeMillis() - sent).coerceAtLeast(1L)
                    lastLatencyMs.set(latency)
                    if (!intentionallyStopped.get() && currentUsername != null) {
                        onStateChange(
                            ConnectionState.Live(
                                username = currentUsername,
                                latencyMs = latency,
                                connectedAtEpochMs = connectedAtEpochMs,
                            )
                        )
                    }
                }
            }

            OP_RECONNECT -> {
                scheduleReconnect(immediate = true)
            }

            OP_INVALID_SESSION -> {
                scheduleReconnect(immediate = false)
            }

            OP_DISPATCH -> {
                val event = json.optString("t")
                if (event == "READY") {
                    val userObj = json.optJSONObject("d")?.optJSONObject("user")
                    val globalName = userObj?.optString("global_name").orEmpty()
                    val username = userObj?.optString("username").orEmpty()
                    currentUsername = globalName.ifBlank { username.ifBlank { null } }
                    connectedAtEpochMs = System.currentTimeMillis()
                    reconnectAttempt.set(0)
                    onStateChange(
                        ConnectionState.Live(
                            username = currentUsername,
                            latencyMs = lastLatencyMs.get().takeIf { it > 0L },
                            connectedAtEpochMs = connectedAtEpochMs,
                        )
                    )
                    // Send a fresh presence update immediately after READY to ensure visibility
                    socket.send(buildPresencePayload(currentConfig, currentDetectedGame).toString())
                }
            }
        }
    }

    private fun startHeartbeat(socket: WebSocket, intervalMs: Long) {
        heartbeatJob?.cancel()
        awaitingHeartbeatAck.set(false)
        heartbeatJob = scope.launch {
            // Initial jittered heartbeat as recommended by Discord Gateway docs
            delay((intervalMs * 0.25).toLong().coerceAtLeast(1000L))
            while (isActive && !intentionallyStopped.get() && socket === webSocket) {
                if (awaitingHeartbeatAck.get()) {
                    // Missed previous ACK; reconnect cleanly
                    scheduleReconnect(immediate = true)
                    break
                }
                sendHeartbeat(socket)
                delay(intervalMs)
            }
        }
    }

    private fun sendHeartbeat(socket: WebSocket) {
        val seq = lastSequence.get()
        val payload = JSONObject().apply {
            put("op", OP_HEARTBEAT)
            put("d", if (seq >= 0) seq else JSONObject.NULL)
        }
        awaitingHeartbeatAck.set(true)
        lastHeartbeatSentMs.set(System.currentTimeMillis())
        socket.send(payload.toString())
    }

    private fun sendIdentify(socket: WebSocket) {
        val token = currentToken ?: return
        val properties = JSONObject().apply {
            put("os", "android")
            put("browser", "Discord Android")
            put("device", "Samsung")
        }
        val presence = buildPresenceData(currentConfig, currentDetectedGame)
        val data = JSONObject().apply {
            put("token", token)
            put("capabilities", 30717)
            put("properties", properties)
            put("presence", presence)
            put("compress", false)
        }
        val payload = JSONObject().apply {
            put("op", OP_IDENTIFY)
            put("d", data)
        }
        socket.send(payload.toString())
    }

    private fun buildPresencePayload(
        config: RpcConfig,
        detectedGame: DetectedGame?,
    ): JSONObject {
        return JSONObject().apply {
            put("op", OP_PRESENCE_UPDATE)
            put("d", buildPresenceData(config, detectedGame))
        }
    }

    private fun buildPresenceData(
        config: RpcConfig,
        detectedGame: DetectedGame?,
    ): JSONObject {
        val activities = JSONArray()
        val trimmedStatus = config.customStatus.trim()
        val trimmedSubline = config.subline.trim()
        val isAutoGameActive = config.autoDetectGames && detectedGame != null

        // When a game is detected, show the game name (type 0 Playing) and keep "samsung" as subline fallback.
        val activityTitle = if (isAutoGameActive) {
            detectedGame.displayName
        } else {
            config.effectiveActivityName
        }
        val activityType = if (isAutoGameActive) {
            0
        } else {
            config.activityKind.discordType
        }
        val stateLine = trimmedSubline.ifEmpty {
            if (isAutoGameActive) config.effectiveActivityName else ""
        }

        val mainActivity = JSONObject().apply {
            put("name", activityTitle)
            put("type", activityType)
            if (trimmedStatus.isNotEmpty()) {
                put("details", trimmedStatus)
            }
            if (stateLine.isNotEmpty()) {
                put("state", stateLine)
            }
            if (config.showElapsedTimer) {
                val startMs = if (isAutoGameActive) {
                    detectedGame.startedAtEpochMs
                } else {
                    sessionStartedAtEpochMs.get().takeIf { it > 0L }
                        ?: System.currentTimeMillis()
                }
                put("timestamps", JSONObject().put("start", startMs))
            }
        }
        activities.put(mainActivity)

        // Optional Discord Custom Status bubble (type 4)
        if (config.syncCustomBubble && trimmedStatus.isNotEmpty()) {
            val customActivity = JSONObject().apply {
                put("name", "Custom Status")
                put("type", TYPE_CUSTOM_STATUS)
                put("state", trimmedStatus)
            }
            activities.put(customActivity)
        }

        return JSONObject().apply {
            put("since", JSONObject.NULL)
            put("activities", activities)
            put("status", "online")
            put("afk", false)
        }
    }

    private fun buildClearPresencePayload(): JSONObject {
        val data = JSONObject().apply {
            put("since", JSONObject.NULL)
            put("activities", JSONArray())
            put("status", "online")
            put("afk", false)
        }
        return JSONObject().apply {
            put("op", OP_PRESENCE_UPDATE)
            put("d", data)
        }
    }

    private fun scheduleReconnect(immediate: Boolean = false) {
        if (intentionallyStopped.get()) return
        reconnectJob?.cancel()
        val attempt = reconnectAttempt.incrementAndGet()
        if (attempt > MAX_RECONNECT_ATTEMPTS) {
            intentionallyStopped.set(true)
            onStateChange(ConnectionState.Error(ErrorKind.NETWORK))
            return
        }
        onStateChange(ConnectionState.Reconnecting(attempt))
        val backoffMs = if (immediate) {
            1500L
        } else {
            (2000L * (1L shl (attempt - 1).coerceAtMost(4))).coerceAtMost(30000L)
        }
        reconnectJob = scope.launch {
            delay(backoffMs)
            if (!intentionallyStopped.get()) {
                openSocket()
            }
        }
    }

    companion object {
        private const val GATEWAY_URL = "wss://gateway.discord.gg/?v=10&encoding=json"
        private const val NORMAL_CLOSE_CODE = 1000
        private const val CLOSE_AUTH_FAILED = 4004
        private const val MAX_RECONNECT_ATTEMPTS = 6

        private const val OP_DISPATCH = 0
        private const val OP_HEARTBEAT = 1
        private const val OP_IDENTIFY = 2
        private const val OP_PRESENCE_UPDATE = 3
        private const val OP_RECONNECT = 7
        private const val OP_INVALID_SESSION = 9
        private const val OP_HELLO = 10
        private const val OP_HEARTBEAT_ACK = 11

        private const val TYPE_CUSTOM_STATUS = 4
    }
}
