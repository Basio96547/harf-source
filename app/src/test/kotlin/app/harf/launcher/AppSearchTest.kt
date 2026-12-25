package app.harf.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class AppSearchTest {
    private val apps = listOf(
        "الإعدادات", "ألبوم", "الآلة الحاسبة", "بلاي ستور", "جاهز", "الساعة", "سناب شات", "الكاميرا", "المكتبة", "نون",
        "Amazon", "Careem", "Chrome", "Discord", "Facebook", "Gmail", "Google Maps", "Instagram", "Netflix", "Snapchat", "Spotify",
        "Telegram", "Threads", "TikTok", "Twitch", "Uber", "WhatsApp", "WhatsApp Business", "X", "Xbox", "YouTube", "YouTube Music", "Zoom",
    )
    private fun find(typed: String) = NameSearch(apps) { it }.find(typed)

    @Test fun arabicSpellingIsForgiven() {
        assertEquals("الإعدادات", find("اعدادات").first())
        assertEquals("الإعدادات", find("الاعد").first())
        assertEquals("ألبوم", find("البوم").first())
        assertEquals("المكتبة", find("مكتبه").first())
        assertEquals("المكتبة", find("مَكْتَبَة").first())
        assertEquals("الساعة", find("ساع").first())
        assertEquals("سناب شات", find("سنابشات").first())
    }

    @Test fun wordsInsideTheNameAreFound() {
        assertEquals("الآلة الحاسبة", find("حاسبة").first())
        assertEquals("Google Maps", find("maps").first())
        assertEquals("YouTube Music", find("you mus").first())
        assertEquals("Instagram", find("gram").first())
    }

    @Test fun startOfTheNameComesFirst() {
        assertEquals(listOf("WhatsApp", "WhatsApp Business"), find("whats"))
        assertEquals("YouTube", find("youtube").first())
        assertEquals("X", find("x").first())
    }

    /** مع كل حرف يُكتب، لا حين يكتمل الاسم وحده. */
    @Test fun arabicLettersFindLatinNames() {
        val names = mapOf(
            "انستقرام" to "Instagram", "يوتيوب" to "YouTube", "واتساب" to "WhatsApp", "تيليجرام" to "Telegram", "تلجرام" to "Telegram", "كروم" to "Chrome",
            "فيسبوك" to "Facebook", "نتفلكس" to "Netflix", "سبوتيفاي" to "Spotify", "ديسكورد" to "Discord", "زووم" to "Zoom", "امازون" to "Amazon",
            "ثريدز" to "Threads", "تويتش" to "Twitch", "تيك توك" to "TikTok", "اوبر" to "Uber", "كريم" to "Careem", "اكسبوكس" to "Xbox",
        )
        for ((typed, name) in names) for (end in 3..typed.length) assertEquals("$typed: ${typed.take(end)}", true, name in find(typed.take(end)))
        for ((typed, name) in names) assertEquals(typed, name, find(typed).first())
        assertEquals(listOf("ChatGPT"), NameSearch(listOf("Shazam", "ChatGPT", "Teams")) { it }.find("تشات"))
        assertEquals("X", find("تويتر").first())
        assertEquals("Gmail", find("جيميل").first())
    }

    @Test fun latinLettersFindArabicNames() {
        assertEquals("جاهز", find("jahez").first())
        assertEquals("الكاميرا", find("cam").first())
    }

    @Test fun nothingMadeUp() {
        assertEquals(emptyList<String>(), find(""))
        assertEquals(emptyList<String>(), find("  "))
        assertEquals(emptyList<String>(), find("قطار"))
        assertEquals(listOf("Careem"), find("كريم"))
    }
}
