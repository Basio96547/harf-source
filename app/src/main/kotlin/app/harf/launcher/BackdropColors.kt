package app.harf.launcher

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

private const val HUES = 24

/** لصورة بلا ألوان تقريبًا. */
private val Amber = Color(0xFFE8A35C)

private fun Bitmap.samples(rows: IntRange) = sequence {
    for (y in rows) for (x in 0 until MAP_COLUMNS) yield(Color(getPixel(x * width / MAP_COLUMNS, y * height / MAP_ROWS)))
}

private fun Color.lab() = convert(ColorSpaces.Oklab)
private fun contrast(a: Float, b: Float) = (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)

/** أبرز لون في الصورة، ويُفضَّل البعيد عن لون ما خلف الساعة حتى يتميز عنه. */
fun Bitmap.vividColor(): Color {
    val weights = FloatArray(HUES)
    val best = arrayOfNulls<Color>(HUES)
    val behind = samples(0 until 16).map { it.lab() }.toList()
    val (backA, backB) = behind.map { it.green }.average().toFloat() to behind.map { it.blue }.average().toFloat()
    for (color in samples(0 until 48)) {
        val lab = color.lab()
        val chroma = hypot(lab.green, lab.blue)
        if (chroma < .05f || lab.red < .25f) continue
        val hue = ((atan2(lab.blue, lab.green) / (2 * PI) + 1) * HUES).toInt() % HUES
        weights[hue] += chroma * (.05f + hypot(lab.green - backA, lab.blue - backB))
        if (best[hue].let { it == null || it.lab().let { b -> hypot(b.green, b.blue) } < chroma }) best[hue] = color
    }
    return best[weights.indices.maxBy { weights[it] }] ?: Amber
}

/** أصعب درجة خلف نص في هذه الصفوف: الأفتح للنص الفاتح والأغمق للداكن. */
private fun Bitmap.hardest(rows: IntRange, light: Boolean): Color {
    val sorted = samples(rows).sortedBy { it.luminance() }.toList()
    return sorted[(sorted.lastIndex * if (light) .04f else .96f).toInt()]
}

fun Bitmap.clockArea(light: Boolean) = hardest(0 until 18, light)

/** ما خلف الساعة والشاشة خافتة. */
fun Bitmap.dimArea() = Color.Black.copy(alpha = DIM).compositeOver(hardest(0 until 18, light = false))

private const val MAP_COLUMNS = 24
private const val MAP_ROWS = 48

/** فوق هذا السطوع يكون الداكن أوضح من الأبيض. */
private const val DARK_INK_OVER = .22f
val Color.isBright get() = luminance() > DARK_INK_OVER

/** ألوان الصورة كما تظهر عبر الزجاج، في شبكة صغيرة تكفي لاختيار لون الكتابة. */
fun Bitmap.colorMap() = samples(0 until MAP_ROWS).map { lerp(it, Color.White, .06f) }.toList()

/** متوسط اللون خلف مستطيل من الشاشة، وأبعاده نسب من 0 إلى 1. */
fun Backdrop.tone(part: Rect): Color {
    fun cells(from: Float, to: Float, count: Int): IntRange {
        val first = (from * count).toInt().coerceIn(0, count - 1)
        return first..(to * count).toInt().coerceIn(first, count - 1)
    }
    val columns = cells(part.left, part.right, MAP_COLUMNS)
    val behind = cells(part.top, part.bottom, MAP_ROWS).flatMap { y -> columns.map { x -> map[y * MAP_COLUMNS + x] } }
    fun mean(channel: (Color) -> Float) = behind.sumOf { channel(it).toDouble() }.toFloat() / behind.size
    return Color(mean(Color::red), mean(Color::green), mean(Color::blue))
}

/** يُفتَّح اللون أو يُغمَّق بأقل قدر يجعله مقروءًا فوق [behind]. */
fun Color.readableOver(behind: Color, light: Boolean): Color {
    val end = if (light) Color.Black else Color.White
    return (0..20).map { lerp(this, end, it / 20f) }.firstOrNull { contrast(it.luminance(), behind.luminance()) >= 4.5f } ?: end
}
