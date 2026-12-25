package app.harf.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UndoTest {
    @Test
    fun noticeOnlyWhenShizukuStoppedUnderTheReplacement() {
        assertTrue(stopNotice(armed = true, takesOver = true, blocks = true, link = Link.Stopped, busy = false))
        assertFalse(stopNotice(armed = false, takesOver = true, blocks = true, link = Link.Stopped, busy = false))
        assertFalse(stopNotice(armed = true, takesOver = false, blocks = true, link = Link.Stopped, busy = false))
        assertFalse(stopNotice(armed = true, takesOver = true, blocks = false, link = Link.Stopped, busy = false))
        assertFalse(stopNotice(armed = true, takesOver = true, blocks = true, link = Link.Stopped, busy = true))
        for (link in Link.entries - Link.Stopped) assertFalse(stopNotice(true, true, true, link, false))
    }

    @Test
    fun noticeWaitsForShizukuToStartAfterBoot() {
        assertEquals(80_000L, noticeWait(10_000))
        assertEquals(5_000L, noticeWait(3_600_000))
    }

    @Test
    fun reportSaysOnlyWhatDidNotComeBack() {
        assertTrue(notRestored(false, true, 0, Restored.Back, Restored.Back).isEmpty())
        // بلا Shizuku لا منع، فلا يُشكى من أنه لم يُقرأ.
        assertTrue(notRestored(false, false, null, Restored.Untouched, Restored.Untouched).isEmpty())
        assertEquals(1, notRestored(false, true, null, Restored.Back, Restored.Back).size)
        assertEquals(1, notRestored(false, true, SYSTEM_SHADE, Restored.Back, Restored.Back).size)
        assertEquals(3, notRestored(true, false, null, Restored.Still, Restored.Still).size)
        assertEquals(1, notRestored(false, false, null, Restored.Back, Restored.Unknown).size)
        assertEquals(1, notRestored(false, true, 0, Restored.Back, Restored.Back, generations = false).size)
    }

    @Test
    fun powerButtonNeverComesBackDead() {
        assertNull(powerBack("0"))
        assertNull(powerBack(null))
        assertEquals("1", powerBack("1"))
    }
}
