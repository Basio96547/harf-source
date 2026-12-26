package app.harf.launcher

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.sin
import kotlinx.coroutines.delay

/** ميل قطّة القلم في طرفي الخط، نسبةً إلى سماكته. */
const val NIB = .19f

/**
 * خط واحد يمر بحرف كله: كشيدة كلمة اليوم على القفل، ثم رف التطبيقات، ثم الحد في اللوحة، ثم سطر الحروف في الدرج.
 * [right] و[left] أعلى طرفيه، و[thick] سماكته نازلًا منهما.
 */
data class Line(val right: Offset, val left: Offset, val thick: Float) {
    val length get() = right.x - left.x
    val bounds get() = Rect(left.x, minOf(left.y, right.y), right.x, maxOf(left.y, right.y) + thick)

    /** من 0 عند طرفه الأيمن إلى 1 عند الأيسر. */
    fun at(part: Float) = lerp(right, left, part)
    fun cut(from: Float, to: Float) = copy(right = at(from), left = at(to))
    fun moved(by: Offset) = copy(right = right + by, left = left + by)

    /** طرفاه مائلان بمقدار [lean]. واتجاه الرسم كاتجاه حروف الخط، وإلا فُرّغ موضع تداخله معها. */
    fun path(lean: Float = thick * NIB) = Path().apply {
        val slope = if (length > 0) (right.y - left.y) / length else 0f
        moveTo(left.x + lean, left.y + lean * slope)
        lineTo(right.x + lean, right.y + lean * slope)
        lineTo(right.x - lean, right.y - lean * slope + thick)
        lineTo(left.x - lean, left.y - lean * slope + thick)
        close()
    }
}

fun lerp(from: Line, to: Line, part: Float) = Line(lerp(from.right, to.right, part), lerp(from.left, to.left, part), lerp(from.thick, to.thick, part))

/** يبدأ وينتهي بلا قفزة. */
fun smooth(part: Float) = part.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

/** بُعد الرف عن طرفي الشاشة، ووسطه عن أسفل خانات الشريط السفلي: تحت الأيقونات ولا تلمسها موجته. */
private val SHELF_IN = 20.dp
private val SHELF_RISE = 6.5.dp
private val SHELF_THICK = 5.dp

/** رف شاشة بين [left] و[right] تنتهي خاناتها عند [bottom]. القفل والرئيسية يحسبانه من هنا، فلا يقفز الخط بينهما. */
fun Density.shelf(left: Float, right: Float, bottom: Float): Line {
    val top = bottom - (SHELF_RISE + SHELF_THICK / 2).toPx()
    return Line(Offset(right - SHELF_IN.toPx(), top), Offset(left + SHELF_IN.toPx(), top), SHELF_THICK.toPx())
}

/** ما يلوَّن من الخط، بنسبة من طوله من اليمين. [wave] كم يتموج من 0 إلى 1، و[clock] ساعة موجته. */
data class Lit(val from: Float, val to: Float, val wave: Float = 0f, val clock: Long = 0)

private fun lerp(from: Lit, to: Lit, part: Float) =
    Lit(lerp(from.from, to.from, part), lerp(from.to, to.to, part), lerp(from.wave, to.wave, part), maxOf(from.clock, to.clock))

/** الخط بألوانه في لحظة. */
data class Pen(val line: Line, val ink: Color, val accent: Color, val lit: Lit)

fun lerp(from: Pen, to: Pen, part: Float) = Pen(lerp(from.line, to.line, part), lerp(from.ink, to.ink, part), lerp(from.accent, to.accent, part), lerp(from.lit, to.lit, part))

/** أعلى ما تبلغه الموجة: دون أسفل الأيقونات. */
private val WAVE = 2.6.dp
/** ما تهدأ فيه عند طرفيها حتى تتصل ببقية الخط. */
private val CALMS = 24.dp

