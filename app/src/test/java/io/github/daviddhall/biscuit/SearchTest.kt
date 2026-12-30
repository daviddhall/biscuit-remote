package io.github.daviddhall.biscuit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {

    private fun family(vararg codes: Pair<String, String>) = Family(mapOf(*codes), null)

    private val alike = listOf(
        family("volup" to "A", "menu" to "1"), family("volup" to "A", "menu" to "2"), family("volup" to "A", "menu" to "3"), family("volup" to "B"))

    /** The menu codes offered, or the volume code where there is no menu, in order. */
    private fun offered(search: Search) = buildList {
        do add(search.family.codes["menu"] ?: search.code) while (search.next())
    }

    @Test
    fun everySetIsItsOwnTry() {
        val search = Search(alike)
        assertEquals(4, search.total)
        assertEquals(listOf("1", "2", "3", "B"), offered(search))
    }

    @Test
    fun runsOutPolitely() {
        val search = Search(listOf(family("volup" to "A", "menu" to "1"), family("menu" to "2"), family("power" to "B")))
        assertEquals("nothing to press for the one with only a menu", 2, search.total)
        assertTrue(search.next())
        assertEquals("Power", search.check.press)
        assertFalse(search.next())
        assertEquals(2, search.number)
    }

    @Test
    fun lookingForBetterCodesStartsAfterTheOnesInUse() {
        assertEquals(listOf("2", "3", "B", "1"), offered(Search(alike, alike[0].codes)))
        assertEquals("and doesn't go back and forth between two", listOf("3", "B", "1", "2"), offered(Search(alike, alike[1].codes)))
        assertEquals(listOf("1", "2", "3", "B"), offered(Search(alike, alike[3].codes)))
    }

    @Test
    fun codesThatWereNeverTestedGoFirst() {
        assertEquals(listOf("1", "2", "3", "B"), offered(Search(alike, alike[0].codes, tested = false)))
        assertEquals(listOf("3", "B", "1", "2"), offered(Search(alike, alike[2].codes, tested = false)))
        assertEquals(listOf("1", "2", "3", "B"), offered(Search(alike, mapOf("volup" to "Z"), tested = false)))
    }

    @Test
    fun codesFromSomewhereElseStartAtTheTop() =
        assertEquals(listOf("1", "2", "3", "B"), offered(Search(alike, mapOf("volup" to "Z"))))

    @Test
    fun theOnlySetIsOfferedAgain() = assertEquals(listOf("1"), offered(Search(alike.take(1), alike[0].codes)))
}
