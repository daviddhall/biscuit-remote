package io.github.daviddhall.biscuit

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PuckMessageTest {

    @Test
    fun laysOutTheMessageThePuckExpects() {
        val message = PuckMessage.from(Signal(38, intArrayOf(9000, 4500, 60_000)))
        assertEquals(46, message.size)
        assertArrayEquals(byteArrayOf(0x33, 0, 0x33, 1), message.copyOf(4))
        assertArrayEquals(byteArrayOf(38, 3, 0, 0), message.copyOfRange(20, 24))
        assertArrayEquals(byteArrayOf(0x23, 0x28, 0x11, 0x94.toByte(), 0xEA.toByte(), 0x60), message.copyOfRange(40, 46))
        assertEquals(73L, PuckMessage.millis(message))
    }

    @Test
    fun bigNumbersAreSpreadOverTwoBytes() {
        val message = PuckMessage.from(Signal(455, IntArray(300) { 500 }))
        fun at(i: Int) = message[i].toInt() and 0xFF
        assertEquals(455, at(20) + at(22))
        assertEquals(300, at(21) + at(23))
    }

    @Test
    fun chunksRebuildTheMessageAndFitThePuck() {
        for (size in listOf(1, 19, 20, 21, 184, 500)) {
            val message = ByteArray(size) { it.toByte() }
            val chunks = PuckMessage.chunks(message)
            assertEquals(true, chunks.all { it.size in 1..20 })
            assertArrayEquals(message, chunks.fold(ByteArray(0)) { all, part -> all + part })
        }
    }
}
