package app.harf.launcher

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.fingerprint.FingerprintManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/** null في التخزين تعني: اختر حسب ما سُجّل في الجوال. */
enum class LockKind(val label: String) { Face("وجه"), Finger("بصمة"), Both("وجه أو بصمة"), Code("رمز") }

/** ما يقوله النظام عن الجوال الآن: مقفل، أو فُتح دون سحب، أو لم يُقفل منذ انطفأت الشاشة، أو بلا رمز أصلًا. */
enum class Guard { Locked, Open, Kept, None }

enum class LockPhase { Locked, Asking, Open, Refused }

/**
 * النظام يخبر التطبيقات بالبصمة المسجلة، ويخبرها بالوجه فقط إن كان بدرجة أمان كافية.
 * وجه سامسونج قد لا يصل إليها، ولهذا يمكن اختيار الأيقونة من قائمة الرئيسية.
 */
@Suppress("DEPRECATION")
fun Context.enrolledLockKind(): LockKind {
    val finger = getSystemService(FingerprintManager::class.java)?.let { it.isHardwareDetected && it.hasEnrolledFingerprints() } == true
    val any = getSystemService(BiometricManager::class.java)
        .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
    return if (finger) LockKind.Finger else if (any) LockKind.Face else LockKind.Code
}

/**
 * وجه نائم يفتح عينيه مع السحب ويبتسم حين يُفتح القفل، أو بصمة يمر عليها الضوء، أو قفل يرتفع قوسه.
 * [lift] مقدار السحب من 0 إلى 1، و[still] توقف الحركة الدائمة والشاشة خافتة.
 */
@Composable
fun LockGlyph(kind: LockKind, phase: LockPhase, lift: () -> Float, color: () -> Color, still: Boolean, modifier: Modifier) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val asking by animateFloatAsState(if (phase == LockPhase.Asking || phase == LockPhase.Open) 1f else 0f, tween(220), label = "asking")
    val open by animateFloatAsState(if (phase == LockPhase.Open) 1f else 0f, spring(dampingRatio = .5f, stiffness = 420f), label = "open")
    val shown = remember { Animatable(0f) }
    val shake = remember { Animatable(0f) }
    /** دورة قصيرة تتكرر بفاصل سكون، حتى يستطيع النظام خفض تردد الشاشة بينها. */
    val pulse = remember { Animatable(0f) }

    LaunchedEffect(kind) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            shown.snapTo(0f)
            shown.animateTo(1f, tween(700, easing = FastOutSlowInEasing))
        }
    }
    LaunchedEffect(phase) {
        if (phase == LockPhase.Refused) shake.animateTo(1f, tween(480, easing = LinearEasing))
        shake.snapTo(0f)
    }
    LaunchedEffect(phase, still) {
        if (!still) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(if (phase == LockPhase.Asking) 150 else 2_600)
                pulse.snapTo(0f)
                pulse.animateTo(1f, tween(900, easing = LinearEasing))
            }
        }
    }

    Canvas(modifier.semantics {
        contentDescription = if (phase == LockPhase.Open) "مفتوح" else "مقفل"
    }) {
        val refusal = sin(shake.value * 3 * 2 * PI).toFloat() * (1 - shake.value) * 7.dp.toPx()
        val wake = maxOf(asking, lift())
        val ink = color()
        withTransform({
            translate(left = refusal)
            val scale = lerp(.7f, 1f, shown.value) + open * .12f
            scale(scale, scale)
        }) {
            when (kind) {
                LockKind.Face -> face(ink, shown.value, wake, open, pulse.value)
                LockKind.Finger -> finger(ink, shown.value, wake, open, pulse.value)
                else -> padlock(ink, shown.value, wake, open, pulse.value)
            }
        }
    }
}

/** الأيقونة وبجانبها كلمة: بمَ يُفتح الجوال وهو مقفل، أو أنه مفتوح مهما كانت الأيقونة المختارة. */
@Composable
fun LockSign(kind: LockKind, guard: Guard, phase: LockPhase, lift: () -> Float, color: () -> Color, still: Boolean, modifier: Modifier) {
    val free = guard != Guard.Locked
    // تذوب في آخر الحركة بعد أن تُرى مفتوحة، ولا تختفي دفعة واحدة مع الشاشة.
    val shown by animateFloatAsState(if (phase == LockPhase.Open) 0f else 1f, if (phase == LockPhase.Open) tween(110, OPENING_MS - 130) else tween(200), label = "sign")
    val kinds = if (free) listOf(LockKind.Code) else if (kind == LockKind.Both) listOf(LockKind.Face, LockKind.Finger) else listOf(kind)
    Row(modifier.graphicsLayer { alpha = shown }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        for (one in kinds) LockGlyph(one, if (free) LockPhase.Open else phase, lift, color, still, Modifier.size(46.dp))
        AnimatedContent(
            if (free || phase == LockPhase.Open) "مفتوح" else kind.label,
            transitionSpec = { fadeIn() togetherWith fadeOut() }, contentAlignment = Alignment.Center, label = "word",
        ) { BasicText(it, style = MaterialTheme.typography.labelLarge, color = color) }
    }
}

