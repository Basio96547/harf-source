package app.harf.launcher

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.tappableElementIgnoringVisibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

/** ميل قطّة القلم في طرفي الخط، نسبةً إلى سماكته. */
const val NIB = .19f

/**
 * خط من خطوط كشيدة: كشيدة كلمة اليوم على القفل، والحد في اللوحة، والسطر تحت حروف الدرج.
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

/** الخط بألوانه. يلوَّن منه ما بين [from] و[to]، بنسبة من طوله من اليمين. */
fun DrawScope.write(line: Line, ink: Color, accent: Color = ink, from: Float = 0f, to: Float = 0f, alpha: Float = 1f) {
    if (alpha <= 0f || line.length <= 0f) return
    val start = from.coerceIn(0f, 1f)
    val end = to.coerceIn(0f, 1f)
    if (end <= start) return drawPath(line.path(), ink, alpha)
    // يدخل الحبر تحت الملوَّن قليلًا، فلا يظهر بينهما خيط من الخلفية.
    val lap = .75f / line.length
    if (start > 0f) drawPath(line.cut(0f, start + lap).path(), ink, alpha)
    if (end < 1f) drawPath(line.cut(end - lap, 1f).path(), ink, alpha)
    drawPath(line.cut(start, end).path(), accent, alpha)
}

/** لون ما يمتلئ من الخط فوق هذا المكان من الخلفية: لونها البارز مقروءًا عليه. */
fun GlassSource.accentAt(part: Rect) = toneAt(part).let { backdrop().accent.readableOver(it, light = it.isBright) }

/**
 * كشيدة كلمة اليوم حين تُترك بقدر [lift]: تنزل من بين نصفيها وتعتدل، وتذوب حيث الشريط السفلي في الرئيسية.
 * وما كُتب منها حين تُركت يكمل كتابته في الطريق.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FallingLine(from: WordLine, modifier: Modifier, ink: () -> Color, accent: () -> Color, lift: () -> Float) {
    val buttons = WindowInsets.tappableElementIgnoringVisibility.getBottom(LocalDensity.current)
    val start = remember { arrayOfNulls<Line>(1) }
    Spacer(modifier.fillMaxSize().drawBehind {
        val down = lift()
        // مكان الكلمة قبل أن تصعد مع السحبة، فيبدأ من حيث هي تمامًا. ولونها يُقرأ معه لأنه يتغير كلما زُحزحت.
        ink()
        if (down <= 0f || start[0] == null) start[0] = from.place?.takeIf { it.isAttached }?.let { place -> from.word?.line?.moved(place.positionInRoot()) }
        val word = start[0]?.takeIf { down > 0f } ?: return@drawBehind
        // وسط الشريط، بين استدارتيه.
        val side = (SIDE + DOCK_CORNER).toPx()
        val middle = size.height - buttons - (DOCK_BOTTOM + (dockIcon(size.width.toDp()) + DOCK_ROOM) / 2).toPx()
        val goal = Line(Offset(size.width - side, middle), Offset(side, middle), 5.dp.toPx())
        write(lerp(word.cut(0f, from.drawn()), goal, smooth(down)), ink(), accent(), to = from.passed(), alpha = 1 - smooth((down - .6f) / .35f))
    })
}
