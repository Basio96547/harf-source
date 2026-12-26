package app.harf.launcher

import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** ما في زاوية القفل: أحد هذين، أو مفتاح تطبيق، أو فارغ. */
const val CORNER_TORCH = "torch"
const val CORNER_CAMERA = "camera"

/** زر في زاوية القفل. التطبيق يُفتح القفل قبله، أما الكشاف والكاميرا فلا. */
@Composable
fun CornerButton(vm: LauncherViewModel, glass: GlassSource, what: String, act: (then: () -> Unit) -> Unit) {
    val view = LocalView.current
    when (what) {
        CORNER_TORCH -> {
            val torch = rememberTorch()
            RoundButton(glass, if (torch.lit) "أطفئ الكشاف" else "شغّل الكشاف", torch.lit, torch::toggle) { ink -> Icon(painterResource(R.drawable.ic_torch), { ink() }, null, Modifier.size(26.dp)) }
        }
        CORNER_CAMERA -> RoundButton(glass, "الكاميرا", onClick = { view.context.openCamera() }) { ink -> Icon(painterResource(R.drawable.ic_camera), { ink() }, null, Modifier.size(26.dp)) }
        else -> {
            val app = vm.apps?.find { it.key == what }
            var bounds by remember { mutableStateOf(Rect.Zero) }
            // الفراغ يحفظ ما بين الزاويتين في المنتصف.
            if (app == null) Spacer(Modifier.size(56.dp))
            else RoundButton(glass, app.label, onClick = { act { vm.launch(app, view, bounds) } }) {
                Image(app.icon, contentDescription = null, Modifier.size(38.dp).onGloballyPositioned { bounds = it.boundsInWindow() })
            }
        }
    }
}

private fun Context.openCamera() = tryStart(
    Intent(if (keyguard.isKeyguardLocked) MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE else MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), "لا يوجد تطبيق كاميرا",
)

/** [content] يأخذ لون الرسم، وهو يتغير حين يمتلئ الزر. */
@Composable
fun RoundButton(glass: GlassSource, label: String, lit: Boolean = false, onClick: () -> Unit, content: @Composable (ink: () -> Color) -> Unit) {
    val touches = remember { MutableInteractionSource() }
    val ink = rememberGlassInk(glass)
    val fill by animateFloatAsState(if (lit) 1f else 0f, spring(dampingRatio = .7f, stiffness = 320f), label = "fill")
    Box(
        Modifier
            .size(56.dp)
            .glassOrWell(glass, 28.dp, ink, touches)
            .clip(CircleShape)
            .drawBehind { if (fill > .01f) drawCircle(ink.color, size.minDimension / 2 * fill.coerceAtMost(1f)) }
            .clickable(touches, indication = null, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { content { lerp(ink.color, if (ink.dark) Color.White else NIGHT, fill.coerceIn(0f, 1f)) } }
}

/** للإعدادات: زاويتا القفل كما هما على الشاشة، والضغط على إحداهما يختار ما فيها. */
@Composable
fun CornerSettings(vm: LauncherViewModel, glass: GlassSource, modifier: Modifier = Modifier) {
    val options = vm.options
    var picking by remember { mutableStateOf<Boolean?>(null) }
    val ink = rememberGlassInk(glass)
    Column(modifier.fillMaxWidth().inked(ink), Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            for (end in listOf(false, true)) {
                val what = if (end) options.cornerEnd else options.cornerStart
                val app = vm.apps?.find { it.key == what }
                RoundButton(glass, if (end) "الزاوية اليسرى" else "الزاوية اليمنى", lit = picking == end, onClick = { picking = if (picking == end) null else end }) { color ->
                    when (what) {
                        CORNER_TORCH -> Icon(painterResource(R.drawable.ic_torch), { color() }, null, Modifier.size(26.dp))
                        CORNER_CAMERA -> Icon(painterResource(R.drawable.ic_camera), { color() }, null, Modifier.size(26.dp))
                        else -> if (app != null) Image(app.icon, contentDescription = null, Modifier.size(38.dp))
                    }
                }
                if (!end) Text(
                    if (picking == null) "اضغط زاوية لتختار ما فيها" else if (picking == true) "الزاوية اليسرى" else "الزاوية اليمنى",
                    Modifier.weight(1f), color = ink.color, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        val end = picking ?: return@Column
        fun choose(what: String) { if (end) options.cornerEnd = what else options.cornerStart = what; picking = null }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton(glass, "الكشاف", R.drawable.ic_torch) { choose(CORNER_TORCH) }
            GlassButton(glass, "الكاميرا", R.drawable.ic_camera) { choose(CORNER_CAMERA) }
            GlassButton(glass, "فارغة") { choose("") }
        }
        AppPicker(vm, ink, { it.key == if (end) options.cornerEnd else options.cornerStart }, Modifier.heightIn(max = 340.dp)) { choose(it.key) }
    }
}

/** شبكة كل التطبيقات للاختيار منها، وعلى المختار حلقة، وفوقها حروفها. */
@Composable
fun AppPicker(vm: LauncherViewModel, ink: GlassInk, chosen: (AppEntry) -> Boolean, modifier: Modifier = Modifier, onPick: (AppEntry) -> Unit) = Column {
    val apps = vm.apps.orEmpty()
    val grid = rememberLazyGridState()
    Letters(remember(apps) { apps.map { it.section }.distinct() }, ink, Modifier.padding(top = 8.dp)) { letter -> grid.requestScrollToItem(apps.indexOfFirst { it.section == letter }) }
    LazyVerticalGrid(GridCells.Fixed(4), modifier.fillMaxWidth(), grid, contentPadding = PaddingValues(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(apps, key = { it.key }) { app ->
            val touches = remember { MutableInteractionSource() }
            val on by animateFloatAsState(if (chosen(app)) 1f else 0f, spring(dampingRatio = .6f, stiffness = 420f), label = "chosen")
            Column(
                Modifier.jelly(touches, depth = .12f).clickable(touches, indication = null) { onPick(app) },
                Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.size(60.dp).drawBehind {
                        if (on > .01f) drawRoundRect(ink.color, alpha = .34f * on.coerceAtMost(1f), cornerRadius = CornerRadius(20.dp.toPx()))
                    },
                    Alignment.Center,
                ) { Image(app.icon, contentDescription = null, Modifier.size(48.dp)) }
                Text(app.label, color = ink.color, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
