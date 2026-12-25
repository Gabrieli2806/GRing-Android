package com.gabrieli2806.gring.pc

import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.gabrieli2806.gring.BuildConfig
import com.gabrieli2806.gring.GRingApp
import com.gabrieli2806.gring.ring.Patience
import com.gabrieli2806.gring.ring.RingOp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.time.LocalTime
import java.util.UUID

data class Pc(val name: String, val ip: String, val port: Int)

enum class PcPhase { OFF, CONNECTING, PENDING, ON, RETRYING, DENIED }

data class PcState(val phase: PcPhase = PcPhase.OFF, val name: String = "")

/**
 * Sends the ring's readings to GPulse, the G2806 app for Windows. For the PC, GRing is one more watch: the contract is
 * `docs/PROTOCOL.md` in GPulse-WinUI-Android, version 1. Everything stays on the local network.
 */
class GPulse(private val app: GRingApp) {
    private val _state = MutableStateFlow(PcState())
    val state: StateFlow<PcState> = _state.asStateFlow()
    private val link = PcLink(_state, ::hello, ::sample, ::rest)

    /** Reports the PCs in sight until it is cancelled. Each one repeats itself every two seconds. */
    suspend fun search(found: (List<Pc>) -> Unit) = withContext(Dispatchers.IO) {
        // Without the lock, Wi-Fi drops broadcasts to save power.
        val lock = app.getSystemService(WifiManager::class.java)?.createMulticastLock("gring-gpulse")?.apply { setReferenceCounted(false) }
        val seen = LinkedHashMap<Pc, Long>(); var shown = emptyList<Pc>()
        try {
            lock?.acquire()
            DatagramSocket(null).use { socket ->
                socket.reuseAddress = true; socket.soTimeout = 1000; socket.bind(InetSocketAddress(BEACON_PORT))
                val buffer = ByteArray(2048)
                while (isActive) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try { socket.receive(packet); beacon(String(buffer, 0, packet.length, Charsets.UTF_8), packet.address?.hostAddress)?.let { seen[it] = System.currentTimeMillis() } } catch (_: SocketTimeoutException) {}
                    seen.values.removeAll { System.currentTimeMillis() - it > 8_000 }
                    // A PC with two network cards announces itself on both.
                    val now = seen.keys.distinctBy { it.name }
                    if (now != shown) { shown = now; found(now) }
                }
            }
        } catch (_: java.io.IOException) { found(emptyList()) } finally { runCatching { lock?.release() } }
    }

    private fun beacon(text: String, from: String?): Pc? = runCatching {
        val o = JSONObject(text)
        val ip = o.optString("ip").ifBlank { from.orEmpty() }
        if (o.optString("app") != "GPulse" || ip.isEmpty()) null else Pc(o.optString("hostname").ifBlank { ip }, ip, o.optInt("port", WS_PORT).takeIf { it in 1..65535 } ?: WS_PORT)
    }.getOrNull()

    fun start(pc: Pc) {
        _state.value = PcState(PcPhase.CONNECTING, pc.name)
        runCatching { ContextCompat.startForegroundService(app, Intent(app, PcService::class.java).putExtra("name", pc.name).putExtra("ip", pc.ip).putExtra("port", pc.port)) }.onFailure { _state.value = PcState() }
    }

    fun stop() { app.stopService(Intent(app, PcService::class.java)); if (_state.value.phase == PcPhase.DENIED) _state.value = PcState() }

    /** Runs until the PC is done with GRing or the service is stopped. */
    internal suspend fun run(pc: Pc) = coroutineScope {
        val ring = launch(Dispatchers.Default) { followRing() }
        var end = PcPhase.OFF
        try { end = link.run(pc) } finally {
            _state.value = if (end == PcPhase.DENIED) PcState(PcPhase.DENIED, pc.name) else PcState()
            ring.cancel(); rest()
        }
    }

    /** The measuring runs apart from this job, so it ends by asking and not by being cut: the ring must be told to stop. */
    private fun rest() { if (app.ring.state.value.op == RingOp.LIVE) app.ring.cancel() }

    /** The live pulse, with a sync now and then so that steps and temperature move too. */
    private suspend fun followRing() {
        val patience = Patience()
        while (true) {
            if (_state.value.phase != PcPhase.ON) { delay(500); continue }
            var there = false
            app.scope.launch { there = app.ring.sync(2); if (there) app.afterSync() }.join()
            if (_state.value.phase != PcPhase.ON) continue
            if (!there) { delay(patience.after(false)); continue }
            var fine = false
            app.scope.launch { fine = app.ring.live(LIVE_SECONDS) }.join()
            // Stopped because the PC went away: that says nothing about the ring.
            if (_state.value.phase == PcPhase.ON) delay(patience.after(fine))
        }
    }

    private suspend fun sample(): JSONObject {
        val o = JSONObject().put("type", "sample")
        val beat = app.ring.lastBeat
        val fresh = beat != null && System.currentTimeMillis() - beat.first < BEAT_FRESH
        o.put("heartRateState", if (fresh) "available" else "acquiring")
        if (fresh) o.put("heartRate", beat.second)
        app.ring.state.value.battery?.let { o.put("battery", it) }
        val snap = app.health.snapshot.value?.takeIf { !it.sample } ?: return o
        val profile = app.settings.settings.first().profile
        if (snap.day.date == java.time.LocalDate.now()) {
            o.put("steps", snap.day.steps).put("distance", (snap.day.steps * profile.kmPerStep * 1000).toLong())
            o.put("calories", snap.day.activeKcal + profile.restingKcal(LocalTime.now().toSecondOfDay() / 60))
        }
        snap.lastTempC?.let { o.put("skinTemperature", it) }
        return o
    }

    private fun hello(): String {
        val prefs = app.getSharedPreferences("gpulse", Context.MODE_PRIVATE)
        val id = prefs.getString("device", null) ?: UUID.randomUUID().toString().also { prefs.edit { putString("device", it) } }
        return JSONObject().put("type", "hello").put("protocol", 1).put("deviceId", id).put("deviceName", "GRing (${Build.MODEL})").put("appVersion", BuildConfig.VERSION_NAME).toString()
    }

    companion object {
        private const val BEACON_PORT = 19851
        private const val WS_PORT = 19850
        private const val LIVE_SECONDS = 600
        /** Longer than a sync, so the number does not blink while one runs. */
        private const val BEAT_FRESH = 30_000L

        /** From Android 17 the local network needs the person's permission. */
        const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
        fun blocked(context: Context) = Build.VERSION.SDK_INT >= 37 && ContextCompat.checkSelfPermission(context, PERMISSION) != android.content.pm.PackageManager.PERMISSION_GRANTED
    }
}
