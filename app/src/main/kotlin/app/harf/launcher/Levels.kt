package app.harf.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRouter2
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.withContext

/** العين ترى نصف الإضاءة عند خُمس ما يخزنه النظام. */
private const val EYE = 2.2f

fun brightnessPart(raw: Int) = (raw / 255f).coerceIn(0f, 1f).pow(1 / EYE)
fun brightnessRaw(part: Float) = (part.coerceIn(0f, 1f).pow(EYE) * 255).roundToInt().coerceAtLeast(1)

private class Brightness(private val context: Context) {
    var part by mutableFloatStateOf(0f)
    var auto by mutableStateOf(false)
        private set
    var allowed by mutableStateOf(false)
        private set
    /** آخر ما وصل إليه الإصبع. النظام أبطأ من الشاشة، فما بينهما يُترك. */
    val wanted = MutableStateFlow<Float?>(null)

    private fun setting(name: String, value: Int) = try {
        Settings.System.putInt(context.contentResolver, name, value)
    } catch (_: SecurityException) { // سُحب الإذن للتو.
        false
    }

    fun read() {
        allowed = context.mayWriteSettings || Settings.System.canWrite(context)
        part = brightnessPart(Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128))
        auto = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
    }

    suspend fun follow() = wanted.filterNotNull().collect {
        withContext(Dispatchers.IO) { setting(Settings.System.SCREEN_BRIGHTNESS, brightnessRaw(it)) }
        delay(30)
    }

    fun toggleAuto() {
        val next = if (auto) Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL else Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
        if (setting(Settings.System.SCREEN_BRIGHTNESS_MODE, next)) auto = !auto
    }

    fun ask() {
        context.toast("اسمح لحرف بتعديل إعدادات النظام، ثم ارجع وحرّك السطوع")
        context.tryStart(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, "package:${context.packageName}".toUri()), "تعذّر فتح الإعدادات")
    }
}

@Composable
private fun rememberBrightness(): Brightness {
    val context = LocalContext.current
    val light = remember { Brightness(context).apply { read() } }
    LaunchedEffect(light) { light.follow() }
    LifecycleResumeEffect(light) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = light.read()
        }
        light.read() // ربما عدت من صفحة الإذن.
        for (name in arrayOf(Settings.System.SCREEN_BRIGHTNESS, Settings.System.SCREEN_BRIGHTNESS_MODE))
            context.contentResolver.registerContentObserver(Settings.System.getUriFor(name), false, observer)
        onPauseOrDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    return light
}

private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"

/** صوت الوسائط ومن أين يُسمع. */
class Volume(private val context: Context) {
    private val audio = context.audio
    private val music = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
    private val most = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    private var step by mutableIntStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC))
    val part get() = step / most.toFloat()
    /** null حين يُسمع من الجوال نفسه. */
    var device by mutableStateOf(outside())
        private set

    private fun outside() = audio.getAudioDevicesForAttributes(music).firstOrNull()
        ?.takeIf { it.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER && it.type != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }?.productName?.toString()

    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = read()
    }
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) { device = outside() }
        override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) { device = outside() }
    }

    fun read() { step = audio.getStreamVolume(AudioManager.STREAM_MUSIC) }

    fun watch() {
        context.registerReceiver(changes, IntentFilter(VOLUME_CHANGED), Context.RECEIVER_NOT_EXPORTED)
        audio.registerAudioDeviceCallback(devices, Handler(Looper.getMainLooper()))
    }

    fun forget() {
        context.unregisterReceiver(changes)
        audio.unregisterAudioDeviceCallback(devices)
    }

    /** true إن تغيرت الدرجة. */
    fun set(part: Float): Boolean {
        val next = (part * most).roundToInt().coerceIn(0, most)
        if (next == step) return false
        step = next
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
        return true
    }

    /** ما فوق الحد الآمن للسماعة لا يرفعه أندرويد حتى توافق على تحذيره، وهذا يعرضه. */
    fun settle() {
        if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) < step) audio.setStreamVolume(AudioManager.STREAM_MUSIC, step, AudioManager.FLAG_SHOW_UI)
        read()
    }
}

@Composable
fun rememberVolume(): Volume {
    val context = LocalContext.current
    val volume = remember { Volume(context) }
    DisposableEffect(volume) {
        volume.watch()
        onDispose(volume::forget)
    }
    return volume
}

