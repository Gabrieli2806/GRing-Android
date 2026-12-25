package com.gabrieli2806.gring.pc

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** The WebSocket to one PC, apart from the ring and from Android, so that the tests can play the PC. */
internal class PcLink(private val state: MutableStateFlow<PcState>, private val hello: () -> String, private val sample: suspend () -> JSONObject, /** The PC has been away for a minute. */ private val onAway: () -> Unit) {
    private val client by lazy { OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).pingInterval(15, TimeUnit.SECONDS).retryOnConnectionFailure(false).build() }

    /** Keeps the PC fed until it says no (DENIED), somebody disconnects GRing there, or it stays away for [GIVE_UP] (OFF). */
    suspend fun run(pc: Pc): PcPhase {
        var tries = 0; var lost = System.currentTimeMillis()
        while (true) {
            val end = session(pc) { tries = 0 }
            if (end == PcPhase.DENIED || end == PcPhase.OFF) return end
            if (end == PcPhase.ON) lost = System.currentTimeMillis()
            if (System.currentTimeMillis() - lost > GIVE_UP) return PcPhase.OFF
            state.value = PcState(PcPhase.RETRYING, pc.name)
            delay((1000L shl tries.coerceAtMost(5)).coerceAtMost(30_000)); tries++
            // Nobody is looking at the pulse, so the ring can rest.
            if (System.currentTimeMillis() - lost > 60_000) onAway()
        }
    }

    private sealed interface Event { class Text(val text: String) : Event; data object End : Event }

    /** One connection. Returns ON if the PC had accepted it, DENIED if it refused, OFF if its user ended it, and RETRYING if it never got there. */
    private suspend fun session(pc: Pc, onAccepted: () -> Unit): PcPhase = coroutineScope {
        val events = Channel<Event>(Channel.UNLIMITED)
        val request = Request.Builder().url("ws://${if (':' in pc.ip) "[${pc.ip}]" else pc.ip}:${pc.port}/gpulse").build()
        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(hello()) }
            override fun onMessage(webSocket: WebSocket, text: String) { events.trySend(Event.Text(text)) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); events.trySend(Event.End) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { events.trySend(Event.End) }
        })
        var phase = PcPhase.RETRYING
        val jobs = mutableListOf<kotlinx.coroutines.Job>()
        try {
            for (e in events) {
                if (e !is Event.Text) break
                val m = runCatching { JSONObject(e.text) }.getOrNull() ?: continue
                // Only "user" ends it: somebody at the PC disconnected GRing, and coming back alone would undo that. With
                // "shutdown" or any other reason the close that follows is a lost connection.
                if (m.optString("type") == "bye" && m.optString("reason") == "user") { phase = PcPhase.OFF; break }
                if (m.optString("type") != "welcome") continue
                val name = m.optString("pcName").ifBlank { pc.name }
                when (m.optString("status")) {
                    "ok" -> if (phase != PcPhase.ON) {
                        phase = PcPhase.ON; onAccepted()
                        socket.send(CAPABILITIES)
                        state.value = PcState(PcPhase.ON, name)
                        jobs += launch(Dispatchers.Default) { feed(socket) }
                    }
                    "pending" -> state.value = PcState(PcPhase.PENDING, name)
                    else -> { phase = PcPhase.DENIED; break }
                }
            }
            phase
        } finally {
            jobs.forEach { it.cancel() }
            if (phase == PcPhase.ON) socket.send("""{"type":"bye","reason":"user"}""")
            socket.close(1000, null)
        }
    }

    private suspend fun feed(socket: WebSocket) {
        var last = ""; var at = 0L
        while (true) {
            val s = sample(); val body = s.toString(); val now = System.currentTimeMillis()
            // At least every five seconds, or the PC takes the readings for old ones.
            if (body != last || now - at >= 5_000) { last = body; at = now; socket.send(s.put("time", now).toString()) }
            delay(1000)
        }
    }

    private companion object {
        const val GIVE_UP = 10 * 60_000L
        const val CAPABILITIES = """{"type":"capabilities","metrics":{"heartRate":"available","steps":"available","calories":"available","distance":"available","floors":"unavailable","battery":"available","spo2":"unavailable","skinTemperature":"available"}}"""
    }
}
