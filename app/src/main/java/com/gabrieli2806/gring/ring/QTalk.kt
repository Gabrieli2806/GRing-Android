package com.gabrieli2806.gring.ring

import com.gabrieli2806.gring.shared.QRing
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

/** A conversation with a QRing: one question at a time over [send], whose second value is whether it is a long block. */
internal class QTalk(val hasBlocks: () -> Boolean, private val send: suspend (ByteArray, Boolean) -> Boolean) {
    private val frames = Channel<ByteArray>(Channel.UNLIMITED)
    private val blocks = Channel<Pair<Int, ByteArray>>(Channel.UNLIMITED)
    private val pieces = QRing.Blocks()
    /** Somebody asked to end. What is being listened to ends, and the last words can still be said. */
    @Volatile var halted = false; private set

    fun onFrame(f: ByteArray) { if (QRing.ok(f)) frames.trySend(f) }
    fun onBlock(piece: ByteArray) { pieces.add(piece).forEach { blocks.trySend(it) } }
    fun halt() { halted = true; frames.trySend(NOTHING); blocks.trySend(0 to NOTHING) }
    fun lost() { val e = RingFailure(RingProblem.LOST); frames.close(e); blocks.close(e) }

    suspend fun say(f: ByteArray) { if (!send(f, false)) throw RingFailure(RingProblem.LOST) }

    /** The next frame that is [wanted], or null when [ms] pass or somebody asked to end. */
    suspend fun hear(ms: Long, wanted: (ByteArray) -> Boolean): ByteArray? = if (halted) null else withTimeoutOrNull(ms) {
        while (true) { val f = frames.receive(); if (f.isEmpty()) { if (halted) return@withTimeoutOrNull null } else if (wanted(f)) return@withTimeoutOrNull f }
        @Suppress("UNREACHABLE_CODE") null
    }

    /** The answer to [f], or null when the ring does not know it or keeps quiet. */
    suspend fun ask(f: ByteArray, ms: Long = 5_000): ByteArray? {
        // An answer that came too late is not the answer to this.
        while (frames.tryReceive().isSuccess) Unit
        say(f)
        return hear(ms) { QRing.op(it) == QRing.op(f) }?.takeUnless { QRing.refused(it) }
    }

    /** An answer in many frames, until [add] says that it is whole. False when the ring does not know it or stopped half way. */
    suspend fun askMany(f: ByteArray, add: (ByteArray) -> Boolean): Boolean {
        var one = ask(f) ?: return false
        while (!add(one)) one = hear(5_000) { QRing.op(it) == QRing.op(f) } ?: return false
        return true
    }

    /** Asks for a long block and gives each one that comes to [take], until it returns true or [ms] pass without another. */
    suspend fun askBlocks(f: ByteArray, ms: Long, take: (Int, ByteArray) -> Boolean) {
        while (blocks.tryReceive().isSuccess) Unit
        if (!send(f, true)) throw RingFailure(RingProblem.LOST)
        while (true) { val (action, body) = withTimeoutOrNull(ms) { blocks.receive() } ?: return; if (halted || take(action, body)) return }
    }

    private companion object { val NOTHING = ByteArray(0) }
}
