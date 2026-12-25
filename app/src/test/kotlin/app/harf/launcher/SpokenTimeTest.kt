package app.harf.launcher

import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class SpokenTimeTest {
    private val sunday = LocalDate.of(2026, 1, 4)
    private fun alarm(text: String) = spokenAlarm(text, sunday)?.let { "%02d:%02d%s".format(it.hour, it.minute, if (it.certain) "" else "?") }
    private fun check(cases: Map<String, String?>) = assertEquals(cases, cases.mapValues { alarm(it.key) })

    @Test fun clockWithPartOfDay() = check(
        mapOf(
            "الخمسة الفجر" to "05:00", "بكرة 8 الصبح" to "08:00", "6 الصبح" to "06:00", "4:30 الفجر" to "04:30", "9 الليل" to "21:00",
            "الساعة 2 الليل" to "02:00", "12 الليل" to "00:00", "وحدة الضهر" to "13:00", "12 الظهر" to "12:00", "11 الظهر" to "11:00", "السادسة صباحا" to "06:00",
            "خمسة ونص الصبح" to "05:30", "٣:٤٥ العصر" to "15:45", "7 مساءً" to "19:00", "7am" to "07:00", "الثانية عشرة ظهرًا" to "12:00",
        ),
    )

    @Test fun clockWithoutPartOfDayIsAsked() = check(
        mapOf(
            "سبعة الا ربع" to "06:45?", "السابعة" to "07:00?", "7 ونص" to "07:30?", "بكرا الساعة 5" to "05:00?", "8" to "08:00?", "عشرة وربع" to "10:15?",
            "٦ ونص" to "06:30?", "6 وربع" to "06:15?", "الحادية عشرة" to "11:00?", "سبعة وثلث" to "07:20?", "سبعة ونص وخمسة" to "07:35?", "اطنعش" to "00:00?", "وحدة إلا خمس" to "00:55?",
        ),
    )

    @Test fun clockOfTwentyFourHours() = check(mapOf("16:20" to "16:20", "0:15" to "00:15", "23" to "23:00"))

    @Test fun whatIsNotOneClockTimeIsRefused() = check(mapOf("كل يوم 7" to null, "بعد شوي" to null, "25" to null, "" to null, "بعد يومين الساعة 7" to null))

    @Test fun dayIsKept() {
        fun day(text: String) = spokenAlarm(text, sunday)?.day?.let { it.toEpochDay() - sunday.toEpochDay() }
        assertEquals(listOf(null, 0L, 1L, 2L, 4L, 0L), listOf("7", "اليوم 7", "بكرا 7", "بعد بكرا 7", "الخميس 7", "الأحد 7").map(::day))
    }

    @Test fun clockRingsAtItsNextTime() {
        val now = LocalDateTime.of(2026, 1, 4, 18, 0)
        assertEquals(sunday.plusDays(1), AlarmTime(7, 0).rings(now))
        assertEquals(sunday, AlarmTime(19, 0).rings(now))
        assertEquals("7:05 مساءً", AlarmTime(7, 5).other.text)
        assertEquals("12:00 صباحًا", AlarmTime(0, 0).text)
    }

    @Test fun durations() {
        val cases = mapOf(
            "ثلاث دقائق" to 180, "45 دقيقة" to 2700, "ساعتين" to 7200, "10 دقايق" to 600, "ربع ساعة" to 900, "دقيقتين" to 120, "نص ساعة" to 1800,
            "30 ثانية" to 30, "ساعة ونصف" to 5400, "عشرين دقيقه" to 1200, "سبع دقايق" to 420, "25 دقيقة" to 1500, "ساعتين وربع" to 8100, "ساعة إلا ربع" to 2700,
            "ساعة و10 دقايق" to 4200, "دقيقة و30 ثانية" to 90, "خمسة وعشرين دقيقة" to 1500, "5" to 300, "10 minutes" to 600, "دقيقة ونص" to 90, "خمس دقايق ونص" to 330,
            "شوي" to null, "1:30" to null, "30 ساعة" to null,
        )
        assertEquals(cases, cases.mapValues { spokenDuration(it.key) })
        assertEquals(listOf("0:30", "10:00", "1:30:00"), listOf(30, 600, 5400).map(::durationText))
    }
}