fun DrawScope.write(pen: Pen, alpha: Float = 1f) {
    val (line, ink, accent, lit) = pen
    if (alpha <= 0f || line.length <= 0f) return
    if (lit.to <= lit.from) return drawPath(line.path(), ink, alpha)
    // يدخل الحبر تحت الملوَّن قليلًا، فلا يظهر بينهما خيط من الخلفية.
    val lap = .75f / line.length
    if (lit.from > 0f) drawPath(line.cut(0f, lit.from + lap).path(), ink, alpha)
    if (lit.to < 1f) drawPath(line.cut(lit.to - lap, 1f).path(), ink, alpha)
    val part = line.cut(lit.from.coerceAtLeast(0f), lit.to.coerceAtMost(1f))
    drawPath(if (lit.wave > .01f) waved(part, lit) else part.path(), accent, alpha)
}

/** الخط متموجًا بسماكة قلمه، وطرفاه في مكانهما. */
private fun DrawScope.waved(line: Line, lit: Lit): Path {
    val lean = line.thick * NIB
    val steps = (line.length / 3.dp.toPx()).toInt().coerceAtLeast(1)
    val points = List(steps + 1) { i ->
        val at = line.at(i / steps.toFloat())
        val rest = minOf(1f, (line.right.x - at.x) / CALMS.toPx(), (at.x - line.left.x) / CALMS.toPx())
        val x = at.x / density
        at.copy(y = at.y + WAVE.toPx() * lit.wave * rest * (sin(x / 6 + lit.clock / 190.0) + .6 * sin(x / 3.1 - lit.clock / 130.0)).toFloat())
    }
    return Path().apply {
        points.forEachIndexed { i, it -> if (i == 0) moveTo(it.x + lean, it.y) else lineTo(it.x + lean, it.y) }
        for (it in points.asReversed()) lineTo(it.x - lean, it.y + line.thick)
        close()
    }
}

/** لون ما يمتلئ من الخط فوق هذا المكان من الخلفية: لونها البارز مقروءًا عليه. */
fun GlassSource.accentAt(part: Rect) = toneAt(part).let { backdrop().accent.readableOver(it, light = it.isBright) }

/** [faint] ما يخفت به ما لم يُلوَّن. */
fun GlassSource.pen(line: Line, lit: Lit = Lit(0f, 0f), faint: Float = 1f) = line.bounds.let { Pen(line, inkAt(it).copy(alpha = faint), accentAt(it), lit) }

/** ما بقي من الأغنية أهدأ مما مضى. */
private const val LEFT_OF_SONG = .5f

/** الأغنية على الخط: يمتلئ بقدر ما مضى منها، ويتموج ما دامت تعمل، ويستقيم حين تقف. */
@Stable
class Tune {
    internal val here = Animatable(0f)
    internal val beat = Animatable(0f)
    private var part by mutableFloatStateOf(0f)
    private var clock by mutableLongStateOf(0L)

    val lit get() = Lit(0f, part * here.value, beat.value, clock)
    val faint get() = lerp(1f, LEFT_OF_SONG, here.value.coerceIn(0f, 1f))

    internal fun hear(media: Playing) {
        // ساعة الجوال نفسها، فتبقى الموجة كما هي بين القفل والرئيسية.
        clock = SystemClock.uptimeMillis()
        val now = if (media.duration > 0) media.position() / media.duration.toFloat() else 1f
        // أغنية جديدة أو قفزة: يلحقها الخط ولا يقفز.
        part = if (here.value == 0f || !media.isPlaying) now else lerp(part, now, .2f)
    }
}

/** تتابع ما يعمل ما دام الخط [seen]. مستقلة، فلا يُعاد تركيب الشاشة كلها مع كل خبر من المشغّل. */
@Composable
fun FollowTune(tune: Tune, seen: Boolean) {
    val media = Live.media
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(media, seen) {
        if (media == null || !seen) return@LaunchedEffect
        // 30 رسمة في الثانية كأعمدة الجزيرة، ولا تُبقي الشاشة على أعلى تردد.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { do { tune.hear(media); delay(33) } while (media.isPlaying) }
    }
    LaunchedEffect(media != null) { tune.here.animateTo(if (media != null) 1f else 0f, spring(stiffness = 120f)) }
    LaunchedEffect(media?.isPlaying == true) { tune.beat.animateTo(if (media?.isPlaying == true) 1f else 0f, spring(stiffness = 120f)) }
}
