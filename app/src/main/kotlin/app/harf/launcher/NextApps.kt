package app.harf.launcher

import android.os.Process
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

private val ABOVE = 10.dp

@Composable
private fun screenWidth() = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }

/** ما يأخذه [NextApps] من أسفل الشاشة. */
@Composable
fun nextAppsHeight() = dockIcon(screenWidth()) + DOCK_ROOM + DOCK_BOTTOM + ABOVE

/** أرجح ما ستفتحه الآن كما رتّبه [Habits]، وليس فيه ما أخفيته. */
@Composable
fun rememberNext(vm: LauncherViewModel, count: Int, learn: Boolean = true): List<AppEntry> {
    val context = LocalContext.current
    LaunchedEffect(vm.apps, learn) { if (learn) vm.apps?.let { Habits.update(context, it) } }
    return remember(vm.shownApps, Habits.order, count) {
        val byPackage = vm.shownApps.filter { it.user == Process.myUserHandle() }.distinctBy { it.component.packageName }.associateBy { it.component.packageName }
        Habits.order.mapNotNull(byPackage::get).take(count)
    }
}

/**
 * ما تفتحه عادة بعد الذي كنت فيه وفي مثل هذا الوقت، في شريط يصعد من أسفل الشاشة مع [open] من 0 إلى 1.
 * مكانه وحجمه وأيقوناته كالشريط السفلي في الرئيسية.
 * بلا [learn] يعرض آخر ما حُسب ولا يحسب من جديد.
 * ينزل مع ظهور لوحة المفاتيح، ولا يظهر بلا إذن الاستخدام. الضغط المطوّل يخبرك أين حُسب.
 */
@Composable
fun NextApps(vm: LauncherViewModel, glass: GlassSource, modifier: Modifier = Modifier, learn: Boolean = true, open: () -> Float) {
    val view = LocalView.current
    val next = rememberNext(vm, COLUMNS, learn)
    // في أول مرة قد يصل الترتيب بعد فتح اللوحة، فيصعد حينها بدل أن يظهر فجأة.
    val arrived by animateFloatAsState(if (next.isEmpty()) 0f else 1f, spring(dampingRatio = .8f, stiffness = 320f), label = "arrived")
    if (next.isEmpty()) return

    val ink = rememberGlassInk(glass)
    val keyboard = WindowInsets.ime
    val width = screenWidth()
    val icon = dockIcon(width)
    var explained by remember { mutableStateOf(false) }
    fun explain() { explained = !explained }
    Column(
        modifier
            .graphicsLayer {
                val typing = (keyboard.getBottom(this) / 120.dp.toPx()).coerceAtMost(1f)
                // يصعد في آخر النزول، فاللوحة لم تبلغ مكانه قبل ذلك.
                val here = ((open() - .7f) / .3f).coerceAtLeast(0f)
                translationY = (1 - here * arrived * (1 - typing)) * (size.height + 60.dp.toPx())
            }
            .padding(start = SIDE, end = SIDE, top = ABOVE, bottom = DOCK_BOTTOM)
            .fillMaxWidth()
            .glass(glass, DOCK_CORNER, ink)
            .clip(RoundedCornerShape(DOCK_CORNER))
            .combinedClickable(null, indication = null, onLongClickLabel = "أين حُسبت", onLongClick = ::explain) {}
            .padding(vertical = DOCK_ROOM / 2),
    ) {
        LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, userScrollEnabled = false) {
            items(next, key = { it.key }) { app ->
                val touches = remember { MutableInteractionSource() }
                var bounds by remember { mutableStateOf(Rect.Zero) }
                Box(Modifier.animateItem().width((width - SIDE * 2) / COLUMNS), contentAlignment = Alignment.Center) {
                    Image(
                        app.icon, app.label,
                        Modifier
                            .jelly(touches, depth = .14f)
                            .size(icon)
                            .onGloballyPositioned { bounds = it.boundsInWindow() }
                            .combinedClickable(touches, indication = null, onLongClick = ::explain) { vm.launch(app, view, bounds) },
                    )
                }
            }
        }
        AnimatedVisibility(explained) {
            Text(
                Habits.origin,
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 8.dp),
                color = ink.color,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}
