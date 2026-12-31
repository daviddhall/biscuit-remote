package io.github.daviddhall.biscuit

/**
 * Turns a code from the library into infrared timings. A code is `PROTOCOL:address:command` in hex, or
 * `raw:kHz:flash gap flash ...` for a recording. The protocols are the public ones TV makers share.
 *
 * Every signal ends with its silence, so two codes sent back to back stay apart.
 */
object TvCode {

    /**
     * [toggle] matters only to RC5 and RC6 TVs (Philips and friends): it must flip with every new press and stay the
     * same while a key is held. Without that, pressing 1 twice looks like one long press.
     */
    fun signal(code: String, toggle: Boolean = false): Signal {
        val (kind, first, second) = code.split(':', limit = 3)
        if (kind == "raw") return raw(first.toInt(), second)
        val address = first.toLong(16)
        val command = second.toLong(16)
        return when (kind) {
            "NEC" -> nec(bits(address, 8) + inverse(address, 8) + bits(command, 8) + inverse(command, 8))
            "NECext" -> nec(bits(address, 16) + bits(command, 16))
            "NEC42" -> nec(bits(address, 13) + inverse(address, 13) + bits(command, 8) + inverse(command, 8))
            "Samsung32" -> pulses(38, 4500, 4500, 550, 550, 1650,
                bits(address, 8) + bits(address, 8) + bits(command, 8) + inverse(command, 8), frames = 2, every = 108_000)
            "Samsung36" -> samsung36(bits(address, 16), bits(command, 20))
            "Pioneer" -> pulses(40, 8500, 4225, 500, 500, 1500,
                bits(address, 8) + inverse(address, 8) + bits(command, 8) + inverse(command, 8), frames = 2, every = 90_000)
            "RCA" -> pulses(56, 4000, 4000, 500, 1000, 2000,
                bits(address, 4) + bits(command, 8) + inverse(address, 4) + inverse(command, 8), frames = 1, every = 64_000)
            "Kaseikyo" -> pulses(37, 3456, 1728, 432, 432, 1296, kaseikyo(address, command), frames = 1, every = 130_000)
            "SIRC" -> sony(bits(command, 7) + bits(address, 5))
            "SIRC15" -> sony(bits(command, 7) + bits(address, 8))
            "SIRC20" -> sony(bits(command, 7) + bits(address, 13))
            "RC5", "RC5X" -> rc5(address, command, toggle)
            "RC6" -> rc6(address, command, toggle)
            else -> throw IllegalArgumentException("Unknown kind of code: $kind")
        }
    }

    /** Lowest bit first. */
    private fun bits(value: Long, count: Int) = List(count) { value shr it and 1 == 1L }

    private fun inverse(value: Long, count: Int) = bits(value.inv(), count)

    /** Highest bit first. */
    private fun highFirst(value: Long, count: Int) = bits(value, count).reversed()

    private fun nec(bits: List<Boolean>): Signal {
        val frame = pulses(38, 9000, 4500, 560, 560, 1690, bits, frames = 1, every = 108_000)
        // One "still pressed" frame, as a real remote's shortest press sends.
        return Signal(38, frame.timings + intArrayOf(9000, 2250, 560, 65_000))
    }

    /** The common shape: a long start, then a flash per bit with a short or long gap after it. */
    private fun pulses(
        khz: Int, startFlash: Int, startGap: Int, flash: Int, zero: Int, one: Int, bits: List<Boolean>, frames: Int, every: Int,
    ): Signal {
        val frame = mutableListOf(startFlash, startGap)
        for (bit in bits) {
            frame += flash
            frame += if (bit) one else zero
        }
        frame += flash
        return repeated(khz, frame, frames, every)
    }

    /** Samsung soundbars: two parts with a long gap between them. Twice, as their remotes do for a short press. */
    private fun samsung36(first: List<Boolean>, second: List<Boolean>): Signal {
        val frame = mutableListOf<Int>()
        for (part in listOf(first, second)) {
            frame += listOf(if (part === first) 4500 else 500, 4500)
            for (bit in part) frame += listOf(500, if (bit) 1500 else 500)
        }
        frame += 500
        return repeated(38, frame, frames = 2, every = frame.sum() + 55_000)
    }

    /** [frame] ends on a flash; the silence after it fills up to [every]. */
    private fun repeated(khz: Int, frame: List<Int>, frames: Int, every: Int): Signal {
        val whole = frame + (every - frame.sum()).coerceIn(10_000, 0xFFFF)
        return Signal(khz, List(frames) { whole }.flatten().toIntArray())
    }

    /** Sony: the flash carries the bit. TVs want to see the code three times. */
    private fun sony(bits: List<Boolean>): Signal {
        val frame = mutableListOf(2400)
        for (bit in bits) {
            frame += 600
            frame += if (bit) 1200 else 600
        }
        return repeated(40, frame, frames = 3, every = 45_000)
    }

    /** Panasonic and others: maker, a check on it, two device numbers, the command, and a check on all that. */
    private fun kaseikyo(address: Long, command: Long): List<Boolean> {
        val maker = address shr 8 and 0xFFFF
        val makerCheck = (maker xor (maker shr 4) xor (maker shr 8) xor (maker shr 12)) and 0xF
        val a = makerCheck or ((address shr 4 and 0xF) shl 4)
        val b = (address and 0xF) or ((command and 0xF) shl 4)
        val c = (command shr 4 and 0x3F) or ((address shr 24 and 0x3) shl 6)
        return bits(maker, 16) + bits(a, 8) + bits(b, 8) + bits(c, 8) + bits(a xor b xor c, 8)
    }

    /** Philips RC5: every bit is a half flash and a half gap; the order says which bit it is. */
    private fun rc5(address: Long, command: Long, toggle: Boolean): Signal {
        // The second start bit doubles as an upside-down seventh command bit (RC5X).
        val bits = listOf(true, command and 0x40 == 0L, toggle) + highFirst(address, 5) + highFirst(command, 6)
        val halves = bits.flatMap { bit -> List(2) { half -> (half == 1) == bit } }
        return lightAndDark(36, 889, halves, 114_000)
    }

    /** Philips RC6, mode 0. The bits are the other way round from RC5, and the toggle bit is twice as long. */
    private fun rc6(address: Long, command: Long, toggle: Boolean): Signal {
        val halves = mutableListOf<Boolean>()
        repeat(6) { halves += true }
        repeat(2) { halves += false }
        fun bit(value: Boolean, length: Int = 1) {
            repeat(length) { halves += value }
            repeat(length) { halves += !value }
        }
        bit(true)
        repeat(3) { bit(false) }
        bit(toggle, 2)
        (highFirst(address, 8) + highFirst(command, 8)).forEach { bit(it) }
        return lightAndDark(36, 444, halves, 107_000)
    }

    /** Joins equal neighbours of [unit] microseconds into flashes and gaps, starting at the first flash. */
    private fun lightAndDark(khz: Int, unit: Int, halves: List<Boolean>, every: Int): Signal {
        val lit = halves.dropWhile { !it }.dropLastWhile { !it }
        val runs = mutableListOf(0)
        lit.forEachIndexed { i, on ->
            if (i > 0 && on != lit[i - 1]) runs += 0
            runs[runs.lastIndex] += unit
        }
        return repeated(khz, runs, 1, every)
    }

    private fun raw(khz: Int, text: String): Signal {
        val timings = text.split(' ').map(String::toInt).toIntArray()
        return Signal(khz, if (timings.size % 2 == 0) timings else timings + 40_000)
    }
}
