package app.harf.launcher

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telephony.SignalStrength
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.areStatusBarsVisible
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.util.Date
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay

/**
 * حال الجوال كما يعرضها الشريط العلوي. واحدة لكل الشاشات، فلا تختفي العلامات وتظهر من جديد مع كل شاشة تُفتح.
 * نداءات النظام كلها على خيط واحد غير خيط الرسم، فلا يسبق إلغاءٌ تسجيلًا لم يكتمل.
 */
class PhoneStatus(private val context: Context) {
    var battery by mutableIntStateOf(-1)
    var charging by mutableStateOf(false)
    var plane by mutableStateOf(false)
    var muted by mutableStateOf(false)
    /** البيانات هي ما يتصل به الجوال الآن. */
    var data by mutableStateOf(false)
    var vpn by mutableStateOf(false)
    /** من 0 إلى 3، أو null بلا واي فاي. */
    var wifi by mutableStateOf<Int?>(null)
    /** من 0 إلى 4، أو null بلا شريحة. */
    var mobile by mutableStateOf<Int?>(null)
    /** null بلا شبكة جوال. */
    var generation by mutableStateOf<Generation?>(null)
    /** يعرضها شريط الآن، فأخبارها تصل. */
    var seen by mutableStateOf(false)
        private set
    val inUse = InUse(context)

    /** لشريحة البيانات، وتُؤخذ من جديد مع كل [start] فقد تتغير. */
    private var phone = context.getSystemService(TelephonyManager::class.java)
    private val networks = context.getSystemService(ConnectivityManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val calls = Executors.newSingleThreadExecutor()
    /** كم شاشة تعرضها الآن: الجديدة تبدأ قبل أن تتوقف التي تحتها. على خيط [calls] وحده. */
    private var screens = 0

    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_BATTERY_CHANGED) return calls.execute(::read)
            val full = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            battery = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / full
            charging = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        }
    }
    private val route = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, now: NetworkCapabilities) {
            vpn = now.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            data = now.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        }

        override fun onLost(network: Network) {
            vpn = false
            data = false
        }
    }
    // يُسأل عن الواي فاي وحده، لأن VPN يخفي قوة إشارته.
    private val air = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, now: NetworkCapabilities) {
            wifi = when (now.signalStrength) { // بوحدة dBm.
                NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED, in -57..0 -> 3
                in -67..-58 -> 2
                in -77..-68 -> 1
                else -> 0
            }
        }

        override fun onLost(network: Network) {
            wifi = null
        }
    }
    private val signal = object : TelephonyCallback(), TelephonyCallback.SignalStrengthsListener, TelephonyCallback.DisplayInfoListener {
        override fun onDisplayInfoChanged(now: TelephonyDisplayInfo) {
            generation = generationOf(now.networkType, now.overrideNetworkType)
        }

        override fun onSignalStrengthsChanged(now: SignalStrength) {
            mobile = if (hasSim()) now.level else null
        }
    }

    private fun hasSim() = phone.simState == TelephonyManager.SIM_STATE_READY

    private fun read() {
        plane = Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        muted = context.getSystemService(AudioManager::class.java).ringerMode != AudioManager.RINGER_MODE_NORMAL ||
            context.getSystemService(NotificationManager::class.java).currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
        if (!hasSim()) mobile = null
    }

    /** ما انقطع وحرف مخفي لا يصل خبره بعد التسجيل، فيُسأل عنه أولًا. */
    private fun readRoute() {
        val now = networks.activeNetwork?.let(networks::getNetworkCapabilities)
        vpn = now?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        data = now?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        if (now?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) wifi = null
    }

    fun start() = calls.execute {
        if (screens++ > 0) return@execute
        val sub = SubscriptionManager.getActiveDataSubscriptionId()
        if (sub != SubscriptionManager.INVALID_SUBSCRIPTION_ID) phone = phone.createForSubscriptionId(sub)
        read()
        readRoute()
        context.registerReceiver(changes, IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
        })
        networks.registerDefaultNetworkCallback(route, main)
        networks.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), air, main)
        phone.registerTelephonyCallback(calls, signal)
        inUse.start()
        seen = true
    }

    fun stop() = calls.execute {
        if (--screens > 0) return@execute
        seen = false
        context.unregisterReceiver(changes)
        networks.unregisterNetworkCallback(route)
        networks.unregisterNetworkCallback(air)
        phone.unregisterTelephonyCallback(signal)
        inUse.stop()
    }
}

