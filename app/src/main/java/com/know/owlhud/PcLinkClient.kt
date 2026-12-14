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
 *
 * 재접속 규칙 (v1.0.1)
 *  - 소켓을 새로 열 때마다 세대(generation)를 올린다. 예전 소켓의 콜백(onClosed/onFailure 등)은
 *    세대가 달라 전부 무시되므로, 늦게 도착한 '닫힘' 통보가 지금 연결을 끊고 재시도 폭주를
 *    만들던 문제가 없다.
 *  - 재시도 예약은 하나만 유지한다. connect()/disconnect()/closeSocket()/open() 어느 쪽이든
 *    예약된 재시도를 취소하므로 겹치는 연결이 쌓이지 않는다.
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
    private var retryRunnable: Runnable? = null
    private var generation = 0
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
        publishOnline(false)
        if (shouldConnect) open()
    }

    fun disconnect() {
        shouldConnect = false
        closeSocket()
        publishOnline(false)
    }

    /** 지금 소켓을 버리고, 그 소켓에서 예약될 수 있는 재시도까지 함께 취소한다. */
    private fun closeSocket() {
        generation++          // 이전 소켓의 콜백은 이 시점부터 전부 무효
        cancelRetry()
        val s = socket
        socket = null
        runCatching { s?.close(1000, "bye") }
    }

    private fun cancelRetry() {
        retryRunnable?.let { main.removeCallbacks(it) }
        retryRunnable = null
    }

    @Synchronized
    private fun publishOnline(value: Boolean) {
        if (online == value) return
        online = value
        main.post { onState(value) }
    }

    private fun open() {
        if (!shouldConnect || target.isBlank()) return
        cancelRetry()
        val gen = ++generation
        val req = Request.Builder().url(target).build()
        val ws = http.newWebSocket(req, object : WebSocketListener() {

            /** 이 리스너가 지금 살아 있는 소켓의 것인지. 예전 소켓의 늦은 콜백은 여기서 걸러진다. */
            private fun isCurrent(s: WebSocket): Boolean =
                gen == generation && (socket == null || s === socket)

            override fun onOpen(s: WebSocket, response: Response) {
                if (!isCurrent(s)) return
                retryCount = 0
                publishOnline(true)
            }

            override fun onMessage(s: WebSocket, text: String) {
                if (!isCurrent(s)) return
                val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
                val body = msg.optString("text", "")
                if (body.isNotBlank()) main.post { onEvent(body) }
            }

            override fun onClosing(s: WebSocket, code: Int, reason: String) {
                if (!isCurrent(s)) return
                s.close(1000, null)
            }

            override fun onClosed(s: WebSocket, code: Int, reason: String) {
                if (!isCurrent(s)) return
                publishOnline(false)
                scheduleRetry()
            }

            override fun onFailure(s: WebSocket, t: Throwable, response: Response?) {
                if (!isCurrent(s)) return
                publishOnline(false)
                scheduleRetry()
            }
        })
        // 새 소켓을 최신으로 확정한다. (콜백은 이 반환이 끝난 뒤 다른 스레드에서 도착한다)
        socket = ws
    }

    private fun scheduleRetry() {
        if (!shouldConnect) return
        cancelRetry()
        retryCount = (retryCount + 1).coerceAtMost(10)
        val wait = (1500L * retryCount).coerceAtMost(12_000L)
        val task = Runnable {
            retryRunnable = null
            if (shouldConnect) {
                closeSocket()
                open()
            }
        }
        retryRunnable = task
        main.postDelayed(task, wait)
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
