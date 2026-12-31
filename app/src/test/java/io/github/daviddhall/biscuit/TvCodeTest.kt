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

    /** Power as recorded from a real AH59-02692P soundbar remote, start of the first of two rounds. */
    @Test
    fun samsungSoundbarCodesLookLikeTheRemoteAndGoOutTwice() {
        val recorded = "4567 4454 549 481 522 481 523 480 498 506 498 1509 499 1509 523 480 499 505 523 1484 523 1484 523 1485 521 1487 520 484 519 485 519 485 519 471 519 4488 " +
            "518 485 519 485 518 485 519 485 518 485 519 485 519 485 519 485 519 1489 519 1489 518 1489 518 485 519 1489 518 1490 518 1490 517 1490 518 486 518 486 518 486 518 1490 518"
        val signal = TvCode.signal("Samsung36:F30:8F700").timings
        val first = recorded.split(' ').map(String::toInt)
        assertEquals(2 * (first.size + 1), signal.size)
        first.forEachIndexed { i, real -> assertEquals("timing $i", real.toDouble(), signal[i].toDouble(), 80.0) }
        assertArrayEquals(signal.copyOfRange(0, 78), signal.copyOfRange(78, 156))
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
