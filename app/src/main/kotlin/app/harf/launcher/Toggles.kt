package app.harf.launcher

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.media.AudioManager
import android.nfc.NfcAdapter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.telephony.TelephonyManager
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** الأزرار تملأ عرض اللوحة، ولا تكبر عن هذا على الشاشات العريضة. */
private val BUTTON_MAX = 84.dp

enum class Toggle(val label: String) {
    Wifi("واي فاي"), Data("البيانات"), Bluetooth("بلوتوث"), Airplane("الطيران"),
    Torch("الكشاف"), Vibrate("اهتزاز"), Quiet("عدم الإزعاج"), Dark("داكن"),
    Rotate("دوران الشاشة"), Location("الموقع"), Saver("توفير الطاقة"), Nfc("NFC"), Hotspot("نقطة اتصال"), Shot("لقطة شاشة"),
    Eyes("راحة العينين"), Dim("خفت إضافي");

    companion object {
        /** ما يظهر قبل أن تختار. وبقيتها تنتظر في التعديل. */
        val FIRST = entries.take(8).map { it.name }
        fun of(id: String) = entries.find { it.name == id }
        /** [one] في مكان [to] من [all]، وما بينهما ينزاح. */
        fun <T> move(all: List<T>, one: T, to: Int) = (all - one).toMutableList().apply { add(to.coerceIn(0, size), one) }
    }
}

val Context.audio: AudioManager get() = getSystemService(AudioManager::class.java)
private val Context.noteManager get() = getSystemService(NotificationManager::class.java)

private val NETWORKS = setOf(Toggle.Wifi, Toggle.Data, Toggle.Bluetooth, Toggle.Airplane)
/** يبدّلها Shizuku، وبدونه تُفتح صفحتها. */
private val SHELLED = NETWORKS + setOf(Toggle.Rotate, Toggle.Location, Toggle.Saver, Toggle.Nfc, Toggle.Hotspot, Toggle.Eyes, Toggle.Dim)

/** ما يعمل الآن من مفاتيح النظام. الكشاف له مراقبه الخاص [rememberTorch]، وما لا يقرؤه تطبيق عادي من آخر [PhoneTiles.look]. ولا تُسأل خدمة عن زر ليس في [among]. */
fun Context.togglesOn(among: Collection<String> = Toggle.FIRST): Set<Toggle> = buildSet {
    fun ask(toggle: Toggle, isOn: () -> Boolean) { if (toggle.name in among && isOn()) add(toggle) }
    ask(Toggle.Rotate) { Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) != 0 }
    ask(Toggle.Location) { getSystemService(LocationManager::class.java).isLocationEnabled }
    ask(Toggle.Saver) { getSystemService(PowerManager::class.java).isPowerSaveMode }
    ask(Toggle.Nfc) { NfcAdapter.getDefaultAdapter(this@togglesOn)?.isEnabled == true }
    fun global(name: String) = Settings.Global.getInt(contentResolver, name, 0) != 0
    if (global(Settings.Global.WIFI_ON)) add(Toggle.Wifi)
    if (global(Settings.Global.BLUETOOTH_ON)) add(Toggle.Bluetooth)
    if (global(Settings.Global.AIRPLANE_MODE_ON)) add(Toggle.Airplane)
    else if (dataEnabled()) add(Toggle.Data)
    if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) add(Toggle.Vibrate)
    if (noteManager.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL) add(Toggle.Quiet)
    if (resources.configuration.isNightModeActive) add(Toggle.Dark)
    addAll(PhoneTiles.lit)
}

// ACCESS_NETWORK_STATE يكفي هنا، والفاحص لا يعرفه.
@SuppressLint("MissingPermission")
private fun Context.dataEnabled() = try {
    getSystemService(TelephonyManager::class.java).isDataEnabled
} catch (_: RuntimeException) {
    false // جهاز بلا شريحة، أو نظام يطلب إذنًا إضافيًا.
}

private fun Context.page(action: String) = tryStart(Intent(action), "لا توجد هذه الصفحة على جهازك")

