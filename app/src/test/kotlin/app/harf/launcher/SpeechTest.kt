package app.harf.launcher

import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTest {
    private val pieces = listOf("▁اتصل", "▁ب", "خال", "ي", "د", "▁افتح", "▁ال", "واتس", "اب", "ة", "ه", "أ", "حمد", ".", "▁", "ا", "▁كتاب")
    private val none = pieces.size
    private val speller = Speller(pieces, .001f)

    /** عند كل خطوة رمزها، ومعه [near]: رمز آخر خسارته أمامه [gap]. */
    private fun scores(said: List<Int>, near: Map<Int, Pair<Int, Float>> = emptyMap()) = ShortArray(STEPS * (none + 1)) { 10_000 }.also { all ->
        said.forEachIndexed { step, piece ->
            all[step * (none + 1) + piece] = 60_000.toShort()
            near[step]?.let { (other, gap) -> all[step * (none + 1) + other] = (60_000 - gap * 1000).toInt().toShort() }
        }
    }
    private fun spell(vararg said: Any) = said.map { if (it == "") none else pieces.indexOf(it) }
    private val List<Heard>.text get() = joinToString(" ") { it.text }

    /** الأرقام من `feats.py` الذي طابق NeMo، للإشارة نفسها. */
    @Test fun featuresMatchTheOnesTheModelLearned() {
        val sound = FloatArray(16_000) { i -> (.3 * sin(2 * PI * (200 + i / 40.0) * i / 16_000) * (i / 16_000.0) + .05 * sin(2 * PI * 3000 * i / 16_000)).toFloat() }
        val expected = mapOf(
            0 to listOf(79, 55, 56, 209, 220, 232), 1 to listOf(57, 42, 43, 108, 134, 109), 30 to listOf(57, 92, 42, 57, 57, 57),
            63 to listOf(56, 47, 82, 57, 57, 57), 98 to listOf(57, 43, 57, 58, 57, 57), 99 to listOf(255, 69, 67, 178, 146, 141),
        )
        // مرة دفعة واحدة، ومرة كما يصل الصوت من الميكروفون.
        for (parts in listOf(listOf(16_000), listOf(900, 5_000, 5_130, 12_345, 16_000))) {
            val features = Features(sound)
            val counts = parts.map(features::read)
            assertEquals(100, counts.last())
            val bytes = ByteBuffer.allocate(FEATURES).also { features.fill(100, Scale(.05f, 60), it) }
            for ((row, values) in expected) listOf(0, 9, 20, 41, 60, 79).forEachIndexed { i, band ->
                val got = bytes[row * 80 + band].toInt() and 0xFF
                assertTrue("$row $band: $got بدل ${values[i]}", abs(got - values[i]) <= 1)
            }
            assertEquals("ما بعد الصوت صفر", 60, bytes[100 * 80].toInt())
        }
    }

    @Test fun readsWordsAndWhenTheyWereSaid() {
        val said = spell("", "▁اتصل", "▁اتصل", "", "▁ب", "أ", "", "حمد", ".", "")
        val words = speller.words(scores(said), said.size)
        assertEquals(listOf("اتصل", "بأحمد."), words.map { it.text })
        assertEquals(listOf(1 to 2, 4 to 8), words.map { it.from to it.to })
        assertEquals("كتابة", speller.words(scores(spell("▁كتاب", "ة", "ه")), 3).text)
    }

    @Test fun prefersANameItKnowsOnlyWhenTheSoundAllowsIt() {
        val said = spell("▁اتصل", "", "▁ب", "خال", "ي", "")
        fun heard(gap: Float, vararg known: String) = scores(said, mapOf(4 to (pieces.indexOf("د") to gap))).let { all ->
            speller.prefer(all, said.size, speller.words(all, said.size), known.mapNotNull(speller::name)).text
        }
        assertEquals("اتصل بخالد", heard(2f, "بخالد"))
        assertEquals("الصوت بعيد عنه", "اتصل بخالي", heard(20f, "بخالد"))
        assertEquals("ما قيل فعلًا أولى", "اتصل بخالي", heard(2f, "بخالد", "بخالي"))
        assertEquals("اتصل بخالي", heard(2f))
        assertNull("حرف لا يعرفه النموذج", speller.name("Ahmed"))
        val ahmad = spell("▁ب", "أ", "حمد")
        assertEquals("ما كُتب صحيحًا يبقى كما كُتب", "بأحمد", speller.prefer(scores(ahmad), 3, speller.words(scores(ahmad), 3), listOfNotNull(speller.name("باحمد"))).text)
    }

    @Test fun joinsANameHeardAsTwoWords() {
        val said = spell("▁افتح", "", "▁ال", "▁كتاب", "اب", "")
        val all = scores(said, mapOf(3 to (pieces.indexOf("واتس") to 3f)))
        val words = speller.words(all, said.size)
        assertEquals("افتح ال كتاباب", words.text)
        assertEquals("افتح الواتساب", speller.prefer(all, said.size, words, listOfNotNull(speller.name("الواتساب"))).text)
    }

    /** يقول كل رمز في وقته من التسجيل كله، ولا يسمع النموذج منه إلا نافذته. */
    private fun dictation(sound: FloatArray, words: List<String> = emptyList(), people: List<String> = emptyList(), near: Pair<Int, Pair<Int, Float>>? = null, said: Map<Int, Int>) =
        Dictation(sound, speller, words, people) { count, features ->
            val first = features.start / 1280
            scores(List((count + 7) / 8) { said[first + it] ?: none }, near?.let { mapOf(it.first - first to it.second) }.orEmpty())
        }

    @Test fun endsAfterYouStopAndNotBefore() {
        val listener = dictation(FloatArray(HERTZ * 40), said = mapOf(10 to 5, 14 to 6, 16 to 7, 18 to 8))
        assertEquals("" to false, listener.read(HERTZ / 2).let { it.text to it.done })
        assertEquals("افتح" to false, listener.read(HERTZ).let { it.text to it.done })
        assertEquals("افتح الواتساب" to false, listener.read(HERTZ * 2).let { it.text to it.done })
        assertEquals("افتح الواتساب" to true, listener.read(HERTZ * 3).let { it.text to it.done })
    }

    @Test fun endsWhenNothingIsSaid() {
        val listener = dictation(FloatArray(HERTZ * 40), said = emptyMap())
        assertFalse(listener.read(HERTZ * 6).done)
        assertEquals("" to true, listener.read(HERTZ * 7 + HERTZ / 2).let { it.text to it.done })
    }

    /** عشرون ثانية بلا سكتة طويلة: لا كلمة تضيع عند حد النافذة، ولا كلمة تُكتب مرتين. */
    @Test fun keepsEveryWordOfALongSentence() {
        val order = listOf(0, 5, 16)
        val listener = dictation(FloatArray(HERTZ * 40), said = (0 until 25).associate { 3 + it * 10 to order[it % 3] })
        var last = Told("", false)
        var size = 0
        while (!last.done) { size += HERTZ * 2 / 5; last = listener.read(size) }
        assertEquals((0 until 25).joinToString(" ") { pieces[order[it % 3]].drop(1) }, last.text)
        assertTrue("${size / HERTZ} ثانية", size < HERTZ * 23)
    }

    @Test fun looksForPeopleOnlyInACallOrAMessage() {
        val sound = FloatArray(HERTZ * 40)
        val nearKhaled = 6 to (pieces.indexOf("د") to 2f)
        fun heard(first: Int) = dictation(sound, people = expectedPeople(listOf("خالد العلي")), near = nearKhaled, said = mapOf(2 to first, 4 to 1, 5 to 2, 6 to 3)).read(HERTZ * 3).text
        assertEquals("اتصل بخالد", heard(0))
        assertEquals("افتح بخالي", heard(5))
    }

    @Test fun expectsInstalledAppsAsTheyAreSpoken() {
        val words = expectedWords(listOf("WhatsApp", "YouTube", "المعرض"))
        assertTrue(words.containsAll(listOf("واتساب", "الواتساب", "اليوتيوب", "المعرض", "الكشاف")))
        assertFalse("غير مثبت", "سناب شات" in words)
        assertFalse(words.any(String::isBlank))
        assertEquals(listOf("سارة", "بسارة", "لسارة"), expectedPeople(listOf("سارة Work 2", "سارة")))
    }
}
