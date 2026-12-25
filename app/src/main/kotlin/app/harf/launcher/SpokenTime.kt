package app.harf.launcher

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale
import kotlin.math.roundToInt

// «سبعة إلا ربع» و«٦ ونص الصبح» و«ساعتين وربع» إلى أرقام يفهمها تطبيق الساعة.

/** [certain] خاطئة حين لا يُقال أصباحًا هو أم مساءً، و[day] اليوم إن ذُكر. */
data class AlarmTime(val hour: Int, val minute: Int, val certain: Boolean = true, val day: LocalDate? = null) {
    val other get() = copy(hour = (hour + 12) % 24)
    val text: String get() = String.format(Locale.US, "%d:%02d %s", (hour + 11) % 12 + 1, minute, if (hour < 12) "صباحًا" else "مساءً")

    /** اليوم الذي يرن فيه منبه يُضبط الآن: تطبيق الساعة لا يقبل من غيره إلا أقرب مرة. */
    fun rings(now: LocalDateTime): LocalDate = now.toLocalDate().plusDays(if (LocalTime.of(hour, minute) > now.toLocalTime()) 0 else 1)
}

private enum class DayPart { Morning, Noon, Evening, Night }

private fun <T> table(vararg rows: Pair<String, T>): Map<String, T> = rows.flatMap { (words, value) -> words.split(' ').map { it to value } }.toMap()

// كلها بعد التوحيد: بلا همزات ولا تشكيل، والتاء المربوطة هاء.
private val NUMBERS = table(
    "واحد واحده وحده اولي حاديه احدي احد حادي" to 1, "اثنين اتنين اثنان ثنتين تنتين اثنتين اثنا اثني اتنا ثانيه" to 2,
    "ثلاث ثلاثه تلات تلاته ثلاته ثالثه" to 3, "اربع اربعه رابعه" to 4, "خمس خمسه خامسه" to 5, "ست سته سادسه" to 6, "سبع سبعه سابعه" to 7,
    "ثمان ثمانيه ثماني تمان تمانيه تماني تمن ثامنه" to 8, "تسع تسعه تاسعه" to 9, "عشر عشره عاشره" to 10,
    "عشرين عشرون" to 20, "ثلاثين ثلاثون تلاتين" to 30, "اربعين اربعون" to 40, "خمسين خمسون" to 50, "ستين ستون" to 60, "سبعين" to 70, "ثمانين تمانين" to 80, "تسعين" to 90,
)
/** «اطنعش» و«خمسطعش» وأخواتها كثيرة الأشكال، ويكفي أولها مع «عش» في آخرها. */
private val TEENS = table("اح حد" to 11, "اث ات اط ثن تن" to 12, "ثل تل" to 13, "ار" to 14, "خم" to 15, "ست سط" to 16, "سب" to 17, "ثم تم" to 18, "تس" to 19)
private val SHARES = table("نص نصف" to 1 / 2.0, "ثلث تلت" to 1 / 3.0, "ربع" to 1 / 4.0)
private val UNITS = table("ثانيه ثواني ثوان sec secs second seconds" to 1, "دقيقه دقايق min mins minute minutes" to 60, "ساعه ساعات hour hours" to 3600)
private val PAIRS = table("ثانيتين ثانيتان" to 1, "دقيقتين دقيقتان" to 60, "ساعتين ساعتان" to 3600)
private val PARTS = table(
    "صبح صباح صباحا فجر سحر سحور ضحي ص am" to DayPart.Morning, "ظهر ضهر ظهرا" to DayPart.Noon,
    "عصر عصرا مغرب مسا مساا عشا عشيه م pm" to DayPart.Evening, "ليل ليلا ليله" to DayPart.Night,
)
private val DAYS = table("يوم" to 0, "بكرا بكره بكر باكر غدا غد" to 1)
private val WEEKDAYS = table(
    "الاحد" to DayOfWeek.SUNDAY, "الاثنين الاتنين" to DayOfWeek.MONDAY, "الثلاثا التلاتا" to DayOfWeek.TUESDAY, "الاربعا" to DayOfWeek.WEDNESDAY,
    "الخميس" to DayOfWeek.THURSDAY, "الجمعه" to DayOfWeek.FRIDAY, "السبت" to DayOfWeek.SATURDAY,
)

private val BEFORE = listOf("", "و", "ال", "وال", "ب", "بال", "لل", "ل", "عال", "ع")
private fun <T> Map<String, T>.hear(word: String): T? = BEFORE.firstNotNullOfOrNull { if (word.startsWith(it)) this[word.removePrefix(it)] else null }

