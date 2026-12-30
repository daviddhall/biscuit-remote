package io.github.daviddhall.biscuit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BarTest {

    private val tv = Tv(1, "Den", "LG", mapOf("volup" to "T1", "voldown" to "T2", "mute" to "T3", "power" to "T4", "ok" to "T5"))
    private val withBar = tv.copy(bar = Bar("Samsung", mapOf("volup" to "B1", "voldown" to "B2", "power" to "B4"), true))

    @Test
    fun withoutASoundbarEverythingGoesToTheTv() {
        assertEquals(listOf("T1", "T2", "T3", "T4", "T5"), listOf("volup", "voldown", "mute", "power", "ok").map(tv::code))
        assertNull(tv.code("bar.power"))
        assertFalse(tv.isBar("volup"))
    }

    @Test
    fun theSoundbarTakesOnlyTheSound() {
        assertEquals(listOf("B1", "B2", "T4", "T5"), listOf("volup", "voldown", "power", "ok").map(withBar::code))
        assertEquals("B4", withBar.code("bar.power"))
    }

    @Test
    fun aSoundbarWithoutMuteDoesNotMuteTheTvInstead() {
        assertNull(withBar.code("mute"))
        assertTrue(withBar.isBar("mute"))
        assertNull(withBar.code("bar.input"))
    }
}
