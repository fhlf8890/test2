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
 * Lightweight Discord Gateway WebSocket client built directly on OkHttp and org.json.
 * Never logs user tokens.
 *
 * Important: intentionally does NOT set OkHttp's pingInterval, because Discord Gateway
 * relies on application-level JSON OP 1 / OP 11 heartbeats rather than RFC-6455 pings.
 */
class DiscordGatewayClient(
    private val onStateChange: (ConnectionState) -> Unit,
) {
    private val httpClient = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .connectTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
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
    private val socketGeneration = AtomicLong(0L)
    private val lastSequence = AtomicInteger(-1)
    private val lastHeartbeatSentMs = AtomicLong(0L)
    private val lastLatencyMs = AtomicLong(-1L)
    private val reconnectAttempt = AtomicInteger(0)
    private val awaitingHeartbeatAck = AtomicBoolean(false)
    private val intentionallyStopped = AtomicBoolean(true)

    fun connect(token: String, config: RpcConfig, detectedGame: DetectedGame? = null) {
        val cleanedToken = sanitizeToken(token)
        if (cleanedToken.isEmpty()) {
            onStateChange(ConnectionState.Error(ErrorKind.TOKEN_MISSING))
            return
        }
        if (scope.coroutineContext[Job]?.isActive != true) {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        }
        reconnectJob?.cancel()
        reconnectJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null

        intentionallyStopped.set(false)
        currentToken = cleanedToken
        currentConfig = config
        currentDetectedGame = detectedGame
        currentUsername = null
        reconnectAttempt.set(0)
        lastSequence.set(-1)
        lastLatencyMs.set(-1L)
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
        socketGeneration.incrementAndGet()
        reconnectJob?.cancel()
        reconnectJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        val socket = webSocket
        webSocket = null
        if (socket != null) {
            try {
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
        val oldSocket = webSocket
        webSocket = null
        oldSocket?.cancel()

        val generation = socketGeneration.incrementAndGet()
        val request = Request.Builder()
            .url(GATEWAY_URL)
            .header("Origin", "https://discord.com")
            .header("User-Agent", USER_AGENT)
            .build()

        webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (generation != socketGeneration.get()) return
                handleGatewayMessage(webSocket, generation, text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (generation != socketGeneration.get()) return
                webSocket.close(NORMAL_CLOSE_CODE, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (generation != socketGeneration.get()) return
                heartbeatJob?.cancel()
                if (intentionallyStopped.get()) return

                val detail = buildString {
                    append("Code ")
                    append(code)
                    if (reason.isNotBlank()) {
                        append(" · ")
                        append(reason.take(60))
                    }
                }

                when (code) {
                    CLOSE_AUTH_FAILED -> {
                        intentionallyStopped.set(true)
                        onStateChange(ConnectionState.Error(ErrorKind.AUTH_FAILED, detail))
                    }

                    CLOSE_INVALID_API_VERSION,
                    CLOSE_INVALID_INTENTS,
                    CLOSE_DISALLOWED_INTENTS,
                    -> {
                        intentionallyStopped.set(true)
                        onStateChange(ConnectionState.Error(ErrorKind.NETWORK, detail))
                    }

                    else -> scheduleReconnect(reason = detail)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (generation != socketGeneration.get()) return
                heartbeatJob?.cancel()
                if (intentionallyStopped.get()) return

                if (response?.code == 401 || response?.code == 403) {
                    intentionallyStopped.set(true)
                    onStateChange(
                        ConnectionState.Error(
                            ErrorKind.AUTH_FAILED,
                            "HTTP ${response.code}",
                        )
                    )
                } else {
                    val reason = response?.code?.let { "HTTP $it" }
                        ?: t.javaClass.simpleName.ifBlank { "Network error" }
                    scheduleReconnect(reason = reason)
                }
            }
        })
    }

    private fun handleGatewayMessage(socket: WebSocket, generation: Long, raw: String) {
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
                    ?.coerceAtLeast(15000L)
                    ?: 41250L
                // Identify first, then start the JSON OP 1 heartbeat loop.
                sendIdentify(socket)
                startHeartbeat(socket, generation, intervalMs)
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
                scheduleReconnect(immediate = true, reason = "Server asked to reconnect")
            }

            OP_INVALID_SESSION -> {
                scheduleReconnect(immediate = false, reason = "Session reset")
            }

            OP_DISPATCH -> {
                val event = json.optString("t")
                if (event == "READY") {
                    val userObj = json.optJSONObject("d")?.optJSONObject("user")
                    val globalName = userObj?.optString("global_name").orEmpty()
                    val username = userObj?.optString("username").orEmpty()
                    currentUsername = globalName.ifBlank { username.ifBlank { "Discord" } }
                    connectedAtEpochMs = System.currentTimeMillis()
                    reconnectAttempt.set(0)
                    onStateChange(
                        ConnectionState.Live(
                            username = currentUsername,
                            latencyMs = lastLatencyMs.get().takeIf { it > 0L },
                            connectedAtEpochMs = connectedAtEpochMs,
                        )
                    )
                    // Send initial OP 3 presence update right after READY
                    socket.send(buildPresencePayload(currentConfig, currentDetectedGame).toString())
                }
            }
        }
    }

    private fun startHeartbeat(socket: WebSocket, generation: Long, intervalMs: Long) {
        heartbeatJob?.cancel()
        awaitingHeartbeatAck.set(false)
        heartbeatJob = scope.launch {
            // Wait a calm fraction of the heartbeat interval before the first OP 1 heartbeat
            delay((intervalMs * 0.5).toLong().coerceAtLeast(5000L))
            while (isActive && !intentionallyStopped.get() && generation == socketGeneration.get()) {
                if (awaitingHeartbeatAck.get()) {
                    scheduleReconnect(immediate = true, reason = "Heartbeat timeout")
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
            put("os", "Android")
            put("browser", "Discord Android")
            put("device", "samsung")
        }
        val presence = buildPresenceData(currentConfig, currentDetectedGame)
        val data = JSONObject().apply {
            put("token", token)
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

        if (config.syncCustomBubble && trimmedStatus.isNotEmpty()) {
            val customActivity = JSONObject().apply {
                put("name", "Custom Status")
                put("type", TYPE_CUSTOM_STATUS)
                put("state", trimmedStatus)
            }
            activities.put(customActivity)
        }

        return JSONObject().apply {
            put("since", 0)
            put("activities", activities)
            put("status", "online")
            put("afk", false)
        }
    }

    private fun buildClearPresencePayload(): JSONObject {
        val data = JSONObject().apply {
            put("since", 0)
            put("activities", JSONArray())
            put("status", "online")
            put("afk", false)
        }
        return JSONObject().apply {
            put("op", OP_PRESENCE_UPDATE)
            put("d", data)
        }
    }

    private fun scheduleReconnect(immediate: Boolean = false, reason: String? = null) {
        if (intentionallyStopped.get()) return
        reconnectJob?.cancel()
        val attempt = reconnectAttempt.incrementAndGet()
        if (attempt > MAX_RECONNECT_ATTEMPTS) {
            intentionallyStopped.set(true)
            onStateChange(ConnectionState.Error(ErrorKind.NETWORK, reason))
            return
        }
        onStateChange(ConnectionState.Reconnecting(attempt, reason))
        val backoffMs = if (immediate) {
            1500L
        } else {
            (2000L * (1L shl (attempt - 1).coerceAtMost(4))).coerceAtMost(20000L)
        }
        reconnectJob = scope.launch {
            delay(backoffMs)
            if (!intentionallyStopped.get()) {
                openSocket()
            }
        }
    }

    private fun sanitizeToken(raw: String): String {
        return raw
            .replace("\r", "")
            .replace("\n", "")
            .trim()
            .removePrefix("Bearer ")
            .removePrefix("bearer ")
            .removePrefix("Bot ")
            .removePrefix("bot ")
            .trim()
            .trim('"', '\'')
    }

    companion object {
        private const val GATEWAY_URL = "wss://gateway.discord.gg/?v=9&encoding=json"
        private const val USER_AGENT = "Discord-Android/260015"
        private const val NORMAL_CLOSE_CODE = 1000
        private const val CLOSE_AUTH_FAILED = 4004
        private const val CLOSE_INVALID_API_VERSION = 4012
        private const val CLOSE_INVALID_INTENTS = 4013
        private const val CLOSE_DISALLOWED_INTENTS = 4014
        private const val MAX_RECONNECT_ATTEMPTS = 5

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