/** صفحة المفتاح في النظام: لاختيار شبكة أو جهاز، أو لما لا يُبدَّل من هنا. */
fun Context.openPage(toggle: Toggle) = when (toggle) {
    Toggle.Wifi -> page(Settings.Panel.ACTION_WIFI)
    Toggle.Data -> page(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
    Toggle.Bluetooth -> page(Settings.ACTION_BLUETOOTH_SETTINGS)
    Toggle.Airplane -> page(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
    Toggle.Vibrate -> page(Settings.ACTION_SOUND_SETTINGS)
    Toggle.Quiet -> page(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS)
    Toggle.Dark, Toggle.Rotate -> page(Settings.ACTION_DISPLAY_SETTINGS)
    Toggle.Location -> page(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
    Toggle.Saver -> page(Settings.ACTION_BATTERY_SAVER_SETTINGS)
    Toggle.Nfc -> page(Settings.ACTION_NFC_SETTINGS)
    Toggle.Eyes -> page(if (samsung) Settings.ACTION_DISPLAY_SETTINGS else Settings.ACTION_NIGHT_DISPLAY_SETTINGS)
    Toggle.Dim -> page(Settings.ACTION_ACCESSIBILITY_SETTINGS)
    // اسم صفحتها ليس في واجهة أندرويد المعلنة.
    Toggle.Hotspot -> page("android.settings.TETHER_SETTINGS")
    Toggle.Torch, Toggle.Shot -> Unit
}

/** أندرويد يمنع التطبيقات من تشغيل الشبكات والطيران بنفسها: مع Shizuku تتبدل مباشرة، وبدونه تُفتح صفحتها. */
private suspend fun Context.flip(toggle: Toggle, isOn: Boolean) = when (toggle) {
    in SHELLED -> if (!Shell.turn(toggle, !isOn)) openPage(toggle) else Unit
    Toggle.Dark -> if (!setNight(!isOn)) openPage(toggle) else Unit
    else -> press(toggle, isOn)
}

fun Context.press(toggle: Toggle, isOn: Boolean) {
    when (toggle) {
        Toggle.Vibrate -> try {
            audio.ringerMode = if (isOn) AudioManager.RINGER_MODE_NORMAL else AudioManager.RINGER_MODE_VIBRATE
        } catch (_: SecurityException) {
            page(Settings.ACTION_SOUND_SETTINGS) // الخروج من الصامت يحتاج إذنًا لم يُعطَ.
        }
        // إذن الإشعارات يشمل هذا المفتاح.
        Toggle.Quiet -> if (noteManager.isNotificationPolicyAccessGranted) {
            noteManager.setInterruptionFilter(if (isOn) NotificationManager.INTERRUPTION_FILTER_ALL else NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            // ما شغّله النظام أو جدول لا يستطيع تطبيق إطفاءه، فتُفتح صفحته.
            if (isOn) Handler(Looper.getMainLooper()).postDelayed({
                if (noteManager.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL) page(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS)
            }, 500)
        } else {
            toast("فعّل الإشعارات لحرف أولًا")
            openNotesAccess()
        }
        Toggle.Torch, Toggle.Shot -> Unit
        else -> openPage(toggle)
    }
}

/** لا يتغير، وسؤال خدمة الكاميرا عنه بطيء، فيُسأل مرة واحدة. */
private var flashId: String? = null

class Torch(private val context: Context) {
    private val cameras = context.getSystemService(CameraManager::class.java)
    private val id = flashId ?: try {
        cameras.cameraIdList.find { cameras.getCameraCharacteristics(it)[CameraCharacteristics.FLASH_INFO_AVAILABLE] == true }
    } catch (_: CameraAccessException) {
        null
    }.also { flashId = it }
    var lit by mutableStateOf(false)
        private set

    val callback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == id) lit = enabled
        }
    }

    fun watch() = cameras.registerTorchCallback(callback, null)
    fun forget() = cameras.unregisterTorchCallback(callback)

    fun toggle() { set(!lit) }

    /** false إن لم يتغير، والسبب قيل. */
    fun set(on: Boolean): Boolean = try {
        if (id != null) cameras.setTorchMode(id, on) else context.toast("لا يوجد كشاف")
        id != null
    } catch (_: CameraAccessException) {
        context.toast("الكاميرا مشغولة الآن")
        false
    }
}

@Composable
fun rememberTorch(): Torch {
    val context = LocalContext.current
    val torch = remember { Torch(context) }
    DisposableEffect(torch) {
        torch.watch()
        onDispose(torch::forget)
    }
    return torch
}

private const val PER_ROW = 4

/**
 * أزرار اللوحة: مفاتيح النظام، وتطبيقات أضفتها. [close] تطوي اللوحة.
 * [editing] ترتبها وتخفيها: الضغط يخفي أو يُظهر، والسحب ينقل. والمخفية باهتة في آخرها.
 * الضغط المطول خارج التحرير يفتح قائمة المفتاح عبر [onList] إن كانت له، أو صفحته. ورسومها تتحرك حين تصير [visible].
 */
@Composable
fun Toggles(vm: LauncherViewModel, glass: GlassSource, split: Split, editing: Boolean, visible: Boolean, onList: (Toggle) -> Unit, close: () -> Unit, place: Modifier) {
    val options = vm.options
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val torch = rememberTorch()
    val night = LocalConfiguration.current.isNightModeActive
    var on by remember(night) { mutableStateOf(context.togglesOn(options.toggles)) }
    LifecycleResumeEffect(options.toggles) {
        // أكثرها يُكتب في جدول إعدادات واحد، والدوران والموقع في غيره. وجدول النظام لا يُراقب كله، فالسطوع يُكتب فيه مع كل حركة.
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                on = context.togglesOn(options.toggles)
            }
        }
        on = context.togglesOn(options.toggles)
        for (uri in WATCHED) context.contentResolver.registerContentObserver(uri, true, observer)
        onPauseOrDispose { context.contentResolver.unregisterContentObserver(observer) }
    }

    suspend fun look() {
        PhoneTiles.look(context, vm.apps ?: return, options.toggles)
        // أول مرة: ما في لوحة الجوال وليس هنا يُضاف بعد أزرارك، بترتيبه هناك.
        if (!options.tookTiles && PhoneTiles.order.isNotEmpty()) {
            options.tookTiles = true
            options.toggles += PhoneTiles.order.filter { Toggle.of(it) != null || it in PhoneTiles.known } - options.toggles.toSet()
        }
        on = context.togglesOn(options.toggles)
    }
    LaunchedEffect(visible, Shell.ready, vm.apps) { if (visible || !PhoneTiles.looked) look() }

    val apps = remember(vm.apps) { vm.apps.orEmpty().associateBy { it.key } }
    val tiles = PhoneTiles.known
    val vpn = (context.applicationContext as Harf).status.vpn
    val shown = options.toggles.filter { Toggle.of(it) != null || it in apps || it in tiles }
    val all = if (editing) shown + (Toggle.entries.map { it.name } + PhoneTiles.order.filter { it in tiles } - shown.toSet()).distinct() else shown
    val spots = remember { mutableMapOf<String, Animatable<Offset, AnimationVector2D>>() }
    var dragged by remember { mutableStateOf<String?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // المكان بالخانات لا بالبكسل، والحركة تُقرأ عند الوضع فقط فلا يُعاد قياس شيء.
    Layout(
        content = {
            all.forEachIndexed { i, id -> key(id) {
                val spot = remember { Animatable(slot(i), Offset.VectorConverter).also { spots[id] = it } }
                LaunchedEffect(i, dragged == id) { if (dragged != id) spot.animateTo(slot(i), spring(dampingRatio = .72f, stiffness = 380f)) }
                val hidden = id !in shown
                val spotted = place.then(if (!editing) Modifier else Modifier.moves(hidden, rtl, shown.size, { finger }, onStart = { dragged = id; finger = slot(i) }, onMove = { at, index ->
                    finger = at
                    if (shown.indexOf(id) != index) {
                        options.toggles = Toggle.move(shown, id, index) + (options.toggles - shown.toSet())
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                }, onEnd = {
                    scope.launch { spot.snapTo(finger); dragged = null }
                }))
                val toggle = Toggle.of(id)
                val tile = tiles[id]
                if (tile != null) Tile(
                    glass, tile.label, if (tile.vpn) vpn else PhoneTiles.on[id], i, spotted, editing, hidden, visible, "افتح صفحته",
                    onHold = { context.openPage(tile) },
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        if (editing) options.toggles = if (hidden) shown + id else shown - id
                        else scope.launch {
                            if (!PhoneTiles.press(tile)) return@launch context.openPage(tile)
                            for (after in TILE_SETTLES_MS) { delay(after); look() }
                        }
                    },
                ) { ink, _, beat -> scale(1 + abs(swing(beat, 1)) * .14f) { drawImage(tile.icon, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), colorFilter = ColorFilter.tint(ink)) } }
                else if (toggle == null) apps[id]?.let { app ->
                    AppTile(glass, app, spotted, editing) { bounds ->
                        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        if (editing) options.toggles = shown - id else vm.launch(app, view, bounds)
                    }
                } else Tile(
                    glass, toggle.label, when (toggle) {
                        Toggle.Shot -> null
                        Toggle.Torch -> torch.lit
                        // حالها من Shizuku وحده.
                        Toggle.Eyes, Toggle.Dim, Toggle.Hotspot -> if (Shell.ready) toggle in on else null
                        else -> toggle in on
                    }, i, spotted, editing, hidden, visible,
                    hold = if (toggle == Toggle.Torch || toggle == Toggle.Shot) null else if (toggle.hasList && Shell.ready) "افتح قائمته" else "افتح صفحته",
                    onHold = { if (toggle.hasList && Shell.ready) onList(toggle) else context.openPage(toggle) },
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        val isOn = toggle in on
                        if (editing) options.toggles = if (hidden) shown + id else shown - id
                        else if (toggle == Toggle.Torch) torch.toggle()
                        else if (toggle == Toggle.Shot) { close(); (context.applicationContext as Harf).power(PowerAction.Screenshot) }
                        else scope.launch {
                            // يستجيب للإصبع فورًا، ثم يعود إلى الحقيقة إن رُفض.
                            if (toggle in SHELLED && Shell.ready) on = if (isOn) on - toggle else on + toggle
                            context.flip(toggle, isOn)
                            if (toggle in SHELLED) { delay(SETTLES_MS); look() }
                            on = context.togglesOn(options.toggles)
                        }
                    },
                ) { ink, fill, beat ->
                    val unit = size.width / 24
                    scale(unit, unit, Offset.Zero) { glyph(toggle, ink, fill, beat) }
                }
            } }
        },
    ) { tiles, constraints ->
        val wide = constraints.maxWidth / PER_ROW
        val placed = tiles.map { it.measure(Constraints.fixedWidth(wide)) }
        val high = (placed.maxOfOrNull { it.height } ?: 0) + 16.dp.roundToPx()
        fun tall(rows: Int) = (rows * high - 16.dp.roundToPx()).coerceAtLeast(0)
        val rows = (placed.size + PER_ROW - 1) / PER_ROW
        val shown = split.ofRows(tall(minOf(rows, 1)), tall(rows))
        layout(constraints.maxWidth, shown) {
            placed.forEachIndexed { i, tile ->
                val id = all[i]
                val at = if (id == dragged) finger else spots.getValue(id).value
                val top = (at.y * high).roundToInt()
                // ما فوقه الخط لا يُوضع، فلا يأخذ لمسة ما ظهر مكانه.
                if (top < shown) tile.placeRelativeWithLayer((at.x * wide).roundToInt(), top, if (id == dragged) 1f else 0f) { uncovered(top, tile.height, shown) }
            }
        }
    }
}

