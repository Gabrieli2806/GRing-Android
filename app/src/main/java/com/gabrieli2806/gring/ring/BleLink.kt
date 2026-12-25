package com.gabrieli2806.gring.ring

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.gabrieli2806.gring.shared.QRing
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.UUID

enum class RingProblem { PERMISSION, BLUETOOTH_OFF, NOT_FOUND, NO_ANSWER, BOND, KEY, KEY_UNREADABLE, NO_KEY, HAS_KEY, WRONG_RING, LOST, STORAGE, NO_READING, OTHER }

class RingFailure(val problem: RingProblem, val detail: String = "") : Exception("$problem $detail")

/** How a kind of ring is found and where it listens. */
class LinkProfile(
    val service: UUID, val write: UUID, val notify: Set<UUID>, val owns: (String?, List<UUID>) -> Boolean,
    /** It announces [service], so Android can look for it with the screen off. Otherwise only its address helps. */
    val announced: Boolean,
    val mtu: Int = 517,
    /** A second channel, for long blocks: service, write and notify. Not every ring has it. */
    val blocks: Triple<UUID, UUID, UUID>? = null,
    /** Small pieces that may go on together. */
    val pieces: (ByteArray) -> Boolean = { false },
)

/**
 * The Bluetooth link with a ring. For an Oura ring, what to say and in which order comes from open_oura and open_health
 * (MIT). It never logs frames: some of them carry the key exchange.
 */
@SuppressLint("MissingPermission")
class BleLink(private val context: Context, private val profile: LinkProfile, private val onFrame: (ByteArray) -> Unit, private val onBlock: (ByteArray) -> Unit = {}, private val onLost: () -> Unit) {
    private enum class Ev { CONNECTED, LOST, MTU, SERVICES, SUBSCRIBED, WRITTEN, READ }
    private class Event(val kind: Ev, val status: Int)

    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    private var gatt: BluetoothGatt? = null
    private var inbox = Channel<Event>(Channel.UNLIMITED)
    private var writer: BluetoothGattCharacteristic? = null
    private var blockWriter: BluetoothGattCharacteristic? = null
    @Volatile private var packet = 20
    @Volatile private var answer: ByteArray? = null
    @Volatile private var ready = false
    /** The ring has the channel of long blocks. */
    val hasBlocks get() = blockWriter != null

    /** Connects to the ring that this phone already knows, or looks for one nearby. Returns its address. */
    suspend fun open(address: String?): String {
        if (missing(context).isNotEmpty()) throw RingFailure(RingProblem.PERMISSION)
        if (adapter?.isEnabled != true) throw RingFailure(RingProblem.BLUETOOTH_OFF)
        // A ring that another app is using does not announce itself, so go straight to the one that is paired.
        val bonded = adapter.bondedDevices.orEmpty().filter { profile.owns(it.name, emptyList()) }
        // One that is not paired with Android can be called by its address, but only the ring that was chosen.
        val known = bonded.firstOrNull { it.address == address } ?: if (profile.announced) bonded.firstOrNull() else address?.let { adapter.getRemoteDevice(it) }
        if (known != null && connect(known, 15_000)) { prepare(known); return known.address }
        val found = scan(25_000, address.takeIf { !profile.announced }) ?: throw RingFailure(if (known != null) RingProblem.NO_ANSWER else RingProblem.NOT_FOUND)
        if (!connect(found, 20_000)) throw RingFailure(RingProblem.NO_ANSWER)
        prepare(found)
        return found.address
    }

    private suspend fun connect(device: BluetoothDevice, timeout: Long): Boolean {
        // A first try that dies at once (statuses 133 and 257) is common, and the second usually works.
        repeat(2) {
            close()
            val box = Channel<Event>(Channel.UNLIMITED); inbox = box
            gatt = device.connectGatt(context, false, Callback(box), BluetoothDevice.TRANSPORT_LE)
            val e = withTimeoutOrNull(timeout) { box.receive() }
            if (e?.kind == Ev.CONNECTED) return true
            if (e == null) return false.also { close() }
            delay(600)
        }
        close()
        return false
    }

