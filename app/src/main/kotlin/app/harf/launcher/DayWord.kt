package app.harf.launcher

import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp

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
/** ما يدخله الخط في كشيدتي النصفين وهو من لونهما. */
private const val INSIDE = .08f / LENGTH

/**
 * كلمة بخط الرقعة من نصفين، تمتد الكشيدة بينهما بأي طول.
 * مبدأ [right] أسفل طرف كشيدته، ومبدأ [left] أعلى طرف كشيدته، فيوضعان على خط واحد.
 */
class Stretch(first: String, last: String, font: Typeface, size: Float) {
    val thick = STROKE * size
    private val tail = LENGTH * size
    val right: Path
    val left: Path
    /** ما يأخذه كل نصف من العرض، بعد طرف كشيدته. */
    val rightWide: Float
    val leftWide: Float

    init {
        val paint = Paint().apply { typeface = font; textSize = size }
        fun outline(text: String) = Path().also { paint.getTextPath(text, 0, text.length, 0f, 0f, it) }
        right = outline(first)
        val from = right.box().left + size * .004f
        right.offset(-from, -right.joint(from).bottom)
        left = outline(last)
        val to = left.box().right - size * .008f
        left.offset(-to, -left.joint(to).top)
        rightWide = right.box().right
        leftWide = -left.box().left
    }

    /** ما يعلو به النصف الأيمن الأيسر. */
    fun rise(length: Float) = length * SLOPE

    /** مكان النصف الأيمن إن كان مبدأ الأيسر عند ([x], [y]) وبينهما [length]. */
    fun rightAt(x: Float, y: Float, length: Float) = Offset(x + length, y - rise(length) + thick)

    /** الخط بين النصفين، ويدخل في كشيدتيهما بقدر [into] من طولهما. */
    fun line(x: Float, y: Float, length: Float, into: Float = 1f): Line {
        fun point(at: Float) = Offset(x + at, y - rise(at))
        return Line(point(length + tail * into - thick * NIB), point(-tail * into), thick)
    }
}

/** اسم اليوم بخط الرقعة وكشيدته ممدودة، ومبدأ إحداثياته أعلى يساره. [letters] كله، و[right] و[left] نصفاه بلا [line]. */
class DayWord(val letters: Path, val right: Path, val left: Path, val line: Line) {
    val bounds = letters.box()

    /** ما يقع من الكلمة بين عمودين. */
    fun between(left: Float, right: Float) = letters.slice(left, right).box()
}

private fun Path.box() = RectF().also { computeBounds(it, true) }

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
    val (first, last) = Days[day - 1]
    val word = Stretch(first, last, font, size)
    val x = word.leftWide
    val length = width - x - word.rightWide
    val right = Path(word.right).apply { word.rightAt(x, 0f, length).let { offset(it.x, it.y) } }
    val left = Path(word.left).apply { offset(x, 0f) }
    // مسارات متراكبة لا مدمجة: الدمج يقرّب المنحنيات فتفقد الحواف حدّتها.
    val letters = Path(right).apply {
        addPath(left)
        addPath(word.line(x, 0f, length, INSIDE).path(lean = 0f).asAndroidPath())
    }
    val top = letters.box().top
    for (part in listOf(letters, right, left)) part.offset(0f, -top)
    return DayWord(letters, right, left, word.line(x, -top, length))
}

/** كلمة اليوم كما هي على القفل الآن، ليكمل [FallingLine] خطها حين تُترك. */
class WordLine {
    internal var word: DayWord? = null
    internal var place: LayoutCoordinates? = null
    /** كم كُتب من الخط، وكم امتلأ منه. */
    internal var drawn: () -> Float = { 1f }
    internal var passed: () -> Float = { 0f }
}

/** ما يتباعد به نصفا الكلمة حين يتركهما الخط. */
private val APART = 60.dp

/**
 * الكشيدة تمتلئ بلون الخلفية من أول النهار إلى آخره، و[passed] ما مضى منه.
 * [written] من 0 إلى 1: تُكتب الكلمة من اليمين ثم يجري اللون في كشيدتها.
 * وحين تُترك بقدر [left] يتباعد نصفاها، وينزل خطها وحده من [falls].
 */
@Composable
fun DayWordCanvas(word: DayWord, modifier: Modifier, ink: () -> Color, accent: () -> Color, passed: Float, falls: WordLine? = null, left: () -> Float = { 0f }, written: () -> Float) {
    fun pen() = (written() / .7f).coerceAtMost(1f)
    fun filled() = passed * ((written() - .5f) / .5f).coerceIn(0f, 1f)
    if (falls != null) SideEffect {
        falls.word = word
        falls.drawn = { ((word.line.right.x - word.bounds.right * (1 - pen())) / word.line.length).coerceIn(0f, 1f) }
        falls.passed = ::filled
    }
    Canvas(if (falls == null) modifier else modifier.onGloballyPositioned { falls.place = it }) {
        val gone = left()
        clipRect(left = size.width * (1 - pen()), right = size.width * 2, top = -size.height, bottom = size.height * 2) {
            if (gone <= 0f) return@clipRect drawPath(word.letters.asComposePath(), ink())
            val apart = APART.toPx() * smooth(gone / .4f)
            translate(apart, -apart / 3) { drawPath(word.right.asComposePath(), ink()) }
            translate(-apart, apart * 2 / 3) { drawPath(word.left.asComposePath(), ink()) }
        }
        if (gone <= 0f && filled() > 0f) drawPath(word.line.cut(0f, filled()).path(), accent())
    }
}
