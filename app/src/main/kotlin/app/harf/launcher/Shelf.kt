package app.harf.launcher

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.tappableElementIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlin.math.roundToInt

/**
 * خط كلمة اليوم حين تُترك بقدر [lift]: ينزل من بين نصفيها ويعتدل حتى يقف رفًا أسفل الشاشة، والرئيسية تجده هناك.
 * وما كُتب منه حين تُركت يكمل كتابته في الطريق.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FallingLine(glass: GlassSource, from: WordLine, modifier: Modifier, ink: () -> Color, accent: () -> Color, lift: () -> Float) {
    val tune = remember { Tune() }
    val falling by remember { derivedStateOf { lift() > 0f } }
    FollowTune(tune, falling)
    val buttons = WindowInsets.tappableElementIgnoringVisibility.getBottom(LocalDensity.current)
    val start = remember { arrayOfNulls<Line>(1) }
    Spacer(modifier.fillMaxSize().drawBehind {
        val down = lift()
        // مكان الكلمة قبل أن تصعد مع السحبة، فيبدأ من حيث هي تمامًا. ولونها يُقرأ معه لأنه يتغير كلما زُحزحت.
        ink()
        if (down <= 0f || start[0] == null) start[0] = from.place?.takeIf { it.isAttached }?.let { place -> from.word?.line?.moved(place.positionInRoot()) }
        val word = start[0]?.takeIf { down > 0f } ?: return@drawBehind
        val shelf = glass.pen(shelf(0f, size.width, size.height - buttons - DOCK_BOTTOM.roundToPx()), tune.lit, tune.faint)
        write(lerp(Pen(word.cut(0f, from.drawn()), ink(), accent(), Lit(0f, from.passed())), shelf, smooth(down)))
    })
}

/** الرف في الشاشة، والشريط السفلي على صفحته. */
private fun Density.shelf(desk: Desk) = desk.layout.run { shelf(desk.origin.x, desk.origin.x + width.toPx(), desk.origin.y + height.toPx()) }
private fun DrawScope.pen(desk: Desk, tune: Tune) = desk.glass.pen(shelf(desk), tune.lit, tune.faint)

/** التطبيقات الواقفة على الرف. ليست قائمة: القائمة تقص ما ينزل إليها من فوقها. */
@Composable
fun BoxScope.Dock(desk: Desk, layout: Layout) {
    val dock = desk.vm.dock
    // ما نُزع عنه يذوب في مكانه كما في الصفحات، إلا ما حمله الإصبع.
    val leaving = remember { mutableStateListOf<AppEntry>() }
    val last = remember { arrayOf(dock) }
    if (last[0] !== dock) {
        val here = dock.map { it.key }.toSet()
        leaving.removeAll { it.key in here }
        leaving += last[0].filter { old -> old.key !in here && desk.carried?.tile?.mark != old.key && old !in leaving }
        last[0] = dock
    }
    for ((i, entry) in (dock + leaving).withIndex()) key(entry.key) {
        val stays = i < dock.size
        val shown = remember { Animatable(0f) }
        LaunchedEffect(stays) {
            shown.animateTo(if (stays) 1f else 0f, spring(stiffness = 400f))
            if (!stays) leaving -= entry
        }
        // بُعده عن وسط الرف، ويبقى لما نُزع كما كان.
        val seat = remember { floatArrayOf(0f) }
        if (stays) seat[0] = i - (dock.size - 1) / 2f
        val place = animateFloatAsState(seat[0], spring(.8f, 400f), label = "place")
        AppItem(
            desk.vm, entry, layout.icon, { desk.dockMenu(entry) },
            Modifier
                .align(Alignment.Center)
                .offset { IntOffset((place.value * layout.dockCell.toPx()).roundToInt(), 0) }
                .graphicsLayer {
                    alpha = shown.value.coerceIn(0f, 1f)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    with(desk.entrance) { land(i) }
                    with(desk.away) { leave(entry) }
                    if (desk.carries(entry.key)) alpha = 0f
                }
                .width(layout.dockCell)
                .height(layout.dock),
        )
    }
}

