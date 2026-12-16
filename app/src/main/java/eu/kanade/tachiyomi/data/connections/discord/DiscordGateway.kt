// ANZ -->
package eu.kanade.tachiyomi.data.connections.discord

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import logcat.LogPriority
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import tachiyomi.core.common.util.system.logcat
import kotlin.random.Random

internal object GatewayOp {
    const val DISPATCH = 0
    const val HEARTBEAT = 1
    const val IDENTIFY = 2
    const val PRESENCE_UPDATE = 3
    const val RECONNECT = 7
    const val INVALID_SESSION = 9
    const val HELLO = 10
    const val HEARTBEAT_ACK = 11
}

internal val FATAL_GATEWAY_CLOSE_CODES = setOf(4004, 4010, 4011, 4012, 4013, 4014)

internal data class GatewayClosed(val code: Int, val reason: String) {
    val fatal: Boolean get() = code in FATAL_GATEWAY_CLOSE_CODES
}

/**
 * Pure-Kotlin Discord Gateway WebSocket client for Rich Presence (`sdk.social_layer_presence`).
 */
internal class DiscordGateway(private val httpClient: OkHttpClient) {
    private companion object {
        const val GATEWAY_URL = "wss://gateway.discord.gg/?v=9&encoding=json"
        const val HELLO_TIMEOUT_MS = 20_000L

        const val CAPABILITIES = (1 shl 4) or (1 shl 5) or (1 shl 12) or (1 shl 16)
        const val INTENTS = (1 shl 12) or (1 shl 18) or (1 shl 19) or
            (1 shl 22) or (1 shl 23) or (1 shl 27) or (1 shl 28) or (1 shl 29)
    }

    private sealed interface Frame {
        data class Text(val text: String) : Frame
        data class Closed(val code: Int, val reason: String) : Frame
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val incoming = Channel<Frame>(Channel.UNLIMITED)

    @Volatile
    private var socket: WebSocket? = null

    @Volatile
    private var ready = false

    @Volatile
    private var shutDown = false

    private var pumpJob: Job? = null
    private var heartbeatJob: Job? = null
    private var lastSequence: Int? = null
    private var awaitingAck = false

    var onClosed: ((GatewayClosed) -> Unit)? = null

    val isReady: Boolean get() = ready && !shutDown && socket != null

    suspend fun connect(accessToken: String) {
        check(socket == null) { "Gateway already connected" }
        shutDown = false
        ready = false
        lastSequence = null
        val readySignal = CompletableDeferred<Unit>()
        val request = Request.Builder().url(GATEWAY_URL).build()

        socket = httpClient.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    incoming.trySend(Frame.Text(text))
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    incoming.trySend(Frame.Closed(code, reason))
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    incoming.trySend(Frame.Closed(code, reason))
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    response?.close()
                    incoming.trySend(Frame.Closed(response?.code ?: 4000, t.message ?: "failure"))
                }
            },
        )

        pumpJob = scope.launch {
            try {
                for (frame in incoming) {
                    when (frame) {
                        is Frame.Text -> handleMessage(frame.text, accessToken, readySignal)
                        is Frame.Closed -> {
                            val closed = GatewayClosed(frame.code, frame.reason)
                            logcat(LogPriority.DEBUG) {
                                "DiscordGateway closed code=${closed.code} fatal=${closed.fatal} reason=${closed.reason}"
                            }
                            teardown(cancelPump = false)
                            if (!readySignal.isCompleted) {
                                readySignal.completeExceptionally(
                                    IllegalStateException("Gateway closed ${frame.code} before ready"),
                                )
                            }
                            onClosed?.invoke(closed)
                            return@launch
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (!readySignal.isCompleted) readySignal.completeExceptionally(e)
            }
        }

        try {
            withTimeout(HELLO_TIMEOUT_MS) { readySignal.await() }
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    fun sendPresence(presence: JSONObject): Boolean {
        if (!isReady) return false
        return send(GatewayOp.PRESENCE_UPDATE, presence)
    }

    fun close() {
        val active = socket
        teardown(cancelPump = true)
        runCatching { active?.close(1000, "client closed") }
    }

    private fun handleMessage(
        raw: String,
        accessToken: String,
        readySignal: CompletableDeferred<Unit>,
    ) {
        val message = runCatching { JSONObject(raw) }.getOrNull() ?: return
        if (!message.isNull("s")) lastSequence = message.optInt("s")

        when (message.optInt("op", -1)) {
            GatewayOp.HELLO -> {
                val interval = message.optJSONObject("d")?.optLong("heartbeat_interval") ?: return
                startHeartbeat(interval)
                sendIdentify(accessToken)
            }
            GatewayOp.HEARTBEAT -> sendHeartbeat(force = true)
            GatewayOp.HEARTBEAT_ACK -> awaitingAck = false
            GatewayOp.RECONNECT, GatewayOp.INVALID_SESSION -> {
                incoming.trySend(Frame.Closed(4000, "server asked to reconnect"))
            }
            GatewayOp.DISPATCH -> {
                if (message.optString("t") == "READY") {
                    ready = true
                    readySignal.complete(Unit)
                }
            }
        }
    }

    private fun sendIdentify(accessToken: String) {
        val properties = JSONObject()
            .put("os", "Android")
            .put("browser", "AniZen")
            .put("device", "Android")
            .put("browser_user_agent", "AniZen")
            .put("browser_version", "1.0")
            .put("client_version", "1.0")
            .put("client_build_number", 1)
            .put("native_build_number", 1)
            .put("release_channel", "unknown")
        val payload = JSONObject()
            .put("token", "Bearer $accessToken")
            .put("capabilities", CAPABILITIES)
            .put("intents", INTENTS)
            .put("properties", properties)
        send(GatewayOp.IDENTIFY, payload)
    }

    private fun startHeartbeat(intervalMs: Long) {
        heartbeatJob?.cancel()
        awaitingAck = false
        heartbeatJob = scope.launch {
            delay((intervalMs * Random.nextDouble()).toLong())
            while (isActive) {
                sendHeartbeat()
                delay(intervalMs)
            }
        }
    }

    private fun sendHeartbeat(force: Boolean = false) {
        if (!force && awaitingAck) {
            incoming.trySend(Frame.Closed(4009, "heartbeat not acknowledged"))
            return
        }
        awaitingAck = true
        send(GatewayOp.HEARTBEAT, lastSequence)
    }

    private fun send(op: Int, data: Any?): Boolean {
        val active = socket ?: return false
        val frame = JSONObject().put("op", op)
        frame.put("d", data ?: JSONObject.NULL)
        return runCatching { active.send(frame.toString()) }.getOrDefault(false)
    }

    private fun teardown(cancelPump: Boolean) {
        shutDown = true
        ready = false
        socket = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        if (cancelPump) {
            pumpJob?.cancel()
            pumpJob = null
        }
    }
}
// ANZ <--
