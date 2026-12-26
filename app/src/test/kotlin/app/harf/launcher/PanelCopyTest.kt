package app.harf.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelCopyTest {
    private val panel = PanelCopy()

    @Test
    fun `leaving keeps the same copy until home rests again`() {
        panel.rested()
        panel.left(shown = false)
        assertTrue(panel.ready)
        assertEquals(0, panel.copy)
        panel.rested()
        assertEquals(1, panel.copy)
        panel.rested()
        assertEquals(1, panel.copy)
    }

    @Test
    fun `panel pulled before the renewal is a new one`() {
        panel.rested()
        panel.left(shown = false)
        panel.busy(shown = true)
        assertFalse(panel.ready)
        assertEquals(1, panel.copy)
    }

    @Test
    fun `panel left open survives being shut behind an app`() {
        panel.busy(shown = true)
        panel.left(shown = true)
        assertTrue(panel.ready)
        assertEquals(0, panel.copy)
        panel.rested()
        assertEquals(1, panel.copy)
    }

    @Test
    fun `drawer drops the panel and the next one is not renewed twice`() {
        panel.rested()
        panel.busy(shown = false)
        assertFalse(panel.ready)
        panel.left(shown = false)
        panel.rested()
        assertEquals(0, panel.copy)
    }
}
