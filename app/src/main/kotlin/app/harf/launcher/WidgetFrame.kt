package app.harf.launcher

import android.view.HapticFeedbackConstants
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** ما بين الإصبع والحافة بقدر من الخانة. ما لا تقبله الأداة أو الشاشة يقاوم الإصبع ولا يمنعه. */
private fun loose(cells: Float) = cells.coerceIn(-.5f, .5f).let { it + (cells - it) * .15f }

private val Edge.sideways get() = this == Edge.Left || this == Edge.Right
private fun WidgetTile.along(edge: Edge) = if (edge.sideways) across else down

/**
 * إطار حول أداة تُسحب حوافه، خانة خانة بنقرة خفيفة. لا يظهر إلا مقبض الحافة التي يقبل صاحب الأداة سحبها.
 * الإزاحة بالخانات: العمود من اليمين والصف من الأعلى. [modifier] بمكان الأداة وحجمها.
 */
@Composable
fun WidgetFrame(vm: LauncherViewModel, at: Placed, glass: GlassSource, modifier: Modifier, onResize: (Placed) -> Unit) {
    val tile = at.tile as? WidgetTile ?: return
    val view = LocalView.current
    val activity = LocalActivity.current
    val widgets = vm.widgets
    val info = remember(tile.id, widgets.version) { widgets.info(tile.id) }
    val on = widgets.cells
    val ink = rememberGlassInk(glass)
    val now by rememberUpdatedState(at)
    val resize by rememberUpdatedState(onResize)

    var held by remember { mutableStateOf(Edge.Left) }
    var dragging by remember { mutableStateOf(false) }
    // كم خانة سحبها الإصبع، وكم كانت قبل السحب.
    var pull by remember { mutableFloatStateOf(0f) }
    var first by remember { mutableIntStateOf(0) }
    val taken = tile.along(held) - first
    LaunchedEffect(tile.across, tile.down) { if (dragging) view.performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK) }
    LaunchedEffect(dragging, taken) {
        if (!dragging) animate(pull, taken.toFloat(), animationSpec = spring(dampingRatio = .7f, stiffness = 500f)) { value, _ -> pull = value }
    }
    val press by animateFloatAsState(if (dragging) 1f else 0f, spring(dampingRatio = .6f, stiffness = 480f), label = "press")

    // أداة غاب تطبيقها لا يُعرف ما تقبله، فلا مقابض لها.
    val across = info?.let { widgets.across(it).range(on.width, on.columns) } ?: tile.across..tile.across
    val down = info?.let { widgets.down(it).range(on.height, on.rows) } ?: tile.down..tile.down
    val edges = Edge.entries.filter { edge -> (if (edge.sideways) across else down).let { it.first < it.last || tile.along(edge) !in it } }

    Box(
        modifier
            .inked(ink)
            // ما تحت الإطار لا يُضغط وهو ظاهر.
            .pointerInput(Unit) {}
            .drawBehind {
                val pad = 2.dp.toPx()
                val past = loose(pull - taken) * (if (held.sideways) on.width else on.height).dp.toPx()
                fun out(edge: Edge) = if (edge == held) past - pad else -pad
                val area = Rect(-out(Edge.Left), -out(Edge.Top), size.width + out(Edge.Right), size.height + out(Edge.Bottom))
                drawRoundRect(ink.color, area.topLeft, area.size, CornerRadius(24.dp.toPx()), Stroke(2.dp.toPx()))
                for (edge in edges) {
                    val grow = if (edge == held) 1 + .35f * press else 1f
                    val (long, thick) = 30.dp.toPx() * grow to 8.dp.toPx() * grow
                    val pill = if (edge.sideways) Size(thick, long) else Size(long, thick)
                    val middle = when (edge) {
                        Edge.Right -> area.centerRight
                        Edge.Left -> area.centerLeft
                        Edge.Top -> area.topCenter
                        Edge.Bottom -> area.bottomCenter
                    }
                    drawRoundRect(ink.color, middle - Offset(pill.width / 2, pill.height / 2), pill, CornerRadius(thick / 2))
                }
            },
    ) {
        for (edge in edges) key(edge) {
            fun Placed.pulled(cells: Int) = pulled(edge, cells, across, down, on)
            fun size(placed: Placed) = (placed.tile as WidgetTile).along(edge)
            Box(
                Modifier
                    .align(
                        when (edge) {
                            Edge.Right -> AbsoluteAlignment.CenterRight
                            Edge.Left -> AbsoluteAlignment.CenterLeft
                            Edge.Top -> Alignment.TopCenter
                            Edge.Bottom -> Alignment.BottomCenter
                        }
                    )
                    .size(48.dp)
                    .semantics {
                        contentDescription = when (edge) {
                            Edge.Right -> "الحافة اليمنى"
                            Edge.Left -> "الحافة اليسرى"
                            Edge.Top -> "الحافة العليا"
                            Edge.Bottom -> "الحافة السفلى"
                        }
                        customActions = listOf(
                            CustomAccessibilityAction("كبّر") { resize(now.pulled(1)); true },
                            CustomAccessibilityAction("صغّر") { resize(now.pulled(-1)); true },
                        )
                    }
                    .pointerInput(across, down, on) {
                        val cell = (if (edge.sideways) on.width else on.height).dp.toPx()
                        awaitEachGesture {
                            val finger = awaitFirstDown()
                            finger.consume()
                            val start = now
                            var asked = start
                            held = edge
                            first = size(start)
                            pull = 0f
                            dragging = true
                            try {
                                drag(finger.id) { change ->
                                    val step = change.positionChange()
                                    change.consume()
                                    pull += when (edge) {
                                        Edge.Right -> step.x
                                        Edge.Left -> -step.x
                                        Edge.Top -> -step.y
                                        Edge.Bottom -> step.y
                                    } / cell
                                    val next = start.pulled(pull.roundToInt())
                                    if (next != asked) {
                                        asked = next
                                        resize(next)
                                    }
                                }
                            } finally {
                                dragging = false
                            }
                        }
                    },
            )
        }
        if (info != null && activity != null && widgets.canChange(info)) {
            val touches = remember { MutableInteractionSource() }
            val gear = rememberGlassInk(glass)
            Box(
                Modifier
                    .align(AbsoluteAlignment.BottomLeft)
                    .size(48.dp)
                    .glassOrWell(glass, 24.dp, gear, touches)
                    .clip(CircleShape)
                    .clickable(touches, indication = null, role = Role.Button) { widgets.change(activity, tile.id) },
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(R.drawable.ic_tune), "إعداد الأداة", Modifier.size(24.dp), tint = gear.color) }
        }
    }
}
