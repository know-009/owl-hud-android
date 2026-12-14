package com.know.owlhud

import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Windows PC 에이전트(ws://<PC_IP>:8765)와 연결한다. 끊기면 알아서 다시 붙는다.
 * 프로토콜: {"type":"cmd","action":"volume","args":{"delta":1}}
 *          PC → 앱: {"type":"result","text":"..."}
 */
class PcLinkClient(
    private val onState: (Boolean) -> Unit,
    private val onEvent: (String) -> Unit
) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val main = Handler(Looper.getMainLooper())
    private var socket: WebSocket? = null
    private var shouldConnect = false
    private var retryCount = 0
    private var target = ""

    @Volatile
    var online: Boolean = false
        private set

    fun connect(url: String) {
        target = url.trim()
        shouldConnect = target.isNotBlank() && (target.startsWith("ws://") || target.startsWith("wss://"))
        retryCount = 0
        closeSocket()
        if (shouldConnect) open()
    }

    fun disconnect() {
        shouldConnect = false
        closeSocket()
        if (online) {
            online = false
            onState(false)
        }
    }

    private fun closeSocket() {
        val s = socket
        socket = null
        runCatching { s?.close(1000, "bye") }
    }

    private fun open() {
        if (!shouldConnect || target.isBlank()) return
        val req = Request.Builder().url(target).build()
        socket = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                retryCount = 0
                online = true
                main.post { onState(true) }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
                val body = msg.optString("text", "")
                if (body.isNotBlank()) main.post { onEvent(body) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                online = false
                main.post { onState(false) }
                scheduleRetry()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                online = false
                main.post { onState(false) }
                scheduleRetry()
            }
        })
    }

    private fun scheduleRetry() {
        if (!shouldConnect) return
        retryCount = (retryCount + 1).coerceAtMost(10)
        val wait = (1500L * retryCount).coerceAtMost(12_000L)
        main.postDelayed({
            if (shouldConnect) {
                closeSocket()
                open()
            }
        }, wait)
    }

    fun send(action: String, args: JSONObject = JSONObject()): Boolean {
        val s = socket ?: return false
        if (!online) return false
        val payload = JSONObject().apply {
            put("type", "cmd")
            put("action", action)
            put("args", args)
        }
        return runCatching { s.send(payload.toString()) }.getOrDefault(false)
    }
}
