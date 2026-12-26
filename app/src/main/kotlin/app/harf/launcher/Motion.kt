package app.harf.launcher

import android.animation.ValueAnimator
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import android.view.RoundedCorner
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.WindowRecomposerPolicy
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

private const val ENTRANCE_MS = 760

/**
 * يضع [at] تحت الإصبع في الحال. آخر حركة تصل مع رفع الإصبع في دفعة واحدة، و`launch` وحدها تؤجلها إلى ما بعد `onDragStopped`،
 * فتلغي عودة ما سُحب ويتجمد في مكانه.
 */
fun CoroutineScope.follow(at: Animatable<Float, AnimationVector1D>, to: Float) { launch(start = CoroutineStart.UNDISPATCHED) { at.snapTo(to) } }

/** أقل سرعة تُعدّ رمية، بالثانية. */
val FLING = 500.dp
/** ما يميله الشيء مع إيماءة الرجوع قبل أن تكتمل، من طريق إغلاقه كله. */
const val LEAN = .16f

/**
 * الرجوع بالإيماءة: [lean] تميل بما سيُغلق مع الإصبع من 0 إلى 1، ثم [back] تغلقه أو [stay] تعيده إن رجع الإصبع.
 * وزر الرجوع يصل إلى [back] مباشرة.
 */
@Composable
fun BackLean(enabled: Boolean = true, lean: (Float) -> Unit, stay: () -> Unit, back: () -> Unit) = PredictiveBackHandler(enabled) { steps ->
    try {
        steps.collect { lean(it.progress) }
    } catch (e: CancellationException) {
        stay()
        throw e
    }
    back()
}

/**
 * سحبة على قائمة داخل شيء يُسحب: تتمرر القائمة أولًا، وما زاد عند طرفها يحرّكه إن قبلته [takes].
 * والسحبة التي مررتها لا تحرّكه بما زاد، وإلا أغلقت سحبة تمرير طويلة اللوحة كلها. السحبة التالية من الطرف تفعل.
 * وما دام [moving] تأخذ [drag] الحركة كلها قبل القائمة.
 */
class ListEdge(
    private val moving: () -> Boolean,
    private val takes: (dy: Float) -> Boolean,
    private val drag: (dy: Float) -> Float,
    private val release: (speed: Float) -> Unit,
) : NestedScrollConnection {
    private var scrolled = false

    override fun onPreScroll(available: Offset, source: NestedScrollSource) =
        if (source == NestedScrollSource.UserInput && available.y != 0f && moving()) Offset(0f, drag(available.y)) else Offset.Zero

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput) return Offset.Zero
        if (consumed.y != 0f) scrolled = true
        return if (!scrolled && takes(available.y)) Offset(0f, drag(available.y)) else Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        scrolled = false
        // رمية قائمة أفقية لا تخصه.
        if (!moving() || available.y == 0f && available.x != 0f) return Velocity.Zero
        release(available.y)
        return available
    }
}

private val FADE = 18.dp

/** ما يتمرر تحت الشريط العلوي يذوب عنده بدل أن يُقطع. [above] ارتفاع الشريط، و[at] أول ظاهر وكم مرّ منه. */
fun Modifier.fadesAtTop(above: Int = 0, at: () -> Pair<Int, Int>) = drawWithContent {
    val (first, past) = at()
    val tall = FADE.toPx()
    val gone = if (first > 0) 1f else (past / tall).coerceAtMost(1f)
    if (gone <= 0f) return@drawWithContent drawContent()
    val end = above + tall
    clipRect(top = end) { this@drawWithContent.drawContent() }
    // طبقة بارتفاع الشريط وحده، فلا تُرسم الشاشة كلها على طبقة مع كل إطار.
    val strip = Rect(0f, 0f, size.width, end)
    drawContext.canvas.saveLayer(strip, Paint())
    clipRect(bottom = end) { this@drawWithContent.drawContent() }
    drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 1 - gone), Color.Black), above.toFloat(), end), size = strip.size, blendMode = BlendMode.DstIn)
    drawContext.canvas.restore()
}

/** تكبير الخلفية عند بداية الدخول، وتنتهي إليه حركة فتح القفل حتى تتصل الحركتان. */
const val ENTRANCE_ZOOM = .22f

