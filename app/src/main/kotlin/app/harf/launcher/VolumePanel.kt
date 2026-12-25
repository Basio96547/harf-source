package app.harf.launcher

import android.app.Activity
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private const val STAYS_MS = 2_000L

/**
 * أزرار الصوت داخل شاشات حرف وحدها، حيث تصل إليها من النظام مباشرة.
 * فوق التطبيقات تبقى لوحة النظام: أخذ الأزرار هناك يمرّر كل لمسة في الجوال عبر خدمة النظام،
 * ويحرم الكاميرا من زر التصوير والكتب من تقليب الصفحات.
 */
object VolumeKeys {
    /** بساعة [SystemClock.uptimeMillis]، و0 قبل أول ضغطة. */
    var pressed by mutableLongStateOf(0L)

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
        pressed = SystemClock.uptimeMillis()
        return true
    }
}

/** لوحة الصوت بجانب أزراره، وتختفي وحدها. */
@Composable
fun VolumePanel(glass: GlassSource, modifier: Modifier) {
    val pressed = VolumeKeys.pressed
    var held by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(pressed, held) {
        val left = STAYS_MS - (SystemClock.uptimeMillis() - pressed)
        shown = pressed > 0 && (held || left > 0)
        if (held || left <= 0) return@LaunchedEffect
        delay(left)
        shown = false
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
                if (!it) VolumeKeys.pressed = SystemClock.uptimeMillis()
            }
            HeadButton(glass, "أصوات الرنين والمنبه", R.drawable.ic_more, calm = .55f) {
                VolumeKeys.pressed = 0
                context.audio.adjustVolume(AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
            }
        }
    }
}
