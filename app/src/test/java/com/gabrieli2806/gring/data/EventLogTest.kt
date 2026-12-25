package com.gabrieli2806.gring.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.OffsetDateTime

class EventLogTest {
    @get:Rule val dir = TemporaryFolder()
    private val at = OffsetDateTime.parse("2026-12-23T10:00:00.5-06:00")

    @Test fun itStaysAfterClosingAndGoesFromOldToNew() {
        val folder = dir.root.resolve("log")
        assertEquals("", EventLog(folder).text())
        EventLog(folder, clock = { at }).add("SYNC started")
        EventLog(folder, clock = { at }).add("SYNC done")
        assertEquals("2026-12-23T10:00-06:00 SYNC started\n2026-12-23T10:00-06:00 SYNC done\n", EventLog(folder).text())
    }

    @Test fun itNeverGrowsPastTwoFiles() {
        val log = EventLog(dir.root, limit = 1000, clock = { at })
        for (i in 1..500) log.add("line $i")
        assertTrue(dir.root.listFiles()!!.sumOf { it.length() } < 2200)
        val lines = log.text().trim().lines()
        assertTrue(lines.last().endsWith("line 500"))
        assertEquals("nothing missing in between", lines.size, 501 - lines.first().substringAfterLast(' ').toInt())
    }
}
