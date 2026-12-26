package app.harf.launcher

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.view.View
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Badge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun Context.toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
fun View.toast(text: String) = context.toast(text)

/** التطبيق قد يُحذف أو يُقفل ملفه بين عرضه والضغط عليه. */
fun View.tryOpen(entry: AppEntry, open: () -> Unit) = try {
    open()
    true
} catch (_: RuntimeException) {
    toast("تعذّر فتح ${entry.label}")
    false
}

/**
 * [from] مكان أيقونته، ومنه ينمو التطبيق. ومن الرئيسية تنمو [OpeningCard] منه أولًا، ثم يكمل التطبيق فوقها من [HANDOFF] من الطريق.
 * [request] صفحة بعينها يفتحها التطبيق بدل أوله، كأغنية تعمل الآن.
 */
fun LauncherViewModel.launch(entry: AppEntry, view: View, from: Rect, request: PendingIntent? = null) {
    val covered = view.context is MainActivity && !from.isEmpty
    if (covered && opened != null) return // ضغطة ثانية والتطبيق في طريقه.
    openedFrom = from
    opened = entry
    if (!covered) detours++
    val source = android.graphics.Rect(from.left.toInt(), from.top.toInt(), from.right.toInt(), from.bottom.toInt())
    // لا من الشاشة كلها، فعندها لا يبقى من حركة النظام إلا الذوبان. ولا من الأيقونة، فتُرى وهي تكبر مرتين.
    val area = if (covered) lerp(from, view.rootView.run { Rect(0f, 0f, width.toFloat(), height.toFloat()) }, HANDOFF) else from
    val growing = ActivityOptions.makeScaleUpAnimation(view, area.left.toInt(), area.top.toInt(), area.width.toInt(), area.height.toInt())
    val options = growing.toBundle()
    viewModelScope.launch {
        if (covered) delay(LEAD_MS)
        // النداء ينتظر رد النظام، فعلى خيط الرسم يوقف البطاقة في منتصف نموها.
        val done = withContext(Dispatchers.IO) {
            try {
                if (request == null || !request.sent(growing)) launcherApps.startMainActivity(entry.component, entry.user, source, options)
                true
            } catch (_: RuntimeException) {
                false
            }
        }
        if (!done) {
            view.toast("تعذّر فتح ${entry.label}")
            if (opened === entry) opened = null
        }
    }
}

/** false إذا سحب التطبيق طلبه. منذ أندرويد 14 لا يفتح شيئًا إن لم يأذن مُرسِله صراحة. */
private fun PendingIntent.sent(options: ActivityOptions) = try {
    send(options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle())
    true
} catch (_: PendingIntent.CanceledException) {
    false
}

/** عدد الإشعارات عند زاوية الأيقونة. لا يُركَّب لأيقونة لم يصلها إشعار. */
@Composable
fun BoxScope.CountBadge(of: () -> Int) {
    val badge = remember { MutableTransitionState(0) }
    val now by rememberUpdatedState(of)
    val count by remember { derivedStateOf { now() } }
    badge.targetState = count
    if (count > 0 || badge.currentState > 0) rememberTransition(badge, "badge").AnimatedContent(
        Modifier.align(Alignment.TopEnd).offset(6.dp, (-6).dp),
        transitionSpec = {
            scaleIn(spring(dampingRatio = .65f, stiffness = 500f)) togetherWith scaleOut() using SizeTransform(clip = false)
        },
    ) { shown ->
        if (shown > 0) Badge(containerColor = BadgeRed, contentColor = Color.White) {
            Text(if (shown > 99) "99+" else "$shown", style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** أيقونة فوق اسمها. الضغط المطول تديره [Desk] لأن السحب يعبر الصفحات والشريط والمجلدات. */
@Composable
fun AppItem(
    vm: LauncherViewModel,
    entry: AppEntry,
    size: Dp,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    /** null في الشريط السفلي أو حين تُخفى الأسماء. */
    nameInk: (() -> Color)? = null,
) {
    val view = LocalView.current
    val touches = remember { MutableInteractionSource() }
    // يُقرأ عند الضغط وحده: حساب مكان كل أيقونة مع كل إطار من التقليب يبطئه.
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }

    Box(
        modifier
            .clickable(touches, indication = null) { vm.launch(entry, view, place[0]?.takeIf { it.isAttached }?.boundsInWindow() ?: Rect.Zero) }
            .semantics {
                contentDescription = entry.label
                onLongClick("خيارات") { onMenu(); true }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.onPlaced { place[0] = it }.jelly(touches, depth = .14f)) {
                Image(
                    entry.icon,
                    contentDescription = null,
                    Modifier.size(size),
                )
                CountBadge { Notes.badgeOf(entry) }
            }
            if (nameInk != null) IconName(entry.label, nameInk)
        }
    }
}

/** قائمة الأيقونة في الرئيسية وفي المجلد. */
@Composable
fun MenuScope.AppItems(vm: LauncherViewModel, entry: AppEntry) {
    val view = LocalView.current
    val docked = entry in vm.dock
    ShortcutItems(vm, entry)
    Item(if (docked) "أزِل من الشريط السفلي" else "أضِف إلى الشريط السفلي") {
        if (vm.unlocked() && !vm.toggleDock(entry)) view.toast("الشريط يتسع لـ $DOCK_SIZE تطبيقات، أزِل واحدًا أولًا")
    }
    if (!docked) Item("أزِل من الرئيسية") { vm.take(AppTile(entry.key)) }
    Item("معلومات التطبيق") {
        view.tryOpen(entry) { vm.launcherApps.startAppDetailsActivity(entry.component, entry.user, null, null) }
    }
    if (entry.removable) Item("إلغاء التثبيت", alert = true) { view.uninstall(entry) }
}
