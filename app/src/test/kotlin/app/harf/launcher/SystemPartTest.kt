package app.harf.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemPartTest {
    @Test
    fun closedCardComesBackOnlyWhenOpenedAgain() {
        val closed = emptySet<String>().closedNow(listOf("a.b"), 1_000)
        assertTrue(closed.hides("a.b", 900))
        assertFalse(closed.hides("a.b", 1_100))
        assertFalse(closed.hides("a.bc", 900))
        // إغلاق ثانٍ يحل محل الأول، والقديم يُنسى.
        val later = closed.closedNow(listOf("a.b"), 2_000)
        assertEquals(setOf("a.b|2000"), later)
        assertEquals(setOf("c|900000000"), later.closedNow(listOf("c"), 900_000_000))
    }

    @Test
    fun neighboursFillThePlaceOfTheClosedCard() {
        // 0 أقدم الصفحات. الظاهرة تُغلق فتأتي الأقدم منها.
        assertEquals(listOf(-1, -1, 0, 0), (0..3).map { slideOf(it, closing = 2, current = 2) })
        assertEquals(1, pageAfter(closing = 2, current = 2))
        // لا أقدم منها، فتأتي الأحدث.
        assertEquals(listOf(0, 1, 1), (0..2).map { slideOf(it, closing = 0, current = 0) })
        assertEquals(0, pageAfter(closing = 0, current = 0))
        // بطاقة جانبية: الظاهرة تبقى مكانها.
        for ((closing, current) in listOf(0 to 2, 1 to 2, 3 to 2)) {
            assertEquals(0, slideOf(current, closing, current))
            assertEquals(if (closing < current) current - 1 else current, pageAfter(closing, current))
        }
    }

    @Test
    fun batterySpeaksOnlyAtItsMoments() {
        assertNull(batteryNews(null, Battery(10, false)))
        assertEquals(BatteryNews.Plugged, batteryNews(Battery(40, false), Battery(40, true)))
        assertNull(batteryNews(Battery(40, true), Battery(41, true)))
        assertNull(batteryNews(Battery(40, true), Battery(40, false)))
        assertEquals(BatteryNews.Low, batteryNews(Battery(16, false), Battery(15, false)))
        assertNull(batteryNews(Battery(15, false), Battery(14, false)))
        assertEquals(BatteryNews.Low, batteryNews(Battery(6, false), Battery(5, false)))
        assertEquals(BatteryNews.Low, batteryNews(Battery(30, false), Battery(12, false)))
        assertNull(batteryNews(Battery(16, true), Battery(15, true)))
    }

    @Test
    fun spansReadAsArabic() {
        fun text(minutes: Int) = spanText(minutes * 60_000L)
        assertEquals("دقيقة", spanText(1_000))
        assertEquals("دقيقتين", text(2))
        assertEquals("5 دقائق", text(5))
        assertEquals("40 دقيقة", text(40))
        assertEquals("ساعة", text(60))
        assertEquals("ساعة و5 دقائق", text(65))
        assertEquals("ساعتين و20 دقيقة", text(140))
        assertEquals("اكتمل الشحن", fullText(100, null))
        assertEquals("يشحن", fullText(50, null))
        assertEquals("يمتلئ بعد 40 دقيقة", fullText(50, 40 * 60_000L))
    }

    @Test
    fun edgeShowsChosenThenExpected() {
        val apps = listOf("a", "b", "c", "d", "e", "f", "g")
        val (mine, expected) = edgeRow(listOf("c", "gone", "a"), listOf("a", "b", "x", "d", "e", "f", "g"), setOf("d"), { it }, { it }, apps)
        assertEquals(listOf("c", "a"), mine)
        assertEquals(listOf("b", "e", "f", "g"), expected)
    }
}
