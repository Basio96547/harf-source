package app.harf.launcher

import java.nio.ByteBuffer
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** سعة الشبكة، وهي أبعاد `habit.onnx` نفسها. */
const val NET_APPS = 128
const val NET_INPUTS = 3 * NET_APPS + 24 + 7 + 2

// صفوف المدخلات: التطبيق السابق، والذي قبله، وأثر كل تطبيق فُتح حديثًا، ثم الساعة واليوم، وبداية جلسة جديدة، وثابت.
private const val BEFORE = NET_APPS
private const val TRACE = 2 * NET_APPS
private const val HOUR = 3 * NET_APPS
private const val DAY = HOUR + 24
private const val FRESH = DAY + 7
private const val ALWAYS = FRESH + 1

/** فتحتان بينهما أكثر من هذا ليستا عادة واحدة. */
const val CHAIN_SECONDS = 30 * 60L
private const val DAY_SECONDS = 24 * 3600L
/** عادة مضى عليها هذا القدر يضعف وزنها إلى النصف. */
private const val HALF_LIFE = 14f * DAY_SECONDS
private const val RATE = .3f

/** فتح تطبيق، والوقت بالثواني. */
class Opening(val time: Long, val app: String)

/**
 * شبكة من طبقة واحدة تتعلم من [openings]: ماذا يُفتح بعد ماذا، وفي أي ساعة.
 * التعلّم حساب قصير هنا، أما الدرجات التي تُرتَّب بها التطبيقات فيحسبها معالج الذكاء من [context] و[weights].
 */
class HabitNet(openings: List<Opening>, private val zone: TimeZone = TimeZone.getDefault()) {
    /** الأكثر فتحًا أولًا. */
    val apps = openings.groupingBy { it.app }.eachCount().entries.sortedByDescending { it.value }.take(NET_APPS).map { it.key }
    private val slots: IntArray
    private val times: LongArray
    private val rows = Array(NET_INPUTS) { FloatArray(apps.size) }

    init {
        val slot = apps.withIndex().associate { it.value to it.index }
        val known = openings.filter { it.app in slot }
        slots = IntArray(known.size) { slot.getValue(known[it].app) }
        times = LongArray(known.size) { known[it].time }
        learn()
    }

    private fun learn() {
        val fade = FloatArray(times.size) { .5f.pow((times.last() - times[it]) / HALF_LIFE) }
        // البداية: الأكثر فتحًا حديثًا أولى، وما فتحته قبل قليل أقرب، والتطبيق الذي خرجت منه للتو أبعد.
        val share = FloatArray(apps.size) { .5f }
        for (i in slots.indices) share[slots[i]] += fade[i]
        for (app in apps.indices) {
            rows[ALWAYS][app] = ln(share[app])
            rows[TRACE + app][app] = 2.5f
            rows[app][app] = -5f
        }
        // ثم يصحّح كل فتح ما توقعته الشبكة قبله، والسجل القصير يُراجع مرات، فتُحفظ عادة الأيام الأولى بسرعة.
        val moved = Array(NET_INPUTS) { FloatArray(apps.size) { .5f } }
        repeat((2000 / slots.size.coerceAtLeast(1)).coerceIn(1, 3)) {
            for (i in slots.indices) correct(i, fade[i], moved)
        }
        // حول الصفر، حتى تأخذ الأوزان كلها أدق ما يسعه البايت.
        val middle = rows[ALWAYS].run { (max() + min()) / 2 }
        for (app in apps.indices) rows[ALWAYS][app] -= middle
    }

    /** خطوة كل وزن تصغر كلما تكرر تصحيحه، ومجموع ما صُحّح في [moved]. */
    private fun correct(i: Int, importance: Float, moved: Array<FloatArray>) {
        val input = inputs(i, times[i])
        val error = scores(input)
        val top = error.max()
        for (app in error.indices) error[app] = exp(error[app] - top)
        val sum = error.sum()
        for (app in error.indices) error[app] = (error[app] / sum - if (app == slots[i]) 1 else 0) * importance
        for (row in input.indices) if (input[row] > 0 && row !in TRACE until HOUR) for (app in error.indices) {
            val slope = error[app] * input[row]
            moved[row][app] += slope * slope
            rows[row][app] -= RATE * slope / sqrt(moved[row][app])
        }
    }

    /** ما تراه الشبكة في الوقت [now] وقد سبقته [count] فتحة. كل مدخل بين 0 و1. */
    private fun inputs(count: Int, now: Long) = FloatArray(NET_INPUTS).also { input ->
        fun chained(i: Int, until: Long) = i >= 0 && until - times[i] <= CHAIN_SECONDS
        if (chained(count - 1, now)) {
            input[slots[count - 1]] = 1f
            if (chained(count - 2, times[count - 1])) input[BEFORE + slots[count - 2]] = 1f
        } else input[FRESH] = 1f
        for (back in minOf(count, 20) downTo 1) input[TRACE + slots[count - back]] = .8f.pow(back - 1)

        val local = now + zone.getOffset(now * 1000) / 1000
        val hour = local.mod(DAY_SECONDS) / 3600f - .5f
        // الساعات المجاورة تشارك، فعادة السابعة تظهر في السادسة والنصف.
        for (h in 0 until 24) input[HOUR + h] = (.5f - abs(hour - h).let { minOf(it, 24 - it) } / 4).coerceAtLeast(0f)
        input[DAY + (local / DAY_SECONDS).mod(7)] = .3f
        input[ALWAYS] = 1f
    }

    private fun scores(input: FloatArray) = FloatArray(apps.size).also { sum ->
        for (row in input.indices) if (input[row] > 0) for (app in sum.indices) sum[app] += input[row] * rows[row][app]
    }

    /** للمقارنة في الاختبارات وحدها: ما يجب أن يصل إليه معالج الذكاء. */
    internal fun reference(now: Long) = scores(inputs(times.size, now))

    fun context(now: Long): ByteBuffer = ByteBuffer.allocateDirect(NET_INPUTS).also { bytes ->
        for (value in inputs(times.size, now)) bytes.put((value * 255).roundToInt().toByte())
        bytes.rewind()
    }

    /** بايت لكل وزن، منسوبًا إلى أكبرها: القسمة على رقم واحد لا تغيّر الترتيب، ومقياس الملف ثابت. */
    val weights: ByteBuffer by lazy {
        val largest = rows.maxOf { row -> row.maxOf(::abs) }
        ByteBuffer.allocateDirect(NET_INPUTS * NET_APPS).also { bytes ->
            for (row in rows) for (app in 0 until NET_APPS) bytes.put((128 + (row.getOrElse(app) { 0f } / largest * 127).roundToInt()).toByte())
            bytes.rewind()
        }
    }
}
