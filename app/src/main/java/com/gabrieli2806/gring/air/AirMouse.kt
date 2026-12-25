package com.gabrieli2806.gring.air

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.gabrieli2806.gring.GRingApp
import com.gabrieli2806.gring.ring.RingOp
import com.gabrieli2806.gring.shared.AirGesture
import com.gabrieli2806.gring.shared.AirPointer
import com.gabrieli2806.gring.shared.AirScroll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** TEST moves a dot on GRing's page, PC is a Bluetooth mouse, CAMERA takes photos and SCROLL moves the feed of the app in front. */
enum class AirMode { OFF, TEST, PC, CAMERA, SCROLL }

data class AirState(
    val mode: AirMode = AirMode.OFF, val paused: Boolean = false, val pc: MouseLink = MouseLink(),
    val photos: Int = 0, /** The last gesture came when the camera was not in front or its button could not be found. */ val missed: Boolean = false,
    /** Seconds left before the photo. */ val countdown: Int = 0,
    /** Steps so far, and the way of the last one: 1 is next and -1 is back. */ val steps: Int = 0, val way: Int = 0,
)

data class AirOptions(val push: Boolean = false, val speed: Int = 1, val shake: Boolean = true, val wait: Int = 0, /** Goes on while the hand stays tilted. */ val steady: Boolean = false, /** Hand up goes back. */ val flip: Boolean = false)