/** قائمة النظام للسماعات والأجهزة، فوق شاشتنا. */
private fun Context.chooseOutput() {
    if (!MediaRouter2.getInstance(this).showSystemOutputSwitcher()) tryStart(Intent(Settings.Panel.ACTION_VOLUME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "لا توجد هذه الصفحة على جهازك")
}

/** السطوع والصوت، نصف العرض لكل منهما حتى تبقى الإشعارات ظاهرة تحتهما. الصوت يُقرأ حين تصير [visible]، فربما تغيّر منذ بنائها. */
@Composable
fun Levels(glass: GlassSource, visible: Boolean, modifier: Modifier) = Row(modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
    val light = rememberBrightness()
    val volume = rememberVolume()
    LaunchedEffect(visible) { volume.read() }
    Lever(
        glass, "السطوع", light.part, Modifier.weight(1f).height(LEVER),
        onStart = { light.allowed.also { if (!it) light.ask() } },
        onDrag = { light.part = it; light.wanted.value = it },
        icon = if (light.auto) R.drawable.ic_sun_auto else R.drawable.ic_sun,
        button = "السطوع التلقائي", state = if (light.auto) "يعمل" else "متوقف",
    ) { if (light.allowed) light.toggleAuto() else light.ask() }
    VolumeLever(glass, volume, Modifier.weight(1f).height(LEVER))
}

@Composable
fun VolumeLever(glass: GlassSource, volume: Volume, modifier: Modifier, vertical: Boolean = false, onHold: (Boolean) -> Unit = {}) {
    val view = LocalView.current
    Lever(
        glass, "صوت الوسائط", volume.part, modifier, vertical,
        onStart = { onHold(true); true },
        onDrag = { if (volume.set(it)) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) },
        onDone = { volume.settle(); onHold(false) },
        icon = if (volume.device == null) R.drawable.ic_speaker else R.drawable.ic_headphones,
        button = "مكان الصوت", state = volume.device ?: "الجوال",
    ) { view.context.chooseOutput() }
}

val LEVER = 54.dp

/**
 * مقبض زجاجي يملؤه الحبر. يبدأ من مكانه لا من مكان الإصبع، فلا يقفز السطوع أو الصوت مع اللمسة.
 * [onStart] ترجع false فلا يتحرك. و[button] زر في أوله، و[state] حاله.
 */
@Composable
private fun Lever(
    glass: GlassSource,
    label: String,
    value: Float,
    modifier: Modifier,
    vertical: Boolean = false,
    onStart: () -> Boolean,
    onDrag: (Float) -> Unit,
    onDone: () -> Unit = {},
    icon: Int,
    button: String,
    state: String,
    onButton: () -> Unit,
) {
    val ink = rememberGlassInk(glass)
    var at by remember { mutableFloatStateOf(value) }
    var held by remember { mutableStateOf(false) }
    var length by remember { mutableIntStateOf(1) }
    // ما يغيّره النظام أو زر الصوت يصل إلى المقبض بحركة، والإصبع أولى منه.
    LaunchedEffect(value, held) { if (!held) animate(at, value, animationSpec = spring(dampingRatio = .85f, stiffness = 500f)) { now, _ -> at = now } }
    val forward = if (vertical || LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val thick = animateFloatAsState(if (held) 1f else 0f, spring(dampingRatio = .65f, stiffness = 480f), label = "held")

    Box(
        modifier
            .onSizeChanged { length = if (vertical) it.height else it.width }
            // العمودي يطفو فوق الأيقونات، فيحتاج زجاجًا أكثف كالإشعار الواصل.
            .glass(glass, LEVER / 2, ink, blur = if (vertical) 26.dp else 2.dp, calm = if (vertical) .55f else 0f)
            .clip(CircleShape)
            .drawBehind {
                val filled = (if (vertical) size.height else size.width) * at.coerceIn(0f, 1f)
                val alpha = .9f + .1f * thick.value
                when {
                    vertical -> drawRect(ink.color, Offset(0f, size.height - filled), Size(size.width, filled), alpha)
                    layoutDirection == LayoutDirection.Rtl -> drawRect(ink.color, Offset(size.width - filled, 0f), Size(filled, size.height), alpha)
                    else -> drawRect(ink.color, Offset.Zero, Size(filled, size.height), alpha)
                }
            }
            // لمسة بلا سحب تقف هنا، وإلا وصلت إلى ما خلف البطاقات فأغلقت اللوحة.
            .pointerInput(Unit) { detectTapGestures {} }
            .draggable(
                rememberDraggableState { if (held) { at = (at + forward * it / length).coerceIn(0f, 1f); onDrag(at) } },
                if (vertical) Orientation.Vertical else Orientation.Horizontal,
                onDragStarted = { held = onStart() },
                onDragStopped = { if (held) onDone(); held = false },
            )
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(at, 0f..1f)
                setProgress { to -> if (onStart()) { onDrag(to.coerceIn(0f, 1f)); onDone() }; true }
            },
        contentAlignment = if (vertical) Alignment.BottomCenter else Alignment.CenterStart,
    ) {
        val touches = remember { MutableInteractionSource() }
        Box(
            Modifier.jelly(touches, depth = .14f).size(LEVER).clip(CircleShape)
                .clickable(touches, indication = null, onClick = onButton)
                .semantics { contentDescription = button; stateDescription = state },
            contentAlignment = Alignment.Center,
        ) {
            val middle = with(LocalDensity.current) { LEVER.toPx() / 2 }
            // الحبر يصل إلى الرسمة فينقلب لونها.
            Icon(painterResource(icon), { lerp(ink.color, if (ink.dark) Color.White else NIGHT, (at * length / middle - .6f).coerceIn(0f, 1f)) }, contentDescription = null, Modifier.size(24.dp))
        }
    }
}
