package app.harf.launcher

import android.app.Notification
import android.app.PendingIntent
import android.media.session.PlaybackState
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private val PILL = DpSize(94.dp, 30.dp)
/** عرض الغلاف والأعمدة على جانبي الفتحة. */
private val PILL_SIDES = 54.dp

/** فتحة الكاميرا في الشريط العلوي كما يصفها النظام: في الوسط أو في زاوية، ومنها الشق العريض في الجوالات الأقدم. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun cameraHole(): android.graphics.Rect? {
    val bar = WindowInsets.statusBarsIgnoringVisibility.getTop(LocalDensity.current)
    val view = LocalView.current
    // نافذة أعلى من شريط الحالة قد لا يخبرها النظام بالفتحة، فتُسأل عنها الشاشة نفسها.
    val cutout = view.rootWindowInsets?.displayCutout
        ?: remember(view, bar) { view.context.getSystemService(WindowManager::class.java).maximumWindowMetrics.windowInsets.displayCutout }
    return cutout?.boundingRects?.firstOrNull { it.top < bar }
}

/** ما تغطيه الجزيرة وهي تتسع: يختفي قبل أن يظهر طرفه من خلف زواياها. */
fun Modifier.behind(island: Animatable<Float, AnimationVector1D>) = graphicsLayer {
    alpha = 1 - (island.value * 3).coerceIn(0f, 1f)
    compositingStrategy = CompositingStrategy.ModulateAlpha
}

/** منتصف الكاميرا من أعلى الشاشة. المستطيل قد يبدأ من حافة الشاشة وينتهي أسفل الكاميرا، فمنتصفه هو أعلى منها. */
fun android.graphics.Rect.lens() = bottom - minOf(width(), height()) / 2f

fun android.graphics.Rect.isCentered(width: Int) = abs(centerX() - width / 2) < width / 6

/** تكفي [PILL] لفتحة عرضها حتى 40، والأعرض توسّعها حتى لا يختفي طرفاها تحته. */
private fun pillWidth(hole: Dp) = maxOf(PILL.width, hole + PILL_SIDES)

/** ما تحجزه الجزيرة من وسط الشريط العلوي، والفتحة وحدها حين لا يعمل شيء. [hole] عرض فتحة الوسط. يُقرأ عند القياس وحده. */
@Composable
fun islandRoom(hole: Dp): State<Dp> =
    animateDpAsState(if (Live.now != null) pillWidth(hole) + 10.dp else maxOf(40.dp, hole), spring(.9f, 260f), label = "room")

private val RED = Color(0xFFFF5A4D)
private val AMBER = Color(0xFFFFC46B)
private val GREEN = Color(0xFF6FE39A)
private val SOFT = Color(0xB3FFFFFF)