    private suspend fun scan(timeout: Long, address: String?): BluetoothDevice? {
        val scanner = adapter?.bluetoothLeScanner ?: throw RingFailure(RingProblem.BLUETOOTH_OFF)
        val hit = CompletableDeferred<BluetoothDevice>()
        val callback = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) {
                if (if (address != null) r.device.address == address else profile.owns(r.scanRecord?.deviceName ?: r.device.name, r.scanRecord?.serviceUuids.orEmpty().map { it.uuid })) hit.complete(r.device)
            }
            override fun onScanFailed(errorCode: Int) { hit.completeExceptionally(RingFailure(RingProblem.OTHER, "scan $errorCode")) }
        }
        // With the screen off Android pauses a search without a filter. The ring announces its service, so that is the filter.
        // With the screen on there is none, for a ring that gives only its name.
        val on = context.getSystemService(PowerManager::class.java)?.isInteractive != false
        scanner.startScan(if (on) null else listOf(ScanFilter.Builder().apply { if (address != null) setDeviceAddress(address) else setServiceUuid(ParcelUuid(profile.service)) }.build()), ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
        return try { withTimeoutOrNull(timeout) { hit.await() } } finally { runCatching { scanner.stopScan(callback) } }
    }

    private suspend fun prepare(device: BluetoothDevice) {
        val g = gatt ?: throw RingFailure(RingProblem.LOST)
        // The default packet of 23 bytes would make a long history many times slower.
        if (g.requestMtu(profile.mtu)) wait(Ev.MTU, 5_000, optional = true)
        if (!g.discoverServices()) throw RingFailure(RingProblem.OTHER, "services")
        wait(Ev.SERVICES, 15_000).let { if (it != BluetoothGatt.GATT_SUCCESS) throw RingFailure(RingProblem.OTHER, "services $it") }
        val service = g.getService(profile.service) ?: throw RingFailure(RingProblem.NOT_FOUND)
        writer = service.getCharacteristic(profile.write) ?: throw RingFailure(RingProblem.NOT_FOUND)
        for (c in service.characteristics.filter { it.uuid in profile.notify }) subscribe(g, device, c)
        profile.blocks?.let { (id, write, notify) ->
            val more = g.getService(id); val w = more?.getCharacteristic(write); val n = more?.getCharacteristic(notify)
            if (w != null && n != null) { subscribe(g, device, n); blockWriter = w }
        }
        ready = true
    }

    private suspend fun subscribe(g: BluetoothGatt, device: BluetoothDevice, c: BluetoothGattCharacteristic) {
        g.setCharacteristicNotification(c, true)
        val d = c.getDescriptor(CCCD) ?: return
        val value = if (c.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        var status = -1
        for (round in 0 until 2) {
            var sent = false
            // The stack is busy for a moment when another app talks to the same ring.
            for (i in 0 until 6) { sent = writeDescriptor(g, d, value); if (sent) break; delay(250) }
            if (!sent) throw RingFailure(RingProblem.NO_ANSWER, "subscribe")
            // Long, because Android may be asking the person to allow the pairing.
            status = wait(Ev.SUBSCRIBED, 35_000)
            if (status == BluetoothGatt.GATT_SUCCESS) return
            if (status !in BOND_STATUS) break
            val bonded = withTimeoutOrNull(30_000) { while (device.bondState != BluetoothDevice.BOND_BONDED) { if (round > 0) return@withTimeoutOrNull false; delay(300) }; true }
            if (bonded != true) break
        }
        throw RingFailure(if (status in BOND_STATUS) RingProblem.BOND else RingProblem.OTHER, "subscribe $status")
    }

    @Suppress("DEPRECATION")
    private fun writeDescriptor(g: BluetoothGatt, d: BluetoothGattDescriptor, value: ByteArray): Boolean =
        if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, value) == BluetoothStatusCodes.SUCCESS else { d.value = value; g.writeDescriptor(d) }

    /** One frame at a time: a Bluetooth link carries a single request. */
    suspend fun write(data: ByteArray): Boolean = writer?.let { put(it, data, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) } ?: false

    /** A long block, in as many packets as it needs. */
    suspend fun writeBlock(data: ByteArray): Boolean = blockWriter?.let { c -> (data.indices step packet).all { put(c, data.copyOfRange(it, minOf(data.size, it + packet)), BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) } } ?: false

    @Suppress("DEPRECATION")
    private suspend fun put(c: BluetoothGattCharacteristic, data: ByteArray, type: Int): Boolean {
        val g = gatt ?: return false
        for (i in 0 until 6) {
            val sent = if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, data, type) == BluetoothStatusCodes.SUCCESS
            else { c.writeType = type; c.value = data; g.writeCharacteristic(c) }
            if (sent) return runCatching { wait(Ev.WRITTEN, 8_000) }.getOrNull() == BluetoothGatt.GATT_SUCCESS
            delay(100)
        }
        return false
    }

    /** A text the ring keeps about itself, or null. Not while something else is being written. */
    suspend fun read(service: UUID, what: UUID): String? {
        val g = gatt ?: return null; val c = g.getService(service)?.getCharacteristic(what) ?: return null
        answer = null
        if (!g.readCharacteristic(c) || wait(Ev.READ, 5_000, optional = true) != BluetoothGatt.GATT_SUCCESS) return null
        return answer?.toString(Charsets.UTF_8)?.filter { it in ' '..'~' }?.ifBlank { null }
    }

    /** Whether Android has the ring as a remote control. If not, asks for it, and the person says yes on the screen. */
    suspend fun bond(): Boolean {
        val d = gatt?.device ?: return false
        if (d.bondState == BluetoothDevice.BOND_BONDED) return true
        if (d.bondState == BluetoothDevice.BOND_NONE && !d.createBond()) return false
        return withTimeoutOrNull(35_000) { delay(1_000); while (d.bondState == BluetoothDevice.BOND_BONDING) delay(300); d.bondState == BluetoothDevice.BOND_BONDED } == true
    }

    private suspend fun wait(kind: Ev, timeout: Long, optional: Boolean = false): Int {
        val r = withTimeoutOrNull(timeout) {
            while (true) { val e = inbox.receive(); if (e.kind == kind) return@withTimeoutOrNull e.status; if (e.kind == Ev.LOST) throw RingFailure(if (e.status in BOND_STATUS) RingProblem.BOND else RingProblem.LOST, "${e.status}") }
            @Suppress("UNREACHABLE_CODE") 0
        }
        return r ?: if (optional) -1 else throw RingFailure(RingProblem.NO_ANSWER, "$kind")
    }

    /** Asks for the shortest wait between packets. It costs battery, so only for what must feel immediate. */
    fun hurry() { gatt?.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) }

    /** The ring has a single link. Letting go of it is what lets any other app, or the next sync, reach it. */
    fun close() {
        ready = false
        writer = null; blockWriter = null
        gatt?.let { runCatching { it.disconnect() }; runCatching { it.close() } }
        gatt = null
    }

    private inner class Callback(private val box: Channel<Event>) : BluetoothGattCallback() {
        private val history = ByteArrayOutputStream()

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) {
            if (state == BluetoothGatt.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) box.trySend(Event(Ev.CONNECTED, 0))
            else if (state == BluetoothGatt.STATE_DISCONNECTED) { box.trySend(Event(Ev.LOST, status)); if (ready && box === inbox) onLost() }
        }
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { if (status == BluetoothGatt.GATT_SUCCESS) packet = (mtu - 3).coerceIn(20, 512); box.trySend(Event(Ev.MTU, status)) }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { box.trySend(Event(Ev.SERVICES, status)) }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { box.trySend(Event(Ev.SUBSCRIBED, status)) }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { box.trySend(Event(Ev.WRITTEN, status)) }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) = frame(c, value)
        @Deprecated("Android 12 and earlier")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) { if (Build.VERSION.SDK_INT < 33) c.value?.let { frame(c, it) } }
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) { answer = value; box.trySend(Event(Ev.READ, status)) }
        @Deprecated("Android 12 and earlier")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { if (Build.VERSION.SDK_INT < 33) { answer = c.value; box.trySend(Event(Ev.READ, status)) } }

        /** History comes in thousands of tiny pieces. They go on together, always before the answer that ends them. */
        private fun frame(c: BluetoothGattCharacteristic, value: ByteArray) {
            if (value.isEmpty()) return
            if (c.uuid == profile.blocks?.third) return onBlock(value)
            if (profile.pieces(value)) { history.write(value); if (history.size() >= 32 * 1024) flush() } else { flush(); onFrame(value) }
        }
        private fun flush() { if (history.size() > 0) { val all = history.toByteArray(); history.reset(); onFrame(all) } }
    }

    companion object {
        private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        /** Not authenticated, not encrypted, or the ring hung up because it does not know this phone. */
        private val BOND_STATUS = setOf(5, 8, 15, 19, 137, 147)

        /** Android 11 and earlier only allow looking for Bluetooth devices with the location permission. */
        fun permissions(): List<String> = if (Build.VERSION.SDK_INT >= 31) listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        fun missing(context: Context): List<String> = permissions().filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
    }
}

