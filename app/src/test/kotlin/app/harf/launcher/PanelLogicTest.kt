package app.harf.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelLogicTest {
    @Test fun brightnessComesBackToWhereTheFingerLeftIt() {
        for (raw in 1..255) assertEquals(raw, brightnessRaw(brightnessPart(raw)))
        assertEquals(1, brightnessRaw(0f)) // لا تسودّ الشاشة.
        assertEquals(255, brightnessRaw(1.4f))
        assertTrue(brightnessPart(56) in .49f..0.52f)
    }

    @Test fun movedToggleKeepsTheOthersInOrder() {
        val all = listOf(Toggle.Wifi, Toggle.Data, Toggle.Bluetooth, Toggle.Airplane)
        assertEquals(listOf(Toggle.Airplane, Toggle.Wifi, Toggle.Data, Toggle.Bluetooth), Toggle.move(all, Toggle.Airplane, 0))
        assertEquals(listOf(Toggle.Data, Toggle.Bluetooth, Toggle.Wifi, Toggle.Airplane), Toggle.move(all, Toggle.Wifi, 2))
        assertEquals(listOf(Toggle.Data, Toggle.Bluetooth, Toggle.Airplane, Toggle.Wifi), Toggle.move(all, Toggle.Wifi, 9))
        assertEquals(all, Toggle.move(all, Toggle.Data, 1))
    }

    @Test fun runningClock() {
        assertEquals("0:05", clockText(5_999))
        assertEquals("1:23", clockText(83_000))
        assertEquals("1:01:01", clockText(3_661_000))
    }
}