/** الدقيقة الحالية، وتتوقف حين تختفي الشاشة. */
@Composable
fun rememberMinute(): State<Date> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val now = remember { mutableStateOf(Date()) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now.value = Date()
                delay(60_000 - now.value.time % 60_000)
            }
        }
    }
    return now
}

/** شريط النظام يُخفى ويُرسم [StatusLine] مكانه، إلا أثناء مكالمة لأن زر الرجوع إليها فيه. */
fun ComponentActivity.hideStatusBar() {
    if (getSystemService(AudioManager::class.java).mode == AudioManager.MODE_NORMAL)
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.statusBars())
}

private const val MAX_SENDERS = 5

/** شريط النظام فوق التطبيقات لا نخفيه نحن، بل يفرغه [Takeover] مما فيه، فلا يُنتظر اختفاؤه. */
val LocalBarIsOurs = staticCompositionLocalOf { false }

/**
 * شريط علوي مرتب في جهتين: يمينًا أيقونات التطبيقات التي أرسلت إشعارات، الأحدث أولًا،
 * ويسارًا الوقت في الزاوية وبجانبه البطارية ثم الشبكة والبيانات وVPN، كلها على قاعدة واحدة.
 * [time] null على شاشة القفل، فساعتها الكبيرة تكفي. و[enters] يزيد مع كل فتح للقفل، فيدخل الوقت إلى مكانه.
 * و[song] هل تعرض الجزيرة الأغنية هنا، فيُفسح لها.
 */
