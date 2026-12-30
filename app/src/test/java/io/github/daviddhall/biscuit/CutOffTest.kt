package io.github.daviddhall.biscuit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the puck does when a code stops halfway, and that [PuckMessage.cleanUp] solves it. */
class CutOffTest {

    /** How a PUCK 2 collects the pieces of a message: it keeps them until the length named in the first ones is reached. */
    private class Puck(private val strict: Boolean = true) {
        var held = ByteArray(0)
        val played = mutableListOf<ByteArray>()
        private var command = 0
        private var secondByte = 0

        fun take(piece: ByteArray) {
            if (piece.size > 1) secondByte = at(piece, 1)
            if (held.isEmpty()) command = (at(piece, 0) shl 8) or secondByte
            if (held.size + piece.size >= 500) {
                held = ByteArray(0)
                return
            }
            held += piece
            if (held.size < 22 || command !in COMMANDS) return
            val count = at(held, 21) + if (held.size > 23) at(held, 23) else 0
            if (count == 0 || held.size < 40 + 2 * count) return
            // Any of these might leave the real puck stuck.
            if (strict) assertEquals("only 'transmit' ends by itself", 0x3300, command)
            if (strict) assertTrue("carrier", at(held, 20) + at(held, 22) in 20..200)
            if (strict) for (i in 0 until count) assertTrue("empty flash or gap", (at(held, 40 + 2 * i) shl 8 or at(held, 41 + 2 * i)) >= 26)
            played += held
            held = ByteArray(0)
        }

        private fun at(bytes: ByteArray, i: Int) = bytes[i].toInt() and 0xFF
    }

    private fun code(timings: Int) = PuckMessage.from(Signal(38, IntArray(timings) { 560 }))

    @Test
    fun withoutCleaningUpOneCutOffPressSpoilsTheRest() {
        val message = PuckMessage.from(TvCode.signal("NEC:4:2"))
        val puck = Puck(strict = false)
        PuckMessage.chunks(message).take(4).forEach(puck::take)
        repeat(50) { PuckMessage.chunks(message).forEach(puck::take) }
        assertTrue(puck.played.none { it.contentEquals(message) })
    }

    @Test
    fun cleaningUpWorksWhereverACodeWasCutOff() {
        val next = code(72)
        for (timings in 10..PuckMessage.MOST_TIMINGS) {
            val pieces = PuckMessage.chunks(code(timings))
            for (arrived in 0..pieces.size) {
                val puck = Puck()
                pieces.take(arrived).forEach(puck::take)
                PuckMessage.cleanUp.forEach(puck::take)
                assertEquals("$arrived pieces of $timings timings", 0, puck.held.size)
                PuckMessage.chunks(next).forEach(puck::take)
                assertTrue(puck.played.last().contentEquals(next))
            }
        }
    }

    @Test
    fun cleaningUpAlsoRemovesLeftoversOfAnySize() {
        for (size in 1..499) {
            val puck = Puck()
            PuckMessage.chunks(ByteArray(size) { 2 }).forEach(puck::take)
            PuckMessage.cleanUp.forEach(puck::take)
            assertEquals("$size bytes", 0, puck.held.size)
        }
    }

    private companion object {
        val COMMANDS = setOf(0x3300, 0xFF00, 0x2200, 0x4400, 0x5500, 0xAA00)
    }
}