private val WATCHED = listOf(Settings.Global.CONTENT_URI, Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION), Settings.Secure.getUriFor(Settings.Secure.LOCATION_MODE))

/** الشبكات تحتاج لحظات حتى تتبدل. */
private const val SETTLES_MS = 2_500L
/** زر تطبيق يخبر النظام بحاله متى شاء، فيُسأل عنه بعد كل مهلة منها. */
private val TILE_SETTLES_MS = longArrayOf(500, 1_000, 2_000)

private fun slot(i: Int) = Offset((i % PER_ROW).toFloat(), (i / PER_ROW).toFloat())

/** يعطي [onMove] مكان المفتاح بالخانات وأقرب خانة إليه بين الظاهرة. */
@Composable
private fun Modifier.moves(hidden: Boolean, rtl: Boolean, count: Int, from: () -> Offset, onStart: () -> Unit, onMove: (Offset, Int) -> Unit, onEnd: () -> Unit): Modifier {
    if (hidden) return this
    val start by rememberUpdatedState(onStart)
    val move by rememberUpdatedState(onMove)
    val end by rememberUpdatedState(onEnd)
    val slots by rememberUpdatedState(count)
    val at by rememberUpdatedState(from)
    return pointerInput(rtl) {
        detectDragGestures({ start() }, { end() }, { end() }) { change, by ->
            change.consume()
            val rows = (slots - 1) / PER_ROW
            val now = at() + Offset(by.x / size.width * if (rtl) -1 else 1, by.y / (size.height + 16.dp.toPx()))
            val within = Offset(now.x.coerceIn(0f, PER_ROW - 1f), now.y.coerceIn(0f, rows.toFloat()))
            move(within, (within.y.roundToInt() * PER_ROW + within.x.roundToInt()).coerceAtMost(slots - 1))
        }
    }
}

