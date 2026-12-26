package app.harf.launcher

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LettersTest {
    private val rows = letterRows(listOf('#', 'C', 'ش', 'ا', 'A', 'س', 'ا'))
    /** «س» و«ش» أعرض من الألف. */
    private fun places(width: Float) = LetterPlaces(rows, listOf(listOf(4f, 20f, 20f), listOf(12f, 12f, 12f)), width, tall = 34f, least = 4f, widest = 26f)

    @Test fun arabicFirstThenLatinThenTheRest() {
        assertEquals(listOf(listOf('ا', 'س', 'ش'), listOf('A', 'C', '#')), rows)
        assertEquals(listOf(listOf('B')), letterRows(listOf('B')))
    }

    @Test fun arabicRunsFromTheRight() {
        val at = places(300f)
        assertTrue(at.center(0, 0).x > at.center(0, 2).x)
        assertTrue(at.center(1, 0).x < at.center(1, 2).x)
        // في وسط العرض.
        assertEquals(150f, (at.center(1, 0).x + at.center(1, 2).x) / 2, .01f)
    }

    @Test fun wideLettersDoNotTouch() {
        val at = places(300f)
        val alif = at.center(0, 0).x - 2 - (at.center(0, 1).x + 10)
        val seen = at.center(0, 1).x - 10 - (at.center(0, 2).x + 10)
        assertEquals(alif, seen, .01f)
        assertEquals(1f, at.shrink)
        val narrow = places(40f)
        assertTrue(narrow.shrink < 1f)
        assertEquals(4f, narrow.center(0, 1).x - narrow.center(0, 2).x - 20 * narrow.shrink, .01f)
    }

    @Test fun fingerFindsTheNearestEvenOutside() {
        val at = places(300f)
        for (row in 0..1) for (i in 0..2) assertEquals(row to i, at.at(at.center(row, i)))
        assertEquals(0 to 0, at.at(Offset(900f, -50f)))
        assertEquals(1 to 0, at.at(Offset(-5f, 500f)))
    }
}