/**
 * جزيرة سوداء تلتحم بفتحة الكاميرا وتتمدد منها حين يعمل شيء من [Live].
 * الضغط يعيدك إلى التطبيق، والضغط المطوّل أو السحب لأسفل يفتح أزرار التحكم، وهي لا توقف شيئًا بنفسها.
 * [act] يفتح القفل أولًا إن كان الجوال مقفلًا.
 * فوق التطبيقات الأخرى ([Takeover]) تختفي حين تكون [shown] خاطئة، وتنطوي مع [outside]، وتخبر بمكانها في [onBounds].
 * و[still] للشاشة الخافتة: لا يتحرك فيها ما لا ينظر إليه أحد، ساعات والجوال على الطاولة.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Island(
    vm: LauncherViewModel,
    modifier: Modifier = Modifier,
    shown: Boolean = true,
    still: Boolean = false,
    outside: Int = 0,
    onBounds: (Rect) -> Unit = {},
    /** كم اتسعت، من 0 إلى 1. ومن يعرض الشريط العلوي يخفيه بها، فلا يظهر طرفه من خلف زواياها. */
    open: Animatable<Float, AnimationVector1D> = remember { Animatable(0f) },
    act: (then: () -> Unit) -> Unit = { it() },
) {
    val view = LocalView.current
    val context = view.context
    val density = LocalDensity.current
    val live: Any? = if (shown) Live.now else null
    var last by remember { mutableStateOf<Any?>(null) }
    if (live != null) last = live
    var wide by remember { mutableStateOf(false) }
    val grow = remember { Animatable(0f) }
    LaunchedEffect(live != null) {
        if (live == null) wide = false
        grow.animateTo(if (live == null) 0f else 1f, spring(dampingRatio = if (live == null) .9f else .62f, stiffness = 260f))
        if (live == null) last = null
    }
    // لحظة البطارية تفتح الجزيرة وحدها، وتطويها حين تمضي.
    val moment = live is PowerMoment
    LaunchedEffect(moment) { wide = moment }
    LaunchedEffect(outside) { wide = false }
    suspend fun settle(speed: Float = open.velocity) { open.animateTo(if (wide) 1f else 0f, spring(dampingRatio = if (wide) .72f else .85f, stiffness = 300f), speed) }
    LaunchedEffect(wide) { settle() }
    val now = last ?: return
    // الصغيرة، فمنها تخرج بطاقة التطبيق وإليها ترجع.
    val place = remember { arrayOf(Rect.Zero) }
    /** عرض المتسعة. */
    val room = remember { intArrayOf(0) }

    fun reopen() {
        val (packageName, request) = sourceOf(now)
        val app = vm.apps?.find { it.component.packageName == packageName }
        if (request == null && app == null) { wide = true; return }
        act {
            wide = false
            if (app != null) vm.launch(app, view, place[0], request) else if (request != null) context.send(request)
        }
    }

    // لحظة البطارية جاءت وحدها، فلا تأخذ لمسة ولا زر رجوع مما تحتها.
    BackHandler(wide && !moment) { wide = false }
    if (wide && !moment) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { wide = false } })

    // الفتحة في مكانها الحقيقي من الشاشة، وإلا فوسط الشريط العلوي.
    val bar = WindowInsets.statusBarsIgnoringVisibility.getTop(density).toFloat()
    val hole = cameraHole()?.takeIf { it.isCentered(view.width) }
    val pill = pillWidth(with(density) { (hole?.width() ?: 0).toDp() })
    val center = Offset(
        hole?.exactCenterX() ?: (view.width / 2f),
        when {
            bar <= 0 -> with(density) { 20.dp.toPx() }
            hole != null -> hole.lens()
            // بلا فتحة في الوسط قد يكون الشريط أقصر من الجزيرة، فتنزل حتى لا يقصها طرف الشاشة.
            else -> maxOf(bar / 2, with(density) { (PILL.height / 2 + 2.dp).toPx() })
        } + with(density) { vm.options.islandDrop.dp.toPx() },
    )
    val tall by animateFloatAsState(if (now is Playing) 176f else if (now is PowerMoment && now.charging) 112f else 128f, spring(.8f, 300f), label = "tall")
    val touches = remember { MutableInteractionSource() }
    val scope = rememberCoroutineScope()
    // تتبع الإصبع بقدر ما تطول، فيبقى طرفها تحته.
    val (travel, fling) = with(density) { (tall.dp - PILL.height).toPx() to FLING.toPx() }

    Box(
        modifier
            .layout { measurable, constraints ->
                val out = grow.value
                val big = open.value
                val edge = 10.dp.toPx()
                val seed = 12.dp.toPx()
                val width = lerp(lerp(seed, pill.toPx(), out), constraints.maxWidth - edge * 2, big).toInt().coerceAtLeast(1)
                val height = lerp(lerp(seed, PILL.height.toPx(), out.coerceAtMost(1.15f)), tall.dp.toPx(), big).toInt().coerceAtLeast(1)
                room[0] = constraints.maxWidth - (edge * 2).toInt()
                val card = measurable.measure(constraints.copy(width, width, height, height))
                val top = center.y - lerp(height / 2f, PILL.height.toPx() / 2, big.coerceIn(0f, 1f))
                layout(constraints.maxWidth, card.height) {
                    card.place(lerp(center.x - width / 2f, edge, big).toInt(), top.toInt())
                }
            }
            .onGloballyPositioned {
                val bounds = it.boundsInWindow()
                if (open.value < .05f) place[0] = bounds
                onBounds(bounds)
            }
            .graphicsLayer {
                shape = RoundedCornerShape(lerp(PILL.height.toPx() / 2, 40.dp.toPx(), open.value.coerceIn(0f, 1f)))
                clip = true
                alpha = (grow.value * 4).coerceIn(0f, 1f)
                shadowElevation = 14.dp.toPx() * open.value.coerceIn(0f, 1f)
            }
            .drawBehind {
                drawRect(Color.Black)
                // حافة زجاجية رفيعة تظهر حين تتمدد فقط، فتبقى الصغيرة جزءًا من الفتحة.
                val line = 1.dp.toPx()
                val corner = CornerRadius(lerp(PILL.height.toPx() / 2, 40.dp.toPx(), open.value.coerceIn(0f, 1f)))
                drawRoundRect(
                    Brush.verticalGradient(listOf(Color.White.copy(alpha = .1f), Color.White.copy(alpha = .34f))), Offset(line / 2, line / 2),
                    Size(size.width - line, size.height - line), corner, alpha = .35f + .65f * open.value.coerceIn(0f, 1f), style = Stroke(line),
                )
            }
            .draggable(
                rememberDraggableState { dy -> scope.follow(open, (open.value + dy / travel).coerceIn(0f, 1f)) }, Orientation.Vertical,
                onDragStopped = { speed ->
                    wide = if (abs(speed) > fling) speed > 0 else open.value > if (wide) .75f else .25f
                    settle(speed / travel)
                },
            )
            .combinedClickable(touches, indication = null, onLongClickLabel = "أزرار التحكم", onLongClick = { wide = true }, onClick = ::reopen)
            .semantics { contentDescription = nameOf(now) },
    ) {
        // يختفي الصغير قبل أن يظهر الكبير، فلا يتداخلان. ولا يُعاد التركيب إلا عند هذين الحدين، لا مع كل إطار.
        val small by remember { derivedStateOf { open.value < .5f } }
        val large by remember { derivedStateOf { open.value > .3f } }
        if (small) Kind(
            now,
            Modifier.fillMaxSize().graphicsLayer { alpha = ((grow.value - .55f) * 2.4f).coerceIn(0f, 1f) * (1 - open.value * 3).coerceIn(0f, 1f) }.padding(horizontal = 6.dp),
        ) { live ->
            Row(Modifier.fillMaxSize(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                when (live) {
                    is Playing -> {
                        Cover(vm, live, 21.dp, 6.5.dp)
                        // مؤقت يعمل مع الموسيقى: وقته أهم من أعمدتها.
                        val timer = Live.timer
                        if (timer == null) Beats(live, Modifier.padding(end = 3.dp).size(19.dp, 15.dp), still) else FixedHeight { Left(timer, SMALL_SP, AMBER, short = true) }
                    }
                    is Recording -> {
                        Pulse(Modifier.padding(start = 5.dp).size(10.dp), still)
                        FixedHeight { Elapsed(live, SMALL_SP) }
                    }
                    is Countdown -> {
                        Icon(painterResource(R.drawable.ic_snooze), contentDescription = null, Modifier.padding(start = 2.dp).size(17.dp), tint = AMBER)
                        FixedHeight { Left(live, SMALL_SP, AMBER, short = true) }
                    }
                    is PowerMoment -> {
                        val color = if (live.charging) GREEN else RED
                        Icon(painterResource(R.drawable.ic_bolt), contentDescription = null, Modifier.padding(start = 2.dp).size(17.dp), tint = color)
                        FixedHeight { Text("${live.level}%", Modifier.padding(end = 2.dp), color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                    }
                }
            }
        }
        if (large) Kind(
            now,
            // تُرتَّب مرة بمقاسها كاملةً وتصغر مع عرض الجزيرة، فلا يُقص طرفاها ولا يُعاد ترتيبها مع كل إطار.
            Modifier.layout { measurable, constraints ->
                val full = measurable.measure(Constraints.fixed(room[0], tall.dp.roundToPx()))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    full.placeWithLayer((constraints.maxWidth - full.width) / 2, 0) {
                        alpha = ((open.value - .33f) * 2).coerceIn(0f, 1f)
                        scaleX = constraints.maxWidth / full.width.toFloat()
                        scaleY = scaleX
                        transformOrigin = TransformOrigin(.5f, 0f)
                    }
                }
            }.padding(start = 18.dp, end = 18.dp, top = 38.dp, bottom = 14.dp),
        ) { live ->
            FixedHeight {
                when (live) {
                    is Playing -> Player(vm, live)
                    is Recording -> Running("تسجيل جارٍ", live.actions, { Pulse(Modifier.size(16.dp)) }) { Elapsed(live, 20f) }
                    is Countdown -> Running(live.title.ifEmpty { "مؤقت" }, live.actions, { Icon(painterResource(R.drawable.ic_snooze), contentDescription = null, Modifier.size(26.dp), tint = AMBER) }) { Left(live, 20f, AMBER) }
                    is PowerMoment -> PowerCard(live) { wide = false }
                }
            }
        }
    }
}

private val SMALL_SP @Composable get() = MaterialTheme.typography.labelSmall.fontSize.value

/** التطبيق صاحب ما يعمل الآن، والصفحة التي يفتحها. */
fun sourceOf(live: Any?): Pair<String?, PendingIntent?> = when (live) {
    is Playing -> live.packageName to live.open
    is Recording -> live.packageName to live.open
    is Countdown -> live.packageName to live.open
    else -> null to null
}

private fun nameOf(live: Any) = when (live) {
    is Playing -> "يعمل الآن: ${live.title}"
    is Countdown -> "مؤقت يعمل"
    is PowerMoment -> if (live.charging) "يشحن، ${live.level}%" else "البطارية ${live.level}%"
    else -> "تسجيل جارٍ"
}

/** ما يعمل يذوب أحده في الآخر، أما تحديث الشيء نفسه فبلا حركة. */
@Composable
private fun Kind(now: Any, modifier: Modifier, content: @Composable (Any) -> Unit) =
    AnimatedContent(rememberSame(now, by = now::class), modifier, transitionSpec = { swap() using null }, label = "kind") { content(it.value) }

@Composable
fun Cover(vm: LauncherViewModel, media: Playing, size: Dp, corner: Dp) {
    // كل تحديث من المشغّل يحمل نسخة جديدة من الصورة نفسها، فلا يتحرك الغلاف إلا مع مقطع آخر.
    AnimatedContent(
        rememberSame(media, by = Triple(media.packageName, media.title, media.art != null)),
        transitionSpec = { fadeIn() + scaleIn(initialScale = .7f) togetherWith fadeOut() + scaleOut() }, label = "cover",
    ) {
        val shown = it.value
        val art = shown.art ?: vm.apps?.find { it.component.packageName == shown.packageName }?.icon
        if (art != null) Image(art, contentDescription = null, Modifier.size(size).clip(RoundedCornerShape(corner)), contentScale = ContentScale.Crop)
    }
}

/**
 * أعمدة قائمة والصوت يعمل، ونقاط وهو متوقف. تتحرك [LIVELY_MS] مع كل مقطع جديد وكلما ظهرت ثم تقف مكانها:
 * النظام يعيد تركيب الشاشة كلها مع كل رسمة منها، ولو كان التطبيق الذي تحتها ساكنًا.
 */
@Composable
private fun Beats(media: Playing, modifier: Modifier, still: Boolean = false) {
    val playing = media.isPlaying && !still
    val strength by animateFloatAsState(if (playing) 1f else 0f, spring(stiffness = 120f), label = "strength")
    var clock by remember { mutableFloatStateOf(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(playing, media.title) {
        // 30 رسمة في الثانية تكفيها.
        if (playing) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { withTimeoutOrNull(LIVELY_MS) { while (true) { delay(33); clock += .033f } } }
    }
    // وطلبها يقولها للنظام: بلا طلب ترث ما حولها، وهو أعلى تردد، فتبقى الشاشة عليه ما دامت الموسيقى تعمل.
    Canvas(modifier.preferredFrameRate(BEAT_RATE)) {
        val wide = size.width / 7
        for (i in 0..3) {
            val wave = .5f + .28f * sin(clock * (7.1f + i * 1.7f) + i * 1.9f) + .22f * sin(clock * (11.3f - i * 1.3f) + i)
            val tall = size.height * lerp(.18f, .2f + .8f * wave.coerceIn(0f, 1f), strength)
            drawRoundRect(BEAT, Offset(i * wide * 2, (size.height - tall) / 2), Size(wide, tall), CornerRadius(wide / 2))
        }
    }
}

private val BEAT = Color(0xFFFFB199)
private const val BEAT_RATE = 30f
private const val LIVELY_MS = 10_000L

@Composable
private fun Pulse(modifier: Modifier, still: Boolean = false) {
    val glow = remember { Animatable(1f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(still) {
        if (still) glow.snapTo(1f)
        else lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            withTimeoutOrNull(LIVELY_MS) { while (true) { glow.animateTo(.35f, spring(stiffness = 60f)); glow.animateTo(1f, spring(stiffness = 60f)); delay(400) } }
            glow.animateTo(1f)
        }
    }
    Canvas(modifier.preferredFrameRate(BEAT_RATE)) { drawCircle(RED, alpha = glow.value) }
}

fun clockText(ms: Long): String {
    val s = ms / 1000
    val tail = "%02d".format(java.util.Locale.ROOT, s % 60)
    return if (s < 3600) "${s / 60}:$tail" else "${s / 3600}:${"%02d".format(java.util.Locale.ROOT, s / 60 % 60)}:$tail"
}

@Composable
private fun Elapsed(recording: Recording, fontSize: Float) {
    var text by remember { mutableStateOf("0:00") }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(recording.since) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val past = SystemClock.elapsedRealtime() - recording.since
                text = clockText(past)
                delay(1000 - past % 1000)
            }
        }
    }
    Text(text, Modifier.padding(end = 4.dp), color = RED, style = MaterialTheme.typography.labelSmall.copy(fontSize = fontSize.sp, fontFeatureSettings = "tnum"), maxLines = 1)
}

/** ما بقي من المؤقت. [short] لمكان ضيق: ما زاد عن ساعة بالدقائق وحدها. */
@Composable
fun Left(timer: Countdown, fontSize: Float, color: Color, short: Boolean = false) {
    var text by remember { mutableStateOf("") }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(timer) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val ms = (timer.until - SystemClock.elapsedRealtime()).coerceAtLeast(0)
                // تقريب لأعلى، فتظهر 0:01 في آخر ثانية لا 0:00.
                val shown = (ms + 999) / 1000 * 1000
                text = if (short && shown >= 3_600_000) "${shown / 60_000}د" else clockText(shown)
                if (ms == 0L) break
                delay((ms - 1) % 1000 + 1)
            }
        }
    }
    Text(text, Modifier.padding(end = 4.dp), color = color, style = MaterialTheme.typography.labelSmall.copy(fontSize = fontSize.sp, fontFeatureSettings = "tnum"), maxLines = 1)
}