/** الحبر يملأ الدائرة من مركزها حين يعمل المفتاح، ورسمته [draw] تتحرك مرة مع كل تغيّر. و[isOn] null لما لا حال له أو لا تُعرف. */
@Composable
private fun Tile(
    glass: GlassSource, label: String, isOn: Boolean?, order: Int, modifier: Modifier, editing: Boolean, hidden: Boolean, visible: Boolean,
    hold: String?, onHold: () -> Unit, onClick: () -> Unit, draw: DrawScope.(ink: Color, on: Float, beat: Float) -> Unit,
) {
    val touches = remember { MutableInteractionSource() }
    val ink = rememberGlassInk(glass)
    val fill by animateFloatAsState(if (isOn == true) 1f else 0f, spring(dampingRatio = .7f, stiffness = 320f), label = "fill")
    val beat = remember { Animatable(1f) }
    LaunchedEffect(isOn, visible) {
        if (!visible) return@LaunchedEffect
        if (isOn != true && beat.value == 1f) delay(order * 35L)
        beat.snapTo(0f)
        beat.animateTo(1f, tween(850, easing = LinearEasing))
    }

    val dim by animateFloatAsState(if (hidden) .45f else 1f, label = "dim")
    Column(modifier.graphicsLayer { alpha = dim }, Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Box(
            Modifier
                .padding(horizontal = 8.5.dp)
                .widthIn(max = BUTTON_MAX)
                .fillMaxWidth()
                .aspectRatio(1f)
                .glass(glass, BUTTON_MAX / 2, ink, touch = rememberGlassTouch(touches))
                .clip(CircleShape)
                .drawBehind { if (fill > .01f) drawCircle(ink.color, size.minDimension / 2 * fill.coerceAtMost(1f)) }
                .combinedClickable(
                    touches, indication = null, role = if (isOn == null) Role.Button else Role.Switch,
                    onLongClickLabel = hold, onLongClick = onHold.takeIf { !editing && hold != null }, onClick = onClick,
                )
                .semantics {
                    contentDescription = label
                    if (editing) stateDescription = if (hidden) "مخفي" else "ظاهر"
                    else if (isOn != null) stateDescription = if (isOn) "يعمل" else "متوقف"
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize(.46f)) {
                val on = fill.coerceIn(0f, 1f)
                draw(lerp(ink.color, if (ink.dark) Color.White else NIGHT, on), on, beat.value)
            }
        }
        Name(glass, label)
    }
}

