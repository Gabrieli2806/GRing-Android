package com.gabrieli2806.gring.data

import com.gabrieli2806.gring.shared.Profile
import com.gabrieli2806.gring.shared.Signals
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HealthSourceTest {
    @get:Rule val dir = TemporaryFolder()
    private var reads = 0
    private var broken = false
    private var other = false

    @Test fun theDatabaseIsReadAgainOnlyAfterItChanges() = runBlocking {
        val db = File(dir.root, "ring.db").apply { writeText("a") }; val journal = File(dir.root, "ring.db-wal")
        val first = RingStore(db, { reads++; if (broken) error("a reading: 61") else Signals(events = reads) }) {}
        val second = RingStore(File(dir.root, "qring.db"), { Signals(events = 77) }) {}
        val log = EventLog(dir.root.resolve("log"))
        val source = HealthSource(dir.root, log) { if (other) second else first }
        suspend fun look() { source.refresh(Profile(), true) }
        repeat(3) { look() }
        assertEquals("nothing new", 1, reads)
        journal.writeText(""); look()
        assertEquals("an empty journal", 1, reads)
        journal.writeText("a sync in progress"); look()
        assertEquals("the journal has news", 2, reads)
        journal.delete(); db.writeText("ab"); look()
        assertEquals("the database changed", 3, reads); assertEquals(3, source.signals.events)
        broken = true; db.writeText("abc"); look(); look()
        assertEquals("a failure is tried again", 5, reads); assertEquals("and keeps what there was", 3, source.signals.events)
        other = true; look()
        assertEquals("one ring never shows the days of another", 0, source.signals.events)
        second.file.writeText("b"); look(); assertEquals(77, source.signals.events)
        other = false; broken = false; look(); assertEquals(6, source.signals.events)
        assertEquals("the log says so without the message", true, "READ failed: IllegalStateException" in log.text() && "61" !in log.text().substringAfter("READ"))
    }
}