/** المشغّل: الغلاف والعنوان، ثم شريط التقدم، ثم الأزرار. */
@Composable
fun Player(vm: LauncherViewModel, media: Playing) {
    Column(Modifier.fillMaxSize(), Arrangement.SpaceBetween) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Cover(vm, media, 48.dp, 13.dp)
            Track(media, Modifier.weight(1f))
            Beats(media, Modifier.size(24.dp, 18.dp))
        }
        // أزرار التشغيل وشريط التقدم لا تنعكس مع العربية، كما في كل المشغلات.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            if (media.duration > 0) Progress(media)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(26.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                Key("السابق", media.can(PlaybackState.ACTION_SKIP_TO_PREVIOUS), media::previous) { skip(-1) }
                PlayKey(media)
                Key("التالي", media.can(PlaybackState.ACTION_SKIP_TO_NEXT), media::next) { skip(1) }
            }
        }
    }
}

/** المشغّل في سطر واحد، حين تحتاج الإشعارات إلى مكانه. */
@Composable
fun PlayerLine(vm: LauncherViewModel, media: Playing) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Cover(vm, media, 48.dp, 13.dp)
    Track(media, Modifier.weight(1f))
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row {
            PlayKey(media)
            Key("التالي", media.can(PlaybackState.ACTION_SKIP_TO_NEXT), media::next) { skip(1) }
        }
    }
}

