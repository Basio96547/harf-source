package app.harf.launcher

import android.app.Notification
import android.os.UserHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryTest {
    private val trained = golden.getAsJsonObject("importance")
    private val output = trained.getAsJsonArray("scale_zp").output(Notice.entries.map { it.name })
    private val reads = trained.getAsJsonObject("reads")
    private val plain = Regex("[\u2066\u2069]")
    private val groups = trained.getAsJsonArray("groups").map { group ->
        group.asJsonObject.getAsJsonArray("notes").map { note -> note.asJsonArray.let { Brief(it[0].asString, it[1].asString) } } to
            group.asJsonObject.getAsJsonArray("lines").map { it.asString }.filter(String::isNotEmpty)
    }

    /** مخرج النموذج الحقيقي لكل ما سُئل عنه وقت التدريب، وما سواه يفشل الاختبار. */
    private fun read(title: String, text: String) = output.shares(requireNotNull(reads.getAsJsonArray("$title\n$text")) { "$title: $text" }.bytes())
    private fun always(kind: Notice): (String, String) -> FloatArray = { _, _ -> FloatArray(Notice.entries.size) { if (it == kind.ordinal) 1f else 0f } }
    private fun linesOf(notes: List<Brief>, showCodes: Boolean = true, read: (String, String) -> FloatArray = ::read) =
        summarize(notes, showCodes, read).map { it.text.replace(plain, "") }

    @Test fun composesLikeTraining() {
        for ((notes, lines) in groups) assertEquals(lines.map(::latinDigits), linesOf(notes))
    }

    @Test fun twoLinesFitTheScreen() {
        for ((notes) in groups) for (codes in listOf(true, false)) linesOf(notes, codes).let { lines ->
            assertTrue(lines.size in 1..2)
            assertTrue(lines.toString(), lines.all { it.length <= 45 })
        }
    }

    @Test fun lineLeadsToItsOwnNotice() {
        val notes = listOf(Brief("المتجر", "تخفيضات اليوم"), Brief("سارة", "اتصلي بي"))
        val lines = summarize(notes, showCodes = true) { title, _ -> always(if (title == "سارة") Notice.Request else Notice.Promo)("", "") }
        assertEquals(listOf("سارة: اتصلي بي" to 1, "إعلان" to null), lines.map { it.text to it.about })
    }

    /** رسالة عميل فيها «عرض» أو «توصيل مجاني» يظنها النموذج إعلانًا بثقة أقل. */
    @Test fun doubtfulAdKeepsItsWords() {
        val notes = listOf(Brief("سارة", "اتصلي بي"), Brief("خالد", "هل عندكم توصيل مجاني لجدة؟"))
        fun told(sure: Float) = summarize(notes, showCodes = true) { title, _ ->
            if (title == "سارة") always(Notice.Request)("", "") else FloatArray(Notice.entries.size).also { it[Notice.Promo.ordinal] = sure; it[Notice.Personal.ordinal] = 1 - sure }
        }.map { it.text }
        assertEquals(listOf("سارة: اتصلي بي", "خالد: هل عندكم توصيل مجاني لجدة؟"), told(.85f))
        assertEquals(listOf("سارة: اتصلي بي", "إعلان"), told(.95f))
    }

    @Test fun lockedScreenShowsNoCodes() {
        val long = Regex("\\p{Nd}(?:[ -]?\\p{Nd}){3,}")
        for ((notes) in groups) for (line in linesOf(notes, showCodes = false)) assertFalse(line, long.containsMatchIn(line))
        assertEquals(listOf("رمز تحقق من البنك"), linesOf(listOf(Brief("البنك", "رمز التحقق 482913 لا تشاركه")), showCodes = false, always(Notice.Otp)))
        // رمز لم يعرفه النموذج: يبقى مخفيًا مهما كان الصنف الذي أعطاه.
        for (code in listOf("4829", "٤٨٢٩١٣", "482 913", "482-913", "G-482913")) for (kind in Notice.entries) {
            val line = linesOf(listOf(Brief("خدمة", "استخدم $code للدخول")), showCodes = false, always(kind)).first()
            assertFalse(line, long.containsMatchIn(line))
        }
        // عند حافة القص، وفي العنوان.
        val edge = linesOf(listOf(Brief("Code 482 913 is", "أهلًا بك في التطبيق ورقمك هو 482 913")), showCodes = false, always(Notice.Personal)).first()
        assertFalse(edge, "482" in edge)
    }

    @Test fun codeIsShownWholeOrNotAtAll() {
        assertEquals("482913", codeIn("رمز التحقق: ٤٨٢٩١٣"))
        assertEquals("482 913", codeIn("Your code is 482 913"))
        assertEquals(null, codeIn("رمز 4829 أو 5930"))
        assertEquals(null, codeIn("خصم بمبلغ 1500 ريال"))
    }

    @Test fun whatTheLockHidesStaysOutOfTheSummary() {
        // UserHandle لا يُنشأ خارج أندرويد، ولا يُقرأ هنا.
        val unsafe = Class.forName("sun.misc.Unsafe")
        val maker = unsafe.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        val user = unsafe.getMethod("allocateInstance", Class::class.java).invoke(maker, UserHandle::class.java) as UserHandle
        fun note(key: String, visibility: Int, hidden: Boolean = false) =
            Note(key, "app", user, key, "نص", 0, open = null, autoCancel = true, badge = true, card = true, visibility, hidden)
        val notes = listOf(
            note("عام", Notification.VISIBILITY_PUBLIC), note("خاص", Notification.VISIBILITY_PRIVATE),
            note("أخفيته", Notification.VISIBILITY_PRIVATE, hidden = true), note("سري", Notification.VISIBILITY_SECRET),
        )
        fun shown(privacy: Privacy) = notes.toSummarize(privacy).map { it.key }
        assertEquals(notes.map { it.key }, shown(Privacy.Unlocked))
        assertEquals(listOf("عام", "خاص"), shown(Privacy.Allowed))
        assertEquals(listOf("عام"), shown(Privacy.Private))
    }
}