@Composable
fun StatusLine(vm: LauncherViewModel, notes: List<Note>, time: Date?, ink: () -> Color, modifier: Modifier = Modifier, enters: Int = 0, song: Boolean = true) =
    FixedHeight { StatusMarks(vm, notes, time, ink, modifier, enters, song) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusMarks(vm: LauncherViewModel, notes: List<Note>, time: Date?, ink: () -> Color, modifier: Modifier, enters: Int, song: Boolean) {
    val context = LocalContext.current
    val status = remember { (context.applicationContext as Harf).status }
    LifecycleStartEffect(status) {
        status.start()
        onStopOrDispose { status.stop() }
    }
    // السحب من الحافة يُظهر شريط النظام، فيُترك له المكان ثم يُخفى ثانية.
    val covered = WindowInsets.areStatusBarsVisible && !LocalBarIsOurs.current
    LaunchedEffect(covered) {
        if (covered) while (true) { delay(3_000); (context as ComponentActivity).hideStatusBar() }
    }
    val here by animateFloatAsState(if (covered) 0f else 1f, label = "here")
    val room = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
    val text = MaterialTheme.typography.labelLarge.copy(fontSize = 15.5.sp)

    // الكاميرا في زاوية الشاشة تبعد ما بجانبها عنها، وفي الوسط تحجز مكانها.
    val hole = cameraHole()
    val wide = LocalWindowInfo.current.containerSize.width
    val centered = hole == null || hole.isCentered(wide)
    val density = LocalDensity.current
    fun beside(taken: Int) = with(density) { maxOf(16.dp, taken.toDp() + 6.dp) }
    val left = if (centered || hole.centerX() > wide / 2) 16.dp else beside(hole.right)
    val right = if (centered || hole.centerX() < wide / 2) 16.dp else beside(wide - hole.left)
    val taken = islandRoom(with(density) { if (centered) (hole?.width() ?: 0).toDp() else 0.dp }, song)
    val half = { (with(density) { wide.toDp() } - taken.value) / 2 }
    // على خط الكاميرا نفسه، ومعها الجزيرة.
    val drop = with(density) { (if (centered && hole != null) hole.lens() - room.toPx() / 2 else 0f) + vm.options.islandDrop.dp.toPx() }

    Row(
        modifier.fillMaxWidth().height(room).graphicsLayer { alpha = here; translationY = drop }.absolutePadding(left = left, right = right),
        Arrangement.SpaceBetween,
        Alignment.CenterVertically,
    ) {
        val senders = notes.mapNotNull(vm::appOf).distinct()
        val shown = senders.take(if (senders.size > MAX_SENDERS) MAX_SENDERS - 1 else MAX_SENDERS)
        Row(
            Modifier.fitInto({ half() - right }, TransformOrigin(1f, .5f)).clearAndSetSemantics { if (senders.isNotEmpty()) contentDescription = "إشعارات من ${senders.joinToString("، ") { it.label }}" },
            Arrangement.spacedBy(5.dp),
            Alignment.CenterVertically,
        ) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp), userScrollEnabled = false) {
                items(shown, key = { it.key }) { Image(it.icon, contentDescription = null, Modifier.animateItem(placementSpec = spring(.7f, 380f)).size(19.dp)) }
            }
            val more = senders.size - shown.size
            // يبقى آخر عدد حتى تكتمل حركة اختفائه.
            var extra by remember { mutableIntStateOf(0) }
            if (more > 0) extra = more
            Mark(more > 0) { AnimatedContent(extra, transitionSpec = { swap() }, label = "more") { Text("+$it", color = ink(), style = text.copy(fontSize = 12.sp)) } }
        }

        Row(
            Modifier.fitInto({ half() - left }, TransformOrigin(0f, .5f)).clearAndSetSemantics { contentDescription = "البطارية ${status.battery}%" + (status.generation?.let { "، شبكة ${it.label}" } ?: "") + (if (status.inUse.camera) "، الكاميرا تعمل" else "") + if (status.inUse.mic) "، الميكروفون يعمل" else "" },
            Arrangement.spacedBy(5.dp),
            Alignment.CenterVertically,
        ) {
            Mark(status.inUse.camera) { Canvas(Modifier.size(7.dp)) { drawCircle(CAMERA_IN_USE) } }
            Mark(status.inUse.mic) { Canvas(Modifier.size(7.dp)) { drawCircle(MIC_IN_USE) } }
            Mark(status.muted) { Icon(painterResource(R.drawable.ic_muted), contentDescription = null, Modifier.size(14.dp), tint = ink()) }
            Mark(status.vpn) {
                Text(
                    "VPN",
                    Modifier.drawBehind { drawRoundRect(ink(), cornerRadius = CornerRadius(4.dp.toPx()), style = Stroke(1.2.dp.toPx())) }.padding(horizontal = 3.dp),
                    color = ink(), style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp, lineHeight = 12.sp),
                )
            }
            val bars by animateFloatAsState((status.mobile ?: 0).toFloat(), spring(.6f, 200f), label = "bars")
            val waves by animateFloatAsState((status.wifi ?: 0).toFloat(), spring(.6f, 200f), label = "waves")
            Mark(status.plane) { Icon(painterResource(R.drawable.ic_plane), contentDescription = null, Modifier.size(15.dp), tint = ink()) }
            Mark(status.wifi != null) { Canvas(Modifier.size(14.7.dp, 11.dp)) { waves(ink(), waves) } }
            Mark(status.data && status.wifi == null) { Canvas(Modifier.size(9.dp, 11.dp)) { arrows(ink()) } }
            // يبقى آخر جيل حتى تكتمل حركة اختفائه.
            var generation by remember { mutableStateOf(Generation.Fourth) }
            status.generation?.let { generation = it }
            Mark(status.generation != null && status.mobile != null && !status.plane) {
                AnimatedContent(generation.label, transitionSpec = { swap() }, label = "generation") {
                    // الشريط من اليمين، وبلا هذا تنتقل + إلى يسار الرقم.
                    Text(it, color = ink(), style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 13.sp, textDirection = TextDirection.Ltr), maxLines = 1)
                }
            }
            Mark(status.mobile != null && !status.plane) { Canvas(Modifier.size(14.7.dp, 11.dp)) { bars(ink(), bars) } }
            if (status.battery >= 0) Battery(status.battery, status.charging, ink)
            // شاشة القفل بلا وقت هنا، فيدخل بعدها إلى الزاوية ويزيح ما بجانبه بدل أن يظهر فجأة.
            val seen = remember(enters) { MutableTransitionState(enters == 0).apply { targetState = true } }
            if (time != null) AnimatedVisibility(seen, enter = fadeIn() + expandHorizontally(spring(dampingRatio = .8f, stiffness = 260f))) {
                AnimatedContent(
                    DateFormat.format(if (DateFormat.is24HourFormat(context)) "H:mm" else "h:mm", time).toString(),
                    Modifier.padding(end = 1.dp),
                    transitionSpec = { fadeIn() + slideInVertically { -it / 2 } togetherWith fadeOut() + slideOutVertically { it / 2 } }, label = "time",
                ) { Text(latinDigits(it), Modifier.centerDigits(text.fontSize), color = ink(), style = text, maxLines = 1) }
            }
        }
    }
}

