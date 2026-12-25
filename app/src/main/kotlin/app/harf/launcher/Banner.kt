package app.harf.launcher

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

private const val STAY_MS = 6_000L
/** ما تبقاه البطاقة على الأقل حين ينتظر غيرها. */
private const val SHORT_STAY_MS = 2_000L

/**
 * إشعار وصل والرئيسية ظاهرة: قطرة تسقط من أعلى الشاشة ثم تتمدد إلى بطاقة.
 * ما يصل بعده ينتظر دوره، والرسالة التالية من المحادثة نفسها تتبدل في مكانها.
 * السحب لأسفل يفتح الرد والخيارات، ولأعلى يبعدها، وجانبًا يحذف الإشعار، والضغط يفتحه.
 * فوق التطبيقات الأخرى ([Takeover]) لا تصل لوحة المفاتيح إليها، فيُكتب الرد في [onReply]،
 * و[outside] يزيد مع كل لمسة خارجها فتخرج المفتوحة، وتبقى رسالتها في اللوحة.
 * و[passed] ما حكمت هي بأنه جديد: لو أُعيد الحكم هنا بعد أن ثقل الجوال لبقيت نافذتها فارغة وضاعت البطاقة.
 */
@Composable
fun Banner(
    vm: LauncherViewModel,
    glass: GlassSource,
    quiet: Boolean,
    modifier: Modifier,
    outside: Int = 0,
    onShown: (Boolean) -> Unit = {},
    passed: List<Arrival>? = null,
    onReply: ((Note) -> Unit)? = null,
) {
    // [card] ما فتح البطاقة، و[shown] آخر ما وصل من محادثتها.
    var card by remember { mutableStateOf<Arrival?>(null) }
    var shown by remember { mutableStateOf<Arrival?>(null) }
    val waiting = remember { mutableStateListOf<Arrival>() }
    var expanded by remember { mutableStateOf(false) }
    // أُبعدت أو حُذفت: تكمل خروجها دائمًا، وما يصل من محادثتها تُفتح له بطاقة جديدة.
    var leaving by remember { mutableStateOf(false) }
    fun show(next: Arrival?) {
        card = next
        shown = next
        expanded = next?.reply == true
        leaving = false
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val arrivals = passed ?: Notes.arrivals
    var met by remember { mutableStateOf<Arrival?>(null) }
    LaunchedEffect(arrivals) {
        // ما وصل وأنت داخل تطبيق رأيته هناك، فلا يُعاد حين ترجع.
        val here = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && !quiet
        for (new in arrivals.drop(arrivals.indexOf(met) + 1)) {
            val same = new.note.key == shown?.note?.key && !leaving
            if (new.reply) {
                // الرد القادم من شاشة القفل يُكمَل في الرئيسية، ويسبق ما قبله.
                if (onReply != null) continue
                shown?.takeIf { !same && !leaving }?.let { waiting.add(0, it) }
                show(new)
            } else if (here && (passed != null || SystemClock.uptimeMillis() - new.at < JUST_NOW_MS)) {
                if (shown == null) show(new)
                else if (same) shown = new
                else {
                    waiting.removeAll { it.note.key == new.note.key }
                    waiting += new
                }
            }
        }
        met = arrivals.lastOrNull() ?: met
    }
    LaunchedEffect(quiet) { if (quiet) waiting.clear() } // اللوحة تعرضها كلها.
    LifecycleStartEffect(Unit) { onStopOrDispose { show(null); waiting.clear() } }
    LaunchedEffect(outside) { if (outside > 0 && expanded) leaving = true }
    LaunchedEffect(shown != null) { onShown(shown != null) }

    val now = shown ?: return
    // التطبيق قد يحدّث الإشعار أو يحذفه أثناء ظهوره، فتخرج البطاقة بآخر ما كان فيها.
    val live = Notes.find(now.note.key)
    var note by remember(now) { mutableStateOf(now.note) }
    if (live != null) note = live else leaving = true
    key(card) {
        Drop(vm, glass, now, note, { waiting.isNotEmpty() }, expanded, { expanded = it }, leaving, { leaving = true }, onReply, modifier) {
            // تجدد الإشعار في آخر لحظة من خروج بطاقته، فتبقى له.
            if (shown === now) {
                // ما قُرئ أو حُذف وهو ينتظر لا يُعرض.
                waiting.removeAll { next -> Notes.find(next.note.key) == null }
                show(waiting.removeFirstOrNull())
            }
        }
    }
}

@Composable
private fun Drop(
    vm: LauncherViewModel,
    glass: GlassSource,
    now: Arrival,
    note: Note,
    othersWait: () -> Boolean,
    expanded: Boolean,
    onExpand: (Boolean) -> Unit,
    leaving: Boolean,
    onLeave: () -> Unit,
    onReply: ((Note) -> Unit)?,
    modifier: Modifier,
    onGone: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val dp = LocalDensity.current.density
    val fall = remember { Animatable(0f) }
    val spread = remember { Animatable(0f) }
    val pull = remember { Animatable(0f) }
    /** ارتفاعها وما فوقها، فلا يبقى منها شيء حين تخرج. */
    var tall by remember { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }
    /** سرعة الإصبع التي قذفتها لأعلى، وnull إن خرجت وحدها. */
    var thrown by remember { mutableStateOf<Float?>(null) }

    suspend fun leave() {
        // المقذوفة تكمل طريقها من تحت الإصبع كما هي، ولا تنكمش في مكانها أولًا.
        thrown?.let { speed ->
            pull.animateTo(-tall, spring(stiffness = 500f), speed)
            return onGone()
        }
        spread.animateTo(0f, tween(180, easing = FastOutSlowInEasing))
        fall.animateTo(0f, tween(180, easing = FastOutSlowInEasing))
        onGone()
    }
    // الدخول والبقاء والخروج في مكان واحد: ما يتغير أثناءها يلغيها ويكمل من حيث وصلت، فلا تعلق في منتصف الطريق.
    LaunchedEffect(now, leaving, expanded, held) {
        if (leaving) return@LaunchedEffect leave()
        val above = fall.value == 0f
        launch { fall.animateTo(1f, spring(dampingRatio = .62f, stiffness = 320f)) }
        launch {
            if (above) delay(170)
            spread.animateTo(1f, spring(dampingRatio = .7f, stiffness = 260f))
        }
        if (expanded || held) return@LaunchedEffect
        delay(SHORT_STAY_MS)
        withTimeoutOrNull(STAY_MS - SHORT_STAY_MS) { snapshotFlow(othersWait).first { it } }
        leave()
    }

    Box(
        modifier
            .graphicsLayer {
                translationY = (fall.value - 1) * 140.dp.toPx() + pull.value
                // تستطيل مع السحب كقطرة قبل أن تنفصل.
                val stretch = (pull.value / 160.dp.toPx()).coerceIn(0f, .3f)
                scaleX = 1 - stretch * .25f
                scaleY = 1 + stretch * .5f
            }
            .draggable(
                rememberDraggableState { dy -> scope.follow(pull, pull.value + dy * if (dy > 0) .45f else 1f) },
                Orientation.Vertical,
                onDragStarted = { held = true },
                onDragStopped = { velocity ->
                    held = false
                    if (pull.value < -20 * dp || velocity < -600 * dp) { thrown = velocity.coerceAtMost(0f); onLeave() }
                    else {
                        if (pull.value > 22 * dp) onExpand(true)
                        pull.animateTo(0f, spring(dampingRatio = .55f, stiffness = 420f), velocity * if (velocity > 0) .45f else 1f)
                    }
                },
            )
            .onSizeChanged { tall = it.height + 140 * dp }
            .layout { measurable, constraints ->
                val width = lerp(74.dp.toPx(), constraints.maxWidth.toFloat(), spread.value.coerceIn(0f, 1f)).roundToInt()
                val card = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                layout(constraints.maxWidth, card.height) { card.place((constraints.maxWidth - width) / 2, 0) }
            },
    ) {
        NoteCard(
            vm, glass, note, showText = true, expanded, Modifier.fillMaxWidth(),
            onExpand = { onExpand(!expanded) },
            act = { it(); onLeave() },
            // خلفها أيقونات لا خلفية هادئة، فتحتاج زجاجًا أكثف ليُقرأ النص.
            blur = 26.dp, calm = .55f,
            startReplying = now.reply,
            onReply = onReply?.let { { it(note); onLeave() } },
        )
    }
}