/** Experimental: the ring's movement as a mouse, as a remote shutter or to move through a feed. */
class AirMouse(private val app: GRingApp) {
    val pointer = AirPointer()
    val scroll = AirScroll()
    /** 1 for a tap, and 2 for the second of a double one. */
    val taps = MutableSharedFlow<Int>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val steps = MutableSharedFlow<Int>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val shots = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val prefs = app.getSharedPreferences("air", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(AirState())
    val state: StateFlow<AirState> = _state.asStateFlow()
    private val _options = MutableStateFlow(AirOptions(prefs.getBoolean("push", false), prefs.getInt("speed", 1).coerceIn(0, 2), prefs.getBoolean("shake", true), prefs.getInt("wait", 0), prefs.getBoolean("steady", false), prefs.getBoolean("flip", false)))
    val options: StateFlow<AirOptions> = _options.asStateFlow()
    private var mouse: PcMouse? = null

    fun choose(change: (AirOptions) -> AirOptions) { _options.update(change); val o = _options.value; prefs.edit { putBoolean("push", o.push); putInt("speed", o.speed); putBoolean("shake", o.shake); putInt("wait", o.wait); putBoolean("steady", o.steady); putBoolean("flip", o.flip) } }

    /** Call it with GRing in front: Android lets only a visible app become a mouse. */
    fun start(mode: AirMode) {
        if (_state.value.mode != AirMode.OFF || app.ring.state.value.op != null) return
        _state.value = AirState(mode)
        // The ring may have turned on the finger since the last time.
        if (mode == AirMode.SCROLL) scroll.forget()
        if (mode == AirMode.TEST) app.scope.launch { run(mode) }
        else {
            if (mode == AirMode.PC && Build.VERSION.SDK_INT >= 28) mouse = PcMouse(app) { s -> _state.update { it.copy(pc = s) } }.also { it.open() }
            runCatching { ContextCompat.startForegroundService(app, Intent(app, AirService::class.java).putExtra("mode", mode.name)) }.onFailure { closed() }
        }
    }

    fun stop() {
        if (_state.value.mode == AirMode.TEST) quiet() else { app.stopService(Intent(app, AirService::class.java)) }
    }

    internal fun closed() { mouse?.let { if (Build.VERSION.SDK_INT >= 28) it.close() }; mouse = null; _state.value = AirState() }
    private fun quiet() { if (app.ring.state.value.op == RingOp.MOTION) app.ring.cancel() }

    fun pause(on: Boolean) = _state.update { it.copy(paused = on) }
    fun rightClick() { if (Build.VERSION.SDK_INT >= 28) mouse?.click(RIGHT_BUTTON) }

    /** How far to go in [seconds], in widths of the surface. */
    fun step(seconds: Float): Pair<Float, Float> {
        val o = _options.value; val (dx, dy) = pointer.take()
        if (_state.value.paused) return 0f to 0f
        if (o.push) { val v = floatArrayOf(.45f, .9f, 1.7f)[o.speed] * seconds; val (x, y) = pointer.push; return x * v to y * v }
        val wide = floatArrayOf(95f, 64f, 44f)[o.speed]
        return (dx / wide).toFloat() to (dy / wide).toFloat()
    }

    internal suspend fun run(mode: AirMode) = coroutineScope {
        val gesture = AirGesture(_options.value.shake)
        var used = SystemClock.elapsedRealtime()
        var seen = 0.0 to 0.0
        val helpers = listOf(
            launch { if (mode == AirMode.PC && Build.VERSION.SDK_INT >= 28) mouse?.feed { step(it) } },
            launch { if (mode == AirMode.CAMERA) shots.collect { used = SystemClock.elapsedRealtime(); photo() } },
            launch { if (mode == AirMode.SCROLL) steps.collect { used = SystemClock.elapsedRealtime(); turn(it) } },
            launch {
                // Motion all the time uses a lot of the ring's battery, so it ends when nobody uses it.
                var away = 0
                while (mode != AirMode.TEST) {
                    delay(5_000)
                    away = if (mode == AirMode.CAMERA && ShutterService.instance?.cameraInFront() != true) away + 1 else 0
                    if (SystemClock.elapsedRealtime() - used > 10 * 60_000 || away > 24) { stop(); break }
                }
            },
        )
        try {
            var tries = 0
            while (tries < 3) {
                val began = SystemClock.elapsedRealtime()
                // Apart from this job, so that it ends by asking: the ring must be told to stop.
                var fine = false
                app.scope.launch {
                    // A QRing notices a shake by itself.
                    if (mode == AirMode.CAMERA && app.ring.device === app.ring.qring) { fine = app.ring.qring.shakes(3600, onStart = {}) { shots.tryEmit(Unit) }; return@launch }
                    fine = app.ring.motion(if (mode == AirMode.TEST) 300 else 3600, onStart = { pointer.resume(); scroll.resume() }) { x, y, z ->
                        val now = SystemClock.elapsedRealtime()
                        if (mode == AirMode.CAMERA) { if (gesture.add(x, y, z, now)) shots.tryEmit(Unit) }
                        else if (mode == AirMode.SCROLL) { scroll.steady = _options.value.steady; val n = scroll.add(x, y, z, now); if (n != 0) steps.tryEmit(n) }
                        else {
                            val n = pointer.add(x, y, z, now)
                            val a = pointer.aim
                            if (kotlin.math.hypot(a.first - seen.first, a.second - seen.second) > 5) { seen = a; used = now }
                            if (n > 0) { taps.tryEmit(n); if (!_state.value.paused && Build.VERSION.SDK_INT >= 28) mouse?.click(LEFT_BUTTON) }
                        }
                    }
                }.join()
                if (mode == AirMode.TEST) break
                if (fine || SystemClock.elapsedRealtime() - began > 60_000) tries = 0 else tries++
                delay(2_000)
            }
        } finally {
            quiet()
            helpers.forEach { it.cancel() }
            closed()
        }
    }

    private suspend fun turn(up: Int) {
        val o = _options.value; val way = if (o.flip) -up else up
        withContext(Dispatchers.Main) { ShutterService.instance?.swipe(way > 0, o.steady) }
        _state.update { it.copy(steps = it.steps + 1, way = way) }
    }

    private suspend fun photo() {
        for (left in _options.value.wait downTo 1) { _state.update { it.copy(countdown = left) }; delay(1000) }
        val ok = withContext(Dispatchers.Main) { ShutterService.instance?.shoot() == true }
        _state.update { it.copy(countdown = 0, photos = it.photos + if (ok) 1 else 0, missed = !ok) }
    }
}
