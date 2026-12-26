package app.harf.launcher

import android.content.Intent
import android.graphics.Paint
import android.graphics.Rect
import android.icu.text.SimpleDateFormat
import android.icu.util.ULocale
import android.os.PowerManager
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LockScreen(
    vm: LauncherViewModel,
    backdrop: Backdrop,
    privacy: Privacy,
    enrolled: LockKind,
    guard: Guard,
    phase: LockPhase,
    dimmer: Dimmer,
    onUnlock: (then: () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val wake = rememberWake(phase, dimmer, vm.staysDim && !dimmer.saving)
    val now = rememberMinute()
    // زحزحة خفيفة كل دقيقة والشاشة خافتة، حتى لا يبقى أثر الساعة فيها.
    fun GraphicsLayerScope.nudge() = (now.value.time / 60_000 % 7 - 3) * 1.5.dp.toPx() * (1 - wake.level)
    val scope = rememberCoroutineScope()
    // كالرئيسية: ثابتة لا تميل مع اليد، فلا تقفز الخلفية بين الشاشتين.
    val tilt = { Offset.Zero }
    // كم ارتفعت الشاشة مع الإصبع: من 0 إلى 1.
    val lift = remember { Animatable(0f) }
    val zoom = { lift.value * ENTRANCE_ZOOM + (1 - wake.level) * .05f }
    val glass = rememberGlassSource(backdrop, tilt, zoom) { lift.value + wake.level }
    val bright = MaterialTheme.colorScheme.onSurface
    val ink = { lerp(lerp(backdrop.glow, Color.White, .45f), lerp(bright, backdrop.accent, .1f), wake.level) }
    LaunchedEffect(phase) {
        if (phase == LockPhase.Locked || phase == LockPhase.Refused) lift.animateTo(0f, spring(dampingRatio = .8f, stiffness = Spring.StiffnessMediumLow))
        else if (phase == LockPhase.Open) lift.animateTo(1f, spring(stiffness = Spring.StiffnessMedium))
    }

    val kind = vm.lockKind ?: enrolled
    val hasFinger = guard != Guard.None && (enrolled == LockKind.Finger || kind == LockKind.Finger || kind == LockKind.Both)

    // ضغطة مطولة على الأيقونة العليا تجعل علامة البصمة تُسحب إلى مكانها الصحيح.
    var placing by remember { mutableStateOf(false) }
    LaunchedEffect(phase, dimmer.state) { placing = false }

    // المسافة التي تكتمل عندها الحركة، وهي أيضًا أقل سرعة تُعدّ رمية في الثانية.
    val travel = with(LocalDensity.current) { 340.dp.toPx() }

    val word = remember { WordLine() }
    val accent = { lerp(backdrop.glow, backdrop.accent, wake.level) }

    // السحب وحده يصل إلى الرئيسية دائمًا، حتى لو أُقفل الجوال وأنت داخل تطبيق.
    fun home() {
        vm.entrance++
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
    }

    /** [speed] سرعة الإصبع حين رُفع، بمسافات [travel] في الثانية. */
    fun open(speed: Float = 0f, then: () -> Unit = ::home) {
        scope.launch { lift.animateTo(1f, spring(stiffness = Spring.StiffnessMedium), speed) }
        onUnlock(then)
    }

    Box(
        Modifier
            .fillMaxSize()
            .preferredFrameRate(FrameRateCategory.High)
            .semantics { onClick("افتح القفل") { open(); true } }
            .then(wake.onTouch)
            .draggable(
                rememberDraggableState { dy -> scope.follow(lift, (lift.value - dy / travel).coerceIn(0f, 1f)) },
                Orientation.Vertical,
                onDragStopped = { velocity ->
                    if (velocity < -travel || lift.value > .3f && velocity < travel) open(-velocity / travel)
                    else lift.animateTo(0f, spring(dampingRatio = .8f, stiffness = Spring.StiffnessMediumLow), -velocity / travel)
                },
            ),
    ) {
        BackdropImage(backdrop, Modifier.glassSource(glass), tilt, zoom)
        Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = lerp(DIM * (1 - wake.level), 1f, wake.rest)) })
        val island = remember { Animatable(0f) }
        StatusLine(vm, Notes.cards.filter { it.isListed(privacy) }, time = null, ink, Modifier.behind(island).graphicsLayer { alpha = lerp(.6f, 1f, wake.level) * (1 - wake.rest); translationX = nudge() })
        // والشاشة مضيئة تظهر الموسيقى والمؤقت بين الزاويتين، فلا يتكرران في الجزيرة.
        val barUp = dimmer.state == Dimmer.State.Bright && !placing
        val inIsland = !barUp || Live.power != null || Live.recording != null
        Island(vm, Modifier.graphicsLayer { alpha = lerp(.7f, 1f, wake.level) * (1 - wake.rest) }, shown = inIsland, still = dimmer.state != Dimmer.State.Bright, open = island) { then -> open(then = then) }
        // خارج العمود لأنها تبقى مكانها بينما يرتفع الباقي مع الإصبع.
        LockSign(
            kind, guard, phase, { lift.value }, ink, dimmer.state != Dimmer.State.Bright,
            Modifier.align(Alignment.TopCenter).graphicsLayer { alpha = 1 - wake.rest; translationX = nudge() }
                .windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility).padding(top = 14.dp)
                .pointerInput(hasFinger) { if (hasFinger) detectTapGestures(onLongPress = { placing = true }) },
        )
        if (hasFinger) SensorMark(
            vm, glass, phase, shown = guard == Guard.Locked, placing, { lift.value }, { wake.level }, ink, dimmer.state != Dimmer.State.Bright,
            onPress = { open() }, onPlaced = { placing = false }, Modifier.graphicsLayer { alpha = 1 - wake.rest; translationX = nudge() },
        )
        Column(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = -lift.value * 120.dp.toPx()
                    scaleX = 1 - .06f * lift.value
                    scaleY = scaleX
                    alpha = (1 - lift.value * 1.7f).coerceIn(0f, 1f) * (1 - wake.rest)
                    translationX = nudge()
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                // المساحة ثابتة ولو اختفى شريط الحالة عند الخفوت، حتى لا تقفز الساعة.
                .windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility)
                .padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // لا ترتفع إلا قليلًا فلا تمر فوق أيقونة القفل، وتختفي قبل أن تبلغها البطاقات.
            Column(Modifier.graphicsLayer {
                translationY = lift.value * 104.dp.toPx()
                alpha = (1 - lift.value * 2.8f).coerceIn(0f, 1f)
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }) {
                Clock(now, ink, accent, word) { lift.value }
                val harf = context.applicationContext as Harf
                val minute by now
                Glances(harf.charge, harf.status, minute, ink, { then -> open(then = then) }, Modifier.padding(top = 6.dp))
            }
            LockWidget(vm, { then -> open(then = then) }, Modifier.align(Alignment.CenterHorizontally).graphicsLayer {
                alpha = wake.level
                compositingStrategy = CompositingStrategy.ModulateAlpha
            })
            NoteCards(vm, glass, privacy, { wake.level }, act = { then -> open(then = then) }, Modifier.weight(1f).fillMaxWidth())
            // الأزرار 56 وتحتها 20 وفوقها فاصلان، وفوق العلامة 10.
            if (hasFinger) Spacer(Modifier.height(sensorRoom(vm.sensorY, taken = WindowInsets.systemBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding() + 102.dp)))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp).graphicsLayer {
                    alpha = wake.level
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CornerButton(vm, glass, vm.options.cornerStart) { then -> open(then = then) }
                val hint = rememberGlassInk(glass)
                val media = Live.media.takeIf { barUp }
                val timer = Live.timer.takeIf { barUp }
                AnimatedContent(
                    media != null || timer != null, Modifier.weight(1f).inked(hint), transitionSpec = { swap() }, contentAlignment = Alignment.Center, label = "bar",
                ) { running ->
                    // يبقى آخر ما عُرض حتى يكتمل ذوبانه.
                    val last = remember { arrayOf<Any?>(media, timer) }
                    if (media != null || timer != null) { last[0] = media; last[1] = timer }
                    if (running) NowBar(vm, glass, last[0] as Playing?, last[1] as Countdown?, Modifier.padding(horizontal = 12.dp)) { then -> open(then = then) }
                    else Hint(
                        if (placing) "اسحب العلامة\nإلى مكان بصمتك" else when (guard) {
                            Guard.Locked -> "اسحب لأعلى للفتح"
                            Guard.Open -> "مفتوح الآن\nويُقفل حين تنطفئ الشاشة"
                            Guard.Kept -> "أبقاه النظام مفتوحًا\nراجع Extend Unlock"
                            Guard.None -> "بلا رمز، فيفتحه أي أحد\nعيّن رمزًا من الإعدادات"
                        },
                        hint,
                    )
                }
                CornerButton(vm, glass, vm.options.cornerEnd) { then -> open(then = then) }
            }
        }
        // خارج العمود الذي يخفت، فهو وحده ما يبقى.
        FallingLine(word, Modifier.graphicsLayer { alpha = 1 - wake.rest }, ink, accent) { lift.value }
    }
}

