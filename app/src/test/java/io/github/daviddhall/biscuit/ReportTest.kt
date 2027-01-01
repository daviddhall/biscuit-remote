package io.github.daviddhall.biscuit

import java.net.URLDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportTest {

    @Test
    fun fillsInWhatTheAppKnows() {
        val sets = listOf(mapOf("volup" to "NEC:1:2"), mapOf("volup" to "raw:38:" + "337 ".repeat(200)))
        val link = Report.link(Report.TV, "Bang & Olufsen", sets[1], sets, "samsung SM-X, Android 16", "1.1", "4.01")
        val answers = link.substringAfter('?').split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        assertEquals("TV", answers["entry.1202628525"])
        assertEquals("Bang & Olufsen", answers["entry.1613539365"])
        assertEquals("samsung SM-X, Android 16", answers["entry.189610833"])
        assertTrue(answers["entry.533917644"]!!.startsWith("Biscuit 1.1, puck firmware 4.01, code 2 of 2, volume up raw:38:337"))
        assertTrue("short enough for a link", link.length < 1000)
    }

    @Test
    fun worksWithoutFirmwareOrVolume() {
        val set = mapOf("power" to "NEC:1:2")
        assertTrue(Report.link(Report.BAR, "Sony", set, listOf(set), "x", "1.1", null).endsWith("Biscuit+1.1%2C+code+1+of+1"))
    }
}
