package app.harf.launcher

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.media.AudioManager
import android.os.Bundle
import android.os.PowerManager
import android.view.KeyEvent
import android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** زمن ابتسامة الوجه أو ارتفاع قوس القفل قبل أن تظهر الرئيسية. */
const val OPENING_MS = 260
/** كل كم يُسأل النظام: هل ما زال الجوال مقفلًا؟ فلا بث يخبر التطبيقات بذلك. */
private const val WATCH_MS = 700L

/**
 * تظهر فوق قفل النظام ولا تستبدله: السحب يطلب من النظام فتح القفل،
 * فيطلب البصمة أو الرمز بنفسه إن وُجد، ولا يرى حرف أيًّا منهما.
 */
class LockActivity : ComponentActivity() {
    private val app get() = application as Harf
    private val vm get() = app.vm
    private val dimmer get() = app.dimmer

    companion object {
        /** تضيء الشاشة بنفسها، خافتةً أو منيرة كما يقرر [Dimmer]. */
        const val WAKE = "wake"
    }

    private var phase by mutableStateOf(LockPhase.Locked)
    private var kind by mutableStateOf(LockKind.Code)
    private var guard by mutableStateOf(Guard.Locked)
    private var privacy by mutableStateOf(Privacy.Private)
    private var stirred = false
    private val userPresent = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when {
                // الفتح من هنا، فحركة الأيقونة تكتمل أولًا.
                phase == LockPhase.Asking || phase == LockPhase.Open -> Unit
                dimmer.state == Dimmer.State.Bright -> opened()
                // فتحه الوجه وأنت تطفئه: تبقى خافتة حتى تنطفئ ويُقفل، ولا يظهر ما كنت فيه.
                else -> watch()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // قفل النظام تحتها هو الحارس في وضع الأمان.
        if (app.safe) return finish()
        Frames.watch(this) { Move.Lock }
        setTurnScreenOn(intent.getBooleanExtra(WAKE, false))
        if (vm.apps == null) vm.load()
        registerReceiver(userPresent, IntentFilter(Intent.ACTION_USER_PRESENT))
        // بلا شريط تنقل، وإلا التقط النظام السحب من أسفل الشاشة قبل أن يصل إلى هنا.
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.navigationBars())
        setContent {
            val backdrop = vm.backdrop ?: return@setContent
            LaunchedEffect(dimmer.state, dimmer.saving, vm.staysDim, phase, guard) { light() }
            LaunchedEffect(backdrop.light) { enableEdgeToEdge(backdrop.light) }
            BackHandler {}
            HarfTheme(backdrop.light, vm.solidGlass) { LockScreen(vm, backdrop, privacy, kind, guard, phase, dimmer, ::unlock) }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    watch()
                    delay(WATCH_MS)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (vm.widgets.lock != null) vm.widgets.start(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        setTurnScreenOn(intent.getBooleanExtra(WAKE, false))
        light()
    }

    override fun onResume() {
        super.onResume()
        app.lockUp = true
        app.checkScreen()
        vm.checkNotesAccess()
        hideStatusBar()
        if (phase != LockPhase.Open) phase = LockPhase.Locked
        kind = enrolledLockKind()
        watch()
        light()
        // فُتح القفل بالبصمة والشاشة مطفأة. أما إن أضاءها حرف فتبقى، ولو كان الجوال بلا قفل.
        if (!intent.getBooleanExtra(WAKE, false) && getSystemService(PowerManager::class.java).isInteractive && !keyguard.isKeyguardLocked && !app.isLocking) leave()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent) = brightens(event) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent) = brightens(event) || super.onKeyUp(keyCode, event)

    /** زر الصوت ينوّر الخافتة. ولا يغيّر الصوت حينها إلا إن كان شيء يُسمع. */
    private fun brightens(event: KeyEvent): Boolean {
        val volume = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (!volume || dimmer.state == Dimmer.State.Bright && !stirred) return false
        // الرفع والتكرار يتبعان الضغطة التي نوّرتها.
        stirred = event.action == KeyEvent.ACTION_DOWN
        if (stirred && event.repeatCount == 0) { dimmer.used(); dimmer.stir() }
        return !getSystemService(AudioManager::class.java).isMusicActive
    }

