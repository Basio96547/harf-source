package app.harf.launcher

import java.nio.ByteBuffer
import kotlin.math.exp

// قراءة النصوص بنموذجي الأوامر والإشعارات: ما يدخل إليهما وما يخرج منهما، بلا أندرويد حتى يُختبر.
// التوحيد والفك هنا يطابقان `src/runtime.py` عند التدريب حرفًا بحرف، وإلا قرأ النموذج غير ما تعلّمه.

/** صف كل حرف في المدخل هو مكانه هنا: أولها ما لا يُعرف، و`0` كل الأرقام، والوجه كل الرموز التعبيرية. */
internal const val CHANNELS = "\uFFFD ابتثجحخدذرزسشصضطظعغفقكلمنهوي0abcdefghijklmnopqrstuvwxyz?!,.:/-%\$@#\u263A|"
private const val UNKNOWN = '\uFFFD'
private const val FACE = '\u263A'

private val SAME = listOf(
    "أإآٱ" to 'ا', "ىئیې" to 'ي', "ؤۆ" to 'و', "ةۀہھە" to 'ه', "کگݣڪ" to 'ك', "چ" to 'ج', "ژ" to 'ز', "پ" to 'ب', "ڤ" to 'ف',
    "123456789٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹" to '0', "؟" to '?', "،؛;" to ',', "…" to '.', "\\" to '/', "–—" to '-', "٪" to '%', "€£﷼" to '$', "*" to '#',
).flatMap { (from, to) -> from.map { it to to } }.toMap()

/** null لما لا يُقرأ أصلًا: التشكيل والكشيدة والهمزة وعلامات الاتجاه. */
internal fun channelOf(code: Int): Char? {
    when (code) {
        in 0x0610..0x061A, 0x0621, 0x0640, in 0x064B..0x065F, 0x0670, in 0x06D6..0x06ED,
        in 0x200B..0x200F, in 0x202A..0x202E, in 0x2060..0x2069, 0xFE0E, 0xFE0F, 0xFEFF -> return null
        in 0x2600..0x27BF, in 0x2B00..0x2BFF -> return FACE
    }
    if (code > 0xFFFF) return if (code >= 0x1F000) FACE else UNKNOWN
    val c = code.toChar()
    val known = SAME[c] ?: c.lowercase().singleOrNull() ?: c
    return when {
        known in CHANNELS -> known
        c.isWhitespace() || code < 0x80 || code == 0x85 || c in "«»“”‘’·•" -> ' '
        else -> UNKNOWN
    }
}

/** النص كما يراه النموذج، و[at] مكان كل حرف منه في النص الأصلي حتى يُقتطع الاسم بكتابته الأصلية. */
class Normal(val text: String, val at: List<Int>)

fun normalOf(raw: String): Normal {
    val seen = StringBuilder()
    val at = ArrayList<Int>()
    var i = 0
    while (i < raw.length) {
        val code = raw.codePointAt(i)
        val c = channelOf(code)
        val last = seen.lastOrNull() ?: ' '
        if (c != null && !(c == last && (c == ' ' || c == FACE))) {
            seen.append(c)
            at += i
        }
        i += Character.charCount(code)
    }
    if (seen.endsWith(' ')) seen.setLength(seen.length - 1)
    // «ههههه» و«هه» كلمة واحدة، أما طول الرقم فله معنى.
    val kept = buildList {
        var start = 0
        while (start < seen.length) {
            var end = start
            while (end < seen.length && seen[end] == seen[start]) end++
            val once = end - start >= 3 && seen[start] != '0'
            for (one in start until if (once) start + 1 else end) add(one)
            start = end
        }
    }
    return Normal(kept.map(seen::get).joinToString(""), kept.map(at::get))
}

/** 255 في صف كل حرف وعند مكانه، وما عداه صفر. */
fun netInput(text: String, length: Int): ByteBuffer = ByteBuffer.allocateDirect(CHANNELS.length * length).also { bytes ->
    text.take(length).forEachIndexed { at, c -> bytes.put(CHANNELS.indexOf(c) * length + at, -1) }
}

/** العنوان يسبق النص ولا يأخذ أكثر من حصته. */
fun noticeText(title: String, text: String) = "${normalOf(title).text.take(24).trim()}|${normalOf(text).text}"

/** مخرج من النموذج. البايت يعود إلى قيمته بـ[scale] و[zero]، وهما من ملف الوصف لأنهما يتغيران مع كل تدريب. */
class Output(val labels: List<String>, private val scale: Float, private val zero: Int) {
    /** نصيب كل اسم من الاحتمال، عند الحرف [at] من [length]. */
    fun shares(bytes: ByteArray, at: Int = 0, length: Int = 1): FloatArray {
        val share = FloatArray(labels.size) { ((bytes[it * length + at].toInt() and 0xFF) - zero) * scale }
        val top = share.max()
        for (i in share.indices) share[i] = exp(share[i] - top)
        val sum = share.sum()
        for (i in share.indices) share[i] /= sum
        return share
    }
}

/** ما قد يُذكر داخل الأمر، بترتيب مخرج `tags`. */
enum class Slot(val says: String) { None(""), Contact("الاسم"), App("اسم التطبيق"), Time("الوقت أو الرقم"), Text("ما تقصده") }

