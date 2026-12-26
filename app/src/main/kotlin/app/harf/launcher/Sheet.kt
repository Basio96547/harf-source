package app.harf.launcher

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** ما يصعد من أسفل الشاشة ويُسحب إليه. [close] ينزله ثم يخبر [onClosed]. */
@Stable
class SheetState(private val scope: CoroutineScope, private val fling: Float, private val onClosed: () -> Unit) {
    /** كم نزل: 0 مفتوح و1 خارج الشاشة. */
    val down = Animatable(1f)
    /** ما يقطعه الإصبع بينهما. */
    var travel = 1f

    suspend fun rise() { down.animateTo(0f, spring(dampingRatio = .8f, stiffness = 320f)) }

    fun close(speed: Float = down.velocity * travel) {
        scope.launch {
            down.animateTo(1f, spring(stiffness = 500f), speed / travel)
            onClosed()
        }
    }

    /** يعيد ما استُعمل من حركة الإصبع. */
    fun drag(dy: Float): Float {
        val before = down.value
        val to = (before + dy / travel).coerceAtLeast(0f)
        scope.follow(down, to)
        return (to - before) * travel
    }

    fun release(speed: Float) = if (speed > fling || down.value > .3f && speed > -fling) close(speed) else stay(speed)

    fun stay(speed: Float = 0f) { scope.launch { down.animateTo(0f, spring(dampingRatio = .8f, stiffness = 400f), speed / travel) } }

    fun lean(back: Float) = scope.follow(down, LEAN * back)

    internal val edge = ListEdge({ down.value > 0f }, { it > 0 }, ::drag, ::release)
}

/** يصعد وحده، ويغلقه الرجوع. */
@Composable
fun rememberSheet(onClosed: () -> Unit): SheetState {
    val scope = rememberCoroutineScope()
    val fling = with(LocalDensity.current) { FLING.toPx() }
    val closed by rememberUpdatedState(onClosed)
    val sheet = remember { SheetState(scope, fling) { closed() } }
    LaunchedEffect(sheet) { sheet.rise() }
    BackLean(lean = sheet::lean, stay = sheet::stay, back = sheet::close)
    return sheet
}

/** يُسحب من أي مكان فيه وحوله، ومن قائمته حين تكون عند أولها. فلا تصل السحبة إلى ما تحته. */
@Composable
fun Modifier.pulls(sheet: SheetState) =
    draggable(rememberDraggableState { sheet.drag(it) }, Orientation.Vertical, onDragStopped = { sheet.release(it) }).nestedScroll(sheet.edge)

/** لوحة زجاجية تصعد من أسفل الشاشة، وتنزل بالسحب. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GlassSheet(
    glass: GlassSource,
    title: String,
    onClose: () -> Unit,
    head: @Composable ColumnScope.(GlassInk) -> Unit = {},
    list: LazyListState = rememberLazyListState(),
    body: LazyListScope.(GlassInk) -> Unit,
) {
    val ink = rememberGlassInk(glass)
    val sheet = rememberSheet(onClose)
    Box(
        Modifier.fillMaxSize().pulls(sheet).pointerInput(Unit) { detectTapGestures { sheet.close() } }.windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility).padding(10.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxHeight(.82f)
                .wrapContentHeight(Alignment.Bottom)
                .onSizeChanged { sheet.travel = it.height.coerceAtLeast(1).toFloat() }
                .graphicsLayer { translationY = sheet.down.value.coerceAtLeast(-.02f) * (size.height + 60.dp.toPx()) }
                .fillMaxWidth()
                .glass(glass, 34.dp, ink, blur = 28.dp, calm = .5f)
                .clip(RoundedCornerShape(34.dp))
                .animateContentSize(spring(dampingRatio = .8f, stiffness = 320f))
                .pointerInput(Unit) { detectTapGestures {} },
        ) {
            Column(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(6.dp)) {
                Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 6.dp).size(38.dp, 5.dp).background(ink.color.copy(alpha = .55f), CircleShape))
                Text(title, color = ink.color, style = MaterialTheme.typography.bodyLarge)
                head(ink)
            }
            LazyColumn(Modifier.fillMaxWidth(), list, contentPadding = PaddingValues(start = 22.dp, end = 18.dp, bottom = 18.dp)) { body(ink) }
        }
    }
}
