package app.harf.launcher

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * الخط بين المفاتيح والإشعارات، يُسحب: مرفوعًا يُبقي فوقه أول صف من المفاتيح، ونازلًا يكشفها كلها ثم السطوع والصوت.
 * يبقى حيث تركته، ومكانه يُقرأ عند القياس وحده.
 */
@Stable
class Split(private val options: Options, private val scope: CoroutineScope) {
    private val down = Animatable(if (options.panelFull) 1f else 0f)
    /** ارتفاع ما بعد الصف الأول من المفاتيح، وارتفاع السطوع والصوت. */
    private var rows by mutableIntStateOf(0)
    private var levels by mutableIntStateOf(0)

    private val room get() = (rows + levels).coerceAtLeast(1)
    private val shown get() = (down.value * (rows + levels)).roundToInt()
    val isUp get() = shown == 0

    /** ما يظهر من المفاتيح، وصفها الأول [first] من [all]. */
    fun ofRows(first: Int, all: Int): Int {
        if (rows != all - first) rows = all - first
        return first + shown.coerceAtMost(rows)
    }

    fun ofLevels(all: Int): Int {
        if (levels != all) levels = all
        return (shown - rows).coerceIn(0, all)
    }

    fun drag(dy: Float) = scope.follow(down, (down.value + dy / room).coerceIn(0f, 1f))

    fun settle(speed: Float, fling: Float) = go(if (abs(speed) > fling) speed > 0 else down.value > .5f, speed / room)
    fun flip() = go(!options.panelFull)

    /** لما يحرّكه غير الإصبع: ترتيب المفاتيح يحتاجها كلها، وفوق التطبيقات لوحة غير لوحة الرئيسية ربما حرّكته. */
    suspend fun match(full: Boolean) {
        val goal = if (full) 1f else 0f
        if (down.targetValue != goal) down.animateTo(goal)
    }

    private fun go(full: Boolean, speed: Float = 0f) {
        options.panelFull = full
        scope.launch { down.animateTo(if (full) 1f else 0f, spring(dampingRatio = .86f, stiffness = 380f), speed) }
    }
}

/** ما مرّ عليه الخط النازل يظهر، وما لم يصله لا يُرى. [top] و[tall] مكانه من صفوفه، و[shown] ما كُشف منها. */
fun GraphicsLayerScope.uncovered(top: Int, tall: Int, shown: Int) {
    val here = ((shown - top) / tall.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    if (here >= 1f) return
    alpha = here * here
    compositingStrategy = CompositingStrategy.ModulateAlpha
}

/** الحد نفسه. يُكتب من اليمين مع نزول اللوحة. */
@Composable
fun SplitLine(glass: GlassSource, split: Split, open: Boolean, panel: PanelState, modifier: Modifier) {
    val view = LocalView.current
    val ink = rememberGlassInk(glass)
    val fling = with(LocalDensity.current) { FLING.toPx() }
    var pulls by remember { mutableStateOf(false) }
    Spacer(
        modifier.fillMaxWidth().height(28.dp).inked(ink)
            .drawBehind {
                val written = smooth((panel.open - .5f) / .45f)
                if (written <= 0f) return@drawBehind
                val top = (size.height - THICK.toPx()) / 2
                val line = Line(Offset(size.width, top), Offset(0f, top), THICK.toPx()).cut(0f, written)
                write(line, ink.color, glass.accentAt(ink.bounds), HANDLE_FROM / written, HANDLE_TO / written)
            }
            .draggable(
                // سحبة إلى أعلى بدأت عليه وهو مرفوع تطوي اللوحة، والتي رفعته لا تطويها بما زاد.
                rememberDraggableState { dy -> if (panel.open < 1f || pulls && dy < 0) panel.drag(dy) else { split.drag(dy); pulls = false } }, Orientation.Vertical,
                onDragStarted = { pulls = split.isUp },
                onDragStopped = { speed -> if (panel.open < 1f) panel.release(speed) else split.settle(speed, fling) },
            )
            .semantics { contentDescription = "بقية المفاتيح والسطوع والصوت"; stateDescription = if (open) "ظاهرة" else "مخفية" }
            .clickable(null, indication = null, role = Role.Button, onClickLabel = if (open) "اطوِها" else "أظهرها") {
                view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                split.flip()
            },
    )
}

private val THICK = 4.dp
/** مقبضه في وسطه. */
private const val HANDLE_FROM = .42f
private const val HANDLE_TO = .58f
