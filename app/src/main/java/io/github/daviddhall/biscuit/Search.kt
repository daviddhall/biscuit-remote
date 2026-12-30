package io.github.daviddhall.biscuit

/**
 * Walks through a list of code sets, one answer at a time, until one is confirmed. Every set gets its own try.
 * [inUse] are the codes the TV (or its soundbar, for [bar]) has now. If they were never [tested], they go first, otherwise last.
 */
class Search(families: List<Family>, inUse: Map<String, String>? = null, tested: Boolean = true, bar: Boolean = false) {

    /** A button to press during setup, and what to ask after it. */
    class Check(val button: String, val press: String, val question: String)

    private val checks = if (bar) BAR_CHECKS else CHECKS
    private val families = startAt(inUse, tested, families.filter { family -> checks.any { it.button in family.codes } })
    private var index = 0

    val number get() = index + 1
    val total get() = families.size
    val family get() = families[index]
    val check get() = checks.first { it.button in family.codes }
    val code get() = family.codes.getValue(check.button)

    /** Moves on to the next set. Returns false when there are none left. */
    fun next(): Boolean {
        if (index == families.lastIndex) return false
        index++
        return true
    }

    private companion object {
        val CHECKS = listOf(
            Check("volup", "Volume up", "Did the volume change?"),
            Check("mute", "Mute", "Did the TV go silent?"),
            Check("power", "Power", "Did the TV turn off?"),
            Check("ok", "OK", "Did the TV react?"),
        )

        /** Every soundbar in the library has volume codes. */
        val BAR_CHECKS = listOf(Check("volup", "Volume up", "Did the sound get louder?"))

        /**
         * Someone looking for better codes starts after the set they have, which comes last. Starting at the top would offer the
         * same set again, because its volume works.
         */
        fun startAt(inUse: Map<String, String>?, tested: Boolean, families: List<Family>): List<Family> {
            val at = families.indexOfFirst { it.codes == inUse }
            val first = if (tested || at < 0) at + 1 else at
            return families.drop(first) + families.take(first)
        }
    }
}
