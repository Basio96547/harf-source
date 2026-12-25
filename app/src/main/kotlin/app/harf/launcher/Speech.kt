package app.harf.launcher

import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// الصوت إلى ما يقرؤه نموذج الكلام، ومخرجه إلى كلمات، بلا أندرويد حتى يُختبر.
// الملامح تطابق `AudioToMelSpectrogramPreprocessor` في NeMo، وإلا سمع النموذج غير ما تعلّمه.

const val HERTZ = 16_000
private const val HOP = 160
private const val WINDOW = 400
private const val FFT = 512
private const val MELS = 80
/** أطول ما يدخل النموذج: 10.24 ثانية. */
private const val FRAMES = 1024
private const val WHOLE = FRAMES * HOP
const val FEATURES = FRAMES * MELS
/** كل خطوة من مخرجه ثماني نوافذ، أي 80 جزءًا من الألف. */
private const val STEP = HOP * 8
const val STEPS = FRAMES / 8
/** بعد سكتة كهذه انتهى كلامك. */
private const val PAUSE = HERTZ * 13 / 10
/** لم يُسمع شيء حتى الآن. */
private const val NOTHING = HERTZ * 7

/** القيمة = [scale] × (البايت − [zero]). */
class Scale(val scale: Float, val zero: Int) {
    fun put(value: Float) = (value / scale + zero).roundToInt().coerceIn(0, 255).toByte()
}

/** لوغاريتم طاقة ثمانين نطاقًا كل 10 أجزاء من الألف في [sound] بدءًا من [start]. النافذة التي اكتمل صوتها لا تُحسب مرتين. */
class Features(private val sound: FloatArray, val start: Int = 0) {
    private val rows = FloatArray(FRAMES * MELS)
    private var done = 0
    private val re = FloatArray(FFT)
    private val im = FloatArray(FFT)
    private val power = FloatArray(FFT / 2 + 1)

    /** عدد النوافذ في أول [size] عينة، بعد حساب ما نقص منها. */
    fun read(size: Int): Int {
        val count = min(size / HOP, FRAMES)
        for (row in done until count) row(size, row)
        // آخر نافذتين تنتظران صوتًا لم يصل بعد، فتُحسبان ثانية حين يصل.
        done = max(done, min(count, (size - FFT / 2) / HOP).coerceAtLeast(0))
        return count
    }

    /** [count] نافذة مطبّعة على الجملة نفسها، وما بعدها صفر. */
    fun fill(count: Int, scale: Scale, into: ByteBuffer) {
        into.clear()
        val mean = FloatArray(MELS)
        val spread = FloatArray(MELS)
        for (band in 0 until MELS) {
            var sum = 0.0
            for (row in 0 until count) sum += rows[row * MELS + band]
            val middle = sum / count
            var square = 0.0
            for (row in 0 until count) square += (rows[row * MELS + band] - middle).let { it * it }
            mean[band] = middle.toFloat()
            spread[band] = (sqrt(square / (count - 1)) + 1e-5).toFloat()
        }
        for (row in 0 until count) for (band in 0 until MELS) into.put(scale.put((rows[row * MELS + band] - mean[band]) / spread[band]))
        val silence = scale.put(0f)
        while (into.hasRemaining()) into.put(silence)
        into.flip()
    }

    private fun row(size: Int, row: Int) {
        val from = row * HOP - FFT / 2
        for (i in 0 until FFT) {
            val at = from + i
            val shape = if (i in EDGE until EDGE + WINDOW) HANN[i - EDGE] else 0f
            re[i] = if (at !in 0 until size) 0f else shape * (sound[start + at] - if (at == 0) 0f else .97f * sound[start + at - 1])
            im[i] = 0f
        }
        fourier(re, im)
        for (i in power.indices) power[i] = re[i] * re[i] + im[i] * im[i]
        for (band in 0 until MELS) {
            var sum = 0f
            val weights = BANK[band]
            for (i in weights.weight.indices) sum += weights.weight[i] * power[weights.from + i]
            rows[row * MELS + band] = ln(sum + QUIET)
        }
    }

