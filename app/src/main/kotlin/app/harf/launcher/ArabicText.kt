package app.harf.launcher

import java.util.Locale
import kotlin.math.roundToInt

private const val ARABIC_ORDER = "ابتثجحخدذرزسشصضطظعغفقكلمنهوي"
private val IGNORED = Regex("[\\p{M}\\u0640\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069]")
private val SEPARATORS = Regex("[^\\p{L}\\p{N}]+")

/** يوحّد أشكال الكتابة حتى تُرتَّب «أحمد» و«احمد» معًا. */
fun normalize(text: String): String = buildString {
    for (c in text.lowercase().replace(IGNORED, "")) append(
        when (c) {
            'أ', 'إ', 'آ', 'ٱ' -> 'ا'
            'ى', 'ئ', 'ی' -> 'ي'
            'ؤ' -> 'و'
            'ة' -> 'ه'
            'ک' -> 'ك'
            in '٠'..'٩' -> '0' + (c - '٠')
            else -> c
        }
    )
}.replace(SEPARATORS, " ").trim()

/** ترتيب المعجم: «الكاميرا» تحت الكاف، وإلا تكدست تطبيقات النظام كلها تحت الألف. */
fun dictionaryKey(label: String): String {
    val key = normalize(label)
    // الفحص على النص الأصلي لأن همزة «ألبوم» أصلية وليست أل التعريف.
    val hasArticle = label.replace(IGNORED, "").trimStart().startsWith("ال")
    return if (hasArticle && key.length > 4) key.drop(2) else key
}

/** حرف القسم: عربي ثم لاتيني، وما عداهما تحت #. */
fun sectionOf(key: String): Char = when (val c = key.firstOrNull()) {
    null -> '#'
    in ARABIC_ORDER -> c
    in 'a'..'z' -> c.uppercaseChar()
    else -> '#'
}

fun sectionRank(section: Char): Int = when (section) {
    in 'A'..'Z' -> ARABIC_ORDER.length + (section - 'A')
    '#' -> Int.MAX_VALUE
    else -> ARABIC_ORDER.indexOf(section)
}

/** «شهرين» و«3 أشهر» و«12 شهرًا» لما مضى عليه 30 يومًا فأكثر. */
fun monthsText(days: Int): String = when (val months = days / 30) {
    0, 1 -> "شهر"
    2 -> "شهرين"
    in 3..10 -> "$months أشهر"
    else -> "$months شهرًا"
}

/** «الآن» و«قبل دقيقتين» و«قبل 3 ساعات» و«قبل 12 يومًا». */
fun agoText(ms: Long): String {
    fun ago(n: Long, one: String, two: String, few: String, many: String) = "قبل " + when (n) {
        1L -> one
        2L -> two
        in 3..10 -> "$n $few"
        else -> "$n $many"
    }
    val minutes = ms / 60_000
    return when {
        minutes < 1 -> "الآن"
        minutes < 60 -> ago(minutes, "دقيقة", "دقيقتين", "دقائق", "دقيقة")
        minutes < 24 * 60 -> ago(minutes / 60, "ساعة", "ساعتين", "ساعات", "ساعة")
        else -> ago(minutes / (24 * 60), "يوم", "يومين", "أيام", "يومًا")
    }
}

/** مدة قادمة: «40 دقيقة» و«ساعة و5 دقائق» و«ساعتين». لا تقل عن دقيقة. */
fun spanText(ms: Long): String {
    fun count(n: Long, one: String, two: String, few: String, many: String) = when (n) {
        1L -> one
        2L -> two
        in 3..10 -> "$n $few"
        else -> "$n $many"
    }
    val minutes = ((ms + 30_000) / 60_000).coerceAtLeast(1)
    val (hours, rest) = minutes / 60 to minutes % 60
    return listOfNotNull(
        if (hours > 0) count(hours, "ساعة", "ساعتين", "ساعات", "ساعة") else null,
        if (rest > 0) count(rest, "دقيقة", "دقيقتين", "دقائق", "دقيقة") else null,
    ).joinToString(" و")
}

fun sizeText(bytes: Long): String {
    val mega = bytes / 1_000_000.0
    return if (mega < 1000) "${mega.roundToInt()} م.ب" else String.format(Locale.US, "%.1f غ.ب", mega / 1000)
}

/** الأرقام في حرف لاتينية كلها، ولو كانت لغة الجهاز تعرضها هندية. */
fun latinDigits(text: String) = String(CharArray(text.length) { i -> Character.digit(text[i], 10).let { if (it >= 0) '0' + it else text[i] } })

/** رقم أو رمز وسط كلام عربي: بلا هذا ينقلب «123 456» إلى «456 123». */
fun ltr(text: String) = "\u2066$text\u2069"
