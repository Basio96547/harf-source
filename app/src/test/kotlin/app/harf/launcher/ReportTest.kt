package app.harf.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportTest {
    private val ms = 1_000_000L

    @Test fun frameIsLateOnlyAfterItsDeadline() {
        val count = FrameCount()
        count.add(8 * ms, 8 * ms, gap = 900 * ms)
        count.add(9 * ms, 8 * ms, gap = 8_333_333)
        count.add(40 * ms, 16 * ms, gap = 16_666_667)
        assertEquals("3 2 40 1", "$count")
    }

    @Test fun countsComeBackOnlyToTheirOwnVersion() {
        val text = mapOf(Move.Panel to FrameCount(100, 3, 22, 90), Move.Lock to FrameCount(5, 0, 7, 0)).toText(18)
        // سطر جديد في آخره يفسده أندرويد بعد إعادة التشغيل.
        assertFalse(text.endsWith("\n"))
        assertEquals("100 3 22 90", "${framesIn(text, 18)[Move.Panel]}")
        assertEquals(setOf(Move.Panel, Move.Lock), framesIn(text, 18).keys)
        assertTrue(framesIn(text, 19).isEmpty())
        assertTrue(framesIn(null, 18).isEmpty())
        // سطر تالف أو حركة حُذفت لا يضيعان ما بقي.
        assertEquals(setOf(Move.Lock), framesIn("18\nPanel 1 2 3\nGone 1 2 3 4\nLock 5 0 7 0\n  ", 18).keys)
    }

    @Test fun smallLatenessIsNotShownAsNone() {
        val lines = frameLines(mapOf(Move.Panel to FrameCount(1000, 3, 22, 900), Move.Drawer to FrameCount(200, 50, 40, 0), Move.Lock to FrameCount(10, 0, 8, 0)))
        assertEquals(Move.entries.size, lines.size)
        assertTrue(lines[Move.Panel.ordinal], "تأخر أقل من 1%، وبسرعة 120Hz 90%" in lines[Move.Panel.ordinal])
        assertTrue(lines[Move.Drawer.ordinal], "25%" in lines[Move.Drawer.ordinal])
        assertTrue(lines[Move.Lock.ordinal], "تأخر 0%" in lines[Move.Lock.ordinal])
        assertTrue(lines[Move.Pages.ordinal], "لم تُستعمل" in lines[Move.Pages.ordinal])
    }

    @Test fun systemAnswerIsReadFromItsDump() {
        val dump = "  displayId=0\n    mDisabled1=0x1210000\n    mDisabled2=0x0\n  displayId=2\n    mDisabled1=0x0\n  mDisableRecords.size=1\n    [0] userId=0 what1=0x01210000 pkg=com.android.shell"
        assertEquals(SYSTEM_SHADE or SYSTEM_GESTURES, blockedIn(dump))
        assertEquals(0, blockedIn("mDisabled1=0x0"))
        assertNull(blockedIn("Can't find service: statusbar"))
    }

    @Test fun refusalIsToldFromWhatWasNotAsked() {
        val asked = SYSTEM_SHADE or SYSTEM_GESTURES
        // منع زر الرئيسية وحده ليس منعًا للإيماءات.
        val (shade, gestures, marks) = blockLines(asked, SYSTEM_SHADE or 0x200000)
        assertTrue(shade, "كما طلب" in shade)
        assertTrue(gestures, "رفض" in gestures)
        assertTrue(marks, "لم يُطلب" in marks)
        assertTrue(blockLines(asked, null).first().endsWith("ولا يُعرف جواب النظام"))
        assertTrue("بلا طلب" in blockLines(0, SYSTEM_SHADE).first())
    }

    @Test fun compiledStateIsReadFromArt() {
        val dump = "[app.harf.launcher]\n  path: /data/app/x/base.apk\n    arm64: [status=speed-profile] [reason=install] [primary-abi]\n      [location is /data/app/x/oat/arm64/base.odex]"
        assertEquals("speed-profile (install)", compiledIn(dump))
        assertEquals("verify", compiledIn("arm64: [status=verify]"))
        assertNull(compiledIn("Unknown command: art"))
    }

    @Test fun answersSurviveAndSayTheirVersion() {
        assertEquals(Answer(false, "3.2.1"), answerIn("${Answer(false, "3.2.1")}"))
        for (bad in listOf(null, "", "true", "yes 3.2", "true 3.2 x")) assertNull(answerIn(bad))
        val text = reportText("3.3", listOf(Section("الجوال", listOf("سطر"))), mapOf(Check.Call to Answer(true, "3.3"), Check.Alarm to Answer(false, "3.2.1")))
        val lines = text.lines()
        assertEquals("تقرير حرف 3.3", lines.first())
        assertTrue("- مكالمة واردة: يعمل" in lines)
        assertTrue("- المنبه: لا يعمل (في 3.2.1)" in lines)
        assertTrue("- البصمة: لم يُجرَّب" in lines)
        assertTrue("[الجوال]\n- سطر" in text)
    }

    @Test fun accuracyIsNumbersOnly() {
        assertEquals("دقة التوقع: الشبكة 62% والأكثر فتحًا 50% في 300 فتحة", accuracyLine(Accuracy(300, 186, 150)))
        assertEquals("دقة التوقع: السجل لا يكفي بعد، 150 من 200 فتحة", accuracyLine(Accuracy(150, 90, 60)))
        assertTrue("لا سجل" in accuracyLine(null))
    }

    @Test fun timeIsShort() {
        assertEquals("0 د", lasted(20_000))
        assertEquals("59 د", lasted(59 * 60_000L))
        assertEquals("26 س و5 د", lasted((26 * 60 + 5) * 60_000L))
    }
}