/** مقدار التعتيم والشاشة خافتة. */
const val DIM = .78f
private const val IDLE_MS = 8_000L

/** [level] من 0 خافتة إلى 1 مضيئة، و[rest] سواد كامل حين لا يراها أحد. */
private class Wake {
    var level by mutableFloatStateOf(0f)
    var rest by mutableFloatStateOf(0f)
    var touches by mutableIntStateOf(0)

    val onTouch = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial)
            val asleep = level < .5f
            touches++
            if (!asleep) return@awaitEachGesture
            down.consume()
            do {
                val changes = awaitPointerEvent(PointerEventPass.Initial).changes
                // السحب لأعلى يفتح القفل من أول مرة، وما عداه لا يصل إلى بطاقات لا تُرى بعد.
                val moved = changes[0].position - down.position
                if (moved.y >= -abs(moved.x)) changes.forEach { it.consume() }
            } while (changes.any { it.pressed })
        }
    }
}

/** الشاشة تنوّر بالتدريج، وتخفت بعد سكون قصير أو حين تُطفأ، واللمسة حينها تنوّرها فقط. */
@Composable
private fun rememberWake(phase: LockPhase, dimmer: Dimmer, staysDim: Boolean): Wake {
    val wake = remember { Wake() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    val power = context.getSystemService(PowerManager::class.java)
    LifecycleResumeEffect(Unit) {
        onPauseOrDispose { if (!power.isInteractive) { wake.level = 0f; wake.rest = 0f } }
    }
    // الإشعار المهم ينوّرها كاللمسة، إلا وهي في الجيب.
    LaunchedEffect(Unit) { snapshotFlow { Notes.arrival }.drop(1).collect { dimmer.stir() } }
    LaunchedEffect(wake.touches) { dimmer.used() }
    LaunchedEffect(phase, wake.touches, dimmer.stirs, dimmer.starts) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val ease = FastOutSlowInEasing
            if (dimmer.takeStartDim()) {
                // أُطفئت الآن: تنخفت من نصف ضوئها بدل أن تسودّ.
                wake.level = .6f
            } else {
                dimmer.state = Dimmer.State.Bright
                launch { animate(wake.rest, 0f, animationSpec = tween(500, easing = ease)) { rest, _ -> wake.rest = rest } }
                animate(wake.level, 1f, animationSpec = tween(700, easing = ease)) { level, _ -> wake.level = level }
                if (phase != LockPhase.Locked) return@repeatOnLifecycle
                do delay(IDLE_MS) while (context.isRinging)
            }
            dimmer.state = Dimmer.State.Dim
            if (staysDim) launch { dimmer.watchLift() }
            animate(wake.level, 0f, animationSpec = tween(1_400, easing = ease)) { level, _ -> wake.level = level }
            if (staysDim) dimmer.rests { on ->
                animate(wake.rest, if (on) 1f else 0f, animationSpec = tween(900, easing = ease)) { rest, _ -> wake.rest = rest }
            }
        }
    }
    return wake
}

