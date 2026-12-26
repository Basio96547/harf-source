package app.harf.launcher

import android.app.Activity
import android.graphics.Region
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAbsoluteAlignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toAndroidRectF
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.unit.dp
import androidx.core.graphics.toRect
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay

private const val STAYS_MS = 2_000L

/** آخر ما أظهر لوحة الصوت، بساعة [SystemClock.uptimeMillis]، و0 لإخفائها. */
open class Presses { var at by mutableLongStateOf(0L) }

/** أزرار الصوت داخل شاشات حرف وحدها، حيث تصل إليها من النظام مباشرة. وفوق التطبيقات [VolumeRelay]. */
object VolumeKeys : Presses() {
    /** false يتركها للنظام كما كانت: في مكالمة أو رنين أو منبه، أو والصوت يُسمع من جهاز آخر. */
    fun take(activity: Activity, event: KeyEvent): Boolean {
        val way = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> AudioManager.ADJUST_RAISE
            KeyEvent.KEYCODE_VOLUME_DOWN -> AudioManager.ADJUST_LOWER
            else -> return false
        }
        val audio = activity.audio
        // بلا إذن الإشعارات لا يُعرف إن كان الصوت يُعرض على تلفاز.
        if (!(activity.application as Harf).vm.hasNotesAccess || Live.media?.away == true || audio.isVolumeFixed || audio.mode != AudioManager.MODE_NORMAL ||
            audio.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_ALARM }) return false
        if (event.action != KeyEvent.ACTION_DOWN) return true
        val before = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        try {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, way, 0)
        } catch (_: SecurityException) {
            return false
        }
        val stuck = way == AudioManager.ADJUST_RAISE && audio.getStreamVolume(AudioManager.STREAM_MUSIC) == before && before < audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        // وقف عند الحد الآمن للسماعة: يعرض النظام تحذيره.
        if (stuck) return false
        at = SystemClock.uptimeMillis()
        return true
    }
}

const val VOLUME_PANEL = "android.media.IVolumeController"
/** ترتيب volumeChanged فيه، ويتحقق منه [ShellService] قبل أن يأخذ اللوحة. */
const val VOLUME_CALL = IBinder.FIRST_CALL_TRANSACTION + 1

/**
 * يخبره النظام بدل لوحته، بعد أن يغيّر الصوت بنفسه: صوت الوسائط إلى [onAsk]، وما سواه كالرنين والمكالمة وتحذير السماعة إلى لوحة النظام كما وصل.
 * لا يأخذ الأزرار نفسها: أخذها يمرّر كل لمسة في الجوال عبر خدمة النظام، ويحرم الكاميرا من زر التصوير والكتب من تقليب الصفحات.
 * وهو في حرف لا في [ShellService]، فلا يبقى الجوال بلا لوحة صوت إن قُتلت قبل أن تردها.
 */
class VolumeRelay(private val onAsk: () -> Unit) : Binder() {
    /** لوحة النظام. */
    @Volatile var system: IBinder? = null

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code > LAST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
        if (code == VOLUME_CALL) {
            data.enforceInterface(VOLUME_PANEL)
            val music = data.readInt() == AudioManager.STREAM_MUSIC
            if (music && data.readInt() and AudioManager.FLAG_SHOW_UI != 0) { onAsk(); return true }
        }
        val same = Parcel.obtain()
        try {
            same.appendFrom(data, 0, data.dataSize())
            system?.transact(code, same, null, FLAG_ONEWAY)
        } catch (_: RemoteException) { // أُعيد تشغيل واجهة النظام، ولوحتها الجديدة تسجّل نفسها.
        } finally {
            same.recycle()
        }
        return true
    }
}

/** اللوحة نفسها فوق التطبيقات، في نافذة [Takeover] لا توجد إلا وهي ظاهرة. */
class VolumeOver(private val harf: Harf, private val windows: WindowManager, private val add: (LayoutParams, @Composable (View, LayoutParams) -> Unit) -> View?) {
    private val presses = Presses()
    private var window: View? = null

    /** [front] حزمة التطبيق الظاهر تحتها. */
    fun show(front: String, params: () -> LayoutParams) {
        presses.at = SystemClock.uptimeMillis()
        if (window != null) return
        val seen = harf.vm.viewModelScope.async { harf.behind(front, hazy = false) }
        window = add(params()) { view, _ -> Over(view, seen) }
    }

    fun remove() {
        window?.let(windows::removeViewImmediate)
        window = null
    }

    @Composable
    private fun Over(view: View, seen: Deferred<Backdrop?>) {
        var place by remember { mutableStateOf(Rect.Zero) }
        // ما حولها يصل لمسه إلى التطبيق، ومعه تختفي كلوحة النظام.
        LaunchedEffect(place) { view.rootSurfaceControl?.setTouchableRegion(Region(place.toAndroidRectF().toRect())) }
        LaunchedEffect(Unit) { view.setOnTouchListener { _, event -> if (event.action == MotionEvent.ACTION_OUTSIDE) presses.at = 0; false } }
        val backdrop = harf.settled(seen) ?: return
        // مدتها من ظهورها لا من الضغطة، فلا تفوت كلها على جوال مشغول.
        LaunchedEffect(Unit) { if (presses.at > 0) presses.at = SystemClock.uptimeMillis() }
        val glass = rememberGlassSource(backdrop, { Offset.Zero }, { 0f }) {}
        Box(Modifier.fillMaxSize().preferredFrameRate(FrameRateCategory.High)) {
            // لا تُرسم هنا، بل ينكسر جزؤها الذي تحت الزجاج.
            BackdropImage(backdrop, Modifier.graphicsLayer { alpha = 0f }.glassSource(glass), { Offset.Zero }) { 0f }
            VolumePanel(glass, Modifier.align(BiasAbsoluteAlignment(1f, -.4f)).onGloballyPositioned { place = it.boundsInWindow() }, presses, ::remove)
        }
    }
}

/** لوحة الصوت بجانب أزراره، وتختفي وحدها، ثم [onGone]. */
@Composable
fun VolumePanel(glass: GlassSource, modifier: Modifier, presses: Presses = VolumeKeys, onGone: () -> Unit = {}) {
    val pressed = presses.at
    var held by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(pressed, held) {
        val left = STAYS_MS - (SystemClock.uptimeMillis() - pressed)
        shown = pressed > 0 && (held || left > 0)
        if (held) return@LaunchedEffect
        delay(left)
        shown = false
        delay(WINDOW_LEAVE_MS)
        onGone()
    }
    AnimatedVisibility(
        shown, modifier,
        enter = slideInHorizontally(spring(dampingRatio = .7f, stiffness = 380f)) { it } + fadeIn(),
        exit = slideOutHorizontally(spring(stiffness = 700f)) { it } + fadeOut(),
    ) {
        val context = LocalContext.current
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
            VolumeLever(glass, rememberVolume(), Modifier.width(LEVER).height(200.dp), vertical = true) {
                held = it
                if (!it) presses.at = SystemClock.uptimeMillis()
            }
            HeadButton(glass, "أصوات الرنين والمنبه", R.drawable.ic_more, calm = .55f) {
                presses.at = 0
                // لوحة النظام تفتح مع الرنين دائمًا، أما مع صوت الوسائط فقد تفتح لوحتنا نفسها.
                context.audio.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
            }
        }
    }
}
