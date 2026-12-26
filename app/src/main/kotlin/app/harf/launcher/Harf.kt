package app.harf.launcher

import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** أطول تأجيل للقفل يُنتظر بعد انطفاء الشاشة. */
private const val LOCK_WAIT_MS = 15_000L
/** القفل الفوري يصل خلال أجزاء من الثانية، فيُسأل عنه في أولها بلا فاصل يُلحظ. */
private const val QUICK_MS = 1_500L
private const val PRESS_MS = 2_000L

/** تملك الحالة لأن شاشتين تتقاسمانها: الرئيسية وشاشة القفل. */
class Harf : Application(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    val vm by lazy {
        ViewModelProvider(this, ViewModelProvider.AndroidViewModelFactory(this))[LauncherViewModel::class.java]
    }

    /** وضع الأمان: لا يُشغَّل من حرف إلا شاشته البسيطة. */
    var safe = false
        private set
    val dimmer by lazy { Dimmer(this) }
    val powerButton by lazy { PowerButton(this) }
    val status by lazy { PhoneStatus(this) }
    val charge by lazy { Charge(this) }
    val fourthFirst by lazy { FourthFirst(this) }
    val widgets by lazy { Widgets(this) }
    /** لوحة [ShadeActivity]: يحرّكها الإصبع من شريط [Takeover] قبل أن تظهر الشاشة نفسها. */
    val shade by lazy { PanelState(CoroutineScope(AndroidUiDispatcher.Main), PANEL_TRAVEL.value * resources.displayMetrics.density) }
    /** ما خلف اللوحة أو البطاقة القادمة. يُطلب مع أول لمسة، فيكون جاهزًا حين تظهر. */
    var behind: Deferred<Backdrop?>? = null
        private set
    fun look(app: String, hazy: Boolean = false) { behind = vm.viewModelScope.async { behind(app, hazy) } }
    fun forget() { behind = null }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val scope = MainScope()
    private var relighting: Job? = null
    private var asleep = false
    val isAwake get() = !asleep && power.isInteractive
    /** شاشة القفل قائمة أو في طريقها. */
    var lockUp = false
    /** هل أقفل النظام الجوال فعلًا منذ آخر انطفاء؟ */
    var sawLock = false
    /** ضغطة زر التشغيل التي وصلت إلى حرف: متى، وإلى ماذا أرادت الشاشة. والقفل بعدها يأخذ لحظة. */
    private var pressedAt = -PRESS_MS
    private var pressedFor = Dimmer.Next.Dim
    val isLocking get() = SystemClock.uptimeMillis() - pressedAt < PRESS_MS

    private val broadcasts = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) return dimmer.checkSaving().also { powerButton.refresh() }
            if (intent.action == Intent.ACTION_SHUTDOWN) return powerButton.reset()
            charge.watch(intent.action == Intent.ACTION_SCREEN_ON)
            if (intent.action == Intent.ACTION_SCREEN_OFF) scope.launch { Shell.storeIdleApps(context, vm.apps.orEmpty(), vm.options.kept) }
            // انطفأت وأُضيئت بسرعة فلم يُلحظ انطفاؤها: لا يبقى قفل النظام هو الظاهر.
            if (intent.action == Intent.ACTION_SCREEN_OFF && power.isInteractive && !lockUp && keyguard.isKeyguardLocked && standsIn()) startLock(wake = false)
            checkScreen()
        }
    }

    private val screen = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(id: Int) = checkScreen()
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit
    }

    /** البث ينتظر دوره بين التطبيقات، وحالة الشاشة وشاشة القفل نفسها تعرفان الانطفاء قبله. */
    fun checkScreen() {
        val off = !power.isInteractive
        if (off && !asleep && standsIn()) screenWentOff()
        asleep = off
    }

    /** شاشة المكالمة أو الرنين أو المنبّه تبقى هي الظاهرة. */
    private fun standsIn(): Boolean {
        if (!vm.lockScreen || !getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)) return false
        return audio.mode == AudioManager.MODE_NORMAL && !isRinging
    }

    /** تُجهَّز شاشة القفل لحظة انطفاء الشاشة، فتكون أول ما يظهر حين تضيء. */
    private fun screenWentOff() {
        // أطفأها النظام رغم أن الضغطة وصلت إلى حرف: تضيء على ما أرادته الضغطة.
        val next = if (!vm.staysDim) Dimmer.Next.Off else if (isLocking) pressedFor else dimmer.afterScreenOff()
        // إن لم تكن شاشة القفل قائمة تُجهَّز قبل الإيقاظ، ولو أقفل النظام قبلها، وإلا أضاء قفل سامسونج أولًا.
        if (next == Dimmer.Next.Off || !lockUp) startLock(wake = false)
        relighting?.cancel()
        relighting = scope.launch { relight(next) }
    }

    /** من [PowerButton]: يقفل النظام الجوال والشاشة مضيئة، وتغطيه شاشة قفل حرف خافتة. */
    fun powerPressed() {
        if (!isAwake) return
        if (!standsIn()) {
            // في مكالمة أو مع منبّه: ينام الجوال كالعادة. أما الرنين فتُسكته الضغطة.
            powerButton.refresh()
            if (getSystemService(AudioManager::class.java).mode != AudioManager.MODE_RINGTONE) scope.launch { powerButton.sleep() }
            return
        }
        if (powerButton.onLock) pressedFor = dimmer.press()
        else {
            pressedFor = Dimmer.Next.Dim
            sawLock = false
            dimmer.start(Dimmer.Next.Dim)
            // بلا إيقاظ: إن أطفأها النظام بدل أن يقفل فقط، ألغى الإيقاظ قفله المؤجل. ويضيئها [relight] بعد القفل.
            startLock(wake = false)
            scope.launch { Shell.storeIdleApps(this@Harf, vm.apps.orEmpty(), vm.options.kept) }
            scope.launch { powerButton.confirmLock() }
        }
        pressedAt = SystemClock.uptimeMillis()
    }

    private fun startLock(wake: Boolean) {
        lockUp = true
        startActivity(
            Intent(this, LockActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra(LockActivity.WAKE, wake)
        )
    }

    private suspend fun relight(next: Dimmer.Next) {
        val hold = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "harf:dim")
        hold.acquire(LOCK_WAIT_MS + 1_000)
        try {
            // لا تضيء قبل أن يقفل النظام، وإلا ألغى الإيقاظ قفله المؤجل وبقي الجوال مفتوحًا.
            sawLock = false
            val start = SystemClock.uptimeMillis()
            withTimeoutOrNull(LOCK_WAIT_MS) {
                while (!isGuarded() && !power.isInteractive) delay(if (SystemClock.uptimeMillis() - start < QUICK_MS) 16 else 200)
            } ?: return
            sawLock = isGuarded()
            if (next == Dimmer.Next.Off || !sawLock || power.isInteractive) return
            dimmer.start(next)
            startLock(wake = true)
        } finally {
            hold.release()
        }
    }

    override fun onCreate() {
        super.onCreate()
        // قبل كل ما قد يكون سبب العطل.
        safe = startsSafe()
        if (safe) return standDown()
        alwaysMove()
        powerButton.reset()
        Shell.start(this, powerButton)
        registerReceiver(broadcasts, IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(Intent.ACTION_SHUTDOWN)
        })
        getSystemService(DisplayManager::class.java).registerDisplayListener(screen, null)
        charge.watch(power.isInteractive)
        scope.launch { fourthFirst.run() }
    }
}

/**
 * الجوال محمي الآن: مقفل فعلًا، أو بلا رمز أصلًا فلا شيء يُنتظر.
 * [KeyguardManager.isKeyguardLocked] وحده يعني أن صفحة القفل ظاهرة، وقد تفتحها سحبة بلا رمز.
 */
fun Context.isGuarded() = !keyguard.isDeviceSecure || keyguard.isKeyguardLocked && keyguard.isDeviceLocked

/** بلا حركة من النظام عند فتح الشاشة وإغلاقها: الحركة كلها لحرف. */
fun Activity.stillWindow() {
    overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, 0, 0)
    overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
}

/** مكالمة واردة أو منبّه يرن الآن. */
val Context.isRinging get() =
    audio.mode == AudioManager.MODE_RINGTONE || audio.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_ALARM }

val Context.keyguard: KeyguardManager get() = getSystemService(KeyguardManager::class.java)

fun Context.tryStart(intent: Intent, failure: String) = try {
    startActivity(intent)
} catch (_: ActivityNotFoundException) {
    toast(failure)
}
