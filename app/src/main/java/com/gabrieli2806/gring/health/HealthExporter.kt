package com.gabrieli2806.gring.health

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.*
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.*
import com.gabrieli2806.gring.data.EventLog
import com.gabrieli2806.gring.data.HealthSource
import com.gabrieli2806.gring.ring.RingState
import com.gabrieli2806.gring.settings.AppSettings
import com.gabrieli2806.gring.settings.HealthType
import com.gabrieli2806.gring.shared.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.reflect.KClass

/** Writes to Health Connect what the person has chosen. Every record has a fixed id, so writing it again replaces it. */
class HealthExporter(private val context: Context, private val log: EventLog, private val using: () -> RingState) {
    enum class Status { MISSING, UPDATE, READY }

    private val prefs = context.getSharedPreferences("health_export", Context.MODE_PRIVATE)
    private val one = Mutex()
    private val ring get() = using().let { if (it.kind == RingKind.OURA) Device(type = Device.TYPE_RING, manufacturer = "Oura", model = "Oura Ring") else Device(type = Device.TYPE_RING, manufacturer = it.kind.label, model = it.name) }

    fun status(): Status = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> Status.READY
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> Status.UPDATE
        else -> Status.MISSING
    }

    private fun client() = HealthConnectClient.getOrCreate(context)

    private fun records(t: HealthType): List<KClass<out Record>> = when (t) {
        HealthType.SLEEP -> listOf(SleepSessionRecord::class)
        HealthType.HEART_RATE -> listOf(HeartRateRecord::class)
        HealthType.RESTING_HR -> listOf(RestingHeartRateRecord::class)
        HealthType.HRV -> listOf(HeartRateVariabilityRmssdRecord::class)
        HealthType.SPO2 -> listOf(OxygenSaturationRecord::class)
        HealthType.RESPIRATION -> listOf(RespiratoryRateRecord::class)
        HealthType.SKIN_TEMP -> listOf(SkinTemperatureRecord::class)
        HealthType.STEPS -> listOf(StepsRecord::class, DistanceRecord::class)
        HealthType.CALORIES -> listOf(ActiveCaloriesBurnedRecord::class)
        HealthType.EXERCISE -> listOf(ExerciseSessionRecord::class)
        HealthType.VO2MAX -> listOf(Vo2MaxRecord::class)
        HealthType.CUFF_PRESSURE -> listOf(BloodPressureRecord::class)
    }

    private fun supported(t: HealthType) = t != HealthType.SKIN_TEMP ||
        runCatching { client().features.getFeatureStatus(HealthConnectFeatures.FEATURE_SKIN_TEMPERATURE) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE }.getOrDefault(false)

    private fun permissions(t: HealthType) = records(t).map { HealthPermission.getWritePermission(it) }

    /** What to ask for, given what the person has turned on. */
    fun permissions(s: AppSettings): Set<String> = HealthType.entries.filter { it !in s.healthOff && supported(it) }.flatMap(::permissions).toSet()

    /** The types that GRing may write now. */
    suspend fun granted(): Set<HealthType> {
        if (status() != Status.READY) return emptySet()
        return try { readGranted() } catch (e: CancellationException) { throw e } catch (_: Exception) { emptySet() }
    }

    private suspend fun readGranted(): Set<HealthType> {
        val ok = client().permissionController.getGrantedPermissions()
        return HealthType.entries.filter { t -> supported(t) && ok.containsAll(permissions(t)) }.toSet()
    }

    /** When it was sent. Up to where the data reached is "covered". */
    val lastExport: Long get() = prefs.getLong("last", 0)

    /** When the last sending failed, also one after a sync in the background. 0 when it went well. */
    val failedAt: Long get() = prefs.getLong("failed_at", 0)

    /** Writes the last days, or everything GRing knows when [all] is set or it is the first time. Returns how many records went out, or null when it failed. */
    suspend fun export(snap: Snapshot, signals: Signals, s: AppSettings, all: Boolean = false): Int? = one.withLock {
        if (status() != Status.READY || snap.sample) return 0
        withContext(Dispatchers.IO) {
            val now = Instant.now()
            // A type that is new goes out whole.
            val known = prefs.getStringSet("types", emptySet()).orEmpty()
            val covered = prefs.getLong("covered", 0)
            try {
                // Health Connect not answering is a failure. It must not look like having no permission.
                val types = readGranted() - s.healthOff
                var n = 0
                for (t in types) {
                    val from = ExportPlan.from(covered, all || t.name !in known)
                    val list = build(t, snap, signals, s, from, now)
                    // The start of a night can move, and that changes its id. So what GRing wrote since the sleep before it
                    // goes first. This never reaches the records of other apps.
                    val ends = (snap.nights + snap.naps).map { it.end.atZone(ZoneId.systemDefault()).toEpochSecond() }
                    for (r in list) if (r is SleepSessionRecord) client().deleteRecords(SleepSessionRecord::class, TimeRangeFilter.between(Instant.ofEpochSecond(ExportPlan.clearFrom(r.startTime.epochSecond, ends)), r.endTime))
                    for (part in list.chunked(400)) client().insertRecords(part)
                    n += list.size
                }
                if (types.isEmpty()) prefs.edit { remove("failed_at") }
                else prefs.edit { remove("failed_at"); putLong("last", now.epochSecond); putLong("covered", maxOf(covered, ExportPlan.newest(signals, now.epochSecond) ?: 0)); putStringSet("types", types.map { it.name }.toSet()) }
                n
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                // Its message can carry readings, so only the kind of error is kept.
                log.add("HEALTH CONNECT failed: ${e.javaClass.simpleName}")
                prefs.edit { putLong("failed_at", now.epochSecond) }
                null
            }
        }
    }

    private fun build(t: HealthType, snap: Snapshot, x: Signals, s: AppSettings, from: Long, now: Instant): List<Record> {
        val zone = ZoneId.systemDefault()
        val end = now.epochSecond
        fun i(t: Long) = Instant.ofEpochSecond(t)
        fun off(t: Long) = zone.rules.getOffset(i(t))
        val device = ring
        fun meta(id: String) = Metadata.autoRecorded(device, "gring.$id", end)
        val readFrom = end - HealthSource.DAYS * 86_400L
        fun List<Night>.sent() = filter { it.end.atZone(zone).toEpochSecond() in from..end && ExportPlan.whole(it.start.atZone(zone).toEpochSecond(), readFrom) }
        fun nights() = snap.nights.sent()
        fun List<Row>.recent() = between(from, end - 300)
        fun hours() = ExportPlan.hours(if (x.counted) x.steps else x.met, from, end, readFrom)
        return when (t) {
            HealthType.SLEEP -> (snap.nights + snap.naps).sent().map { n ->
                val a = n.start.atZone(zone).toEpochSecond(); val b = a + n.inBedMin * 60L
                var at = a
                val stages = if (n.source == StageSource.NONE) emptyList() else n.spans.map { sp ->
                    val k = when (sp.stage) { Stage.DEEP -> SleepSessionRecord.STAGE_TYPE_DEEP; Stage.LIGHT -> SleepSessionRecord.STAGE_TYPE_LIGHT; Stage.REM -> SleepSessionRecord.STAGE_TYPE_REM; Stage.AWAKE -> SleepSessionRecord.STAGE_TYPE_AWAKE }
                    SleepSessionRecord.Stage(i(at), i(at + sp.minutes * 60L), k).also { at += sp.minutes * 60L }
                }
                // The end moves while a night is being completed, so its id is the hour it began.
                SleepSessionRecord(i(a), off(a), i(b), off(b), meta("sleep.${a / 3600}"), stages = stages)
            }
            HealthType.HEART_RATE -> ExportPlan.hours(x.hr, from, end - 300, readFrom).map { (h, r) ->
                HeartRateRecord(i(r.first().at), off(r.first().at), i(r.last().at + 299), off(r.last().at), r.map { HeartRateRecord.Sample(i(it.at), it[0].roundToInt().toLong()) }, meta("hr.${h / 3600}"))
            }
            HealthType.RESTING_HR -> nights().mapNotNull { n -> n.restingHr?.let { val e = n.end.atZone(zone).toEpochSecond(); RestingHeartRateRecord(i(e), off(e), it.toLong(), meta("rest.${n.date}")) } }
            HealthType.HRV -> x.hrv.recent().filter { it[0] in 1.0..200.0 }.map { HeartRateVariabilityRmssdRecord(i(it.at), off(it.at), it[0], meta("hrv.${it.at}")) }
            HealthType.SPO2 -> x.spo2.recent().map { OxygenSaturationRecord(i(it.at), off(it.at), Percentage(it[0]), meta("spo2.${it.at}")) }
            HealthType.RESPIRATION -> x.sleep.recent().filter { it[1] in 5.0..40.0 }.map { RespiratoryRateRecord(i(it.at), off(it.at), it[1], meta("breath.${it.at}")) }
            HealthType.SKIN_TEMP -> nights().mapNotNull { n ->
                val delta = n.tempDeltaC ?: return@mapNotNull null; val temp = n.tempC ?: return@mapNotNull null
                val a = n.start.atZone(zone).toEpochSecond(); val b = min(end, n.end.atZone(zone).toEpochSecond())
                val rows = x.temp.between(a, b).filter { kotlin.math.abs(it[0] - (temp - delta)) <= 30 }
                if (rows.isEmpty()) return@mapNotNull null
                SkinTemperatureRecord(i(a), off(a), i(b), off(b), meta("temp.${n.date}"), rows.map { SkinTemperatureRecord.Delta(i(it.at.coerceAtLeast(a)), TemperatureDelta.celsius(it[0] - (temp - delta))) }.distinctBy { it.time },
                    Temperature.celsius(temp - delta), SkinTemperatureRecord.MEASUREMENT_LOCATION_FINGER)
            }
            HealthType.STEPS -> hours().flatMap { (h, r) ->
                val n = if (x.counted) r.sumOf { it[0] }.roundToInt() else Analysis.steps(r); val e = min(h + 3600, end)
                if (n < 1 || e <= h) emptyList() else listOf(
                    StepsRecord(i(h), off(h), i(e), off(e), n.toLong(), meta("steps.$h")), DistanceRecord(i(h), off(h), i(e), off(e), Length.kilometers(n * s.profile.kmPerStep), meta("km.$h")),
                )
            }
            HealthType.CALORIES -> hours().mapNotNull { (h, r) ->
                val k = if (x.counted) Analysis.stepsKcal(r, s.profile) else Analysis.kcal(r, s.profile); val e = min(h + 3600, end)
                if (k < 0.5 || e <= h) null else ActiveCaloriesBurnedRecord(i(h), off(h), i(e), off(e), Energy.kilocalories(k), meta("kcal.$h"))
            }
            HealthType.EXERCISE -> Analysis.efforts(x).filter { it.last in from..end && ExportPlan.whole(it.first, readFrom) }.map { w ->
                val a = w.first; val b = w.last
                ExerciseSessionRecord(i(a), off(a), i(b), off(b), meta("move.$a"), ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT)
            }
            HealthType.VO2MAX -> Analysis.vo2max(snap.nights, s.profile, LocalDate.now().year)?.let { v ->
                val day = LocalDate.now(); listOf(Vo2MaxRecord(now, off(end), meta("vo2.$day"), v.coerceIn(10.0, 90.0), Vo2MaxRecord.MEASUREMENT_METHOD_HEART_RATE_RATIO))
            }.orEmpty()
            HealthType.CUFF_PRESSURE -> s.cuff.filter { it.epochMinute * 60 in from..end }.map { c ->
                val a = c.epochMinute * 60
                BloodPressureRecord(i(a), off(a), Metadata.manualEntry("gring.cuff.${c.epochMinute}", end), Pressure.millimetersOfMercury(c.systolic.toDouble()), Pressure.millimetersOfMercury(c.diastolic.toDouble()))
            }
        }
    }

    /** A reading deleted in GRing goes away there too. */
    suspend fun removeCuff(c: CuffReading) { if (HealthType.CUFF_PRESSURE in granted()) runCatching { client().deleteRecords(BloodPressureRecord::class, emptyList(), listOf("gring.cuff.${c.epochMinute}")) } }

    companion object {
        const val PROVIDER = "com.google.android.apps.healthdata"
        val store = "market://details?id=$PROVIDER&url=healthconnect%3A%2F%2Fonboarding"
        /** Android 14 has Health Connect built in. */
        val builtIn = Build.VERSION.SDK_INT >= 34
    }
}