/**
 * مركز حساس البصمة تحت شاشة S21 من أعلى الشاشة، ونصف قطره من عرضها. لا يخبر النظام التطبيقات بمكانه، فالأرقام من ملفات
 * الجهاز في LineageOS: ‏540|1785|114 من 1080×2400. وهي نسب لا بكسلات، لأن دقة الشاشة قد تُغيَّر.
 */
const val SENSOR_Y = 1785 / 2400f
private const val SENSOR_RADIUS = 114 / 1080f

/** ما يُترك فوق الأزرار السفلية حتى تنتهي البطاقات قبل علامة البصمة. [taken] ما تشغله الأزرار من أسفل الشاشة. */
@Composable
fun sensorRoom(y: Float, taken: Dp): Dp {
    val window = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) { (window.height * (1 - y) + window.width * SENSOR_RADIUS).toDp() - taken }.coerceAtLeast(0.dp)
}

/**
 * علامة فوق حساس البصمة نفسه، بقدره: زجاج والشاشة مضيئة، وحلقة رفيعة وهي خافتة. [onPress] عند نزول الإصبع لا رفعه،
 * فتفتح صفحة النظام والإصبع ما زال على الحساس. ولا بصمة تُقرأ هنا، بل يقرؤها النظام.
 * [placing] تجعلها تتبع الإصبع إلى مكان الحساس إن اختلف.
 */
@Composable
fun SensorMark(
    vm: LauncherViewModel,
    glass: GlassSource,
    phase: LockPhase,
    shown: Boolean,
    placing: Boolean,
    lift: () -> Float,
    level: () -> Float,
    dimInk: () -> Color,
    still: Boolean,
    onPress: () -> Unit,
    onPlaced: () -> Unit,
    modifier: Modifier,
) {
    val ink = rememberGlassInk(glass)
    val height = LocalWindowInfo.current.containerSize.height
    val color = { lerp(dimInk(), ink.color, level()) }
    val here by animateFloatAsState(if (shown) 1f else 0f, tween(350), label = "here")
    val pressed by animateFloatAsState(if (placing || phase == LockPhase.Asking) 1f else 0f, spring(dampingRatio = .6f, stiffness = 500f), label = "pressed")
    val press by rememberUpdatedState(onPress)
    Box(
        Modifier
            .layout { measurable, room ->
                val side = (room.maxWidth * SENSOR_RADIUS * 2).roundToInt()
                val mark = measurable.measure(Constraints.fixed(side, side))
                layout(room.maxWidth, room.maxHeight) { mark.place((room.maxWidth - side) / 2, (room.maxHeight * vm.sensorY - side / 2f).roundToInt()) }
            }
            .then(modifier)
            // قبل التكبير، وإلا قصرت مسافة الإصبع فيه فسبقته سحبة الصفحة.
            .pointerInput(shown, placing) {
                if (placing) detectVerticalDragGestures(onDragEnd = { vm.saveSensor(); onPlaced() }) { change, dy ->
                    change.consume()
                    // بين آخر بطاقة وصف الأزرار.
                    vm.sensorY = (vm.sensorY + dy / height).coerceIn(.6f, .83f)
                } else if (shown) awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false).consume()
                    press()
                    do {
                        val changes = awaitPointerEvent().changes
                        changes.forEach { it.consume() }
                    } while (changes.any { it.pressed })
                }
            }
            .graphicsLayer {
                alpha = here * (1 - lift())
                scaleX = 1 + .1f * pressed
                scaleY = scaleX
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .clearAndSetSemantics {
                contentDescription = "افتح بالبصمة"
                onClick { press(); true }
            }
            .drawBehind { drawCircle(color(), size.minDimension / 2 - 1.dp.toPx(), alpha = maxOf(pressed, .7f * (1 - level())), style = Stroke(1.5.dp.toPx())) },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                alpha = level()
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }.glass(glass, 100.dp, ink),
        )
        LockGlyph(LockKind.Finger, phase, { 0f }, color, still, Modifier.fillMaxSize(.66f))
    }
}