    /** أول إشارة إلى زر الإطفاء، قبل أن تسودّ الشاشة، فتنوّر الخافتة بلا سواد طويل بينهما. */
    override fun onPause() {
        super.onPause()
        app.powerButton.onLock = false
        app.checkScreen()
    }

    override fun onStop() {
        super.onStop()
        vm.widgets.stop(this)
        // أُطفئت وصفحة الرمز مفتوحة: تعود شاشة القفل كما كانت.
        if (!getSystemService(PowerManager::class.java).isInteractive) return run { phase = LockPhase.Locked }
        app.lockUp = false
        // غادرتها إلى الرئيسية والجوال مفتوح، فلا تبقى خلفها.
        if (phase == LockPhase.Locked && !keyguard.isKeyguardLocked) finish()
    }

    override fun onDestroy() {
        if (app.safe) return super.onDestroy()
        unregisterReceiver(userPresent)
        dimmer.state = Dimmer.State.Bright
        dimmer.open = false
        app.lockUp = false
        super.onDestroy()
    }

    /** الأيقونة تقول ما يقوله النظام: قد يفتحه الوجه، أو يقفله ابتعادك عن ساعة موثوقة، وهذه الشاشة ظاهرة. */
    private fun watch() {
        Takeover.checkLock()
        if (phase == LockPhase.Asking || phase == LockPhase.Open) return
        privacy = currentPrivacy()
        if (dimmer.state != Dimmer.State.Bright && isRinging) dimmer.stir()
        guard = when {
            !keyguard.isDeviceSecure -> Guard.None
            isGuarded() -> Guard.Locked.also { app.sawLock = true }
            app.isLocking -> Guard.Locked
            app.sawLock -> Guard.Open
            else -> Guard.Kept
        }
        dimmer.open = guard == Guard.Open || guard == Guard.Kept
        // مقفل فعلًا، لا في طريقه إلى القفل: وإلا أبطل حرف الزر قبل أن يقفل به النظام.
        app.powerButton.onLock = isGuarded() && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
    }

    /** النظام يتدرج في الإضاءة بنفسه، ويرفع القيمة إلى أقل سطوع تسمح به الشاشة. */
    private fun light() {
        val state = dimmer.state
        window.attributes = window.attributes.apply { screenBrightness = if (state == Dimmer.State.Bright) BRIGHTNESS_OVERRIDE_NONE else .001f }
        // صفحة الرمز والجوال المفتوح لا يُبقيان الشاشة مضيئة، فتنطفئ بمهلة النظام ويُقفل.
        if (vm.staysDim && !dimmer.saving && phase == LockPhase.Locked && !dimmer.open && state != Dimmer.State.Rest) window.addFlags(FLAG_KEEP_SCREEN_ON) else window.clearFlags(FLAG_KEEP_SCREEN_ON)
    }

    private fun unlock(then: () -> Unit) {
        phase = LockPhase.Asking
        app.powerButton.onLock = false
        Takeover.checkLock()
        keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = opened(then)

            override fun onDismissCancelled() {
                if (phase != LockPhase.Asking) return
                phase = LockPhase.Refused
                lifecycleScope.launch {
                    delay(500)
                    if (phase == LockPhase.Refused) phase = LockPhase.Locked
                }
            }

            // لا قفل ليُفتح.
            override fun onDismissError() = if (keyguard.isKeyguardLocked) onDismissCancelled() else onDismissSucceeded()
        })
    }

    /** حركة الفتح نفسها، بالسحب كان أو بالبصمة أو بالوجه. */
    private fun opened(then: () -> Unit = {}) {
        phase = LockPhase.Open
        lifecycleScope.launch {
            delay(OPENING_MS.toLong())
            // أُطفئت الشاشة أثناء الحركة: تبقى شاشة القفل.
            if (phase != LockPhase.Open) return@launch
            then()
            leave()
        }
    }

    /** بلا حركة من النظام: الرئيسية تكمل الحركة من حيث وصل السحب. */
    private fun leave() {
        stillWindow()
        finish()
    }
}

fun ComponentActivity.enableEdgeToEdge(light: Boolean) {
    val bars =
        if (light) SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        else SystemBarStyle.dark(Color.TRANSPARENT)
    enableEdgeToEdge(bars, bars)
}