@Composable
private fun Hint(text: String, ink: GlassInk) = AnimatedContent(text, transitionSpec = { fadeIn() togetherWith fadeOut() }, contentAlignment = Alignment.Center, label = "hint") {
    Text(it, Modifier.fillMaxWidth(), color = ink.color, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
}

@Composable
private fun Clock(minute: State<Date>, ink: () -> Color, accent: () -> Color, word: WordLine, lift: () -> Float) {
    val context = LocalContext.current
    val now by minute
    // بلد الجهاز يحدد أسماء الشهور: «كانون الأول» في سوريا و«ديسمبر» في السعودية.
    val base = "ar-${Locale.getDefault().country.ifEmpty { "SA" }}-u-nu-latn"
    fun format(pattern: String, locale: String = base) =
        SimpleDateFormat(pattern, ULocale.forLanguageTag(locale)).format(now)

    ClockFace(
        now,
        time = format(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm"),
        day = format("EEEE"), date = format("d MMMM"), hijri = format("d MMMM", "$base-ca-islamic-umalqura"),
        ink, accent, word, lift,
    )
}

/**
 * الساعة كبيرة في المنتصف، واسم اليوم تحتها تمتد كشيدته بعرض الشاشة.
 * تصعد الكلمة بجانب الأرقام بقدر ما يتسع لها المكان، فتتشابكان كلوحة واحدة.
 */
@Composable
private fun ClockFace(now: Date, time: String, day: String, date: String, hijri: String, ink: () -> Color, accent: () -> Color, falls: WordLine, lift: () -> Float) {
    val context = LocalContext.current
    val font = remember { context.resources.getFont(R.font.rakkas) }
    val digits = TextStyle(fontFamily = Ruqaa)
    val measurer = rememberTextMeasurer()
    val calendar = Calendar.getInstance().apply { this.time = now }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val passed = (calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)) / 1440f

    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 74.dp)) {
        val density = LocalDensity.current
        val wide = constraints.maxWidth.toFloat()
        // يُقاس الحجم بالأصفار حتى لا يتغير مع كل دقيقة.
        val plate = remember(wide, time.length, calendar.get(Calendar.DAY_OF_WEEK)) {
            with(density) {
                val zeros = time.map { if (it == ':') it else '0' }.joinToString("")
                val at100 = measurer.measure(zeros, digits.copy(fontSize = 100.sp)).size.width
                val size = (wide * (if (time.length > 4) .92f else .78f) / at100 * 100).coerceAtMost(190f).sp
                val laid = measurer.measure("0", digits.copy(fontSize = size))
                val cap = Rect().also { box -> Paint().apply { typeface = font; textSize = size.toPx() }.getTextBounds("0", 0, 1, box) }
                val side = 6.dp.toPx()
                val word = dayWord(calendar.get(Calendar.DAY_OF_WEEK), font, 92.dp.toPx(), wide - side * 2)
                val half = at100 * size.value / 200 + 6.dp.toPx()
                val clash = word.between(wide / 2 - half - side, wide / 2 + half - side).top
                val wordTop = -cap.top + 12.dp.toPx() - clash
                Plate(size, laid.firstBaseline + cap.top, word, side, wordTop.coerceAtLeast(0f))
            }
        }
        val word = plate.word
        val dateStyle = MaterialTheme.typography.labelLarge.copy(fontSize = 18.sp, lineHeight = 38.sp)
        // رقم اليوم بخط الساعة، والشهر بخط واضح لأن سين الرقعة بلا أسنان.
        val (today, hijriToday) = remember(date, hijri) { listOf(date, hijri).map(::withRuqaaNumber) }
        // التاريخ يصعد تحت أول الكلمة بقدر ما تسمح حروفها ونقاطها.
        val dateTop = remember(plate, date, hijri) {
            val (a, b) = measurer.measure(today, dateStyle).size to measurer.measure(hijriToday, dateStyle).size
            val length = a.width + b.width + with(density) { 44.dp.toPx() }
            plate.wordTop + word.between(word.bounds.right - length, word.bounds.right).bottom
        }
        Box(Modifier.fillMaxWidth()) {
            // العاشرة تغيّر مقاس الأرقام، ومنتصف الليل يغيّر الكلمة والتاريخ: يذوب ما تغيّر وحده، وينزلق الباقي إلى موضعه.
            val settle = spring<Float>(stiffness = Spring.StiffnessMediumLow)
            val wordAt by animateFloatAsState(plate.wordTop, settle, label = "word")
            val dateAt by animateFloatAsState(dateTop, settle, label = "date")
            // الرفع خارج الذوبان، وإلا قُصّ رأس الرقم وهو يذوب.
            val digitsUp by animateFloatAsState(plate.digitsTop, settle, label = "digits")
            AnimatedContent(time to plate, Modifier.align(Alignment.TopCenter).graphicsLayer { translationY = -digitsUp }, { melt() }, Alignment.TopCenter, "time", { it.first.length }) { (time, plate) ->
                RollingTime(time, digits.copy(fontSize = plate.size), ink)
            }
            AnimatedContent(
                word to day,
                Modifier.padding(start = with(density) { plate.side.toDp() }).down { wordAt }.graphicsLayer {
                    // يخفت قبل أن يصل إلى أيقونة القفل وهو صاعد.
                    alpha = (1 - lift() * 2).coerceIn(0f, 1f)
                },
                { melt() }, label = "day", contentKey = { it.second },
            ) { (word, day) ->
                val written = remember { Animatable(0f) }
                LaunchedEffect(lifecycle) {
                    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        written.snapTo(0f)
                        written.animateTo(1f, tween(1_300, easing = FastOutSlowInEasing))
                    }
                }
                DayWordCanvas(
                    word,
                    with(density) { Modifier.size(word.bounds.right.toDp(), word.bounds.bottom.toDp()) }.semantics { contentDescription = day },
                    ink, accent, passed, falls, lift,
                ) { written.value }
            }
            AnimatedContent(today to hijriToday, Modifier.padding(start = 12.dp).down { dateAt }, { melt() }, label = "dates") { (date, hijri) ->
                DateLine(date, hijri, dateStyle, ink, accent)
            }
        }
    }
}

