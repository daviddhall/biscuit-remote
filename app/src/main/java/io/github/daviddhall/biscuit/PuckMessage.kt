package io.github.daviddhall.biscuit

import kotlin.math.min

/** Infrared timings: the carrier frequency, then flash, gap, flash, gap... in microseconds. */
class Signal(val khz: Int, val timings: IntArray)

/** Packs a [Signal] into the bytes a PUCK 2 expects (message format 2.0). [from] shows the layout. */
object PuckMessage {
    /** The PUCK ignores any single write longer than this. */
    const val CHUNK = 20

    /** The PUCK 2's buffer; it drops longer messages. Our own board should take more. */
    const val PUCK2_MAX_BYTES = 500

    private const val HEADER = 40

    /** The most timings that fit the PUCK 2. */
    const val MOST_TIMINGS = (PUCK2_MAX_BYTES - HEADER) / 2

    fun from(signal: Signal): ByteArray {
        val count = signal.timings.size
        require(count in 1..510) { "$count timings don't fit a message" }
        val out = ByteArray(HEADER + 2 * count)
        out[0] = 0x33                              // transmit
        out[2] = 0x33
        out[3] = 0x01                              // once
        split(signal.khz).let { (a, b) -> out[20] = a; out[22] = b }
        split(count).let { (a, b) -> out[21] = a; out[23] = b }
        signal.timings.forEachIndexed { i, micros ->
            val value = micros.coerceIn(1, 0xFFFF)
            out[HEADER + 2 * i] = (value shr 8).toByte()
            out[HEADER + 2 * i + 1] = value.toByte()
        }
        return out
    }

    /** The format spreads numbers over two bytes that the puck adds up. */
    private fun split(value: Int): Pair<Byte, Byte> = min(value, 255).let { it.toByte() to (value - it).toByte() }

    /** How long the puck's light takes to send this message, for spacing repeats so they don't pile up in the puck. */
    fun millis(message: ByteArray): Long =
        (HEADER until message.size - 1 step 2).sumOf {
            ((message[it].toLong() and 0xFF) shl 8) or (message[it + 1].toLong() and 0xFF)
        } / 1000

    /**
     * Empties a puck that may hold part of a message, whatever part that is. The PUCK 2 never forgets such a part, not even
     * when it connects again: it glues the next press onto it, and every press after that goes wrong until the battery comes out.
     *
     * There is no command for this. These are the start of a tiny message, sent whole and cut short in an order that was
     * searched for with a model of how the puck collects pieces (CutOffTest has the model). The light may blip a few times;
     * a TV can't read anything in that. A code the TV could already make out (many send
     * themselves twice, so half can be enough) may still go out. So this waits for the next press, and the old one isn't sent again.
     */
    val cleanUp: List<ByteArray> = run {
        val piece = byteArrayOf(0x33, 0x00, 0x20, 0x01) + ByteArray(16) { if (it % 2 == 0) 0x14 else 0x01 }
        (List(25) { CHUNK } + listOf(14, 6, 20, 18, 20, 4, 20)).map { piece.copyOf(it) }
    }

    fun chunks(message: ByteArray): List<ByteArray> =
        (message.indices step CHUNK).map { message.copyOfRange(it, min(it + CHUNK, message.size)) }
}
