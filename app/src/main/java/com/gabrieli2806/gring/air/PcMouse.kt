package com.gabrieli2806.gring.air

import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import java.util.concurrent.Executors
import kotlin.math.roundToInt

const val LEFT_BUTTON = 1
const val RIGHT_BUTTON = 2

enum class MousePhase { STARTING, WAITING, ON, FAILED }

data class MouseLink(val phase: MousePhase = MousePhase.STARTING, val name: String = "")

/** Makes the phone an ordinary Bluetooth mouse. The PC needs nothing installed. */
@RequiresApi(28)
@SuppressLint("MissingPermission")
class PcMouse(private val context: Context, private val onState: (MouseLink) -> Unit) {
    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val prefs = context.getSharedPreferences("air", Context.MODE_PRIVATE)
    private val executor = Executors.newSingleThreadExecutor()
    private val clicks = Channel<Int>(8)
    @Volatile private var hid: BluetoothHidDevice? = null
    @Volatile private var host: BluetoothDevice? = null
    @Volatile private var ready = false
    @Volatile private var closed = false

    fun open() {
        val asked = runCatching { adapter?.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                val h = proxy as BluetoothHidDevice
                if (closed) { adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, h); return }
                hid = h
                val sdp = BluetoothHidDeviceAppSdpSettings("GRing", "Ring mouse", "G2806", BluetoothHidDevice.SUBCLASS1_MOUSE, DESCRIPTOR)
                if (runCatching { h.registerApp(sdp, null, null, executor, callback) }.getOrDefault(false) != true) onState(MouseLink(MousePhase.FAILED))
            }
            override fun onServiceDisconnected(profile: Int) { hid = null; host = null; if (!closed) onState(MouseLink(MousePhase.FAILED)) }
        }, BluetoothProfile.HID_DEVICE) }.getOrNull()
        if (asked != true) onState(MouseLink(MousePhase.FAILED))
    }

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(device: BluetoothDevice?, registered: Boolean) {
            ready = registered
            if (closed) return
            if (registered) { onState(MouseLink(MousePhase.WAITING)); call() } else { host = null; onState(MouseLink(MousePhase.FAILED)) }
        }
        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            if (closed) return
            if (state == BluetoothProfile.STATE_CONNECTED) {
                host = device; prefs.edit { putString("pc", device.address) }
                onState(MouseLink(MousePhase.ON, runCatching { device.name }.getOrNull() ?: "PC"))
            } else if (state == BluetoothProfile.STATE_DISCONNECTED && host == device) { host = null; onState(MouseLink(MousePhase.WAITING)) }
        }
        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, size: Int) { hid?.replyReport(device, type, id, ByteArray(4)) }
    }

    /** Goes to the PC of the last time. A new one comes to the phone by itself when it pairs. */
    private fun call() {
        val pcs = adapter?.bondedDevices.orEmpty().filter { it.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.COMPUTER }
        val pc = pcs.firstOrNull { it.address == prefs.getString("pc", null) } ?: pcs.singleOrNull() ?: return
        runCatching { hid?.connect(pc) }
    }

    fun click(button: Int) { clicks.trySend(button) }

    /** Sends what [step] says every hundredth of a second, spread out so that the arrow glides. */
    suspend fun feed(step: (Float) -> Pair<Float, Float>) {
        var x = 0f; var y = 0f; var waited = 0
        fun send(button: Int, dx: Int, dy: Int): Boolean { val h = hid ?: return false; val to = host ?: return false; return runCatching { h.sendReport(to, ID, byteArrayOf(button.toByte(), dx.toByte(), dy.toByte(), 0)) }.getOrDefault(false) }
        /** Moves by [part] of what is left. */
        fun move(part: Float) {
            val dx = (x * part).roundToInt().coerceIn(-127, 127); val dy = (y * part).roundToInt().coerceIn(-127, 127)
            if ((dx != 0 || dy != 0) && send(0, dx, dy)) { x -= dx; y -= dy }
        }
        while (true) {
            delay(10)
            val (sx, sy) = step(.01f)
            if (host == null) {
                x = 0f; y = 0f; while (clicks.tryReceive().isSuccess) Unit
                if (ready && ++waited >= 1500) { waited = 0; if (prefs.contains("pc")) call() }
                continue
            }
            waited = 0
            x += sx * WIDTH; y += sy * WIDTH
            val button = clicks.tryReceive().getOrNull()
            if (button == null) { move(.45f); continue }
            repeat(4) { move(1f) }
            send(button, 0, 0); delay(35); send(0, 0, 0)
        }
    }

    fun close() {
        closed = true
        val h = hid ?: return executor.shutdown()
        host?.let { runCatching { send0(h, it) }; runCatching { h.disconnect(it) } }
        runCatching { h.unregisterApp() }
        runCatching { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, h) }
        hid = null; host = null
        executor.shutdown()
    }
    /** No button may stay pressed. */
    private fun send0(h: BluetoothHidDevice, to: BluetoothDevice) = h.sendReport(to, ID, ByteArray(4))

    private companion object {
        const val ID = 1
        /** Steps for the width of the surface: a common screen. */
        const val WIDTH = 1920f
        /** Three buttons, X, Y and wheel, each one byte. The standard mouse. */
        val DESCRIPTOR = intArrayOf(
            0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, 0x85, ID, 0x09, 0x01, 0xA1, 0x00,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01, 0x95, 0x03, 0x75, 0x01, 0x81, 0x02, 0x95, 0x01, 0x75, 0x05, 0x81, 0x03,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x03, 0x81, 0x06,
            0xC0, 0xC0,
        ).map { it.toByte() }.toByteArray()
    }
}
