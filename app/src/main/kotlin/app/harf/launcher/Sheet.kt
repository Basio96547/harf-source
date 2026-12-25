package app.harf.launcher

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** لوحة زجاجية تصعد من أسفل الشاشة، وتنزل بالسحب من رأسها. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GlassSheet(
    glass: GlassSource,
    title: String,
    onClose: () -> Unit,
    head: @Composable ColumnScope.(GlassInk) -> Unit = {},
    body: LazyListScope.(GlassInk) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val ink = rememberGlassInk(glass)
    // كم نزلت اللوحة: 0 مفتوحة و1 خارج الشاشة.
    val down = remember { Animatable(1f) }
    var tall by remember { mutableIntStateOf(1) }
    LaunchedEffect(Unit) { down.animateTo(0f, spring(dampingRatio = .8f, stiffness = 320f)) }
    fun close() {
        scope.launch {
            down.animateTo(1f, spring(stiffness = 500f))
            onClose()
        }
    }
    BackHandler(onBack = ::close)

    Box(
        Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { close() } }.windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility).padding(10.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxHeight(.82f)
                .wrapContentHeight(Alignment.Bottom)
                .onSizeChanged { tall = it.height.coerceAtLeast(1) }
                .graphicsLayer { translationY = down.value.coerceAtLeast(-.02f) * (size.height + 60.dp.toPx()) }
                .fillMaxWidth()
                .glass(glass, 34.dp, ink, blur = 28.dp, calm = .5f)
                .clip(RoundedCornerShape(34.dp))
                .animateContentSize(spring(dampingRatio = .8f, stiffness = 320f))
                .pointerInput(Unit) { detectTapGestures {} },
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .draggable(
                        rememberDraggableState { dy -> scope.follow(down, (down.value + dy / tall).coerceAtLeast(0f)) },
                        Orientation.Vertical,
                        onDragStopped = { speed -> if (speed > tall || down.value > .3f && speed > -tall) close() else down.animateTo(0f, spring(dampingRatio = .8f, stiffness = 400f)) },
                    )
                    .padding(start = 22.dp, end = 22.dp, top = 10.dp, bottom = 10.dp),
                Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 6.dp).size(38.dp, 5.dp).background(ink.color.copy(alpha = .55f), CircleShape))
                Text(title, color = ink.color, style = MaterialTheme.typography.bodyLarge)
                head(ink)
            }
            LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 22.dp, end = 18.dp, bottom = 18.dp)) { body(ink) }
        }
    }
}
