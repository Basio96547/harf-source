package app.harf.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class ArabicTextTest {
    @Test fun normalizesArabicSpelling() {
        assertEquals("احمد", normalize("أَحْمَــد"))
        assertEquals("مكتبه 12", normalize("مكتبة ١٢"))
        assertEquals("", normalize("  ـ "))
    }

    @Test fun sectionsFollowDictionaryOrder() {
        assertEquals('ك', sectionOf(dictionaryKey("الكاميرا")))
        assertEquals('ا', sectionOf(dictionaryKey("الإعدادات")))
        assertEquals('ا', sectionOf(dictionaryKey("ألبوم")))
        assertEquals('Y', sectionOf(dictionaryKey("YouTube")))
        assertEquals('#', sectionOf(dictionaryKey("1Password")))
        assertEquals('#', sectionOf(dictionaryKey("")))
        assertEquals(listOf('ا', 'ي', 'A', 'Z', '#'), listOf('#', 'Z', 'ي', 'A', 'ا').sortedBy(::sectionRank))
    }

    @Test fun monthsFollowArabicCounting() {
        assertEquals(listOf("شهر", "شهر", "شهرين", "3 أشهر", "10 أشهر", "11 شهرًا"), listOf(30, 59, 60, 95, 329, 330).map(::monthsText))
    }

    @Test fun agoFollowsArabicCounting() {
        val minute = 60_000L
        assertEquals(
            listOf("الآن", "قبل دقيقة", "قبل دقيقتين", "قبل 10 دقائق", "قبل 11 دقيقة", "قبل ساعة", "قبل ساعتين", "قبل 23 ساعة", "قبل يوم", "قبل 3 أيام"),
            listOf(59_000L, minute, 2 * minute, 10 * minute, 11 * minute, 60 * minute, 120 * minute, 24 * 60 * minute - 1, 24 * 60 * minute, 72 * 60 * minute).map(::agoText),
        )
    }

    @Test fun sizesUseLatinDigits() {
        assertEquals("0 م.ب", sizeText(0))
        assertEquals("240 م.ب", sizeText(240_300_000))
        assertEquals("1.3 غ.ب", sizeText(1_260_000_000))
    }
}