private fun numberIn(word: String): Int? = word.toIntOrNull() ?: NUMBERS.hear(word)
    ?: word.removePrefix("و").removePrefix("ال").takeIf { it.length > 4 && it.removeSuffix("ر").endsWith("عش") }?.let { TEENS[it.take(2)] }

private val DIGIT_EDGE = Regex("(?<=\\p{Nd})(?=\\p{L})|(?<=\\p{L})(?=\\p{Nd})")
private fun spoken(text: String) = normalize(text.replace(DIGIT_EDGE, " ")).replace("ء", "").split(' ').filter(String::isNotEmpty)

/** لا يضبطها إلا تطبيق الساعة نفسه: المنبه المتكرر، واليوم البعيد. */
private val BEYOND = setOf("كل", "يومين", "ايام", "اسبوع", "الاسبوع", "شهر", "الشهر")

/** null إن لم يُفهم الوقت أو كان من [BEYOND]. */
fun spokenAlarm(text: String, today: LocalDate): AlarmTime? {
    val words = spoken(text)
    if (words.any(BEYOND::contains)) return null
    var hour: Int? = null
    var minute = 0
    var sign = 1
    var part: DayPart? = null
    var day: LocalDate? = null
    for ((i, word) in words.withIndex()) {
        val weekday = WEEKDAYS[word]
        val share = SHARES.hear(word)
        val number = numberIn(word)
        when {
            word == "الا" -> sign = -1
            weekday != null -> day = today.plusDays((weekday.value - today.dayOfWeek.value).mod(7).toLong())
            share != null && hour != null -> { minute += sign * (share * 60).roundToInt(); sign = 1 }
            number != null && hour == null -> hour = number
            // «الحادية عشرة» و«اثنا عشر» كلمتان لساعة واحدة، و«عشرة وعشر» ساعة ودقائق.
            hour in 1..9 && minute == 0 && word.removePrefix("ال") in setOf("عشر", "عشره") -> hour = hour!! + 10
            number != null -> { minute += sign * number; sign = 1 }
            else -> {
                PARTS.hear(word)?.let { part = it }
                DAYS.hear(word)?.let { day = today.plusDays(if (it == 1 && words.getOrNull(i - 1) == "بعد") 2 else it.toLong()) }
            }
        }
    }
    if (hour == null || hour !in 0..24 || minute !in -59..59) return null
    val total = (hour * 60 + minute).mod(24 * 60)
    if (hour > 12 || hour == 0) return AlarmTime(total / 60, total % 60, day = day)
    val early = total / 60 % 12
    val late = when (part) {
        null, DayPart.Morning -> false
        DayPart.Noon -> early < 9
        DayPart.Evening -> true
        // «الثانية ليلًا» بعد منتصف الليل، و«التاسعة ليلًا» قبله.
        DayPart.Night -> early > 4
    }
    return AlarmTime(if (late) early + 12 else early, total % 60, certain = part != null, day)
}

/** المدة بالثواني، من ثانية إلى يوم. */
fun spokenDuration(text: String): Int? {
    var total = 0.0
    var count: Double? = null
    var unit = 0
    var sign = 1
    var previous: String? = null
    for (word in spoken(text)) {
        val pair = PAIRS.hear(word)
        val one = UNITS.hear(word)
        val share = SHARES.hear(word)
        val number = numberIn(word)
        when {
            word == "الا" -> sign = -1
            pair != null -> { total += 2 * pair; unit = pair }
            one != null -> { total += (count ?: 1.0) * one; count = null; unit = one }
            // «ساعة ونص»: النصف من الساعة، و«نص ساعة»: الوحدة بعده.
            share != null && count == null && unit != 0 -> { total += sign * share * unit; sign = 1 }
            // «1:30» قد تكون ساعة أو دقيقة، فلا تُخمَّن.
            number != null && word.toIntOrNull() != null && previous?.toIntOrNull() != null -> return null
            else -> (share ?: number?.toDouble())?.let { count = (count ?: 0.0) + sign * it; sign = 1 }
        }
        previous = word
    }
    // رقم بلا وحدة: دقائق، إلا بعد الدقائق فثوانٍ.
    count?.let { total += it * if (unit == 60) 1 else 60 }
    return total.roundToInt().takeIf { it in 1..24 * 3600 }
}

/** «10:00» و«1:30:00». */
fun durationText(seconds: Int): String =
    if (seconds < 3600) String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)
    else String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