/** أيقونته كما هي بلا زجاج، بمقاس المفتاح. */
@Composable
private fun AppTile(glass: GlassSource, app: AppEntry, modifier: Modifier, editing: Boolean, onClick: (Rect) -> Unit) {
    val touches = remember { MutableInteractionSource() }
    var bounds by remember { mutableStateOf(Rect.Zero) }
    Column(modifier, Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Image(
            app.icon, app.label,
            Modifier
                .padding(horizontal = 8.5.dp)
                .widthIn(max = BUTTON_MAX)
                .fillMaxWidth()
                .aspectRatio(1f)
                .padding(4.dp)
                .onGloballyPositioned { bounds = it.boundsInWindow() }
                .jelly(touches, depth = .14f)
                .clickable(touches, indication = null, onClickLabel = if (editing) "أزِله من الأزرار" else null, role = Role.Button) { onClick(bounds) },
        )
        Name(glass, app.label)
    }
}

@Composable
private fun Name(glass: GlassSource, label: String) {
    val ink = rememberGlassInk(glass)
    Text(
        label,
        Modifier.padding(horizontal = 3.dp).inked(ink).clearAndSetSemantics {},
        color = ink.color,
        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 15.sp),
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun path(data: String) = PathParser().parsePathString(data).toPath()
private val BLUETOOTH = path("M7,7.5L17,16.5L12,21V3L17,7.5L7,16.5")
private val PLANE = path("M21,16v-2l-8,-5V3.5C13,2.67 12.33,2 11.5,2S10,2.67 10,3.5V9l-8,5v2l8,-2.5V19l-2,1.5V22l3.5,-1l3.5,1v-1.5L13,19v-5.5L21,16z")
private val TORCH = path("M7.5,3h9v3.4l-2.2,3.6v10a1,1 0 0 1 -1,1h-2.6a1,1 0 0 1 -1,-1v-10l-2.2,-3.6zM7.5,6.4h9M12,12.4v2")
private val MOON = path("M19.5,14.2A8,8 0 1 1 9.8,4.5A6.4,6.4 0 0 0 19.5,14.2z")
private val EYE = path("M2.2,12C4.6,7.6 8,5.4 12,5.4C16,5.4 19.4,7.6 21.8,12C19.4,16.4 16,18.6 12,18.6C8,18.6 4.6,16.4 2.2,12z")
private val PIN = path("M12,21C12,21 5.4,15 5.4,9.9A6.6,6.6 0 0 1 18.6,9.9C18.6,15 12,21 12,21z")
private val LINE = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
private val CENTER = Offset(12f, 12f)

private fun swing(beat: Float, times: Int) = sin(beat * times * 2 * PI).toFloat() * (1 - beat)
private fun ease(t: Float) = t * t * (3 - 2 * t)

/** يخرج من جهة ويعود من الجهة المقابلة إلى مكانه. */
private fun lap(beat: Float) = ease(beat).let { if (it < .5f) it * 2 else it * 2 - 2 } * 24

/** شبكة 24×24. [on] من 0 إلى 1، و[beat] نبضة تبدأ من 0 مع كل تغيّر وتسكن عند 1. */
private fun DrawScope.glyph(toggle: Toggle, ink: Color, on: Float, beat: Float) {
    fun dot(x: Float, y: Float, r: Float, alpha: Float = 1f) = drawCircle(ink, r, Offset(x, y), alpha)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, alpha: Float = 1f) =
        drawLine(ink, Offset(x1, y1), Offset(x2, y2), LINE.width, StrokeCap.Round, alpha = alpha)

    when (toggle) {
        Toggle.Wifi -> {
            dot(12f, 19f, 1.7f)
            for (i in 1..3) {
                val r = 1f + i * 4.3f
                val alpha = lerp(.5f, (beat * 5 - i).coerceIn(.15f, 1f), on)
                drawArc(ink, 225f, 90f, false, Offset(12 - r, 19 - r), Size(r * 2, r * 2), alpha, LINE)
            }
        }
        Toggle.Data -> for ((x, way) in listOf(8f to -1f, 16f to 1f)) translate(top = way * lap(beat) * lerp(.15f, 1f, on)) {
            line(x, 5f, x, 19f)
            val tip = 12 + way * 7.2f
            line(x, tip, x - 3.4f, tip - way * 3.6f)
            line(x, tip, x + 3.4f, tip - way * 3.6f)
        }
        Toggle.Bluetooth -> {
            val drawn = Path()
            PathMeasure().apply { setPath(BLUETOOTH, false) }.run { getSegment(0f, length * ease((beat * 1.5f).coerceAtMost(1f)), drawn) }
            drawPath(drawn, ink, style = LINE)
            for (side in intArrayOf(-1, 1)) dot(12 + side * lerp(3f, 9f, on), 12f, 1.3f * on)
        }
        // متوقفة تسير على المدرج، وعاملة تصعد.
        Toggle.Airplane -> rotate(lerp(90f, 45f, on), CENTER) { translate(top = -lap(beat) * lerp(.2f, 1f, on), left = .5f) { drawPath(PLANE, ink) } }
        Toggle.Torch -> {
            withTransform({ translate(top = 2.6f * on); scale(1 - .14f * on, 1 - .14f * on, CENTER) }) { drawPath(TORCH, ink, style = LINE) }
            for (i in -1..1) rotate(i * 32f, Offset(12f, 9f)) { line(12f, 3.2f, 12f, 3.2f - 2.4f * on, on) }
        }
        Toggle.Vibrate -> {
            rotate(swing(beat, 5) * 16, CENTER) { drawRoundRect(ink, Offset(7.6f, 4f), Size(8.8f, 16f), CornerRadius(2.2f), LINE) }
            for (side in intArrayOf(-1, 1)) line(12 + side * 8f, 12 - 3.4f * on, 12 + side * 8f, 12 + 3.4f * on, on)
        }
        Toggle.Quiet -> {
            rotate(swing(beat, 2) * 24, CENTER) { drawPath(MOON, ink, style = LINE) }
            dot(17f, 5f, 1.5f * on)
            dot(20.4f, 9f, 1f * on)
        }
        // قرص يمتلئ نصفه الآخر حين يعمل.
        Toggle.Dark -> rotate(ease(beat) * 180, CENTER) {
            drawCircle(ink, 8f, CENTER, style = LINE)
            drawArc(ink, -90f, 180f, true, Offset(4f, 4f), Size(16f, 16f))
            drawArc(ink, 90f, 180f, true, Offset(4f, 4f), Size(16f, 16f), on * .35f)
        }
        Toggle.Rotate -> {
            rotate(45 + ease(beat) * 180, CENTER) { drawRoundRect(ink, Offset(7.8f, 4.6f), Size(8.4f, 14.8f), CornerRadius(2.2f), LINE) }
            for (from in floatArrayOf(-70f, 110f)) drawArc(ink, from, 50f * lerp(.6f, 1f, on), false, Offset(1.6f, 1.6f), Size(20.8f, 20.8f), lerp(.5f, 1f, on), LINE)
        }
        Toggle.Location -> translate(top = -abs(swing(beat, 1)) * 4) {
            drawPath(PIN, ink, style = LINE)
            dot(12f, 9.9f, lerp(1.5f, 2.6f, on))
        }
        // تعمل فتبقى فيها شحنة قليلة، ومتوقفة ممتلئة.
        Toggle.Saver -> {
            drawRoundRect(ink, Offset(2.6f, 7f), Size(16.8f, 10f), CornerRadius(3f), LINE)
            line(21.8f, 10.6f, 21.8f, 13.4f)
            drawRoundRect(ink, Offset(5.2f, 9.6f), Size(11.6f * lerp(1f, .32f, on) * ease(beat).coerceAtLeast(.1f), 4.8f), CornerRadius(1.2f))
        }
        Toggle.Nfc -> {
            dot(5f, 12f, 1.6f)
            for (i in 1..3) {
                val r = i * 4.6f
                drawArc(ink, -42f, 84f, false, Offset(5 - r, 12 - r), Size(r * 2, r * 2), lerp(.5f, (beat * 5 - i).coerceIn(.15f, 1f), on), LINE)
            }
        }
        Toggle.Hotspot -> {
            dot(12f, 12.6f, 2f)
            for (r in floatArrayOf(5.2f, 9.4f)) drawArc(ink, 140f, 260f, false, Offset(12 - r, 12.6f - r), Size(r * 2, r * 2), 1f, LINE)
        }
        // العين ترمش مع كل تغيّر، وبؤبؤها يكبر حين ترتاح.
        Toggle.Eyes -> {
            scale(1f, 1 - abs(swing(beat, 1)) * .8f, CENTER) { drawPath(EYE, ink, style = LINE) }
            dot(12f, 12f, lerp(1.8f, 3.2f, on))
        }
        // شمس تقصر أشعتها حين يعمل، وفيها سهم ينزل.
        Toggle.Dim -> {
            drawCircle(ink, 5f, CENTER, style = LINE)
            translate(top = abs(swing(beat, 1)) * 1.6f) { line(10f, 11.2f, 12f, 13.2f); line(12f, 13.2f, 14f, 11.2f) }
            for (i in 0..7) rotate(i * 45f, CENTER) { line(12f, 4.2f, 12f, lerp(1.9f, 3.6f, on)) }
        }
        Toggle.Shot -> {
            for (x in intArrayOf(-1, 1)) for (y in intArrayOf(-1, 1)) {
                line(12 + x * 8f, 12 + y * 8f, 12 + x * 8f, 12 + y * 4.6f)
                line(12 + x * 8f, 12 + y * 8f, 12 + x * 4.6f, 12 + y * 8f)
            }
            drawCircle(ink, 3.2f, CENTER, style = LINE)
        }
    }
}
