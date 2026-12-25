package app.harf.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class NamesTest {
    private val apps = listOf(
        "WhatsApp", "WhatsApp Business", "Instagram", "YouTube", "YouTube Music", "Telegram", "Chrome", "الكاميرا", "الآلة الحاسبة", "الإعدادات", "Google Maps",
        "Facebook", "Snapchat", "TikTok", "Netflix", "Spotify", "Gmail", "X", "الساعة", "Phone",
    )
    private fun app(said: String) = bestMatches(said, apps) { it }.let { it.found.firstOrNull() to it.close }

    @Test fun arabicNameFindsTheLatinApp() {
        val said = mapOf(
            "واتساب" to "WhatsApp", "الواتس" to "WhatsApp", "انستقرام" to "Instagram", "انستا" to "Instagram", "يوتيوب" to "YouTube", "تلجرام" to "Telegram", "تليغرام" to "Telegram",
            "كروم" to "Chrome", "فيسبوك" to "Facebook", "تيك توك" to "TikTok", "نتفلكس" to "Netflix", "سبوتيفاي" to "Spotify", "جيميل" to "Gmail", "سناب شات" to "Snapchat", "تويتر" to "X",
        )
        assertEquals(said, said.mapValues { app(it.key).first })
    }

    @Test fun exactNameWinsAlone() {
        assertEquals(listOf("YouTube"), bestMatches("youtube", apps) { it }.found)
        assertEquals("الكاميرا" to true, app("كاميرا"))
        assertEquals("الآلة الحاسبة" to true, app("الحاسبة"))
        assertEquals("الساعة" to true, app("الساعه"))
    }

    @Test fun weakLikenessIsAsked() {
        assertEquals("Google Maps" to false, app("خرائط google"))
        assertEquals(null, app("كريم").first)
        assertEquals(null, app("").first)
    }

    @Test fun contacts() {
        val people = listOf("أحمد العلي", "Ahmed Saleh", "محمد", "أم خالد", "خالد", "د. مازن العيادة", "ماما", "سارة")
        fun who(said: String) = bestMatches(said, people) { it }.found
        assertEquals(listOf("أحمد العلي"), who("احمد"))
        assertEquals(listOf("Ahmed Saleh"), who("أحمد صالح"))
        assertEquals(listOf("خالد"), who("خالد"))
        assertEquals(listOf("أم خالد"), who("ام خالد"))
        assertEquals(listOf("د. مازن العيادة"), who("الدكتور مازن"))
        assertEquals(listOf("محمد"), who("Mohammed"))
        assertEquals(emptyList<String>(), who("محمود"))
        assertEquals(emptyList<String>(), who("ليلى"))
    }
}
