package com.gabrieli2806.gring.data

import java.io.File
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

/**
 * What GRing did with the ring and why it failed, to look into a problem afterwards. Two files of at most [limit] bytes
 * take turns. Whoever writes here leaves out health readings, keys, serial numbers and addresses: the person may share it.
 */
class EventLog(private val dir: File, private val limit: Long = 64 * 1024, private val clock: () -> OffsetDateTime = OffsetDateTime::now) {
    private val now = File(dir, "gring.log")
    private val old = File(dir, "gring.old.log")

    /** A full disk must not stop a sync, so a line that cannot be written is lost. */
    @Synchronized fun add(line: String) {
        runCatching {
            dir.mkdirs()
            if (now.length() >= limit) { old.delete(); now.renameTo(old) }
            now.appendText("${clock().truncatedTo(ChronoUnit.SECONDS)} $line\n")
        }
    }

    /** From the oldest line to the newest. */
    @Synchronized fun text(): String = listOf(old, now).filter { it.exists() }.joinToString("") { it.readText() }
}