/** يوسّط الأرقام نفسها لا سطرها، فالخط يترك فوقها فراغًا غير الذي تحتها. وبطول الأيقونات تقف معها على قاعدة واحدة. */
private fun Modifier.centerDigits(size: TextUnit) = layout { measurable, constraints ->
    // سطر الخط الكبير أطول من الشريط، والأرقام نفسها تتسع فيه.
    val text = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    val tall = size.toPx() * DIGIT_HEIGHT
    val height = constraints.constrainHeight(text.height)
    layout(text.width, height) { text.place(0, ((height + tall) / 2 - text[FirstBaseline]).roundToInt()) }
}

/** يصغر ما بداخله بقدر الحاجة، فلا يدخل تحت الجزيرة مهما كثرت الأيقونات. */
private fun Modifier.fitInto(limit: () -> Dp, from: TransformOrigin) = layout { measurable, constraints ->
    val all = measurable.measure(constraints.copy(minWidth = 0, maxWidth = (limit() * 4).roundToPx()))
    val scale = (limit().toPx() / all.width.coerceAtLeast(1)).coerceAtMost(1f)
    val width = (all.width * scale).toInt()
    layout(width, all.height) {
        all.placeWithLayer(if (from.pivotFractionX == 1f) width - all.width else 0, 0) { scaleX = scale; scaleY = scale; transformOrigin = from }
    }
}

@Composable
private fun Mark(shown: Boolean, content: @Composable () -> Unit) =
    AnimatedVisibility(shown, enter = fadeIn() + scaleIn(spring(.55f, 400f)) + expandHorizontally(), exit = fadeOut() + scaleOut() + shrinkHorizontally()) { content() }

private const val FAINT = .32f
/** طول الرقم في خط Plex نسبةً إلى حجمه. */
private const val DIGIT_HEIGHT = .698f

private fun DrawScope.bars(ink: Color, level: Float) {
    val wide = size.width / 5.5f
    for (i in 0..3) {
        val tall = size.height * (.4f + .2f * i)
        val x = i * wide * 1.5f
        drawRoundRect(ink, Offset(x, size.height - tall), Size(wide, tall), CornerRadius(wide / 2.4f), alpha = FAINT + (1 - FAINT) * (level - i).coerceIn(0f, 1f))
    }
}