private fun DrawScope.line(width: Float) = Stroke(size.width * width, cap = StrokeCap.Round, join = StrokeJoin.Round)
private fun DrawScope.at(x: Float, y: Float) = Offset(size.width * x, size.height * y)

private fun DrawScope.face(ink: Color, shown: Float, wake: Float, open: Float, pulse: Float) {
    val stroke = line(.055f)
    drawArc(ink, -90f, 360f * shown, false, at(.08f, .08f), Size(size.width * .84f, size.height * .84f), shown, stroke)

    // مستيقظًا ينظر يمينًا ويسارًا، ونائمًا يتنفس ببطء.
    val look = sin(pulse * 2 * PI).toFloat() * .07f * wake * (1 - open)
    val breath = sin(pulse * PI).toFloat() * .02f * (1 - wake)
    for (x in floatArrayOf(.35f, .65f)) {
        if (wake < .2f) drawPath(
            Path().apply {
                moveTo(size.width * (x - .07f), size.height * (.45f + breath))
                quadraticTo(size.width * x, size.height * (.53f + breath), size.width * (x + .07f), size.height * (.45f + breath))
            }, ink, shown, stroke,
        ) else {
            val tall = lerp(.02f, .16f, wake)
            drawRoundRect(
                ink, at(x + look - .045f, .45f - tall / 2), Size(size.width * .09f, size.height * tall),
                CornerRadius(size.width * .045f), alpha = shown,
            )
        }
    }
    drawPath(
        Path().apply {
            moveTo(size.width * (.38f - open * .06f), size.height * .66f)
            quadraticTo(size.width * .5f, size.height * lerp(.69f, .88f, open.coerceIn(0f, 1.2f)), size.width * (.62f + open * .06f), size.height * .66f)
        }, ink, shown, stroke,
    )
}

/** نصف القطر، وزاوية البداية، وطول القوس. */
private val RIDGES = listOf(
    Triple(.08f, 180f, 180f), Triple(.17f, 165f, 235f), Triple(.26f, 150f, 215f), Triple(.35f, 172f, 210f), Triple(.44f, 205f, 130f),
)

private fun DrawScope.finger(ink: Color, shown: Float, wake: Float, open: Float, pulse: Float) {
    val stroke = line(.05f)
    RIDGES.forEachIndexed { i, (radius, start, sweep) ->
        val glow = (1 - abs(pulse * 7 - 1 - i)).coerceIn(0f, 1f)
        val alpha = lerp(.62f, 1f, maxOf(glow, open.coerceIn(0f, 1f), wake * .4f))
        val drawn = ((shown * 1.6f) - i * .12f).coerceIn(0f, 1f)
        drawArc(
            ink, start, sweep * drawn, false, at(.5f - radius, .54f - radius),
            Size(size.width * radius * 2, size.height * radius * 2), alpha, stroke,
        )
        // السيقان النازلة من طرفي القوسين الداخليين.
        if (i == 0) drawPath(
            Path().apply {
                moveTo(size.width * .58f, size.height * .54f)
                quadraticTo(size.width * .59f, size.height * .72f, size.width * .5f, size.height * lerp(.6f, .9f, drawn))
            }, ink, alpha * drawn, stroke,
        )
    }
}

private fun DrawScope.padlock(ink: Color, shown: Float, wake: Float, open: Float, pulse: Float) {
    val stroke = line(.07f)
    // يرتجف قليلًا وهو ينتظر، ثم يقفز قوسه ويميل حين يُفتح.
    val jitter = sin(pulse * 6 * PI).toFloat() * (1 - pulse) * 4 * wake * (1 - open)
    val hinge = at(.68f, .46f)
    withTransform({
        translate(top = -size.height * .07f * open)
        rotate(26f * open + jitter, hinge)
    }) {
        drawPath(
            Path().apply {
                moveTo(size.width * .32f, size.height * .5f)
                lineTo(size.width * .32f, size.height * .32f)
                cubicTo(size.width * .32f, size.height * .08f, size.width * .68f, size.height * .08f, size.width * .68f, size.height * .32f)
                lineTo(size.width * .68f, size.height * .5f)
            }, ink, shown, stroke,
        )
    }
    drawRoundRect(ink, at(.2f, .46f), Size(size.width * .6f, size.height * .44f), CornerRadius(size.width * .13f), alpha = shown)
}