/** القديم يذوب سريعًا والجديد يستقر مكانه، والمقاس بينهما ينزلق. */
private fun AnimatedContentTransitionScope<*>.melt() = fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) + scaleIn(spring(stiffness = Spring.StiffnessMediumLow), .94f) togetherWith
    fadeOut(spring(stiffness = Spring.StiffnessMedium)) using SizeTransform(clip = false) { _, _ -> spring(stiffness = Spring.StiffnessMediumLow) }

/** ينزل بقدر [y] المقروء وقت التخطيط لا التركيب. */
private fun Modifier.down(y: () -> Float) = layout { measurable, constraints ->
    val placed = measurable.measure(constraints)
    val top = y().toInt()
    layout(placed.width, top + placed.height) { placed.place(0, top) }
}

/** قياسات الساعة والكلمة معًا. [digitsTop] الفراغ الذي يتركه الخط فوق الأرقام. */
private class Plate(val size: TextUnit, val digitsTop: Float, val word: DayWord, val side: Float, val wordTop: Float)

fun withRuqaaNumber(date: String) = buildAnnotatedString {
    withStyle(SpanStyle(fontFamily = Ruqaa, fontSize = 27.sp)) { append(date.substringBefore(' ')) }
    append(" " + date.substringAfter(' '))
}