/** سهما البيانات: صاعد ونازل. */
private fun DrawScope.arrows(ink: Color) {
    val line = size.height * .15f
    val head = size.width * .24f
    for ((x, tip, foot) in listOf(Triple(size.width * .24f, line / 2, size.height * .72f), Triple(size.width * .76f, size.height - line / 2, size.height * .28f))) {
        val back = if (tip < foot) head else -head
        drawLine(ink, Offset(x, tip), Offset(x, foot), line, StrokeCap.Round)
        for (side in intArrayOf(-1, 1)) drawLine(ink, Offset(x, tip), Offset(x + side * head * .9f, tip + back), line, StrokeCap.Round)
    }
}

private fun DrawScope.waves(ink: Color, level: Float) {
    val foot = Offset(size.width / 2, size.height * .93f)
    val line = size.height * .165f
    drawCircle(ink, line * .82f, foot.copy(y = foot.y - line * .5f))
    for (i in 1..3) {
        val r = size.height * (.07f + .265f * i)
        drawArc(ink, 226f, 88f, false, foot - Offset(r, r), Size(r * 2, r * 2), FAINT + (1 - FAINT) * (level - i + 1).coerceIn(0f, 1f), Stroke(line, cap = StrokeCap.Round))
    }
}

/** كبسولة يملؤها سائل بقدر الشحن، ويتموّج سطحه حين يوصل الشاحن. ألوانها مصمتة وفاتحة دائمًا، فالرقم أسود دائمًا. */
@Composable
private fun Battery(level: Int, charging: Boolean, ink: () -> Color) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, lineHeight = 13.sp)
    val fill by animateFloatAsState(level / 100f, spring(.7f, 120f), label = "level")
    val wave = remember { Animatable(1f) }
    LaunchedEffect(charging) {
        if (!charging) return@LaunchedEffect
        wave.snapTo(0f)
        wave.animateTo(1f, tween(4_000, easing = LinearEasing))
    }
    // الرقم الجديد ينزل مكان القديم.
    var old by remember { mutableIntStateOf(level) }
    val roll = remember(level) { Animatable(if (old == level) 1f else 0f) }
    LaunchedEffect(roll) {
        roll.animateTo(1f, spring(dampingRatio = .8f, stiffness = 260f))
        old = level
    }
    val inkNow by rememberUpdatedState(ink)
    val onDark by remember { derivedStateOf { inkNow().luminance() > .4f } }
    val liquid by animateColorAsState(
        when {
            charging -> if (onDark) Color(0xFF5BE38A) else Color(0xFF29A85A)
            level <= 15 -> if (onDark) Color(0xFFFF8A75) else Color(0xFFEE5F4A)
            else -> if (onDark) Color.White else Color(0xFF8A93A0)
        },
        spring(stiffness = 120f), label = "liquid",
    )
    Canvas(Modifier.size(29.dp, 15.dp)) {
        val shell = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(size.height * .42f))) }
        // يمتلئ من اليمين مع اتجاه القراءة.
        val edge = size.width * (1 - fill)
        val swell = 2.2.dp.toPx() * (1 - wave.value)
        val body = Path().apply {
            moveTo(size.width, 0f)
            lineTo(edge, 0f)
            for (i in 1..12) {
                val y = size.height * i / 12
                lineTo(edge + swell * sin(i / 12f * 2 * PI + wave.value * 10 * PI).toFloat(), y)
            }
            lineTo(size.width, size.height)
            close()
        }
        fun number(value: Int, shift: Float) {
            val text = measurer.measure(value.coerceIn(0, 100).toString(), style)
            drawText(text, Color.Black, Offset((size.width - text.size.width) / 2, (size.height - text.size.height) / 2 + shift * size.height))
        }
        clipPath(shell) {
            drawRect(if (onDark) Color(0xFF9AA3AF) else Color(0xFFD5DAE1))
            drawPath(body, liquid)
            if (old != level) number(old, roll.value)
            number(level, roll.value - 1)
        }
    }
}
