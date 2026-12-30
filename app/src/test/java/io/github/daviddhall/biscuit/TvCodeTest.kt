package io.github.daviddhall.biscuit

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TvCodeTest {

    /** Reads flash-then-gap signals back: a long gap is a 1. */
    private fun gaps(signal: Signal, from: Int, count: Int, limit: Int) =
        (0 until count).joinToString("") { if (signal.timings[from + 1 + 2 * it] > limit) "1" else "0" }

    @Test
    fun necSendsAddressAndCommandEachWithItsOpposite() {
        val signal = TvCode.signal("NEC:4:2")   // volume up on LG, Vizio and Hisense
        assertEquals("00100000" + "11011111" + "01000000" + "10111111", gaps(signal, 2, 32, 1000))
        assertEquals(72, signal.timings.size)
        assertArrayEquals(intArrayOf(9000, 2250, 560), signal.timings.copyOfRange(68, 71))
    }

    @Test
    fun theTwoWaysToWriteAnNecCodeAgree() =
        assertArrayEquals(TvCode.signal("NEC:4:2").timings, TvCode.signal("NECext:FB04:FD02").timings)

    @Test
    fun sonySendsCommandThenAddressThreeTimes() {
        val signal = TvCode.signal("SIRC:1:12")   // volume up: command 18, device 1
        val bits = (0 until 12).joinToString("") { if (signal.timings[2 + 2 * it] > 900) "1" else "0" }
        assertEquals("0100100" + "10000", bits)
        assertEquals(3 * 26, signal.timings.size)
    }

    @Test
    fun rc5FlipsOnlyTheToggleBetweenPresses() {
        val a = TvCode.signal("RC5:0:10", false).timings
        val b = TvCode.signal("RC5:0:10", true).timings
        assertNotEquals(a.toList(), b.toList())
        // 1, 1, 0 | 00000 | 010000: flash and gap lengths in half bits.
        assertEquals(listOf(1, 1, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 2, 2, 1, 1, 1, 1, 1, 1), a.dropLast(1).map { it / 889 })
    }

    /** Set PUCK_DUMP to a file to write every library code's timings, for comparing with another source. */
    @Test
    fun everyCodeInTheAppFitsThePuck() {
        val text = listOf("tv", "audio").joinToString { File("src/main/assets/$it-codes.json").readText() }
        val codes = Regex("\"((?:raw|[A-Z][A-Za-z0-9]+):[^\"]+:[^\"]+)\"").findAll(text).map { it.groupValues[1] }.toSet()
        assertTrue("only ${codes.size}", codes.size > 1000)
        val dump = System.getenv("PUCK_DUMP")?.let { File(it).printWriter() }
        for (code in codes) {
            val signal = TvCode.signal(code, true)
            assertTrue("$code: ${signal.timings.size}", signal.timings.size in 10..PuckMessage.MOST_TIMINGS)
            assertTrue(code, signal.khz in 30..60)
            assertFalse(code, signal.timings.any { it <= 0 || it > 0xFFFF })
            dump?.println("$code\t${signal.khz}\t${signal.timings.joinToString(" ")}")
        }
        dump?.close()
    }
}
