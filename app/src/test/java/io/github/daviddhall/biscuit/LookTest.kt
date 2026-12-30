package io.github.daviddhall.biscuit

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class LookTest {

    private fun brightness(color: Int): Double = listOf(16 to 0.2126, 8 to 0.7152, 0 to 0.0722).sumOf { (shift, weight) ->
        val c = (color shr shift and 0xFF) / 255.0
        weight * if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun contrast(a: Int, b: Int) = listOf(brightness(a), brightness(b)).sorted().let { (dark, light) -> (light + 0.05) / (dark + 0.05) }

    @Test
    fun wordsAreReadableInEveryLook() {
        for (look in Look.ALL) {
            for (back in listOf(look.sky, look.ground, look.key, look.keyLit)) for (front in listOf(look.text, look.dim, look.hot))
                assertTrue("${look.id}: ${contrast(front, back)}", contrast(front, back) >= 4.5)
            assertTrue(look.id, contrast(look.onAccent, look.accent) >= 4.5)
        }
    }
}