    private class Band(val from: Int, val weight: FloatArray)

    private companion object {
        const val EDGE = (FFT - WINDOW) / 2
        val QUIET = 2f.pow(-24)
        val HANN = FloatArray(WINDOW) { (.5 - .5 * cos(2 * PI * it / (WINDOW - 1))).toFloat() }

        /** مثلثات Slaney كما في librosa: متساوية العرض حتى 1000 هرتز، ثم لوغاريتمية. */
        val BANK: List<Band> = run {
            val bend = ln(6.4) / 27
            fun mel(hertz: Double) = if (hertz < 1000) hertz * 3 / 200 else 15 + ln(hertz / 1000) / bend
            fun hertz(mel: Double) = if (mel < 15) mel * 200 / 3 else 1000 * exp(bend * (mel - 15))
            val edges = DoubleArray(MELS + 2) { hertz(mel(HERTZ / 2.0) * it / (MELS + 1)) }
            List(MELS) { band ->
                val (low, top, high) = edges.slice(band..band + 2)
                val all = FloatArray(FFT / 2 + 1) {
                    val at = it * HERTZ.toDouble() / FFT
                    (max(0.0, min((at - low) / (top - low), (high - at) / (high - top))) * 2 / (high - low)).toFloat()
                }
                val from = all.indexOfFirst { it > 0 }
                Band(from, all.copyOfRange(from, all.indexOfLast { it > 0 } + 1))
            }
        }

        val COS = FloatArray(FFT / 2) { cos(2 * PI * it / FFT).toFloat() }
        val SIN = FloatArray(FFT / 2) { -sin(2 * PI * it / FFT).toFloat() }

        fun fourier(re: FloatArray, im: FloatArray) {
            var to = 0
            for (i in 1 until FFT) {
                var bit = FFT shr 1
                while (to and bit != 0) { to = to xor bit; bit = bit shr 1 }
                to = to or bit
                if (i < to) {
                    re[i] = re[to].also { re[to] = re[i] }
                    im[i] = im[to].also { im[to] = im[i] }
                }
            }
            var half = 1
            while (half < FFT) {
                for (start in 0 until FFT step half * 2) for (k in 0 until half) {
                    val turn = k * (FFT / 2 / half)
                    val (a, b) = start + k to start + k + half
                    val x = re[b] * COS[turn] - im[b] * SIN[turn]
                    val y = re[b] * SIN[turn] + im[b] * COS[turn]
                    re[b] = re[a] - x; im[b] = im[a] - y
                    re[a] += x; im[a] += y
                }
                half *= 2
            }
        }
    }
}

/** كلمة سُمعت، ومن أي خطوة إلى أي خطوة نُطقت. */
class Heard(val text: String, val from: Int, val to: Int)

/** بداية كل كلمة في رموز النموذج. */
private const val START = '▁'
/** ما يُغفر لكل حرف في الاسم المعروف. جُرّب من 0.6 إلى 2: دون هذا يفوته اسم قيل، وفوقه يكتب اسمًا لم يُقل. */
private const val PARDON = .8f

/** رموز النموذج، وبعدها رمز واحد معناه «لا حرف». [scale] درجة واحدة من مخرجه. */
class Speller(private val pieces: List<String>, private val scale: Float) {
    private val width = pieces.size + 1
    private val letters = pieces.map(::lettersOf)
    /** ما لا يُكتب في اسم: لا حرف، وتشكيل، وترقيم. */
    private val silent = pieces.indices.filter { letters[it].isEmpty() } + pieces.size
    /** «أ» و«ا» حرف واحد عند المقارنة، فتجتمع رموزهما. */
    private val spelled = pieces.indices.filter { letters[it].isNotEmpty() }.groupBy { letters[it] }
    private val longest = spelled.keys.maxOf(String::length)

