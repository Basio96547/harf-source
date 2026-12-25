package app.harf.launcher

import android.content.Context
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/** يكفي لكل ما في اللوحة، وكل قراءة منه أجزاء من الألف من الثانية. */
private const val READ_AT_MOST = 40

/**
 * نموذجا فهم الكلام: الأوامر وأهمية الإشعارات. النموذج على معالج الذكاء وحده، وما قبله وبعده ترتيب نص لا أكثر.
 * `words.json` هو `spec.json` كما يخرج من التدريب، ويُستبدل مع الملفين معًا لأن فيه مقاييس مخرجاتهما.
 */
object Words {
    private val commands = NpuModel("commands.onnx")
    private val importance = NpuModel("importance.onnx")
    private var spec: JSONObject? = null
    /** ما صُنّف لا يُعاد تصنيفه كلما وصل إشعار آخر. */
    private val known = LruCache<String, FloatArray>(300)
    /** أخفيتَ سبب غياب الملخص، ويبقى مخفيًا حتى يعاد تشغيل حرف. */
    var hushed by mutableStateOf(false)

    @Synchronized
    private fun about(context: Context, model: String): JSONObject {
        val all = spec ?: JSONObject(context.asset("words.json").decodeToString()).also { spec = it }
        return all.getJSONObject(model)
    }

    /** يفهم أمرًا كُتب أو قيل. */
    suspend fun order(context: Context, said: String): Order = commands.use(context) { run ->
        val about = about(context, "commands")
        val reader = OrderReader(about.reach, about.output("intent"), about.output("tags"), about.getDouble("confirm_below").toFloat())
        val answer = run(netInput(reader.seen(normalOf(said).text), reader.length), about.shape)
        reader.read(said, answer.checked("intent", reader.commands.labels.size), answer.checked("tags", reader.tags.labels.size * reader.length))
    }

    /** سطران عن [notes]، الأحدث فيها أولًا. */
    suspend fun summary(context: Context, notes: List<Brief>, showCodes: Boolean): List<SummaryLine> = importance.use(context) { run ->
        val about = about(context, "importance")
        val output = about.output("importance")
        summarize(notes.take(READ_AT_MOST), showCodes) { title, text ->
            val seen = noticeText(title, text)
            known[seen] ?: output.shares(run(netInput(seen, about.reach), about.shape).checked("importance", output.labels.size)).also { known.put(seen, it) }
        }
    }

    private val JSONObject.shape get() = getJSONObject("input").getJSONArray("shape").let { sizes -> LongArray(sizes.length(), sizes::getLong) }
    private val JSONObject.reach get() = shape.last().toInt()

    private fun JSONObject.output(name: String): Output {
        val output = getJSONObject("outputs").getJSONObject(name)
        val labels = output.getJSONArray("labels")
        val scale = output.getJSONArray("scale_zp")
        return Output(List(labels.length(), labels::getString), scale.getDouble(0).toFloat(), scale.getInt(1))
    }

    private fun Map<String, ByteArray>.checked(name: String, size: Int) =
        get(name)?.takeIf { it.size == size } ?: throw NpuMissing("ملف النموذج لا يطابق وصفه في words.json، ويجب أن يُستبدلا معًا")
}
