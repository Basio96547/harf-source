package app.harf.launcher

import android.telephony.TelephonyDisplayInfo as Shown
import android.telephony.TelephonyManager as Phone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GenerationTest {
    private fun bit(type: Int) = 1L shl type - 1
    private val second = bit(Phone.NETWORK_TYPE_GPRS) or bit(Phone.NETWORK_TYPE_EDGE) or bit(Phone.NETWORK_TYPE_GSM)
    private val third = bit(Phone.NETWORK_TYPE_UMTS) or bit(Phone.NETWORK_TYPE_HSDPA) or bit(Phone.NETWORK_TYPE_HSUPA) or bit(Phone.NETWORK_TYPE_HSPA) or bit(Phone.NETWORK_TYPE_HSPAP)
    private val fourth = bit(Phone.NETWORK_TYPE_LTE)
    private val fifth = bit(Phone.NETWORK_TYPE_NR)

    @Test
    fun everyGenerationHasItsMark() {
        fun mark(type: Int, shown: Int = Shown.OVERRIDE_NETWORK_TYPE_NONE) = generationOf(type, shown)?.label
        assertEquals("2G", mark(Phone.NETWORK_TYPE_GPRS))
        assertEquals("2G+", mark(Phone.NETWORK_TYPE_EDGE))
        assertEquals("3G", mark(Phone.NETWORK_TYPE_UMTS))
        assertEquals("3G+", mark(Phone.NETWORK_TYPE_HSPAP))
        assertEquals("4G", mark(Phone.NETWORK_TYPE_LTE))
        assertEquals("4G+", mark(Phone.NETWORK_TYPE_LTE, Shown.OVERRIDE_NETWORK_TYPE_LTE_CA))
        assertEquals("5G", mark(Phone.NETWORK_TYPE_LTE, Shown.OVERRIDE_NETWORK_TYPE_NR_NSA))
        assertEquals("5G", mark(Phone.NETWORK_TYPE_NR))
        assertNull(mark(Phone.NETWORK_TYPE_UNKNOWN))
        assertNull(mark(Phone.NETWORK_TYPE_IWLAN))
    }

    @Test
    fun onlyThirdIsPutAsideAndOnlyWhenCallsStillArrive() {
        assertEquals(second or fourth or fifth, withoutThird(second or third or fourth or fifth))
        // اخترتَ 3G وحدها، أو 4G وحدها: اختيارك.
        assertNull(withoutThird(second or third))
        assertNull(withoutThird(fourth or fifth))
        // بلا 2G لا يرن الجوال أثناء البحث.
        assertNull(withoutThird(third or fourth))
    }

    @Test
    fun uselessSeekingGrowsRarer() {
        assertEquals(listOf(1L, 2L, 4L, 8L, 16L, 30L, 30L), (0..6).map { seekWait(it) / 60_000 })
        assertEquals(30L, seekWait(500) / 60_000)
    }
}
