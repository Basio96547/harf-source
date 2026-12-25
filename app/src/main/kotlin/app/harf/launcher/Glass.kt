package app.harf.launcher

import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.abs
import kotlin.math.tanh
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * زجاج سائل: وسطه صافٍ، وحافته عدسة تطوي ما خلفها وتفرّق ألوانه عند الزوايا، وعليها لمعتان متقابلتان.
 * لا يعتّم ما خلفه، إلا بطاقة عليها نص: يهدأ فيها ما يقارب لون نصها وحده. ويضيء تحت الإصبع.
 * معادلة العدسة وقيمها عن مكتبة Backdrop لـKyant (رخصة Apache 2.0): github.com/Kyant0/AndroidLiquidGlass
 */
private const val GLASS_SHADER = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float rim;
uniform float amount;
uniform float px;
uniform float4 tone;
uniform float calm;
uniform float press;
uniform float2 finger;
uniform float4 reach;

// ما تجاوز حافة الشاشة أو القائمة التي يتمرر فيها لا صورة خلفه، فتُؤخذ أقرب نقطة منها بدل السواد.
float3 seen(float2 p) { return float3(content.eval(clamp(p, reach.xy, reach.zw)).rgb); }
float grey(float3 c) { return dot(c, float3(0.2126, 0.7152, 0.0722)); }

float box(float2 q, float2 h) {
    float2 c = abs(q) - h + radius;
    return length(max(c, float2(0.0))) + min(max(c.x, c.y), 0.0) - radius;
}

// اتجاه أقرب حافة.
float2 away(float2 q, float2 h, float r) {
    float2 c = abs(q) - h + r;
    float2 s = float2(q.x < 0.0 ? -1.0 : 1.0, q.y < 0.0 ? -1.0 : 1.0);
    if (c.x > 0.0 || c.y > 0.0) return s * normalize(max(c, float2(0.0)));
    return c.x > c.y ? float2(s.x, 0.0) : float2(0.0, s.y);
}

half4 main(float2 p) {
    float2 h = size * 0.5;
    float2 q = p - h;
    float d = box(q, h);
    if (d > 0.5) return half4(0.0);

    float3 c;
    float light = 0.0;
    float shade = 0.0;
    float curve = 0.0;
    if (-d >= max(rim, 16.0 * px)) c = seen(p);
    else {
        // ميل سطح كروي: ساكن في الداخل وحاد عند الحافة، فتنطوي الصورة هناك.
        float t = clamp(1.0 + min(d, 0.0) / rim, 0.0, 1.0);
        curve = 1.0 - sqrt(max(1.0 - t * t, 0.0));
        float2 n = away(q, h, min(radius * 1.5, min(h.x, h.y)));
        float2 bend = -normalize(n + 0.6 * q / max(length(q), 1.0)) * curve * amount;
        float2 split = bend * 0.16 * abs(q.x * q.y) / (h.x * h.y);
        c = float3(seen(p + bend + split).r, seen(p + bend).g, seen(p + bend - split).b);
        float facing = abs(dot(n, float2(0.7071)));
        float line = smoothstep(-1.5 * px, -0.5 * px, d);
        float glow = smoothstep(-11.0 * px, 0.0, d);
        light = line * (0.12 + 0.60 * facing * facing) + glow * glow * (0.05 + 0.17 * facing);
        shade = smoothstep(-16.0 * px, -2.0 * px, d) * (1.0 - line) * 0.16 * (1.0 - facing);
    }
    // فوق الأيقونات يهدأ الزجاج نحو لون الخلفية نفسها، ويبقى صافيًا عند حافته.
    c = mix(c, tone.rgb, tone.a * (1.0 - 0.6 * curve));
    c = (mix(float3(grey(c)), c, 1.22) * 0.93 + 0.085) * (1.0 - shade);
    float level = grey(c);
    c *= mix(1.0, min(1.0, 0.44 / max(level, 0.001)), max(calm, 0.0));
    c += max(0.0, 0.56 - level) * max(-calm, 0.0);
    c += light;
    if (press > 0.0) c += press * (0.06 + 0.15 * smoothstep(1.0, 0.3, distance(p, finger) / (min(size.x, size.y) * 1.5)));
    return half4(half3(clamp(c, 0.0, 1.0)), 1.0) * half(clamp(0.5 - d, 0.0, 1.0));
}
"""

/** ظل خافت تحت السطح، محسوب من شكله فلا تُحفظ له صورة مع كل مقاس. ما تحت الزجاج نفسه لا يُحسب. */
private const val SHADOW_SHADER = """
uniform float2 size;
uniform float radius;
uniform float fall;
uniform float blur;