/** رف التطبيقات. وعليه الأغنية: ضغطة توقفها وتكملها، والمطوّلة تفتح أزرارها عبر [onHold]. */
@Composable
fun BoxScope.Shelf(desk: Desk, tune: Tune, rests: () -> Boolean, onHold: () -> Unit) {
    val media = Live.media
    val view = LocalView.current
    Spacer(
        Modifier.matchParentSize()
            // طبقة له وحده، فلا تُرسم الصفحات من جديد مع موجته.
            .graphicsLayer { with(desk.away) { leave(null) } }
            .drawBehind {
                if (!rests()) return@drawBehind
                val pen = pen(desk, tune)
                write(pen.copy(line = pen.line.moved(Offset(-desk.origin.x - SIDE.toPx(), size.height - desk.origin.y - desk.layout.height.toPx()))))
            },
    )
    if (media != null) Box(
        // من أسفل الأيقونات إلى آخر الشاشة.
        Modifier.align(Alignment.BottomCenter).offset(y = DOCK_BOTTOM).fillMaxWidth().height(DOCK_ROOM / 2 + DOCK_BOTTOM).semantics { contentDescription = "يعمل الآن: ${media.title}" }.combinedClickable(
            null, indication = null, role = Role.Button, onClickLabel = if (media.isPlaying) "أوقف" else "شغّل", onLongClickLabel = "أزرار التحكم",
            onLongClick = { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); onHold() },
        ) {
            view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            media.toggle()
        },
    )
}

/** أين يقف الخط بعد الرف: حدًّا في اللوحة، وسطرًا تحت حروف الدرج. يكتبه كلٌّ منهما حين يُوضع، فيُعرف إلى أين يصعد الخط. */
class Stops(private val desk: Desk) {
    var split by mutableStateOf<Stop?>(null)
    var letters by mutableStateOf<Stop?>(null)

    /** كم مضى الخط صاعدًا عن شيء مكانه [top] في اللوحة وهي مفتوحة بقدر [open]، فلا يظهر ما تحت الحد قبل أن يمر عليه. */
    fun Density.passed(top: Float, open: Float): Float {
        val goal = split?.line?.right?.y ?: return 1f
        return if (top < goal) 1f else ((top - lerp(shelf(desk).right.y, goal, smooth(open))) / 18.dp.toPx()).coerceIn(0f, 1f)
    }
}

class Stop(val line: Line, private val lit: Lit, private val ink: (() -> Color)? = null) {
    fun pen(glass: GlassSource) = glass.pen(line, lit).let { if (ink == null) it else it.copy(ink = ink()) }
}

/** الخط وهو بين الرف وما يُفتح فوق الرئيسية، مع الإصبع. وحين يسكن يرسمه من سكن عنده. */
@Composable
fun MovingLine(desk: Desk, panel: PanelState, drawer: PanelState, stops: Stops, tune: Tune) = Spacer(Modifier.fillMaxSize().graphicsLayer {}.drawBehind {
    val (open, stop) = if (panel.open > 0f) panel.open to stops.split else drawer.open to stops.letters
    if (open <= 0f || open >= 1f) return@drawBehind
    // في الصفحة الجانبية وتحت المجلد وفي وضع التحرير لا رف ظاهر، فيأتي من جهته ويظهر في الطريق.
    val pen = pen(desk, tune).let { it.copy(line = it.line.moved(Offset(-size.width * desk.aside, 0f))) }
    val seen = (1 - maxOf(desk.edit.value * 2.2f, desk.folder?.open?.value ?: 0f)).coerceIn(0f, 1f)
    if (stop == null) write(pen, seen * (1 - open * 2.6f)) else write(lerp(pen, stop.pen(desk.glass), smooth(open)), lerp(seen, 1f, open))
})