/**
 * الدخول بعد فتح القفل كما في الآيفون: كل عنصر يأتي من جهته خارج الشاشة، أكبر قليلًا،
 * ويستقر بلا ارتداد بينما تتراجع الخلفية. تُقرأ أثناء الرسم فقط فلا يُعاد تركيب شيء خلالها.
 */
class Entrance {
    private var clock by mutableStateOf(Animatable(0f))
    internal fun restart() = Animatable(0f).also { clock = it }

    /** ما بقي من الحركة: من 1 إلى 0 بنابض مخمّد تمامًا. */
    val left: Float
        get() = clock.value.let { x -> if (x >= 1f) 0f else (1 + 8.5f * x) * exp(-8.5f * x) }

    /** [x] و[y] جهة العنصر من مركز الشاشة. */
    fun Modifier.enter(x: Float, y: Float): Modifier = graphicsLayer { enter(x, y) }

    fun GraphicsLayerScope.enter(x: Float, y: Float) {
        val left = left
        translationX = x * left * 110.dp.toPx()
        translationY = y * left * 110.dp.toPx()
        scaleX = 1 + .4f * left
        scaleY = scaleX
        alpha = ((1 - left) * 1.6f).coerceIn(0f, 1f)
        // بلا طبقة وسيطة: أسرع، ولا يُقص ظل الزجاج عند حدود العنصر.
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
}

/** تبدأ من جديد كلما تغيّر [trigger]، ومن أول إطار حتى لا تومض الواجهة كاملة قبلها. وتنتظر [ready] فلا تفوت الأيقونات. */
@Composable
fun rememberEntrance(trigger: Int, ready: Boolean = true): Entrance {
    val entrance = remember { Entrance() }
    // تُستبدل الساعة وحدها، فيُعاد الرسم ولا يُعاد تركيب الأيقونات.
    val clock = remember(trigger) { entrance.restart() }
    LaunchedEffect(clock, ready) { if (ready) clock.animateTo(1f, tween(ENTRANCE_MS, easing = LinearEasing)) }
    return entrance
}

/** مدة نمو البطاقة، وما يمضي منها قبل أن يُطلب التطبيق من النظام حتى يظهر فوقها لا قبلها. */
private const val OPEN_MS = 340
const val LEAD_MS = 100L
/** حجم التطبيق أول ظهوره فوق البطاقة، من أيقونته إلى الشاشة كلها. */
const val HANDOFF = .6f
/** نصف الشاشة بعد نحو 80 م.ث: أسرع من ذلك لا تُرى الحركة. */
private val OpenEasing = CubicBezierEasing(.3f, .3f, .1f, 1f)
/** تكبير الخلفية داخل التطبيق. */
const val AWAY_ZOOM = .1f
/** أبعد من التطبيق قليلًا: عندها تختفي الأيقونات تمامًا، فلا تظهر فجأة حين ترجع بلا بطاقة تغطيها. */
const val FAR = 4 / 3f

/**
 * الابتعاد عن الرئيسية إلى تطبيق والرجوع منه: 0 في الرئيسية و1 داخل التطبيق.
 * يرسمها حرف كلها، فلا تتوقف على حركات النظام: بطاقة تنمو من الأيقونة حتى تملأ الشاشة، وعند الرجوع تعود إليها.
 */
@Composable
fun rememberAway(vm: LauncherViewModel, panelOpen: () -> Boolean): Away {
    val away = remember { Away() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val power = LocalContext.current.getSystemService(PowerManager::class.java)
    // الدخول من القفل له حركته. تُصفَّر أثناء التركيب لا بعده، وإلا ملأت البطاقة أول إطار.
    remember(vm.entrance) { Animatable(0f).also { away.clock = it } }
    remember(vm.detours) { vm.detours.also { away.entry = null } }
    FollowOpened(vm, away, lifecycle, panelOpen)
    // تُركت إلى تطبيق لم يُفتح من أيقونته (إشعار أو اللوحة أو آخر التطبيقات): ترجع الأيقونات وحدها بالحركة نفسها.
    LifecycleStartEffect(away) {
        if (away.clock.value > 0f) scope.launch { away.home() }
        onStopOrDispose {
            if (vm.opened == null && power.isInteractive) {
                away.entry = null
                away.clock = Animatable(FAR)
            }
        }
    }
    return away
}

/** مستقلة لأن [rememberAway] ترجع قيمة: قراءة `opened` فيها تعيد تركيب الرئيسية كلها في أول إطار من الفتح والرجوع. */
@Composable
private fun FollowOpened(vm: LauncherViewModel, away: Away, lifecycle: Lifecycle, panelOpen: () -> Boolean) {
    LaunchedEffect(vm.opened) {
        val opened = vm.opened
        if (opened != null) {
            // بطاقة أخرى تبدأ من أيقونتها، لا من حيث وصلت السابقة.
            if (away.entry !== opened) away.clock.snapTo(0f)
            away.entry = opened
            away.from = vm.openedFrom
            away.lands = !panelOpen()
            away.clock.animateTo(1f, tween(OPEN_MS, easing = OpenEasing))
            // تطبيق أُغلق فور فتحه، أو نافذته أصغر من الشاشة: لا تخفى الرئيسية فلا رجوع يعيد الأيقونات.
            delay(1_200)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                away.clock.animateTo(0f, spring(stiffness = 260f))
                vm.opened = null
            }
        } else away.home()
    }
}

class Away {
    var clock by mutableStateOf(Animatable(0f))
    var entry by mutableStateOf<AppEntry?>(null)
    var from = Rect.Zero
    /** هل تعود البطاقة إلى أيقونتها؟ ما فُتح من اللوحة النازلة لا أيقونة له حين ترجع، فتختفي في الطريق. */
    var lands = true
    /** خرجت من [Island]، فهي وحدها أعرض من طولها. */
    val fromIsland get() = from.width > from.height * 1.5f