private val OURA_SERVICE = UUID.fromString("98ed0001-a541-11e4-b6a0-0002a5d5c51b")
private val OURA_CASE = UUID.fromString("8bc5888f-c577-4f5d-857f-377354093f13")

val OURA_LINK = LinkProfile(
    OURA_SERVICE, UUID.fromString("98ed0002-a541-11e4-b6a0-0002a5d5c51b"), (3..6).map { UUID.fromString("98ed000$it-a541-11e4-b6a0-0002a5d5c51b") }.toSet(),
    // The charging case has a similar name and would win the race.
    owns = { name, services -> val n = name.orEmpty().lowercase(); OURA_CASE !in services && "charging case" !in n && (OURA_SERVICE in services || "oura" in n) },
    announced = true, pieces = ::isHistory,
)

/** True when every packet in [d] is an event or a piece of history: tags from 0x41, or 0x2f with 0x43. */
fun isHistory(d: ByteArray): Boolean {
    var i = 0
    while (i < d.size) {
        if (i + 2 > d.size) return false
        val tag = d[i].toInt() and 0xff; val n = d[i + 1].toInt() and 0xff
        if (i + 2 + n > d.size) return false
        if (tag < 0x41 && !(tag == 0x2f && n >= 1 && d[i + 2].toInt() == 0x43)) return false
        i += 2 + n
    }
    return i > 0
}

private val QRING_SERVICE = UUID.fromString("6e40fff0-b5a3-f393-e0a9-e50e24dcca9e")

val QRING_LINK = LinkProfile(
    QRING_SERVICE, UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e"), setOf(UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")),
    owns = { name, services -> QRING_SERVICE in services || QRing.named(name) }, announced = false, mtu = 247,
    blocks = Triple(UUID.fromString("de5bf728-d711-4e47-af26-65e3012a5dc7"), UUID.fromString("de5bf72a-d711-4e47-af26-65e3012a5dc7"), UUID.fromString("de5bf729-d711-4e47-af26-65e3012a5dc7")),
)