float box(float2 q, float2 h) {
    float2 c = abs(q) - h + radius;
    return length(max(c, float2(0.0))) + min(max(c.x, c.y), 0.0) - radius;
}

half4 main(float2 p) {
    float2 h = size * 0.5;
    if (box(p - h, h) < -1.0) return half4(0.0);
    return half4(0.0, 0.0, 0.0, 0.10 / (1.0 + exp(1.7 * box(p - h - float2(0.0, fall), h) / blur)));
}
"""

/** تمويه الأزرار والشريط السفلي. */
private val CLEAR = 2.dp
/** تمويه بطاقة عليها نص. من هذا فما فوق يهدأ ما خلف النص. */
val READ = 14.dp
/** عرض العدسة. */
private val RIM = 24.dp

/** كم اكتمل ظهور الزجاج: تنمو عدسته معه بدل أن تظهر كاملة. تُقرأ أثناء الرسم. */
val LocalGlassDepth = staticCompositionLocalOf { { 1f } }

/** زجاج يضيء ويتمدد تحت الإصبع ويميل معه، ثم يعود بنابض. */
@Stable
class GlassTouch internal constructor(private val scope: CoroutineScope) {
    internal val press = Animatable(0f)
    internal val finger = Animatable(Offset.Zero, Offset.VectorConverter)
    private var start by mutableStateOf(Offset.Zero)
    private var held = false

    internal fun down(at: Offset) {
        held = true
        start = at
        scope.launch { finger.snapTo(at) }
        scope.launch { press.animateTo(1f, BOUNCE) }
    }

    internal fun move(at: Offset) {
        if (held) scope.launch { finger.snapTo(at) }
    }

    internal fun up() {
        held = false
        scope.launch { press.animateTo(0f, BOUNCE) }
        scope.launch { finger.animateTo(start, spring(dampingRatio = .5f, stiffness = 300f)) }
    }

    private val pull get() = finger.value - start
    internal fun shift(size: Size) = size.minDimension.let { Offset(it * tanh(.05f * pull.x / it), it * tanh(.05f * pull.y / it)) }
    internal fun stretch(size: Size, grow: Float) =
        Size(1 + grow / size.height * (press.value + abs(pull.x) / size.maxDimension), 1 + grow / size.height * (press.value + abs(pull.y) / size.maxDimension))

    private companion object {
        val BOUNCE = spring(dampingRatio = .5f, stiffness = 300f, visibilityThreshold = .001f)
    }
}

/** [touches] ما يضغط هذا السطح نفسه، فلا يضيء حين يُضغط زر داخله، ويترك الإصبع إن أخذ التمرير السحبة. */
@Composable
fun rememberGlassTouch(touches: InteractionSource): GlassTouch {
    val scope = rememberCoroutineScope()
    val touch = remember(touches) { GlassTouch(scope) }
    LaunchedEffect(touch) {
        touches.interactions.collect {
            when (it) {
                is PressInteraction.Press -> touch.down(it.pressPosition)
                is PressInteraction.Release, is PressInteraction.Cancel -> touch.up()
            }
        }
    }
    return touch
}

private fun Modifier.follows(touch: GlassTouch) = this
    .pointerInput(touch) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            do {
                val change = awaitPointerEvent(PointerEventPass.Final).changes.first()
                touch.move(change.position)
            } while (change.pressed)
        }
    }
    .graphicsLayer {
        if (size.minDimension <= 0f) return@graphicsLayer
        val shift = touch.shift(size)
        val stretch = touch.stretch(size, STRETCH.toPx())
        translationX = shift.x
        translationY = shift.y
        scaleX = stretch.width
        scaleY = stretch.height
    }

private val STRETCH = 4.dp

/** «تقليل الشفافية»: سطح شبه معتم مكان الزجاج، أوضح للقراءة وأخف على المعالج. */
val LocalSolidGlass = staticCompositionLocalOf { false }

/**
 * ما يُرسم داخل [glassSource] هو ما ينكسر خلف كل [glass] يطفو فوقه.
 * [watch] يُقرأ أثناء رسم الزجاج ليُعاد رسمه حين يتحرك ما خلفه، فتمرير القائمة وحده لا يُبطل طبقته.
 * [zoom] لمصدر ليس فيه إلا [BackdropImage] بهذا التكبير، فيُرسم زجاجه منها مباشرة بلا طبقة. وnull ما دام فيه غيرها.
 */
class GlassSource(
    internal val layer: GraphicsLayer, internal val tilt: () -> Offset, internal val backdrop: () -> Backdrop,
    internal val zoom: (() -> Float?)?, internal val watch: () -> Any?,
) {
    internal var bounds by mutableStateOf(Rect.Zero)
}

@Composable
fun rememberGlassSource(backdrop: Backdrop, tilt: () -> Offset, zoom: (() -> Float?)? = null, watch: () -> Any?): GlassSource {
    val layer = rememberGraphicsLayer()
    val tiltNow by rememberUpdatedState(tilt)
    val backdropNow by rememberUpdatedState(backdrop)
    val watchNow by rememberUpdatedState(watch)
    val zoomNow by rememberUpdatedState(zoom)
    return remember(layer) { GlassSource(layer, { tiltNow() }, { backdropNow }, if (zoom == null) null else { { zoomNow?.invoke() } }, { watchNow() }) }
}

/** لون الخلفية عند [part] من الشاشة. */
private fun GlassSource.toneAt(part: Rect): Color {
    val all = bounds
    if (part.isEmpty || all.isEmpty) return NIGHT
    return backdrop().tone(Rect((part.left - all.left) / all.width, (part.top - all.top) / all.height, (part.right - all.left) / all.width, (part.bottom - all.top) / all.height))
}

/** لون نص يُكتب على الخلفية مباشرة: أبيض أو داكن بحسب ما تحته، فلا يحتاج إلى ظل. */
fun GlassSource.inkAt(part: Rect) = if (toneAt(part).luminance() > DARK_INK_OVER) NIGHT else Color.White

/** [behind] ما يُرى خلف هذا المحتوى، إن كان بملء الشاشة مثله: ينكسر معه ولا يُرسم ثانية. */
fun Modifier.glassSource(source: GlassSource, behind: GlassSource? = null) = this
    .onGloballyPositioned { source.bounds = Rect(it.positionInRoot(), it.size.toSize()) }
    .drawWithContent {
        source.layer.record {
            if (behind != null) drawLayer(behind.layer)
            this@drawWithContent.drawContent()
        }
        if (behind == null) drawLayer(source.layer) else drawContent()
    }

private val LocalGlassInk = staticCompositionLocalOf<GlassInk?> { null }

/** لون ما يُكتب على الزجاج: أبيض أو داكن بحسب الخلفية تحته الآن، فلا يحتاج الزجاج إلى تعتيم. */
class GlassInk(private val source: GlassSource) {
    internal var bounds by mutableStateOf(Rect.Zero)
    internal var outer: GlassInk? = null
    internal var forced: Boolean? = null
    /** لون الخلفية تحت هذا السطح. */
    internal val tone by derivedStateOf { source.toneAt(bounds) }
    private val overBright by derivedStateOf { tone.luminance() > DARK_INK_OVER }
    /** ما بداخل بطاقة يأخذ لونها، حتى لا يختلف زر عن النص بجانبه. */
    val dark: Boolean get() = outer?.dark ?: forced ?: overBright

    internal var shown: State<Color> = mutableStateOf(Color.White)
    val color get() = shown.value
    val quiet get() = color.copy(alpha = .86f)
}

@Composable
fun rememberGlassInk(source: GlassSource): GlassInk {
    val ink = remember(source) { GlassInk(source) }
    ink.outer = LocalGlassInk.current
    ink.forced = if (LocalSolidGlass.current) MaterialTheme.colorScheme.surface.luminance() > .5f else null
    ink.shown = animateColorAsState(if (ink.dark) NIGHT else Color.White, label = "ink")
    return ink
}

/** لنص على الخلفية مباشرة، يأخذ لونه من [ink]. */
fun Modifier.inked(ink: GlassInk) = onGloballyPositioned { ink.bounds = Rect(it.positionInRoot(), it.size.toSize()) }

@Composable
fun GlassInk.Provide(content: @Composable () -> Unit) = CompositionLocalProvider(LocalGlassInk provides this, content = content)

/** زر داخل سطح زجاجي: تجويف مضيء الحافة لا زجاج ثانٍ، فزجاج فوق زجاج يشوّش ما تحته. */
fun Modifier.well(ink: GlassInk, radius: Dp) = this
    .drawBehind {
        val corner = CornerRadius(minOf(radius.toPx(), size.minDimension / 2))
        val line = 1.dp.toPx()
        drawRoundRect(ink.color, alpha = .13f, cornerRadius = corner)
        drawRoundRect(
            Brush.verticalGradient(listOf(ink.color.copy(alpha = .5f), ink.color.copy(alpha = .14f), ink.color.copy(alpha = .32f))),
            Offset(line / 2, line / 2), Size(size.width - line, size.height - line), corner, style = Stroke(line),
        )
    }

/** زجاج قائم بذاته، أو تجويف إن كان داخل سطح زجاجي. */
@Composable
fun Modifier.glassOrWell(source: GlassSource, radius: Dp, ink: GlassInk, touches: InteractionSource, blur: Dp = CLEAR) =
    if (ink.outer != null) jelly(touches, depth = .12f).well(ink, radius) else glass(source, radius, ink, blur, touch = rememberGlassTouch(touches))

/** يُترجم مرة واحدة لكل السطوح: كل [RenderEffect] ينسخ قيمه لحظة إنشائه. */
private val shader by lazy { RuntimeShader(GLASS_SHADER) }
/** وهذان لما يُرسم مباشرة، وكل رسم ينسخ قيمه كذلك. */
private val direct by lazy { RuntimeShader(GLASS_SHADER) }
private val shadow by lazy { RuntimeShader(SHADOW_SHADER) }
private val paint by lazy(LazyThreadSafetyMode.NONE) { Paint() }

/** ترجمتها ثقيلة، فتجري خارج الخيط الرئيسي قبل أن يحتاجها رسم. */
fun readyGlass() { shader; direct; shadow }

/** شكل السطح في هذا الإطار. */
private data class Pane(
    val size: Size, val corner: Float, val rim: Float, val amount: Float, val tone: Color, val mix: Float, val calm: Float, val press: Float, val finger: Offset, val reach: Rect,
)

private fun RuntimeShader.shape(pane: Pane, px: Float) {
    setFloatUniform("size", pane.size.width, pane.size.height)
    setFloatUniform("radius", pane.corner)
    setFloatUniform("rim", pane.rim)
    setFloatUniform("amount", pane.amount)
    setFloatUniform("px", px)
    setFloatUniform("tone", pane.tone.red, pane.tone.green, pane.tone.blue, pane.mix)
    setFloatUniform("calm", pane.calm)
    setFloatUniform("press", pane.press)
    setFloatUniform("finger", pane.finger.x, pane.finger.y)
    setFloatUniform("reach", pane.reach.left, pane.reach.top, pane.reach.right, pane.reach.bottom)
}

private fun DrawScope.drawShadow(corner: Float) {
    shadow.setFloatUniform("size", size.width, size.height)
    shadow.setFloatUniform("radius", corner)
    shadow.setFloatUniform("fall", 5.dp.toPx())
    // تباعد Gaussian الذي يعطيه أندرويد لتمويه 20dp.
    shadow.setFloatUniform("blur", 20.dp.toPx() * .57735f + .5f)
    paint.shader = shadow
    val out = 34.dp.toPx()
    drawContext.canvas.nativeCanvas.drawRect(-out, -out, size.width + out, size.height + out, paint)
}

/** مكان [BackdropImage] من هذا السطح. null إن كان خلفه غيرها، أو لم يجهز تمويهها بعد. */
private fun DrawScope.backdropBehind(source: GlassSource, origin: Offset, blur: Float, touch: GlassTouch?): BitmapShader? {
    val zoom = source.zoom?.invoke() ?: return null
    val all = source.bounds
    if (all.isEmpty) return null
    val backdrop = source.backdrop()
    val cover = maxOf(all.width / backdrop.image.width, all.height / backdrop.image.height)
    val soft = backdrop.soft.at(blur / (cover * BACKDROP_SCALE)) ?: return null
    val scale = cover * (BACKDROP_SCALE + zoom)
    val middle = all.center - origin - source.tilt() * BACKDROP_SHIFT.toPx()
    return BitmapShader(soft, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        filterMode = BitmapShader.FILTER_MODE_LINEAR
        setLocalMatrix(Matrix().apply {
            setScale(scale * backdrop.image.width / soft.width, scale * backdrop.image.height / soft.height)
            postTranslate(middle.x - scale * backdrop.image.width / 2, middle.y - scale * backdrop.image.height / 2)
            if (touch != null) {
                // الزجاج يتمدد تحت الإصبع، وما خلفه يبقى مكانه.
                val shift = touch.shift(size)
                val stretch = touch.stretch(size, STRETCH.toPx())
                postTranslate(-shift.x, -shift.y)
                postScale(1 / stretch.width, 1 / stretch.height, center.x, center.y)
            }
        })
    }
}

private val EVERYWHERE = Rect(-1e5f, -1e5f, 1e5f, 1e5f)

/** [calm] كم يهدأ نحو لون الخلفية وهو فوق الأيقونات. و[touch] لما يُضغط، بدل [jelly]. */
@Composable
fun Modifier.glass(
    source: GlassSource,
    radius: Dp,
    ink: GlassInk? = null,
    blur: Dp = CLEAR,
    calm: Float = 0f,
    touch: GlassTouch? = null,
    /** بدل [radius] لسطح تتغير استدارته وهو يكبر، بالبكسل. تُقرأ أثناء الرسم وحده. */
    round: (() -> Float)? = null,
): Modifier {
    val layer = rememberGraphicsLayer()
    val depth = LocalGlassDepth.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    // ما يظهر من ارتفاعه حين تقصه قائمة، من 0 إلى 1.
    var shown by remember { mutableStateOf(0f to 1f) }
    val applied = remember { arrayOfNulls<Pane>(1) }
    // ما يُرسم من الخلفية مباشرة لا يعنيه أين تقصه القائمة.
    val fromBackdrop = remember { booleanArrayOf(false) }
    val placed = onGloballyPositioned {
        origin = it.positionInRoot()
        ink?.bounds = Rect(origin, it.size.toSize())
        if (fromBackdrop[0]) return@onGloballyPositioned
        val root = it.findRootCoordinates()
        val whole = root.localBoundingBoxOf(it, clipBounds = false)
        val seen = root.localBoundingBoxOf(it)
        shown = if (seen.isEmpty || seen == whole) 0f to 1f else (seen.top - whole.top) / whole.height to (seen.bottom - whole.top) / whole.height
    }.let { if (touch == null) it else it.follows(touch) }
    if (LocalSolidGlass.current) {
        val shape = RoundedCornerShape(radius)
        return placed
            .shadow(8.dp, shape, clip = false)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = .93f), shape)
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = .22f), shape)
    }
    return placed.drawBehind {
        if (size.minDimension <= 0f) return@drawBehind
        val least = size.minDimension / 2
        val corner = minOf(round?.invoke() ?: radius.toPx(), least)
        val grown = depth().coerceIn(.001f, 1f)
        val rim = minOf(RIM.toPx(), least)
        val glow = touch?.press?.value?.coerceIn(0f, 1f) ?: 0f
        val pane = Pane(
            size, corner, rim * grown, minOf(rim * 2, size.minDimension) * grown,
            if (calm > 0 && ink != null) ink.tone else Color.Black, calm,
            // الأبيض يُهدَّأ له الساطع خلفه، والداكن يُرفع له المعتم. وبينهما مع تبدل لون النص.
            // وما يهدأ نحو لون الخلفية يكفيه ذلك.
            if (ink == null || blur < READ || calm > 0) 0f else (ink.color.luminance() * 2.2f - 1.1f).coerceIn(-1f, 1f),
            glow, if (glow > 0) touch!!.finger.value else Offset.Zero, EVERYWHERE,
        )
        drawShadow(corner)
        val behind = backdropBehind(source, origin, blur.toPx(), touch)
        fromBackdrop[0] = behind != null
        if (behind != null) {
            direct.shape(pane, density)
            direct.setInputShader("content", behind)
            paint.shader = direct
            drawContext.canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, paint)
            return@drawBehind
        }
        source.watch()
        val left = source.bounds.left - origin.x
        val right = source.bounds.right - origin.x
        val margin = blur.toPx() * 2
        val across = if (left > 0 || right < size.width) Offset(left + margin, right - margin) else Offset(-1e5f, 1e5f)
        val (from, to) = shown
        val top = if (from > 0) from * size.height + margin else -1e5f
        val bottom = if (to < 1) (to * size.height - margin).coerceAtLeast(top) else 1e5f
        val now = pane.copy(reach = Rect(across.x, top, across.y, bottom))
        if (applied[0] != now) {
            applied[0] = now
            shader.shape(now, density)
            layer.renderEffect = RenderEffect.createChainEffect(
                RenderEffect.createRuntimeShaderEffect(shader, "content"),
                RenderEffect.createBlurEffect(blur.toPx(), blur.toPx(), Shader.TileMode.CLAMP),
            ).asComposeRenderEffect()
        }
        val shift = touch?.shift(size) ?: Offset.Zero
        val stretch = touch?.stretch(size, STRETCH.toPx()) ?: Size(1f, 1f)
        layer.record {
            withTransform({
                scale(1 / stretch.width, 1 / stretch.height)
                translate(source.bounds.left - origin.x - shift.x, source.bounds.top - origin.y - shift.y)
            }) { drawLayer(source.layer) }
        }
        drawLayer(layer)
    }
}
