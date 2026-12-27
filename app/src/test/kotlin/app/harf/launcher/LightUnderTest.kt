package app.harf.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class LightUnderTest {
    @Test
    fun middleLightKeepsTheColourItHad() {
        assertEquals(true, isLight(.5f, was = true))
        assertEquals(false, isLight(.5f, was = false))
        assertEquals(true, isLight(.52f, was = null))
        assertEquals(false, isLight(.48f, was = null))
    }

    @Test
    fun clearLightOrDarkChangesIt() {
        assertEquals(true, isLight(.6f, was = false))
        assertEquals(false, isLight(.4f, was = true))
    }
}