    /** الأرجح عند كل خطوة، بلا أي ترجيح. */
    fun words(scores: ShortArray, steps: Int): List<Heard> {
        val best = IntArray(steps) { step -> (0 until width).maxBy { scores.at(step, it) } }
        val words = ArrayList<Heard>()
        val word = StringBuilder()
        var (from, to) = 0 to 0
        fun end() {
            // يكتبهما أحيانًا معًا لصوت واحد.
            if (word.isNotEmpty()) words += Heard(word.toString().replace("ةه", "ة"), from, to)
            word.clear()
        }
        for (step in 0 until steps) {
            val piece = best[step]
            if (piece == pieces.size) continue
            if (step > 0 && best[step - 1] == piece) { to = step; continue }
            for (c in pieces[piece]) if (c == START) end() else {
                if (word.isEmpty()) from = step
                word.append(c)
            }
            to = step
        }
        end()
        return words
    }

    /**
     * [words] بعد أن تحل فيها أسماء من [known] محل ما يشبهها صوتًا، لا كتابة: يُسأل النموذج نفسه كم يحتمل الصوتُ في ذلك الموضع الاسمَ
     * بدل ما كتبه.
     */
    fun prefer(scores: ShortArray, steps: Int, words: List<Heard>, known: List<Name>): List<Heard> {
        if (words.isEmpty() || known.isEmpty()) return words
        val odds = Array(steps) { step -> likely(scores, step) }
        class Swap(val first: Int, val last: Int, val name: Name, val gain: Float)
        val swaps = ArrayList<Swap>()
        for (first in words.indices) for (last in first until min(first + 3, words.size)) {
            val written = (first..last).sumOf { words[it].text.length + 1 }
            val from = if (first == 0) 0 else words[first - 1].to + 1
            val to = if (last == words.lastIndex) steps - 1 else words[last + 1].from - 1
            var best: Swap? = null
            for (name in known) {
                // ما بعُد طوله عن المكتوب لا يُشبهه، فلا يُحسب.
                if (abs(name.length - written) > 2 + written / 3) continue
                val allowed = PARDON * name.length
                val cost = name.cost(odds, from, to, allowed)
                if (cost < allowed && allowed - cost > (best?.gain ?: 0f)) best = Swap(first, last, name, allowed - cost)
            }
            best?.let(swaps::add)
        }
        val taken = arrayOfNulls<Swap>(words.size)
        for (swap in swaps.sortedByDescending { it.gain }) if ((swap.first..swap.last).all { taken[it] == null }) for (i in swap.first..swap.last) taken[i] = swap
        return words.indices.mapNotNull { i ->
            val swap = taken[i] ?: return@mapNotNull words[i]
            // «على» و«علي» سواء عند المقارنة، فيبقى ما كتبه النموذج.
            if (lettersOf(words.subList(swap.first, swap.last + 1).joinToString("") { START + it.text }) == swap.name.letters) return@mapNotNull words[i]
            if (swap.first == i) Heard(swap.name.text, words[swap.first].from, words[swap.last].to) else null
        }
    }

    /** [text] كما يُكتب، بكل طريقة تقسّمه رموز النموذج. وnull لما فيه حرف لا يعرفه. */
    fun name(text: String): Name? {
        val letters = lettersOf(START + text.replace(' ', START))
        val ends = List(letters.length) { from -> (from + 1..min(from + longest, letters.length)).filter { letters.substring(from, it) in spelled } }
        val reaches = BooleanArray(letters.length + 1).also { it[letters.length] = true }
        for (i in letters.indices.reversed()) reaches[i] = ends[i].any { reaches[it] }
        if (!reaches[0]) return null
        return Name(text, letters, letters.indices.flatMap { from -> ends[from].filter { reaches[it] }.map { to -> Edge(from, to, spelled.getValue(letters.substring(from, to)).toIntArray()) } })
    }

