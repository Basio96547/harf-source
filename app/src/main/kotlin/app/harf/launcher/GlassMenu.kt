package app.harf.launcher

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

/** قائمة تخرج من [from]، وهو مكان الأيقونة أو الإصبع في الشاشة. */
class Menu(val from: Rect, val items: @Composable MenuScope.() -> Unit)

class MenuScope(val ink: GlassInk, private val close: () -> Unit) {
    /** [value] حال الخيار الآن، والخيار الذي له حال يبقي القائمة مفتوحة لتراه يتغير. */
    @Composable
    fun Item(text: String, value: String? = null, alert: Boolean = false, icon: ImageBitmap? = null, action: () -> Unit) {
        val style = MaterialTheme.typography.labelLarge
        val touches = remember { MutableInteractionSource() }
        Row(
            Modifier
                .jelly(touches, depth = .04f)
                .fillMaxWidth()
                .clickable(touches, indication = null, role = Role.Button) { if (value == null) close(); action() }
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp),
            Arrangement.SpaceBetween,
            Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f, fill = false), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                if (icon != null) Image(icon, contentDescription = null, Modifier.size(28.dp))
                Text(text, color = if (!alert) ink.color else if (ink.dark) Color(0xFFA3120C) else Color(0xFFFFC2B8), style = style)
            }
            if (value != null) AnimatedContent(value, transitionSpec = { swap() }, label = "value") { Text(it, color = ink.quiet, style = style) }
        }
    }
}

/** تنمو القائمة من مكان الضغط كقطرة وتعود إليه. */
@Composable
fun GlassMenu(glass: GlassSource, menu: Menu?, onClose: () -> Unit) {
    // تبقى الأخيرة حتى تكتمل حركة الإغلاق.
    var shown by remember { mutableStateOf<Menu?>(null) }
    val open = remember { Animatable(0f) }
    LaunchedEffect(menu) {
        if (menu != null) {
            shown = menu
            open.animateTo(1f, spring(dampingRatio = .66f, stiffness = 380f))
        } else {
            open.animateTo(0f, spring(stiffness = 900f))
            shown = null
        }
    }
    val now = shown ?: return
    BackHandler(menu != null, onClose)
    val ink = rememberGlassInk(glass)
    var origin by remember { mutableStateOf(TransformOrigin.Center) }
    val scroll = rememberScrollState()
    Box(if (menu == null) Modifier.fillMaxSize() else Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onClose() } }) {
        Column(
            Modifier
                .layout { measurable, constraints ->
                    val edge = 12.dp.roundToPx()
                    val card = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = constraints.maxHeight - edge * 8))
                    val x = (now.from.center.x - card.width / 2).toInt().coerceIn(edge, constraints.maxWidth - card.width - edge)
                    val under = now.from.bottom.toInt() + edge
                    // تحت الأيقونة إن وسعها المكان، وإلا فوقها.
                    val below = under + card.height + edge * 4 < constraints.maxHeight
                    val y = (if (below) under else now.from.top.toInt() - edge - card.height).coerceAtLeast(edge * 4)
                    origin = TransformOrigin(((now.from.center.x - x) / card.width).coerceIn(0f, 1f), if (below) 0f else 1f)
                    layout(constraints.maxWidth, constraints.maxHeight) { card.place(x, y) }
                }
                .graphicsLayer {
                    transformOrigin = origin
                    scaleX = lerp(.25f, 1f, open.value)
                    scaleY = lerp(.1f, 1f, open.value)
                    alpha = (open.value * 2.5f).coerceIn(0f, 1f)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .width(256.dp)
                .glass(glass, 28.dp, ink, blur = 26.dp, calm = .55f)
                .animateContentSize(spring(dampingRatio = .66f, stiffness = 380f))
                // شاشة قصيرة أو خط كبير لا تتسع معه القائمة كلها.
                .verticalScroll(scroll, enabled = scroll.canScrollForward || scroll.canScrollBackward)
                .padding(8.dp),
        ) { now.items(remember(now, ink) { MenuScope(ink, onClose) }) }
    }
}
