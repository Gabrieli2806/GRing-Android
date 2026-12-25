package com.gabrieli2806.gring.ring

import android.database.sqlite.SQLiteDatabase
import com.gabrieli2806.gring.data.HealthSource
import com.gabrieli2806.gring.data.RingStore
import com.gabrieli2806.gring.shared.QRing
import com.gabrieli2806.gring.shared.Row
import com.gabrieli2806.gring.shared.Signals
import java.io.File

/** What a QRing has sent, for as long as the person wants, because the ring forgets after a week. */
class QStore(private val file: File) : QKeeper {
    val store = RingStore(file, ::signals) { to -> synchronized(this) { file.copyTo(to, overwrite = true) } }
    private var open: SQLiteDatabase? = null

    @Synchronized private fun <T> use(work: (SQLiteDatabase) -> T): T {
        val db = open ?: SQLiteDatabase.openOrCreateDatabase(file, null).also {
            // One file, so that it can be copied as it is.
            it.rawQuery("PRAGMA journal_mode=DELETE", null).use { c -> c.moveToFirst() }
            it.execSQL("CREATE TABLE IF NOT EXISTS sample (series INTEGER NOT NULL, at INTEGER NOT NULL, value REAL NOT NULL, PRIMARY KEY (series, at)) WITHOUT ROWID")
            it.execSQL("CREATE TABLE IF NOT EXISTS sleep (start INTEGER PRIMARY KEY, stop INTEGER NOT NULL, stages TEXT NOT NULL)")
            open = it
        }
        return work(db)
    }

    private fun SQLiteDatabase.together(work: () -> Unit) { beginTransaction(); try { work(); setTransactionSuccessful() } finally { endTransaction() } }

    override fun rows(series: Series, rows: List<Row>) = use { db ->
        db.together { db.compileStatement("INSERT OR REPLACE INTO sample VALUES (?, ?, ?)").use { s -> for (r in rows) { s.bindLong(1, series.id.toLong()); s.bindLong(2, r.at); s.bindDouble(3, r[0]); s.executeInsert() } } }
    }

    /** The ring completes a night in later syncs, so the new one takes the place of what it covers. */
    override fun sleeps(list: List<QRing.Sleep>) = use { db ->
        db.together { for (s in list) { db.execSQL("DELETE FROM sleep WHERE start < ? AND stop > ?", arrayOf<Any>(s.end, s.start)); db.execSQL("INSERT INTO sleep VALUES (?, ?, ?)", arrayOf<Any>(s.start, s.end, s.stages)) } }
    }

    private fun SQLiteDatabase.read(series: Series, from: Long, to: Long): List<Row> = rawQuery("SELECT at, value FROM sample WHERE series = ? AND at >= ? AND at < ? ORDER BY at", arrayOf("${series.id}", "$from", "$to")).use { c ->
        // The pulse has two values in every kind of ring: the usual one and the highest.
        buildList { while (c.moveToNext()) { val v = c.getDouble(1); add(Row(c.getLong(0), if (series == Series.PULSE) doubleArrayOf(v, v) else doubleArrayOf(v))) } }
    }

    override fun steps(from: Long, to: Long) = use { it.read(Series.STEPS, from, to) }

    private fun signals(): Signals = use { db ->
        val from = System.currentTimeMillis() / 1000 - HealthSource.DAYS * 86_400L
        fun of(s: Series) = db.read(s, from, Long.MAX_VALUE)
        val sleeps = db.rawQuery("SELECT start, stop, stages FROM sleep WHERE start >= ? ORDER BY start", arrayOf("$from")).use { c -> buildList { while (c.moveToNext()) add(QRing.Sleep(c.getLong(0), c.getLong(1), c.getString(2))) } }
        val pulse = of(Series.PULSE); val steps = of(Series.STEPS)
        Signals(
            events = pulse.size + steps.size + sleeps.size, hr = pulse, hrv = of(Series.HRV), temp = of(Series.TEMPERATURE), spo2 = of(Series.OXYGEN), stress = of(Series.STRESS), steps = steps, counted = true,
            beds = sleeps.map { it.start..it.end }, stages = sleeps.map { it.start to it.stages },
        )
    }
}