    /** كم يخسر كل رمز عند [step] أمام أرجحها. */
    private fun likely(scores: ShortArray, step: Int): FloatArray {
        val top = (0 until width).maxOf { scores.at(step, it) }
        return FloatArray(width + 1) { if (it == width) silent.minOf { one -> (top - scores.at(step, one)) * scale } else (top - scores.at(step, it)) * scale }
    }

    private fun ShortArray.at(step: Int, piece: Int) = this[step * width + piece].toInt() and 0xFFFF

    class Edge(val from: Int, val to: Int, val pieces: IntArray)

    class Name(val text: String, val letters: String, private val edges: List<Edge>) {
        val length = letters.length

        /** أقل خسارة إن كان ما بين [from] و[to] هو هذا الاسم وحده، ويتوقف الحساب بعد [limit]. */
        fun cost(odds: Array<FloatArray>, from: Int, to: Int, limit: Float): Float {
            val far = Float.MAX_VALUE / 4
            // `rest[i]`: قيل i حرفًا وسكت بعدها. و`on[e]`: الرمز e يُنطق الآن.
            var rest = FloatArray(length + 1) { if (it == 0) 0f else far }
            var on = FloatArray(edges.size) { far }
            for (step in from..to) {
                val now = odds[step]
                val quiet = now[now.lastIndex]
                val said = FloatArray(length + 1) { far }
                for (e in edges.indices) said[edges[e].to] = min(said[edges[e].to], on[e])
                val nextOn = FloatArray(edges.size) { e ->
                    val edge = edges[e]
                    // رمزان مختلفان قد يتلاصقان، والرمز نفسه مرتين لا بد بينهما من سكتة.
                    min(on[e], min(rest[edge.from], said[edge.from])) + edge.pieces.minOf { now[it] }
                }
                val nextRest = FloatArray(length + 1) { min(rest[it], said[it]) + quiet }
                rest = nextRest
                on = nextOn
                if (min(rest.min(), on.minOrNull() ?: far) >= limit) return far
            }
            return min(rest[length], edges.indices.filter { edges[it].to == length }.minOf { on[it] })
        }
    }
}

/** بلا تشكيل ولا ترقيم، وأشكال الحرف الواحد حرف واحد، وتبقى بدايات الكلمات. */
private fun lettersOf(piece: String) = piece.split(START).joinToString(START.toString()) { normalize(it).replace(" ", "").replace("ء", "") }

/** ما يُنتظر أن يُقال: أفعال الأوامر وما تعمل فيه، و[apps] المثبتة كما تُنطق. */
fun expectedWords(apps: List<String>): List<String> {
    val called = SPOKEN_APPS.filter { name -> bestMatches(name, apps) { it }.let { it.close && it.found.isNotEmpty() } } + apps.filter { app -> app.any { it in 'ء'..'ي' } }
    return (ORDERS + called + called.filterNot { it.startsWith("ال") || ' ' in it }.map { "ال$it" }).distinct()
}

/** أسماء [people] كلمة كلمة، وما يلتصق بها: «بأحمد» و«لأحمد». */
fun expectedPeople(people: List<String>): List<String> = people.asSequence().flatMap { it.split(' ') }
    .filter { word -> word.length >= 3 && word.all { it in 'ء'..'ي' } }.distinct().flatMap { listOf(it, "ب$it", "ل$it") }.toList()

/** لا يُبحث في جهات الاتصال إلا والكلام عن اتصال أو رسالة، فلا يصير اسم تطبيق اسم شخص. */
private val REACHING = Regex("(^| )[وباتين]?(تصل|دق|رن|كلم|حاكي|احكي|خابر|هاتف|تلفن|مكالمه|اتصال|الاتصال|طلب|رسل|رساله|بعت|بعث|مسج|دز|طرش|راسل|بلغ|خبر|قول|قل|رد|جاوب|طمن)(ي|لي)?( |$)")

