package com.gabrieli2806.gring

import android.app.Application
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gabrieli2806.gring.health.HealthExporter
import com.gabrieli2806.gring.pc.Pc
import com.gabrieli2806.gring.pc.PcState
import com.gabrieli2806.gring.ring.BleLink
import com.gabrieli2806.gring.ring.KeyVault
import com.gabrieli2806.gring.ring.Measure
import com.gabrieli2806.gring.ring.RingFailure
import com.gabrieli2806.gring.ring.RingProblem
import com.gabrieli2806.gring.ring.RingState
import com.gabrieli2806.gring.ring.Rings
import com.gabrieli2806.gring.ring.SyncWorker
import com.gabrieli2806.gring.settings.AppSettings
import com.gabrieli2806.gring.settings.HealthType
import com.gabrieli2806.gring.settings.SettingsRepository
import com.gabrieli2806.gring.shared.CuffReading
import com.gabrieli2806.gring.shared.RingKind
import com.gabrieli2806.gring.shared.Snapshot
import com.gabrieli2806.gring.shared.TouchMode
import com.gabrieli2806.gring.shared.Vital
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What Health Connect lets GRing do right now. */
data class HealthLink(val status: HealthExporter.Status = HealthExporter.Status.MISSING, val granted: Set<HealthType> = emptySet(), val lastExport: Long = 0, val sending: Boolean = false, /** Unix seconds of the last sending, when it failed. */ val failedAt: Long = 0)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val gring = app as GRingApp

    init { gring.scope.launch { if (gring.health.snapshot.value == null) gring.refresh() } }

    /** Null until the settings are read, so the app never flashes the wrong theme. */
    val settings: StateFlow<AppSettings?> = gring.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val snapshot: StateFlow<Snapshot?> = gring.health.snapshot
    val ring: StateFlow<RingState> = gring.ring.state
    /** Every kind of ring, also the ones that are not set up. */
    val rings: StateFlow<List<RingState>> = gring.ring.every.stateIn(viewModelScope, SharingStarted.Eagerly, listOf(gring.ring.state.value))
    private val _link = MutableStateFlow(HealthLink())
    val link: StateFlow<HealthLink> = _link.asStateFlow()
    private val _notice = MutableStateFlow<Int?>(null)
    /** A short message (string resource) about the last thing the person asked for. */
    val notice: StateFlow<Int?> = _notice.asStateFlow()

    fun edit(block: suspend SettingsRepository.() -> Unit) { viewModelScope.launch { gring.settings.block() } }
    fun noticeSeen() { _notice.value = null }

    /** The app came to the front: the day may have changed, and so may the permissions. */
    fun resumed() {
        viewModelScope.launch {
            // The first read is on its way already, and a sync reads by itself when it ends.
            if (ring.value.op == null && snapshot.value != null) gring.refresh()
            checkHealth()
        }
        syncIfOld()
    }

    private fun syncIfOld() {
        val r = ring.value
        if (r.verified && r.op == null && System.currentTimeMillis() / 1000 - r.lastSync > 30 * 60 && BleLink.missing(gring).isEmpty()) SyncWorker.now(gring, manual = false)
    }

    // The ring

    /** Reports the rings nearby until it is cancelled, or says why it cannot look. */
    suspend fun findRings(found: (List<Rings.Found>) -> Unit): RingProblem? = try { gring.ring.search(found); null } catch (e: RingFailure) { e.problem } catch (_: SecurityException) { RingProblem.PERMISSION }

    /** The pages turn to this ring. */
    fun useRing(kind: RingKind) { if (gring.ring.use(kind)) syncIfOld() else _notice.value = R.string.ring_busy }

    /** For the rings without a key: from here it does the rest. An Oura ring asks for its key on its own page. */
    fun adopt(f: Rings.Found) {
        if (!gring.ring.use(f.kind)) { _notice.value = R.string.ring_busy; return }
        if (f.kind == RingKind.QRING) gring.scope.launch { if (gring.ring.qring.adopt(f.address, f.name)) SyncWorker.now(gring, manual = true) }
    }
    fun seenFeatures(all: Boolean) { gring.ring.qring.seen(); if (all) gring.ring.qring.measureAll() }
    fun vital(v: Vital) { gring.scope.launch { gring.ring.qring.vital(v) } }
    fun touch(m: TouchMode) { gring.scope.launch { gring.ring.qring.touch(m) } }
    fun findRing() { gring.scope.launch { gring.ring.qring.find() } }
    fun pulseEvery(minutes: Int) = gring.ring.qring.every(minutes)

    /** False when the text is not a key. */
    fun useKey(text: String): Boolean {
        val key = KeyVault.parse(text) ?: return false.also { _notice.value = R.string.key_bad }
        gring.scope.launch(Dispatchers.IO) { gring.ring.oura.useKey(key); gring.ring.oura.keySaved(true); SyncWorker.now(gring, manual = true) }
        return true
    }

    fun useKeyFile(uri: Uri) {
        viewModelScope.launch {
            // A key is 33 bytes. Anything much longer is another file, so do not read it all.
            val text = withContext(Dispatchers.IO) { runCatching { gring.contentResolver.openInputStream(uri)!!.use { s -> val b = ByteArray(256); String(b, 0, s.read(b).coerceAtLeast(0), Charsets.US_ASCII) } }.getOrDefault("") }
            useKey(text)
        }
    }

    fun sync() = SyncWorker.now(gring, manual = true)
    /** Also lets go of the PC, which would ask for the pulse again. */
    fun cancel() { gring.gpulse.stop(); gring.air.stop(); gring.ring.cancel() }
    fun dismissProblem() = gring.ring.dismiss()
    fun measure(m: Measure, on: Boolean) = gring.ring.measure(m, on)
    fun live() { gring.scope.launch { gring.ring.live(120, keep = true) } }
    val air get() = gring.air
    fun leftHeart() = gring.ring.stopByHand()
    fun oxygen() { gring.scope.launch { gring.ring.oura.oxygen() } }
    fun pair() { gring.scope.launch { if (gring.ring.oura.pair()) { gring.ring.oura.keySaved(false); SyncWorker.now(gring, manual = true) } } }
    fun reset(serial: String) { gring.scope.launch { gring.ring.oura.reset(serial) } }
    fun forgetRing() = gring.ring.device.forget()

    // GPulse on the PC

    val pc: StateFlow<PcState> = gring.gpulse.state
    suspend fun searchPc(found: (List<Pc>) -> Unit) = gring.gpulse.search(found)
    fun startPc(pc: Pc) = gring.gpulse.start(pc)
    fun stopPc() = gring.gpulse.stop()

    // Files

    private fun write(uri: Uri, done: Int, work: suspend (java.io.OutputStream) -> Unit) = viewModelScope.launch {
        val ok = withContext(Dispatchers.IO) { runCatching { gring.contentResolver.openOutputStream(uri, "wt")!!.use { work(it) } }.isSuccess }
        _notice.value = if (ok) done else R.string.export_failed
    }

    fun saveKey(uri: Uri) = write(uri, R.string.key_saved) { out -> out.write((gring.ring.oura.vault.key!! + "\n").toByteArray()); gring.ring.oura.keySaved(true) }
    fun saveTable(uri: Uri) = write(uri, R.string.export_done) { out -> out.write(gring.health.csv(gring.settings.settings.first().stepGoal).toByteArray()) }
    fun saveRaw(uri: Uri) = write(uri, R.string.export_done) { out -> val f = gring.health.rawCopy(); try { f.inputStream().use { it.copyTo(out) } } finally { f.delete() } }

    /** The activity log as a file that another app may read once. */
    suspend fun logFile(): Uri? = withContext(Dispatchers.IO) {
        runCatching {
            val f = java.io.File(gring.cacheDir, "shared/GRing-log.txt").apply { parentFile!!.mkdirs() }
            f.writeText("GRing ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), Android ${android.os.Build.VERSION.SDK_INT}, ${android.os.Build.MODEL}\n" + gring.log.text())
            FileProvider.getUriForFile(gring, "${gring.packageName}.files", f)
        }.getOrNull().also { if (it == null) _notice.value = R.string.export_failed }
    }

    // Health Connect

    fun healthPermissions(): Set<String> = gring.exporter.permissions(settings.value ?: AppSettings())
    fun checkHealth() { viewModelScope.launch { _link.value = _link.value.copy(status = gring.exporter.status(), granted = gring.exporter.granted(), lastExport = gring.exporter.lastExport, failedAt = gring.exporter.failedAt) } }

    fun sendHealth(all: Boolean) {
        viewModelScope.launch {
            val snap = snapshot.value ?: return@launch
            _link.value = _link.value.copy(sending = true)
            gring.exporter.export(snap, gring.health.signals, gring.settings.settings.first(), all)
            _link.value = HealthLink(gring.exporter.status(), gring.exporter.granted(), gring.exporter.lastExport, failedAt = gring.exporter.failedAt)
        }
    }

    fun addCuff(c: CuffReading) { viewModelScope.launch { gring.settings.addCuff(c); sendHealth(all = false) } }
    fun removeCuff(c: CuffReading) { viewModelScope.launch { gring.settings.removeCuff(c); gring.exporter.removeCuff(c) } }
}
