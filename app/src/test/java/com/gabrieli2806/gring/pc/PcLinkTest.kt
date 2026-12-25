package com.gabrieli2806.gring.pc

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** A PC played on 127.0.0.1, on a free port. */
class PcLinkTest {
    private val server = MockWebServer()
    private val heard = LinkedBlockingQueue<String>()
    private val state = MutableStateFlow(PcState())
    private val link = PcLink(state, { """{"type":"hello","protocol":1}""" }, { JSONObject().put("type", "sample").put("heartRateState", "acquiring") }, {})

    @Before fun start() = server.start(InetAddress.getByName("127.0.0.1"), 0)
    @After fun stop() = server.close()

    /** Greets GRing with [status] and, once it is told what GRing can do or at once if it waits, says [bye] and closes. */
    private fun greet(status: String, bye: String?) = server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
        fun leave(s: WebSocket) { if (bye != null) { s.send(bye); s.close(1000, null) } }
        override fun onMessage(webSocket: WebSocket, text: String) {
            val type = JSONObject(text).getString("type"); heard += type
            if (type == "hello") { webSocket.send("""{"type":"welcome","status":"$status","pcName":"PC"}"""); if (status == "pending") leave(webSocket) }
            if (type == "sample") leave(webSocket)
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
    }).build())

    private fun pc() = Pc("PC", "127.0.0.1", server.port)

    @Test fun disconnectingOnThePcEndsItForGood() = runBlocking {
        for (status in listOf("ok", "pending")) {
            val before = server.requestCount
            greet(status, """{"type":"bye","reason":"user"}"""); greet("ok", null)
            // Coming back would take one second.
            assertEquals(status, PcPhase.OFF, withTimeoutOrNull(3000) { link.run(pc()) })
            assertEquals(status, 1, server.requestCount - before)
            // The second greeting was not used: take it out of the way.
            server.dispatcher = mockwebserver3.QueueDispatcher()
        }
    }

    @Test fun anyOtherGoodbyeIsALostConnection() = runBlocking {
        for (bye in listOf("""{"type":"bye","reason":"shutdown"}""", """{"type":"bye","reason":"something new"}""", """{"type":"bye"}""")) {
            heard.clear()
            greet("ok", bye); greet("ok", null)
            val run = async(Dispatchers.Default) { link.run(pc()) }
            val hellos = generateSequence { heard.poll(6, TimeUnit.SECONDS) }.filter { it == "hello" }.take(2).count()
            assertEquals(bye, 2, hellos)
            assertTrue(bye, run.isActive)
            assertNull(bye, withTimeoutOrNull(500) { run.await() })
            run.cancelAndJoin()
        }
    }

    @Test fun aRefusalEndsIt() = runBlocking {
        greet("denied", null)
        assertEquals(PcPhase.DENIED, withTimeoutOrNull(3000) { link.run(pc()) })
    }
}
