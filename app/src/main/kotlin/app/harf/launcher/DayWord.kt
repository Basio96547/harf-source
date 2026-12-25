package app.harf.launcher

import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.clipRect

/**
 * الكلمة عن يمين الكشيدة وعن يسارها، من الأحد إلى السبت، وكل جزء ينتهي بكشيدة الخط نفسه.
 * الكشيدة بعد حرف يتصل بما يليه، فلا تأتي بعد ألف أو راء.
 */
private val Days = listOf(
    "الأحـ" to "ـد", "الاثنـ" to "ـين", "الثـ" to "ـلاثاء", "الأربـ" to "ـعاء", "الخمـ" to "ـيس", "الجمـ" to "ـعة", "السـ" to "ـبت",
)

// قياسات كشيدة خط Rakkas نسبةً إلى حجمه: على ميلها وسماكتها رُسمت كل حروفه، فأي اختلاف يظهر كسرًا.
private const val SLOPE = .106f
private const val STROKE = .146f
private const val LENGTH = .3f
/** ميل قطّة القلم في طرفيها. */
private const val NIB = .38f

/** خط الكشيدة المستقيم: حافته العليا تمر بالنقطة ([x], [y]) بميل حروف الخط. */
class Kashida(private val x: Float, private val y: Float, val thick: Float, val start: Float, val end: Float) {
    private fun top(at: Float) = y - (at - x) * SLOPE

    /** جزء من الخط، وطرفاه مائلان بمقدار [lean]. اتجاه الرسم كاتجاه حروف الخط، وإلا فُرّغ موضع التداخل. */
    fun part(right: Float, left: Float, lean: Float = 0f) = Path().apply {
        moveTo(left + lean, top(left + lean))
        lineTo(right + lean, top(right + lean))
        lineTo(right - lean, top(right - lean) + thick)
        lineTo(left - lean, top(left - lean) + thick)
        close()
    }

    fun raised(by: Float) = Kashida(x, y - by, thick, start, end)
}

/** اسم اليوم بخط الرقعة وكشيدته ممدودة، ومبدأ إحداثياته أعلى يساره. */
class DayWord(val letters: Path, val kashida: Kashida) {
    val bounds = RectF().also { letters.computeBounds(it, true) }

    /** ما يقع من الكلمة بين عمودين. */
    fun between(left: Float, right: Float) = letters.slice(left, right).let { part -> RectF().also { part.computeBounds(it, true) } }
}

private fun Path.slice(left: Float, right: Float) = Path().also {
    it.addRect(left, -1e4f, right, 1e4f, Path.Direction.CW)
    it.op(this, Path.Op.INTERSECT)
}

/** أعلى الوصلة وأسفلها عند العمود [x]: أسفل جزء فيه، فالنقاط قد تعلوها. */
private fun Path.joint(x: Float): RectF {
    val outline = PathMeasure(slice(x, x + 1), true)
    var lowest = RectF(0f, -1e4f, 0f, -1e4f)
    do {
        val piece = Path()
        if (!outline.getSegment(0f, outline.length, piece, true)) continue
        val box = RectF().also { piece.computeBounds(it, true) }
        if (box.bottom > lowest.bottom) lowest = box
    } while (outline.nextContour())
    return lowest
}

/** [day] بترقيم [java.util.Calendar.DAY_OF_WEEK]، و[width] العرض الذي تملؤه الكلمة. */
fun dayWord(day: Int, font: Typeface, size: Float, width: Float): DayWord {
    val paint = Paint().apply { typeface = font; textSize = size }
    fun outline(text: String) = Path().also { paint.getTextPath(text, 0, text.length, 0f, 0f, it) }
    fun Path.box() = RectF().also { computeBounds(it, true) }

    val (first, last) = Days[day - 1]
    val right = outline(first)
    val left = outline(last)
    left.offset(-left.box().left, 0f)
    right.offset(width - right.box().right, 0f)

    // طرف الكشيدة اليمنى السفلي وطرف اليسرى العلوي هما أول ما يُقاس، ثم يُوضعان على خط واحد.
    val from = right.box().left + size * .004f
    val to = left.box().right - size * .008f
    val line = left.joint(to).top
    right.offset(0f, line + STROKE * size - (from - to) * SLOPE - right.joint(from).bottom)
    val kashida = Kashida(to, line, STROKE * size, start = from + LENGTH * size, end = to - LENGTH * size)
    val inside = size * .08f
    // مسارات متراكبة لا مدمجة: الدمج يقرّب المنحنيات فتفقد الحواف حدّتها.
    val letters = Path(right).apply {
        addPath(left)
        addPath(kashida.part(from + inside, to - inside))
    }
    val top = letters.box().top
    letters.offset(0f, -top)
    return DayWord(letters, kashida.raised(top))
}

/**
 * الكشيدة تمتلئ بلون الخلفية من أول النهار إلى آخره، و[passed] ما مضى منه.
 * [written] من 0 إلى 1: تُكتب الكلمة من اليمين ثم يجري اللون في كشيدتها.
 */
@Composable
fun DayWordCanvas(word: DayWord, modifier: Modifier, ink: () -> Color, accent: () -> Color, passed: Float, written: () -> Float) {
    Canvas(modifier) {
        val pen = (written() / .7f).coerceAtMost(1f)
        clipRect(left = size.width * (1 - pen)) { drawPath(word.letters.asComposePath(), ink()) }
        val line = word.kashida
        val lean = line.thick * NIB / 2
        val first = line.start - lean
        val edge = first - (first - line.end) * passed * ((written() - .5f) / .5f).coerceAtLeast(0f)
        if (edge < first) drawPath(line.part(first, edge, lean).asComposePath(), accent())
    }
}