/** [label] اسمه في ملف الوصف، و[says] يكمل «تم …» و«…؟». */
enum class Command(val label: String, val says: String, vararg val slots: Slot) {
    None("none", ""),
    Call("call", "الاتصال", Slot.Contact, Slot.Time),
    Message("message", "كتابة رسالة", Slot.Contact, Slot.Text),
    OpenApp("open_app", "فتح تطبيق", Slot.App),
    TorchOn("torch_on", "تشغيل الكشاف"),
    TorchOff("torch_off", "إطفاء الكشاف"),
    DndOn("dnd_on", "تشغيل عدم الإزعاج"),
    DndOff("dnd_off", "إيقاف عدم الإزعاج"),
    Vibrate("vibrate", "التحويل إلى الاهتزاز"),
    Sound("sound", "إعادة صوت الرنين"),
    Silent("silent", "كتم الرنين"),
    Wifi("wifi", "فتح إعداد الواي فاي"),
    Bluetooth("bluetooth", "فتح إعداد البلوتوث"),
    Data("data", "فتح إعداد البيانات"),
    Airplane("airplane", "فتح إعداد الطيران"),
    DarkOn("dark_on", "تشغيل الوضع الداكن"),
    DarkOff("dark_off", "إيقاف الوضع الداكن"),
    BrightUp("bright_up", "رفع الإضاءة"),
    BrightDown("bright_down", "خفض الإضاءة"),
    VolumeUp("vol_up", "رفع الصوت"),
    VolumeDown("vol_down", "خفض الصوت"),
    Alarm("alarm", "ضبط منبه", Slot.Time),
    Timer("timer", "ضبط مؤقت", Slot.Time),
    Play("play", "تشغيل آخر ما كنت تسمعه"),
    Pause("pause", "إيقاف ما يُشغَّل"),
    Next("next", "الانتقال إلى التالي"),
    Camera("camera", "فتح الكاميرا"),
    Search("search", "البحث في الويب", Slot.Text),
    Navigate("navigate", "فتح الطريق", Slot.Text),
}

/** أمر فُهم من كلامك. [slots] بكتابتك الأصلية، و[sure] خاطئة حين تقل الثقة عن الحد الذي حدده التدريب. */
class Order(val command: Command, val confidence: Float, val slots: Map<Slot, String>, val sure: Boolean) {
    /** الرسالة تكفيها جهة الاتصال، والبقية يكفيها أي مما تذكره. */
    val complete = command.slots.isEmpty() || if (command == Command.Message) Slot.Contact in slots else slots.isNotEmpty()
}

/** يفك مخرجي نموذج الأوامر. [length] أطول ما يقرؤه من الحروف. */
class OrderReader(val length: Int, val commands: Output, val tags: Output, private val confirmBelow: Float) {
    /** ما يدخل منه إلى النموذج. */
    fun seen(normal: String) = normal.take(length).trimEnd()

    fun read(raw: String, intent: ByteArray, tagged: ByteArray): Order {
        val normal = normalOf(raw)
        val seen = seen(normal.text)
        val shares = commands.shares(intent)
        val best = shares.indices.maxBy(shares::get)
        val command = Command.entries.find { it.label == commands.labels[best] } ?: Command.None
        var confidence = shares[best]
        val marks = List(seen.length) { tags.shares(tagged, it, length) }
        val spans = command.slots.mapNotNull { slot ->
            // نص الرسالة وما يُبحث عنه يبدآن بكلمة كاملة، وغيرهما قد تسبقه باء أو لام ليست منه.
            val span = spanOf(seen, marks, slot, cut = slot != Slot.Text || command == Command.Navigate) ?: return@mapNotNull null
            confidence = minOf(confidence, span.map { marks[it][slot.ordinal] }.average().toFloat())
            // ما زاد عن سعة النموذج من آخر الرسالة تابع لها.
            slot to if (slot == Slot.Text && span.last == seen.lastIndex) span.first..normal.text.lastIndex else span
        }.toMap().toMutableMap()
        if (command == Command.Call && spans.size == 2) spans -= if (spans.getValue(Slot.Time).count() > spans.getValue(Slot.Contact).count()) Slot.Contact else Slot.Time
        val said = spans.mapValues { (_, span) -> raw.substring(normal.at[span.first], normal.at.getOrElse(span.last + 1) { raw.length }).trim() }
        return Order(command, confidence, said, confidence >= confirmBelow)
    }
}

private val JOINED = setOf("ب", "ل", "لل", "ع", "عال")

/** أقوى كلمات متتابعة عُلّمت بـ[slot]. الكلمة تتبعه إن عُلّم نصف حروفها، والقصيرة يكفيها حرفان آخرهما آخرها. */
private fun spanOf(text: String, marks: List<FloatArray>, slot: Slot, cut: Boolean): IntRange? {
    val marked = marks.map { mark -> mark.indices.maxBy(mark::get) == slot.ordinal }
    val runs = ArrayList<IntRange>()
    var joins = false
    for (word in wordsOf(text)) {
        val hits = word.count(marked::get)
        val length = word.last - word.first + 1
        if (hits * 2 < length && !(length <= 5 && hits >= 2 && marked[word.last])) {
            joins = false
            continue
        }
        if (joins) runs[runs.lastIndex] = runs.last().first..word.last
        else {
            val start = word.first(marked::get)
            val before = text.substring(word.first, start)
            val known = before in JOINED || before == if (slot == Slot.Contact) "بال" else "ال"
            runs += (if (cut && known && word.last + 1 - start >= if (slot == Slot.Time) 1 else 2) start else word.first)..word.last
        }
        joins = true
    }
    return runs.maxByOrNull { run -> run.sumOf { marks[it][slot.ordinal].toDouble() } }
}

private fun wordsOf(text: String) = buildList {
    var start = 0
    for (word in text.split(' ')) {
        if (word.isNotEmpty()) add(start until start + word.length)
        start += word.length + 1
    }
}