    suspend fun home() { clock.animateTo(0f, spring(dampingRatio = .78f, stiffness = 260f)) }

    /** null لما ليس تطبيقًا، كمجلد أو أداة. */
    fun GraphicsLayerScope.leave(item: AppEntry?) {
        val far = clock.value
        if (far == 0f) return
        if (item != null && entry === item && lands && !fromIsland) {
            // البطاقة فوق أيقونتها، فلا يظهر منها إلا ارتدادها حين تعود.
            scaleX *= 1 + .5f * far.coerceAtMost(0f)
        } else {
            scaleX *= 1 - .14f * far
            alpha *= (1 - .75f * far).coerceIn(0f, 1f)
        }
        scaleY = scaleX
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
}

/** البطاقة التي يخرج منها التطبيق. تُرسم فقط، فلا يُركَّب شيء أثناء حركتها. */
@Composable
fun OpeningCard(away: Away) {
    val entry = away.entry ?: return
    val view = LocalView.current
    val icon = entry.icon
    val edge = remember(entry) { icon.edgeColor() }
    val page = if (isSystemInDarkTheme()) Color.Black else Color.White
    val corner = remember(view) { view.rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0 }
    Spacer(Modifier.fillMaxSize().drawBehind {
        val far = away.clock.value.coerceAtMost(1f)
        if (far <= 0f || away.from.isEmpty) return@drawBehind
        val card = lerp(away.from, size.toRect(), far)
        val island = away.fromIsland
        val alpha = if (away.lands) 1f else (far * 2.5f).coerceAtMost(1f)
        // من الجزيرة تبدأ سوداء مثلها، ثم تظهر الأيقونة فيها.
        val color = lerp(if (island) Color.Black else edge, page, ((far - .35f) / .65f).coerceIn(0f, 1f))
        val small = away.from.minDimension
        // مستديرة طوال الطريق، وتأخذ استدارة الشاشة نفسها حين تلامس حوافها.
        val round = lerp(lerp(small * if (island) .5f else .25f, 36.dp.toPx(), far), corner.toFloat(), ((far - .9f) / .1f).coerceIn(0f, 1f))
        drawRoundRect(color, card.topLeft, card.size, CornerRadius(round), alpha = alpha)
        val side = lerp(small, 96.dp.toPx(), far)
        withTransform({
            translate(card.center.x - side / 2, card.center.y - side / 2)
            scale(side / icon.width, side / icon.height, Offset.Zero)
        }) { drawImage(icon, alpha = if (island) (far * 3).coerceAtMost(1f) else alpha) }
    })
}

/** لون حافة الأيقونة، فتبدو البطاقة امتدادًا لها. وأيقونة بلا أرضية ([IconShape.Original]) بطاقتها بيضاء. */
private fun ImageBitmap.edgeColor(): Color {
    val pixels = asAndroidBitmap()
    val (near, mid) = (width * .06f).toInt() to width / 2
    val edges = listOf(near to mid, width - 1 - near to mid, mid to near, mid to height - 1 - near).map { (x, y) -> Color(pixels.getPixel(x, y)).compositeOver(Color.White) }
    return Color(edges.sumOf { it.red.toDouble() }.toFloat() / 4, edges.sumOf { it.green.toDouble() }.toFloat() / 4, edges.sumOf { it.blue.toDouble() }.toFloat() / 4)
}

/** حركات حرف تعمل دائمًا، حتى لو أُوقفت حركات الجوال من إعداداته. */
@OptIn(InternalComposeUiApi::class)
fun alwaysMove() = WindowRecomposerPolicy.setFactory { view ->
    view.createLifecycleAwareWindowRecomposer(object : MotionDurationScale { override val scaleFactor = 1f })
}

/** شيء يحل محل شيء في المكان نفسه: يذوب فيه ويتمدد المكان معه. */
fun swap() = ContentTransform(
    fadeIn(spring(stiffness = 420f)), fadeOut(spring(stiffness = 900f)),
    sizeTransform = SizeTransform(clip = false) { _, _ -> spring(dampingRatio = .72f, stiffness = 420f) },
)

/**
 * ما يُعطى لـ`AnimatedContent` حين يتجدد الشيء نفسه كل حين: يبقى واحدًا ما بقي [by]، وتحديثه بلا حركة.
 * أما `contentKey` فلا يصلح لما يتجدد والشاشة مخفية، كأغنية تُوقف وأنت في تطبيقها: ساعة الحركة واقفة هناك،
 * فلا ينتهي التبديل، ويعيد Compose التركيب مع كل إطار حتى ترجع إلى الرئيسية. لا يظهر منه شيء إلا في البطارية.
 */
@Composable
fun <T> rememberSame(now: T, by: Any?): State<T> = key(by) { rememberUpdatedState(now) }

/** ينضغط تحت الإصبع ويرتد كالهلام. */
@Composable
fun Modifier.jelly(touches: InteractionSource, depth: Float = .06f): Modifier {
    val pressed by touches.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 1f else 0f, spring(dampingRatio = .65f, stiffness = 480f), label = "jelly")
    return graphicsLayer {
        scaleX = 1 - depth * press
        scaleY = 1 - depth * press
    }
}

/**
 * ميلان الجوال من -1 إلى 1 نسبة إلى وضعية المسك المعتادة.
 * التغيرات الصغيرة تُهمل حتى تسكن الشاشة ويستطيع النظام خفض ترددها.
 */
@Composable
fun rememberTilt(active: Boolean = true): () -> Offset {
    val sensors = LocalContext.current.getSystemService(SensorManager::class.java)
    var target by remember { mutableStateOf(Offset.Zero) }
    val tilt = remember { Animatable(Offset.Zero, Offset.VectorConverter) }

    LifecycleResumeEffect(active) {
        val listener = object : SensorEventListener {
            private val matrix = FloatArray(9)
            private val angles = FloatArray(3)
            private var restX = Float.NaN
            private var restY = 0f

            private fun wrap(a: Float) = atan2(sin(a), cos(a))

            override fun onSensorChanged(event: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(matrix, event.values)
                SensorManager.getOrientation(matrix, angles)
                val (_, pitch, roll) = angles
                if (restX.isNaN()) { restX = roll; restY = pitch }
                val dx = wrap(roll - restX)
                val dy = wrap(pitch - restY)
                restX += dx * .015f
                restY += dy * .015f
                val next = Offset((dx / .4f).coerceIn(-1f, 1f), (dy / .4f).coerceIn(-1f, 1f))
                if ((next - target).getDistance() > .04f) target = next
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }
        // يتوقف مع «إزالة الحركات» ومع توفير الطاقة.
        if (active && ValueAnimator.areAnimatorsEnabled()) sensors.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)?.let {
            sensors.registerListener(listener, it, SensorManager.SENSOR_DELAY_GAME)
        }
        onPauseOrDispose {
            sensors.unregisterListener(listener)
            target = Offset.Zero
        }
    }
    LaunchedEffect(Unit) {
        snapshotFlow { target }.collectLatest { tilt.animateTo(it, spring(Spring.DampingRatioNoBouncy, stiffness = 90f)) }
    }
    return remember { { tilt.value } }
}
