package app.harf.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class PowerKeysTest {
    private var now = 0L
    private val heard = mutableListOf<Boolean>()
    private val keys = PowerKeys { heard += it }

    private fun power(down: Boolean) = keys.take(1, 0x74, if (down) 1 else 0, now)
    private fun volumeDown(down: Boolean) = keys.take(1, 0x72, if (down) 1 else 0, now)

    @Test fun shortPressIsHeardOnBothEnds() {
        power(true); now += 120; power(false)
        assertEquals(listOf(true, false), heard)
    }

    @Test fun longPressIsNotAPress() {
        power(true); now += 900; power(false)
        assertEquals(listOf(true), heard)
    }

    @Test fun screenshotIsNotAPress() {
        power(true); now += 30; volumeDown(true); now += 80; power(false); volumeDown(false)
        volumeDown(true); now += 30; power(true); now += 80; power(false); volumeDown(false)
        assertEquals(listOf(true, true), heard)
        power(true); now += 100; power(false)
        assertEquals(listOf(true, true, true, false), heard)
    }

    @Test fun touchesAndKeyRepeatsAreIgnored() {
        keys.take(3, 0x74, 1, now)
        power(true); keys.take(1, 0x74, 2, now)
        assertEquals(listOf(true), heard)
    }

    @Test fun findsTheButtonDevicesOnly() {
        val listing = """
            |add device 1: /dev/input/event7
            |  name:     "sec_touchscreen"
            |  events:
            |    KEY (0001): 008f  00c7  0145  014a
            |    ABS (0003): 0000  : value 0, min 0, max 4095, fuzz 0, flat 0, resolution 0
            |                0074  : value 0, min 0, max 9, fuzz 0, flat 0, resolution 0
            |  input props:
            |    INPUT_PROP_DIRECT
            |add device 2: /dev/input/event1
            |  name:     "gpio_keys"
            |  events:
            |    KEY (0001): 0073
            |  input props:
            |    <none>
            |add device 3: /dev/input/event0
            |  name:     "qpnp_pon"
            |  events:
            |    KEY (0001): 0072  0074
            |  input props:
            |    <none>
        """.trimMargin()
        assertEquals(listOf("/dev/input/event1" to false, "/dev/input/event0" to true), devicesIn(listing))
    }
}