private val ORDERS = """
    اتصل، دق، رن، كلم، ارسل، ابعت، اكتب، رسالة، قول، افتح، شغل، طفي، سكر، وقف، كمل، اكتم، ارفع، اخفض، علي، وطي، زيد، نزل، ابحث، دور، وديني، خذني، الطريق، صحيني، ذكرني، منبه، مؤقت، الساعة، دقيقة، دقايق، ساعة، بكرا،
    الكشاف، الفلاش، الواي فاي، البلوتوث، البيانات، الداتا، وضع الطيران، الوضع الليلي، الوضع الداكن، الوضع الفاتح، عدم الإزعاج، الصامت، الهزاز، الصوت، السطوع، الإضاءة، الشاشة، الأغنية، الكاميرا، الإعدادات
""".split('،').map(String::trim)

private val SPOKEN_APPS = """
    واتساب، يوتيوب، انستقرام، انستا، سناب شات، سناب، تيك توك، تليجرام، فيسبوك، ماسنجر، تويتر، جيميل، كروم، خرائط، نتفليكس، شاهد، سبوتيفاي، أنغامي، زووم، تيمز، ديسكورد، لينكد إن، بينترست، شازام، أمازون، نون، شي إن، تيمو،
    جاهز، هنقرستيشن، كريم، أوبر، مرسول، توكلنا، أبشر، ببجي، تريند، ترجمة، درايف، كلود، شيزوكو
""".split('،').map(String::trim)

/** ما فُهم حتى الآن. [done] حين انتهى الكلام، و[text] فارغ إن لم يُسمع شيء. */
class Told(val text: String, val done: Boolean)

/**
 * يقرأ [sound] وهو يُسجَّل. كلام أطول من نافذة النموذج يُثبَّت عند أطول سكتة فيه، وتبدأ النافذة بعدها.
 * [run] تأخذ عدد النوافذ وملامحها، وتعيد درجات النموذج.
 */
class Dictation(private val sound: FloatArray, private val speller: Speller, words: List<String>, people: List<String>, private val run: (count: Int, features: Features) -> ShortArray) {
    private val words = words.mapNotNull(speller::name)
    private val all = this.words + people.mapNotNull(speller::name)
    private var kept = ""
    private var start = 0
    private var features = Features(sound)

    /** ما قيل في أول [size] عينة من التسجيل كله. */
    fun read(size: Int): Told {
        val here = min(size - start, WHOLE)
        val count = features.read(here)
        if (count < 2) return Told(kept, false)
        val scores = run(count, features)
        val steps = (count + 7) / 8
        val heard = speller.words(scores, steps).let { speller.prefer(scores, steps, it, words) }
            .let { if (REACHING.containsMatchIn(normalize(kept + ' ' + it.text))) speller.prefer(scores, steps, it, all) else it }
        val text = "$kept ${heard.text}".trim()
        val quiet = here - (heard.lastOrNull()?.let { (it.to + 1) * STEP } ?: 0)
        val done = if (text.isEmpty()) quiet > NOTHING else quiet > PAUSE
        if (done || size == sound.size) return Told(text, true)
        if (here == WHOLE) {
            // آخر كلمة قد تكون مقطوعة، فلا يُقطع بعدها.
            val cut = heard.zipWithNext().withIndex().filter { it.value.second.from > steps / 2 }.maxByOrNull { (_, pair) -> pair.second.from - pair.first.to }?.index
            kept = "$kept ${heard.take((cut ?: heard.lastIndex) + 1).text}".trim()
            start += if (cut == null) WHOLE else (heard[cut].to + heard[cut + 1].from + 1) / 2 * STEP
            features = Features(sound, start)
        }
        return Told(text, false)
    }

    private val List<Heard>.text get() = joinToString(" ") { it.text }.trimEnd('.', '،')
}
