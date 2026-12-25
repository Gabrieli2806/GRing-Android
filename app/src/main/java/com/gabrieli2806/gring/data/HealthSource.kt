package com.gabrieli2806.gring.data

import com.gabrieli2806.gring.shared.Analysis
import com.gabrieli2806.gring.shared.Profile
import com.gabrieli2806.gring.shared.SampleData
import com.gabrieli2806.gring.shared.Scores
import com.gabrieli2806.gring.shared.Signals
import com.gabrieli2806.gring.shared.Snapshot
import com.gabrieli2806.gring.shared.Stage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What one ring has sent: its [file], how to [read] it, and how to [copy] it whole. */
class RingStore(val file: File, val read: () -> Signals, val copy: (File) -> Unit)

/**
 * Where the screens get their data: the ring's own database once there is one, and sample data until then.
 * [snapshot] is null while the first read goes on.
 */
class HealthSource(private val cache: File, private val log: EventLog, private val store: () -> RingStore) {
    private val state = MutableStateFlow<Snapshot?>(null)
    val snapshot: StateFlow<Snapshot?> = state.asStateFlow()
    @Volatile var signals = Signals(); private set
    private val reading = Mutex()
    /** What [signals] were read from, and the day it was. */
    @Volatile var readFrom = ""; private set
    private var readOn: LocalDate? = null
    private var readFile: File? = null

    /** Changes when a sync writes. An empty journal beside the database is the same as none. */
    fun stamp(): String = stamp(store().file)
    private fun stamp(file: File) = file.name + ":" + listOf(file, File("${file.path}-wal")).joinToString("/") { if (it.length() > 0) "${it.lastModified()}:${it.length()}" else "-" }

    /** Looks at the day again. The database, with a month and a half, is read only if it changed or it is another day. */
    suspend fun refresh(profile: Profile, known: Boolean): Snapshot = reading.withLock {
        withContext(Dispatchers.Default) {
            val store = store(); val file = store.file
            val real = known || file.exists()
            // Another ring is in use now, and its days are not these.
            if (file != readFile) { signals = Signals(); readFrom = ""; readFile = file }
            val from = stamp(file); val today = LocalDate.now()
            if (from != readFrom || today != readOn) {
                runCatching { if (file.exists()) store.read() else Signals() }
                    .onSuccess { signals = it; readFrom = from; readOn = today }
                    // The screens keep what they had, and the next look tries again.
                    .onFailure { log.add("READ failed: ${it.javaClass.simpleName}") }
            }
            val s = signals
            val snap = if (real) Analysis.snapshot(s, profile, Instant.now(), ZoneId.systemDefault()) else SampleData.snapshot(LocalDate.now())
            state.value = snap
            snap
        }
    }

    /** Everything the ring has sent, as one SQLite file. The key is not in it. */
    fun rawCopy(): File = File(cache, "gring-raw.db").also { it.delete(); store().copy(it) }

    /** A table with a row per day, for a spreadsheet. */
    fun csv(goal: Int): String = buildString {
        appendLine("date,sleep_score,heart_score,recovery,bed_start,bed_end,asleep_min,deep_min,light_min,rem_min,awake_min,stages_from,resting_hr,hrv_ms,spo2_percent,breaths_per_min,skin_temp_c,skin_temp_delta_c,steps_estimated,active_kcal_estimated,active_min,step_goal")
        val snap = state.value ?: return@buildString
        val nights = snap.nights.withIndex().associateBy { it.value.date }
        for (d in snap.days) {
            val n = nights[d.date]; val v = n?.value; val until = n?.let { snap.nights.take(it.index + 1) }
            fun min(s: Stage) = v?.takeIf { it.source != com.gabrieli2806.gring.shared.StageSource.NONE }?.minutesOf(s)
            appendLine(
                listOf(
                    d.date, v?.let { Scores.sleep(it) }, until?.let { Scores.heart(it) }, until?.let { Scores.recovery(it) }, v?.start, v?.end, v?.asleepMin, min(Stage.DEEP), min(Stage.LIGHT), min(Stage.REM), min(Stage.AWAKE),
                    v?.source?.name?.lowercase(), v?.restingHr, v?.hrvMs, v?.spo2, v?.breathsPerMin?.let { "%.1f".format(java.util.Locale.ROOT, it) }, v?.tempC?.let { "%.2f".format(java.util.Locale.ROOT, it) }, v?.tempDeltaC?.let { "%.2f".format(java.util.Locale.ROOT, it) },
                    d.steps, d.activeKcal, d.activeMin, goal,
                ).joinToString(",") { it?.toString().orEmpty() },
            )
        }
    }

    companion object { /** How far back the app reads. */ const val DAYS = 45 }
}