/** التاريخان وبينهما نقطتا قلم. */
@Composable
fun DateLine(date: AnnotatedString, hijri: AnnotatedString, style: TextStyle, ink: () -> Color, accent: () -> Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(date, style = style, color = ink)
        Canvas(Modifier.size(8.dp, 20.dp)) {
            for (y in floatArrayOf(.25f, .75f)) rotate(45f, Offset(size.width / 2, size.height * y)) {
                val nib = size.width * .8f
                drawRect(accent(), Offset(size.width / 2 - nib / 2, size.height * y - nib / 2), Size(nib, nib))
            }
        }
        BasicText(hijri, style = style, color = ink)
    }
}

/** كل رقم ينقلب وحده حين يتغير. */
@Composable
private fun RollingTime(time: String, style: TextStyle, ink: () -> Color) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(Modifier.clearAndSetSemantics { contentDescription = time }) {
            time.forEachIndexed { i, digit ->
                key(time.length - i) {
                    AnimatedContent(
                        digit,
                        transitionSpec = {
                            val drop = spring<IntOffset>(dampingRatio = .8f, stiffness = 260f)
                            fadeIn() + slideInVertically(drop) { -it / 2 } togetherWith
                                fadeOut() + slideOutVertically { it / 2 } using SizeTransform(clip = false)
                        },
                        label = "digit",
                    ) {
                        BasicText(it.toString(), style = style, color = ink)
                    }
                }
            }
        }
    }
}
