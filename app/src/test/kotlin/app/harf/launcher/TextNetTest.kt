package app.harf.launcher

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun jsonOf(path: String): JsonObject = JsonParser.parseString(File(path).readText()).asJsonObject
/** ما حسبه كود التدريب نفسه، ومقاييسه فيه: لا يفسد حين يُستبدل النموذج. */
internal val golden by lazy { jsonOf("src/test/resources/words_golden.json") }
internal fun JsonArray.bytes() = ByteArray(size()) { get(it).asInt.toByte() }
internal fun JsonArray.output(labels: List<String>) = Output(labels, get(0).asFloat, get(1).asInt)

class TextNetTest {
    /** الملف الذي يُشحن مع التطبيق، ويتغير مع كل تدريب. */
    private val spec = jsonOf("src/main/assets/words.json")
    private val commands = spec.getAsJsonObject("commands")
    private val intent = commands.getAsJsonObject("outputs").getAsJsonObject("intent")
    private val tags = commands.getAsJsonObject("outputs").getAsJsonObject("tags")
    private val length = commands.getAsJsonObject("input").getAsJsonArray("shape").last().asInt
    private fun JsonObject.strings(name: String) = getAsJsonArray(name).map { it.asString }
    private fun readerOf(intentScale: JsonArray, tagScale: JsonArray) =
        OrderReader(length, intentScale.output(intent.strings("labels")), tagScale.output(tags.strings("labels")), commands["confirm_below"].asFloat)

    @Test fun tablesMatchTheTrainedModel() {
        assertEquals(CHANNELS, spec.strings("channel_table").joinToString(""))
        for (dropped in spec.strings("drop_codepoints_hex")) {
            val ends = dropped.split('-').map { it.toInt(16) }
            for (code in ends.first()..ends.last()) assertEquals(dropped, null, channelOf(code))
        }
        for (map in listOf("letter_map", "symbol_map")) for ((from, to) in spec.getAsJsonObject(map).entrySet()) assertEquals(from, to.asString.single(), channelOf(from.codePointAt(0)))
        assertEquals(Command.entries.map { it.label }.toSet(), intent.strings("labels").toSet())
        assertEquals(Slot.entries.size, tags.strings("labels").size)
        assertEquals(Notice.entries.map { it.name.lowercase() }, spec.getAsJsonObject("importance").getAsJsonObject("outputs").getAsJsonObject("importance").strings("labels"))
    }

    @Test fun normalizesLikeTraining() {
        for (case in golden.getAsJsonArray("normalized").map { it.asJsonArray }) {
            val raw = case[0].asString
            val normal = normalOf(raw)
            assertEquals(raw, case[1].asString, normal.text)
            if (!case[2].isJsonNull) assertEquals(raw, case[2].asJsonArray.map { it.asInt }, normal.at)
        }
        for (vector in spec.getAsJsonArray("test_vectors").map { it.asJsonObject }) {
            val normal = normalOf(vector["text"].asString).text
            assertEquals(vector["normalized"].asString, normal)
            assertEquals(vector["channels"].asJsonArray.map { it.asInt }, normal.map(CHANNELS::indexOf))
        }
    }

    @Test fun inputHasOneMarkPerLetter() {
        val bytes = netInput("ab", 4)
        assertEquals(CHANNELS.length * 4, bytes.remaining())
        val marked = (0 until bytes.remaining()).filter { bytes[it] != 0.toByte() }
        assertEquals(listOf(CHANNELS.indexOf('a') * 4, CHANNELS.indexOf('b') * 4 + 1), marked)
        assertTrue(marked.all { bytes[it] == (-1).toByte() })
        // العنوان الطويل يُقص، وفراغ آخره لا يبقى قبل الفاصل.
        assertEquals("abcdefghijklmnopqrstuvwx|b", noticeText("abcdefghijklmnopqrstuvwxyz", "b"))
        assertEquals("abcdefghijklmnopqrstuvw|b", noticeText("abcdefghijklmnopqrstuvw yz", "b"))
    }

    @Test fun decodesLikeTraining() {
        val all = golden.getAsJsonObject("commands")
        val reader = readerOf(all.getAsJsonArray("intent"), all.getAsJsonArray("tags"))
        val names = mapOf(Slot.Contact to "C", Slot.App to "A", Slot.Time to "T", Slot.Text to "Q")
        for (case in all.getAsJsonArray("cases").map { it.asJsonObject }) {
            val text = case["text"].asString
            val order = reader.read(text, case.getAsJsonArray("intent").bytes(), case.getAsJsonArray("tags").bytes())
            assertEquals(text, case["expected"].asString, order.command.label)
            assertEquals(text, case.getAsJsonObject("slots").entrySet().associate { it.key to it.value.asString }, order.slots.mapKeys { names.getValue(it.key) })
            assertEquals(text, case["confidence"].asFloat, order.confidence, .0006f)
        }
    }

    /** متجهات الملف نفسه بلا مخرج `tags`، فيُفحص منها ما لا يعتمد عليه. */
    @Test fun vectorsOfTheShippedSpecDecode() {
        val reader = readerOf(intent.getAsJsonArray("scale_zp"), tags.getAsJsonArray("scale_zp"))
        val silent = ByteArray(Slot.entries.size * length)
        for (vector in spec.getAsJsonArray("test_vectors").map { it.asJsonObject }) {
            val order = reader.read(vector["text"].asString, vector["intent_uint8"].asJsonArray.bytes(), silent)
            assertEquals(vector["intent"].asString, order.command.label)
            if (order.command.slots.isEmpty()) assertEquals(vector["confidence"].asFloat, order.confidence, .001f)
        }
    }

    @Test fun anOrderMissingItsNameIsNotComplete() {
        assertFalse(Order(Command.Message, 1f, mapOf(Slot.Text to "تأخرت"), sure = true).complete)
        assertFalse(Order(Command.Call, 1f, emptyMap(), sure = true).complete)
        assertTrue(Order(Command.Call, 1f, mapOf(Slot.Time to "0551234567"), sure = true).complete)
        assertTrue(Order(Command.TorchOn, 1f, emptyMap(), sure = true).complete)
    }

    @Test fun numbersAreDialledOnlyWhenWhole() {
        assertEquals("0551234567", dialable("٠٥٥ ١٢٣ ٤٥٦٧"))
        assertEquals("+966551234567", dialable("+966 55-123-4567"))
        assertEquals(null, dialable("أحمد 2"))
        assertEquals(null, dialable("12"))
        assertEquals(null, dialable("*123#"))
    }
}
