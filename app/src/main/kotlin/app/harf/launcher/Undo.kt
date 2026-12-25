package app.harf.launcher

import android.media.AudioManager
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

/** بعد تشغيل الجوال يبدأ Shizuku وحده متى اتصل الواي فاي، فلا يُقال إنه توقف قبل هذه المدة. */
private const val BOOT_MS = 90_000L
/** وبعد بدء حرف أو انقطاعه تصل قناته خلال لحظات. */
private const val SETTLE_MS = 5_000L
private const val LOOK_MS = 1_000L
private const val STOP_MS = 3_000L

fun noticeWait(sinceBoot: Long) = maxOf(SETTLE_MS, BOOT_MS - sinceBoot)

/** [armed]: كان حرف يحل محل الواجهة ولم يُضغط التنبيه بعد. و[busy]: قفل أو مكالمة أو شيء يرن. */
fun stopNotice(armed: Boolean, takesOver: Boolean, blocks: Boolean, link: Link, busy: Boolean) =
    armed && takesOver && blocks && link == Link.Stopped && !busy

/** هل يظهر على الرئيسية أن Shizuku توقف فعادت واجهة الجوال؟ */
@Composable
fun rememberStopNotice(vm: LauncherViewModel): Boolean {
    val context = LocalView.current.context
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var show by remember { mutableStateOf(false) }
    val may = Shell.armed && Shell.stopsShade && !Shell.ready
    LaunchedEffect(may) {
        show = false
        if (!may) return@LaunchedEffect
        delay(noticeWait(SystemClock.elapsedRealtime()))
        // المكالمة والرنين لا يخبران Compose، فيُسأل عنهما ما دام التنبيه واردًا.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val link = Shell.link(context)
                // أوقفتَ حرف، أو حذفتَ Shizuku، أو يعمل بلا إذن: لا شيء يُنتظر حتى ترجع إلى الرئيسية.
                if (!vm.takesOver || link != Link.Stopped) { show = false; break }
                val busy = context.keyguard.isKeyguardLocked || context.audio.mode != AudioManager.MODE_NORMAL ||
                    context.isRinging || Notes.ringing.isNotEmpty() || Shizuku.pingBinder()
                show = stopNotice(Shell.armed, vm.takesOver, Shell.stopsShade, link, busy)
                delay(LOOK_MS)
            }
        }
    }
    return show && may
}

/** حال ما كتبه حرف بعد محاولة إعادته، كما قُرئ من الجوال. */
enum class Restored { Untouched, Back, Still, Unknown }

/** ما لم يعد، ولماذا. فارغة: عاد كل شيء. و[blocked] ما يقوله النظام أنه ممنوع، وnull إن لم يُقرأ. */
fun notRestored(takeover: Boolean, shizuku: Boolean, blocked: Int?, popups: Restored, power: Restored, generations: Boolean = true) = buildList {
    if (takeover) add("خدمة حرف ما زالت مشغّلة: أوقفها من إعدادات إمكانية الوصول")
    // بلا Shizuku لا منع أصلًا: يزول مع عمليته.
    if (shizuku && blocked == null) add("تعذّر التأكد من رفع منع الواجهة")
    if (blocked != null && blocked and (SYSTEM_SHADE or SYSTEM_GESTURES or SYSTEM_MARKS) != 0) add("النظام ما زال يمنع شيئًا من واجهته: أعد تشغيل الجوال")
    if (popups == Restored.Still) add("الإشعارات المنبثقة ما زالت متوقفة: لا إذن لتغييرها، فشغّل Shizuku ثم أعد المحاولة")
    if (power == Restored.Still) add("زر التشغيل لم يعد كما كان: شغّل Shizuku ثم أعد المحاولة")
    if (!generations) add("نوع الشبكة ينقصه 3G: شغّل Shizuku ثم أعد المحاولة، أو اختره من إعدادات الشبكة")
    if (power == Restored.Unknown) add("كُتبت قيمة زر التشغيل السابقة، ولا تُقرأ للتأكد إلا مع Shizuku")
}

/** «أرجع كل شيء كما كان»، قبل حذف حرف. يوقف ما يعيد الكتابة أولًا، ثم يعيد القيم ويقرأها. */
suspend fun Harf.giveBack(): List<String> {
    if (!mayWriteSettings && Shell.ready) Shell.allowSettings(this)
    val mine = getSharedPreferences("shell", 0)
    val tookPopups = mine.getBoolean("popups", false)
    vm.takesOver = false
    Shell.releaseShade(this)
    if (Takeover.on || takeoverListed) if (mayWriteSettings) toggleTakeover(off = true) else Takeover.stop()
    withTimeoutOrNull(STOP_MS) { while (Takeover.on) delay(50) }
    Takeover.notesChanged()
    val shizuku = Shell.ready
    if (shizuku) Shell.block(0).await()
    val blocked = if (shizuku) Shell.blocked() else null
    if (tookPopups && mayWriteSettings) Settings.Global.putInt(contentResolver, SYSTEM_POPUPS, 1)
    val popups = if (!tookPopups) Restored.Untouched else if (systemPopups) Restored.Back else Restored.Still
    if (popups == Restored.Back) {
        mine.edit { putBoolean("popups", false) }
        Shell.keepPopups(false).await()
    }
    val power = powerButton.restore()
    vm.options.fourthFirst = false
    vm.hideSetup()
    vm.checkNotesAccess()
    return notRestored(Takeover.on || takeoverListed, shizuku, blocked, popups, power, fourthFirst.settle())
}