@Composable
private fun Track(media: Playing, modifier: Modifier) = AnimatedContent(media.title to media.artist, modifier, transitionSpec = { swap() }, label = "track") { (title, artist) ->
    Column(Modifier.fillMaxWidth()) {
        Text(title.ifEmpty { "يعمل الآن" }, color = Color.White, style = MaterialTheme.typography.labelLarge.copy(lineHeight = 22.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (artist.isNotEmpty()) Text(artist, color = SOFT, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PlayKey(media: Playing) {
    val pause by animateFloatAsState(if (media.isPlaying) 1f else 0f, spring(.6f, 420f), label = "pause")
    Key(if (media.isPlaying) "أوقف مؤقتًا" else "شغّل", true, media::toggle) { playPause(pause, Color.White) }
}

@Composable
private fun Key(label: String, enabled: Boolean, onClick: () -> Unit, glyph: DrawScope.() -> Unit) {
    val touches = remember { MutableInteractionSource() }
    val lit by animateFloatAsState(if (enabled) 1f else .3f, spring(stiffness = 420f), label = "lit")
    Box(
        Modifier.jelly(touches, depth = .22f).size(48.dp, 44.dp).clip(CircleShape)
            .clickable(touches, indication = null, enabled = enabled, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Canvas(Modifier.size(26.dp).graphicsLayer { alpha = lit }) { glyph() } }
}

private fun DrawScope.skip(way: Int) {
    val h = size.height * .5f
    for (i in 0..1) {
        val x = size.width / 2 + way * (i - 1) * h * .82f
        drawPath(Path().apply { moveTo(x, size.height / 2 - h / 2); lineTo(x + way * h * .8f, size.height / 2); lineTo(x, size.height / 2 + h / 2); close() }, Color.White)
    }
}

/** المثلث ينشطر إلى عمودين: [pause] من 0 تشغيل إلى 1 إيقاف. */
fun DrawScope.playPause(pause: Float, color: Color) {
    val (w, h) = size.width * .78f to size.height * .86f
    val (x, y) = (size.width - w) / 2 + w * .06f * (1 - pause) to (size.height - h) / 2
    val p = pause.coerceIn(0f, 1f)
    val gap = w * .3f * p
    val mid = x + w / 2
    drawPath(Path().apply { moveTo(x, y); lineTo(mid - gap / 2, y + h * .25f * (1 - p)); lineTo(mid - gap / 2, y + h * (1 - .25f * (1 - p))); lineTo(x, y + h); close() }, color)
    drawPath(Path().apply { moveTo(mid + gap / 2, y + h * .25f * (1 - p)); lineTo(x + w, y + h * .5f * (1 - p)); lineTo(x + w, y + h * (1 - .5f * (1 - p))); lineTo(mid + gap / 2, y + h * (1 - .25f * (1 - p))); close() }, color)
}

@Composable
private fun Progress(media: Playing) {
    var at by remember { mutableLongStateOf(media.position()) }
    var held by remember { mutableStateOf<Float?>(null) }
    val current by rememberUpdatedState(media)
    val canSeek = media.can(PlaybackState.ACTION_SEEK_TO)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(media) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { at = media.position(); delay(500) } } }
    val thick by animateFloatAsState(if (held == null) 1f else 1.8f, spring(.6f, 500f), label = "thick")
    val style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        val shown = held?.let { (it * media.duration).toLong() } ?: at
        Text(clockText(shown), color = SOFT, style = style)
        Canvas(
            Modifier.weight(1f).height(26.dp).then(
                if (!canSeek) Modifier else Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        fun part(x: Float) = (x / size.width).coerceIn(0f, 1f)
                        held = part(down.position.x)
                        do {
                            val change = awaitPointerEvent().changes.first()
                            change.consume()
                            held = part(change.position.x)
                        } while (change.pressed)
                        val to = ((held ?: 0f) * current.duration).toLong()
                        at = to
                        held = null
                        current.seek(to)
                    }
                },
            ),
        ) {
            val line = 5.dp.toPx() * thick
            val done = held ?: (shown / media.duration.toFloat())
            drawLine(Color.White.copy(alpha = .26f), Offset(line / 2, center.y), Offset(size.width - line / 2, center.y), line, StrokeCap.Round)
            drawLine(Color.White, Offset(line / 2, center.y), Offset(line / 2 + (size.width - line) * done.coerceIn(0f, 1f), center.y), line, StrokeCap.Round)
        }
        Text(clockText(media.duration), color = SOFT, style = style)
    }
}

/** تسجيل أو مؤقت: اسمه ووقته، وأزرار تطبيقه. */
@Composable
private fun Running(title: String, actions: List<Notification.Action>, mark: @Composable () -> Unit, time: @Composable () -> Unit) {
    val context = LocalView.current.context
    Row(Modifier.fillMaxSize(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        mark()
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, style = MaterialTheme.typography.labelLarge.copy(lineHeight = 22.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            time()
        }
        AnimatedContent(rememberSame(actions, by = actions.map { it.title.toString() }), transitionSpec = { swap() }, label = "actions") { shown ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (action in shown.value) Pill(action.title.toString()) { context.send(action.actionIntent) }
            }
        }
    }
}

@Composable
private fun Pill(text: String, onClick: () -> Unit) {
    val touches = remember { MutableInteractionSource() }
    Box(
        Modifier.jelly(touches, depth = .1f).clip(CircleShape).drawBehind { drawRect(Color.White, alpha = .16f) }
            .clickable(touches, indication = null, onClick = onClick).height(48.dp).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1) }
}

/** بدأ الشحن، أو قاربت البطارية على النفاد. */
@Composable
private fun PowerCard(power: PowerMoment, onDone: () -> Unit) {
    val context = LocalView.current.context
    val color = if (power.charging) GREEN else RED
    val fill = remember { Animatable(0f) }
    LaunchedEffect(Unit) { fill.animateTo(power.level / 100f, spring(dampingRatio = .85f, stiffness = 60f)) }
    Row(Modifier.fillMaxSize(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_bolt), contentDescription = null, Modifier.size(22.dp), tint = color)
                Text(power.text, Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.labelLarge.copy(lineHeight = 22.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${power.level}%", color = color, style = MaterialTheme.typography.labelLarge.copy(lineHeight = 22.sp, fontFeatureSettings = "tnum"))
            }
            Canvas(Modifier.fillMaxWidth().height(6.dp)) {
                drawRoundRect(Color.White, alpha = .2f, cornerRadius = CornerRadius(size.height / 2))
                val part = size.width * fill.value
                drawRoundRect(color, Offset(size.width - part, 0f), Size(part, size.height), CornerRadius(size.height / 2))
            }
        }
        if (!power.charging) Pill("وفّر الطاقة") { onDone(); context.savePower() }
    }
}
