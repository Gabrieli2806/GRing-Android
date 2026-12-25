package com.gabrieli2806.gring.ring

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import androidx.core.content.edit
import com.gabrieli2806.gring.data.EventLog
import com.gabrieli2806.gring.shared.RingKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest

/** The rings of this phone, one of each kind. The rest of the app talks to the one in use and does not ask which it is. */
class Rings(private val context: Context, scope: CoroutineScope, log: EventLog) {
    val oura = OuraRing(context, scope, log)
    val qring = QRingDevice(context, scope, log)
    private val all = listOf(oura, qring)
    private val prefs = context.getSharedPreferences("rings", Context.MODE_PRIVATE)
    private val using = MutableStateFlow(RingKind.entries.firstOrNull { it.name == prefs.getString("using", null) } ?: RingKind.OURA)

    val device: RingDevice get() = of(using.value)
    private fun of(kind: RingKind) = all.first { it.kind == kind }

    /** The ring in use. Its value is always the newest, also right after something ends. */
    val state: StateFlow<RingState> = InUse()
    /** All of them, for the page that chooses. */
    val every: Flow<List<RingState>> = combine(all.map { it.state }) { it.toList() }

    @OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi::class)
    private inner class InUse : StateFlow<RingState> {
        override val value get() = device.state.value
        override val replayCache get() = listOf(value)
        override suspend fun collect(collector: FlowCollector<RingState>): Nothing { using.flatMapLatest { of(it).state }.distinctUntilChanged().collect(collector); awaitCancellation() }
    }

    /** False while the one in use is busy. */
    fun use(kind: RingKind): Boolean {
        if (kind == using.value) return true
        if (state.value.op != null) return false
        prefs.edit { putString("using", kind.name) }
        using.value = kind
        return true
    }

    val lastBeat get() = device.lastBeat
    suspend fun sync(attempts: Int) = device.sync(attempts)
    suspend fun live(seconds: Int, keep: Boolean = false) = device.live(seconds, keep)
    suspend fun motion(seconds: Int, onStart: () -> Unit, onMotion: (Int, Int, Int) -> Unit) = device.motion(seconds, onStart, onMotion)
    fun measure(m: Measure, on: Boolean) = device.measure(m, on)
    fun cancel() = device.cancel()
    fun stopByHand() = device.stopByHand()
    fun dismiss() = device.dismiss()

    /** A ring that is near, or that Android already knows. [strength] is empty for one that does not announce itself now. */
    data class Found(val kind: RingKind, val address: String, val name: String, val strength: Int?)

    /** Reports the rings in sight until it is cancelled. */
    @SuppressLint("MissingPermission")
    suspend fun search(found: (List<Found>) -> Unit) {
        if (BleLink.missing(context).isNotEmpty()) throw RingFailure(RingProblem.PERMISSION)
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled } ?: throw RingFailure(RingProblem.BLUETOOTH_OFF)
        val scanner = adapter.bluetoothLeScanner ?: throw RingFailure(RingProblem.BLUETOOTH_OFF)
        val seen = java.util.concurrent.ConcurrentHashMap<String, Pair<Found, Long>>()
        // One that is connected to this phone does not announce itself.
        val known = adapter.bondedDevices.orEmpty().mapNotNull { d -> kindOf(d.name, emptyList())?.let { Found(it, d.address, d.name ?: it.label, null) } }
        val callback = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) {
                val name = r.scanRecord?.deviceName ?: r.device.name
                val kind = kindOf(name, r.scanRecord?.serviceUuids.orEmpty().map { it.uuid }) ?: return
                seen[r.device.address] = Found(kind, r.device.address, name ?: kind.label, r.rssi) to System.currentTimeMillis()
            }
        }
        scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
        try {
            while (true) {
                seen.values.removeAll { System.currentTimeMillis() - it.second > 15_000 }
                val now = seen.values.map { it.first }
                // In a steady order: a list that moves under the finger is a trap.
                found((now + known.filter { k -> now.none { it.address == k.address } }).sortedWith(compareBy({ it.kind }, { it.name })))
                delay(700)
            }
        } finally { runCatching { scanner.stopScan(callback) } }
    }

    private fun kindOf(name: String?, services: List<java.util.UUID>) = when { OURA_LINK.owns(name, services) -> RingKind.OURA; QRING_LINK.owns(name, services) -> RingKind.QRING; else -> null }
}
