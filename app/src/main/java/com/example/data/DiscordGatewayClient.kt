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
 * Includes a token-free pre-flight REST check (`GET /users/@me`) and consistent client
 * profile fallback (Android -> Chrome Web) if the gateway rejects the initial handshake.
 * Never logs raw tokens.
 */
class DiscordGatewayClient(
    private val onStateChange: (ConnectionState) -> Unit,
    private val onLog: (String) -> Unit = {},
) {
    private val httpClient = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .connectTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val restClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private var scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var heartbeatJob: Job? = null
    private var reconnectJob: Job? = null
    private var connectJob: Job? = null

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var currentToken: String? = null

    @Volatile
    private var currentConfig: RpcConfig = RpcConfig()

    @Volatile
    private var currentActiveGame: DetectedGame? = null

    @Volatile
    private var currentUsername: String? = null

    @Volatile
    private var isReady = false

    @Volatile
    private var useWebProfileFallback = false

    @Volatile
    private var tokenVerifiedViaRest = false

    private var connectedAtEpochMs: Long = 0L
    private val sessionStartedAtEpochMs = AtomicLong(0L)
    private val socketGeneration = AtomicLong(0L)
    private val lastSequence = AtomicInteger(-1)
    private val lastHeartbeatSentMs = AtomicLong(0L)
    private val lastLatencyMs = AtomicLong(-1L)
    private val reconnectAttempt = AtomicInteger(0)
    private val awaitingHeartbeatAck = AtomicBoolean(false)
    private val intentionallyStopped = AtomicBoolean(true)

    fun verifyTokenOnly(rawToken: String, onComplete: (Boolean, String) -> Unit) {
        if (scope.coroutineContext[Job]?.isActive != true) {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        }
        val cleaned = sanitizeToken(rawToken)
        if (cleaned.isEmpty()) {
            onComplete(false, "Empty token")
            return
        }
        scope.launch {
            val shape = describeTokenShape(cleaned)
            onLog("Check: $shape")
            val result = checkTokenRest(cleaned)
            onComplete(result.valid, result.summary)
        }
    }

    fun connect(token: String, config: RpcConfig, activeGame: DetectedGame? = null) {
        val cleanedToken = sanitizeToken(token)
        if (cleanedToken.isEmpty()) {
            onLog("Token is empty after cleanup")
            onStateChange(ConnectionState.Error(ErrorKind.TOKEN_MISSING))
            return
        }
        if (scope.coroutineContext[Job]?.isActive != true) {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        }
        connectJob?.cancel()
        reconnectJob?.cancel()
        reconnectJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null

        intentionallyStopped.set(false)
        isReady = false
        useWebProfileFallback = false
        tokenVerifiedViaRest = false
        currentToken = cleanedToken
        currentConfig = config
        currentActiveGame = activeGame
        currentUsername = null
        reconnectAttempt.set(0)
        lastSequence.set(-1)
        lastLatencyMs.set(-1L)
        sessionStartedAtEpochMs.set(System.currentTimeMillis())

        onStateChange(ConnectionState.Connecting)

        // Pre-flight check confirms whether Discord accepts this token string via REST
        connectJob = scope.launch {
            onLog("Token shape: ${describeTokenShape(cleanedToken)}")
            val restCheck = checkTokenRest(cleanedToken)
            if (intentionallyStopped.get()) return@launch
            if (restCheck.definiteUnauthorized) {
                intentionallyStopped.set(true)
                onStateChange(ConnectionState.Error(ErrorKind.AUTH_FAILED, restCheck.summary))
                return@launch
            }
            tokenVerifiedViaRest = restCheck.valid
            openSocket()
        }
    }

    fun updatePresence(config: RpcConfig, activeGame: DetectedGame? = currentActiveGame) {
        currentConfig = config
        currentActiveGame = activeGame
        val socket = webSocket ?: return
        if (intentionallyStopped.get() || !isReady) return
        val payload = buildPresencePayload(config, activeGame)
        val sent = socket.send(payload.toString())
        val title = activeGame?.displayName ?: config.effectiveActivityName
        val appIdNote = activeGame?.discordApplicationId?.let { " [icon]" } ?: ""
        onLog(if (sent) "→ OP 3 Presence: $title$appIdNote" else "× OP 3 failed to send")
    }

    fun disconnect(emitOfflineState: Boolean = true) {
        val wasAlreadyStopped = intentionallyStopped.getAndSet(true)
        isReady = false
        socketGeneration.incrementAndGet()
        connectJob?.cancel()
        connectJob = null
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
        if (emitOfflineState && !wasAlreadyStopped) {
            onLog("Disconnected")
            onStateChange(ConnectionState.Offline)
        }
    }

    fun release() {
        disconnect()
        scope.cancel()
        httpClient.dispatcher.executorService.shutdown()
        restClient.dispatcher.executorService.shutdown()
    }

    private fun checkTokenRest(token: String): RestCheckResult {
        return try {
            val request = Request.Builder()
                .url(REST_ME_URL)
                .header("Authorization", token)
                .header("User-Agent", USER_AGENT_WEB)
                .build()
            restClient.newCall(request).execute().use { response ->
                val code = response.code
                val body = response.body?.string().orEmpty()
                when (code) {
                    200 -> {
                        val user = runCatching { JSONObject(body) }.getOrNull()
                        val name = user?.optString("username")?.ifBlank { null } ?: "OK"
                        onLog("REST /users/@me → 200 ($name)")
                        RestCheckResult(valid = true, definiteUnauthorized = false, summary = "Valid ($name)")
                    }

                    401 -> {
                        onLog("REST /users/@me → 401 Unauthorized")
                        RestCheckResult(
                            valid = false,
                            definiteUnauthorized = true,
                            summary = "REST 401 · Token invalid/expired",
                        )
                    }

                    else -> {
                        onLog("REST /users/@me → HTTP $code")
                        RestCheckResult(valid = false, definiteUnauthorized = false, summary = "HTTP $code")
                    }
                }
            }
        } catch (e: Exception) {
            val msg = e.javaClass.simpleName
            onLog("REST check skipped ($msg)")
            RestCheckResult(valid = false, definiteUnauthorized = false, summary = msg)
        }
    }

    private fun openSocket() {
        if (intentionallyStopped.get()) return
        heartbeatJob?.cancel()
        isReady = false
        val oldSocket = webSocket
        webSocket = null
        oldSocket?.cancel()

        val generation = socketGeneration.incrementAndGet()
        val profile = if (useWebProfileFallback) "web" else "android"
        val url = if (useWebProfileFallback) GATEWAY_URL_V10 else GATEWAY_URL_V9
        onLog("Opening $url ($profile)")

        val requestBuilder = Request.Builder().url(url)
        if (useWebProfileFallback) {
            requestBuilder
                .header("Origin", "https://discord.com")
                .header("User-Agent", USER_AGENT_WEB)
        } else {
            requestBuilder.header("User-Agent", USER_AGENT_ANDROID)
        }

        webSocket = httpClient.newWebSocket(requestBuilder.build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (generation != socketGeneration.get()) return
                onLog("Socket opened (HTTP ${response.code})")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (generation != socketGeneration.get()) return
                handleGatewayMessage(webSocket, generation, text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (generation != socketGeneration.get()) return
                onLog("← Closing ($code) ${reason.take(48)}".trim())
                webSocket.close(NORMAL_CLOSE_CODE, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (generation != socketGeneration.get()) return
                heartbeatJob?.cancel()
                isReady = false
                if (intentionallyStopped.get()) return

                val detail = buildString {
                    append("Code ")
                    append(code)
                    if (reason.isNotBlank()) {
                        append(" · ")
                        append(reason.take(60))
                    }
                }
                onLog("← Closed: $detail")

                when (code) {
                    CLOSE_AUTH_FAILED -> {
                        // If REST already proved the token is valid, try the Chrome Web fingerprint once
                        if (tokenVerifiedViaRest && !useWebProfileFallback) {
                            useWebProfileFallback = true
                            onLog("Token valid via REST — retrying with Web profile")
                            scope.launch {
                                delay(1000L)
                                if (!intentionallyStopped.get()) openSocket()
                            }
                        } else {
                            intentionallyStopped.set(true)
                            onStateChange(ConnectionState.Error(ErrorKind.AUTH_FAILED, detail))
                        }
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
                isReady = false
                if (intentionallyStopped.get()) return

                val detail = response?.code?.let { "HTTP $it" }
                    ?: buildString {
                        append(t.javaClass.simpleName.ifBlank { "NetworkError" })
                        val msg = t.message?.take(48)
                        if (!msg.isNullOrBlank()) {
                            append(": ")
                            append(msg)
                        }
                    }
                onLog("× Failure: $detail")

                if (response?.code == 401 || response?.code == 403) {
                    intentionallyStopped.set(true)
                    onStateChange(ConnectionState.Error(ErrorKind.AUTH_FAILED, detail))
                } else {
                    scheduleReconnect(reason = detail)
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

        when (val op = json.optInt("op", -1)) {
            OP_HELLO -> {
                val intervalMs = json.optJSONObject("d")
                    ?.optLong("heartbeat_interval", 41250L)
                    ?.coerceAtLeast(15000L)
                    ?: 41250L
                onLog("← OP 10 Hello (${intervalMs}ms)")
                sendIdentify(socket)
                startHeartbeat(socket, generation, intervalMs)
            }

            OP_HEARTBEAT -> sendHeartbeat(socket)

            OP_HEARTBEAT_ACK -> {
                awaitingHeartbeatAck.set(false)
                val sent = lastHeartbeatSentMs.get()
                if (sent > 0L) {
                    val latency = (System.currentTimeMillis() - sent).coerceAtLeast(1L)
                    lastLatencyMs.set(latency)
                    if (!intentionallyStopped.get() && isReady) {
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
                onLog("← OP 7 Reconnect requested")
                scheduleReconnect(immediate = true, reason = "Server asked to reconnect")
            }

            OP_INVALID_SESSION -> {
                onLog("← OP 9 Invalid session")
                scheduleReconnect(immediate = false, reason = "Invalid session")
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
                    isReady = true
                    onLog("← OP 0 READY ($currentUsername)")
                    onStateChange(
                        ConnectionState.Live(
                            username = currentUsername,
                            latencyMs = lastLatencyMs.get().takeIf { it > 0L },
                            connectedAtEpochMs = connectedAtEpochMs,
                        )
                    )
                    val payload = buildPresencePayload(currentConfig, currentActiveGame)
                    val sent = socket.send(payload.toString())
                    val title = currentActiveGame?.displayName ?: currentConfig.effectiveActivityName
                    onLog(if (sent) "→ OP 3 Presence: $title" else "× Initial OP 3 failed")
                }
            }

            else -> {
                if (op >= 0) onLog("← OP $op")
            }
        }
    }

    private fun startHeartbeat(socket: WebSocket, generation: Long, intervalMs: Long) {
        heartbeatJob?.cancel()
        awaitingHeartbeatAck.set(false)
        heartbeatJob = scope.launch {
            delay((intervalMs * 0.5).toLong().coerceAtLeast(5000L))
            while (isActive && !intentionallyStopped.get() && generation == socketGeneration.get()) {
                if (awaitingHeartbeatAck.get()) {
                    onLog("× Heartbeat ACK timeout")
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
        val properties = if (useWebProfileFallback) {
            JSONObject().apply {
                put("os", "Windows")
                put("browser", "Chrome")
                put("device", "")
            }
        } else {
            JSONObject().apply {
                put("os", "Android")
                put("browser", "Discord Android")
                put("device", "samsung")
            }
        }
        val emptyPresence = JSONObject().apply {
            put("since", 0)
            put("activities", JSONArray())
            put("status", "online")
            put("afk", false)
        }
        val data = JSONObject().apply {
            put("token", token)
            put("properties", properties)
            put("presence", emptyPresence)
            put("compress", false)
        }
        val payload = JSONObject().apply {
            put("op", OP_IDENTIFY)
            put("d", data)
        }
        val sent = socket.send(payload.toString())
        onLog(if (sent) "→ OP 2 Identify" else "× OP 2 Identify failed to send")
    }

    private fun buildPresencePayload(
        config: RpcConfig,
        activeGame: DetectedGame?,
    ): JSONObject {
        return JSONObject().apply {
            put("op", OP_PRESENCE_UPDATE)
            put("d", buildPresenceData(config, activeGame))
        }
    }

    private fun buildPresenceData(
        config: RpcConfig,
        activeGame: DetectedGame?,
    ): JSONObject {
        val activities = JSONArray()
        val trimmedStatus = config.customStatus.trim()
        val trimmedSubline = config.subline.trim()
        val hasGame = activeGame != null

        val activityTitle = if (hasGame) activeGame.displayName else config.effectiveActivityName
        val activityType = if (hasGame) 0 else config.activityKind.discordType
        val stateLine = trimmedSubline.ifEmpty {
            if (hasGame) config.effectiveActivityName else ""
        }

        val mainActivity = JSONObject().apply {
            put("name", activityTitle)
            put("type", activityType)
            if (hasGame && !activeGame.discordApplicationId.isNullOrBlank()) {
                put("application_id", activeGame.discordApplicationId)
                put("assets", JSONObject().put("large_text", activeGame.displayName))
            }
            if (trimmedStatus.isNotEmpty()) put("details", trimmedStatus)
            if (stateLine.isNotEmpty()) put("state", stateLine)
            if (config.showElapsedTimer) {
                val startMs = if (hasGame) {
                    activeGame.startedAtEpochMs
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
            onLog("Gave up after $MAX_RECONNECT_ATTEMPTS attempts")
            onStateChange(ConnectionState.Error(ErrorKind.NETWORK, reason))
            return
        }
        onStateChange(ConnectionState.Reconnecting(attempt, reason))
        val backoffMs = if (immediate) {
            1500L
        } else {
            (2000L * (1L shl (attempt - 1).coerceAtMost(3))).coerceAtMost(16000L)
        }
        onLog("Retrying in ${backoffMs / 1000}s (attempt $attempt/$MAX_RECONNECT_ATTEMPTS)")
        reconnectJob = scope.launch {
            delay(backoffMs)
            if (!intentionallyStopped.get()) openSocket()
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

    private fun describeTokenShape(token: String): String {
        val dots = token.count { it == '.' }
        val spaces = token.count { it.isWhitespace() }
        return "len=${token.length}, dots=$dots, ws=$spaces"
    }

    private data class RestCheckResult(
        val valid: Boolean,
        val definiteUnauthorized: Boolean,
        val summary: String,
    )

    companion object {
        private const val REST_ME_URL = "https://discord.com/api/v9/users/@me"
        private const val GATEWAY_URL_V9 = "wss://gateway.discord.gg/?v=9&encoding=json"
        private const val GATEWAY_URL_V10 = "wss://gateway.discord.gg/?v=10&encoding=json"
        private const val USER_AGENT_ANDROID = "Discord-Android/260015"
        private const val USER_AGENT_WEB =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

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
