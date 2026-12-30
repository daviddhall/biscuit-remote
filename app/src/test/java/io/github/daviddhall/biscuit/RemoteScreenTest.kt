package io.github.daviddhall.biscuit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteScreenTest {

    /** An early version cut off volume down here: a phone with a larger display size leaves about 617 dp for the app. */
    @Test
    fun allKeysFitWithALargerDisplaySize() {
        val space = 617f - RemoteScreen.HEADER
        val scale = RemoteScreen.fitScale(320f, space, true)
        assertTrue(RemoteScreen.keysHeight(true) * scale <= space + 0.01f)
        assertTrue("keys got small: $scale", scale > 0.92f)
    }

    @Test
    fun keysGrowAndShrinkWithinLimits() {
        assertEquals(1.25f, RemoteScreen.fitScale(800f, 1200f, true), 0f)
        assertEquals(0.75f, RemoteScreen.fitScale(690f, 250f, true), 0f)
    }
}
