package app.harf.launcher

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.database.ContentObserver
import android.graphics.PixelFormat
import android.graphics.Region
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets.Type
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.areStatusBarsVisible
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toAndroidRectF
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.graphics.toRect
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.viewModelScope
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlin.math.abs
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** شاشة «آخر التطبيقات» كما يسمّيها النظام نفسه، أيًا كان الجوال. */
@get:SuppressLint("DiscouragedApi")
private val recentsScreen by lazy {
    val system = Resources.getSystem()
    val id = system.getIdentifier("config_recentsComponentName", "string", "android")
    if (id == 0) null else ComponentName.unflattenFromString(system.getString(id))
}
/** إن لم يسمّها النظام: مشغّل سامسونج، ومشغّل أندرويد الأصلي. */
private val RECENTS = setOf("com.sec.android.app.launcher", "com.android.launcher3")

private fun isRecents(app: String, name: String) =
    recentsScreen?.let { app == it.packageName && name == it.className } == true || app in RECENTS && "Recents" in name
private const val SYSTEM_UI = "com.android.systemui"

/** لا تأخذ لوحة المفاتيح من التطبيق، وتمتد فوق شريط الحالة وفتحة الكاميرا. */
private const val FLOATING = LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS

/**
 * مع التنقل بالإيماءات يخبر النظام بشاشة «آخر التطبيقات» من أول كل سحب من الأسفل، ولو كان سحبًا إلى الرئيسية.
 * السحب العادي ينتهي قبل هذه المدة فتظهر الرئيسية وتلغي الانتظار، ومن أوقف إصبعه تجاوزها. الأقصر يقطع سحبًا بطيئًا إلى الرئيسية.
 */
private const val HOLD_MS = 800L

/** تتسع للجزيرة مفتوحة. */
private const val POPUPS_DP = 420
/** كل كم يُنظر إلى التطبيق تحت بطاقة ظاهرة. */
private const val REFRESH_MS = 1_000L
/** تكتمل حركة الاختفاء قبل إزالة النافذة. */
const val WINDOW_LEAVE_MS = 700L
/** بعد لمسة أو شاشة جديدة يكون التطبيق قد أخفى شريط الحالة، والفيديو يخفيه بعد ثوانٍ. */
private val BAR_MS = longArrayOf(500, 4_000)
/** ما يأخذه شريطنا من أعلى شاشة كاملة، فلا يغطي أزرارها. */
private const val SLIVER_DP = 8
/** بين السحبة التي تنبّه والتي تفتح، في شاشة كاملة. */
private const val AGAIN_MS = 3_000L
/** ارتفاع حافتنا السفلية وعرضها من عرض الشاشة. */
private val EDGE_DP = 16..24
private const val EDGE_WIDTH = .72f
private const val TRAIL_MS = 6_000L
private val RINGS = setOf(AudioAttributes.USAGE_ALARM, AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
private const val VOLUME_TRIES = 3
/** أطول بقاء للستارة إن لم تظهر شاشتنا. */
private const val COVER_MS = 1_500L

/**
 * [takeoverName]: خدمة تشغّلها أنت من إعدادات إمكانية الوصول، فيحل حرف محل «آخر التطبيقات»
 * واللوحة النازلة والإشعار المنبثق، وتبقى الجزيرة فوق التطبيقات.
 * النظام يخبرها باسم الشاشة التي ظهرت فقط، ولا تقرأ ما فيها.
 */
class Takeover : AccessibilityService() {
    companion object {
        var on by mutableStateOf(false)
            private set
        private var running: Takeover? = null
        /** حزمة التطبيق الظاهر، وفارغة إن لم يُعرف. */
        val front get() = running?.front.orEmpty()

        /** زر من أزرار النظام، كالقفل ولقطة الشاشة. false إن كانت الخدمة متوقفة أو رفضه الجوال. */
        fun press(button: Int) = running?.performGlobalAction(button) == true
        fun lockPhone() = press(GLOBAL_ACTION_LOCK_SCREEN)

        /** تغيّر [Notes.heard] أو [Notes.ringing]، أو مُنح إذن الإعدادات. */
        fun notesChanged() { running?.run { takePopups(); guard() } }

        /** القفل قد يكتمل بعد آخر حدث يصل إلى الخدمة، وشاشة قفلنا تعرفه. */
        fun checkLock() { running?.checkLock() }

        /** توقف الخدمة نفسها، ولا يحتاج إذنًا. */
        fun stop() { running?.disableSelf() }

        /** تُعاد لوحة النظام حتى أول لمسة على شريطنا بعدها. */
        fun lendShade() { running?.run { lent = true; guard() } }
        // لـ[readFacts].
        /** ما طُلب من النظام منعه الآن، بقيم [Shell.block]. */
        val asked get() = running?.asked ?: 0
        /** كم لمسة متتالية أخذها النظام من حافتنا السفلية. */
        val lost get() = running?.losses ?: 0
        val seesLight get() = running?.overLight != null

        /** لوحة النظام ممنوعة أو نوافذه المنبثقة، فلا تنبثق منه مكالمة ولا منبه. */
        fun hidesSystem(context: Context) = running != null && Shell.ready && Shell.stopsShade || !context.systemPopups
    }

    private val harf get() = application as Harf
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private val owner = WindowOwner()

    /** حزمة التطبيق الظاهر. */
    private var front by mutableStateOf("")
    private var locked by mutableStateOf(false)
    /** مكالمة جارية: زر العودة إليها في شريط الحالة، تحت شريطنا. */
    private var inCall by mutableStateOf(false)
    private var strip: View? = null
    private var popups by mutableStateOf<View?>(null)
    // هنا لا داخل Strip: نافذة الإشعار والجزيرة تبقى إن أُعيد بناء الشريط مع دوران الشاشة.
    private var island by mutableStateOf(false)
    /** كم اتسعت الجزيرة، وهي في نافذة والشريط العلوي في أخرى. */
    private val islandOpen = Animatable(0f)
    private var card by mutableStateOf(false)
    /** وقت آخر وصول قُبل لبطاقة. */
    private var passed by mutableLongStateOf(0L)
    /** التطبيق تحت البطاقة كما هو الآن. */
    private var under by mutableStateOf<Backdrop?>(null)
    private var cover: View? = null
    /** حافتنا السفلية، ولا توجد إلا والنظام ممنوع من إيماءاته. */
    private var bottom: SwipeEdge? = null
    private var stage: SwipeStage? = null
    /** أخذ النظام لمسة من حافتنا مرتين متتاليتين: هذا الجوال لا يقبل المنع، فتبقى إيماءاته. */
    private var losses = 0
    private var asked = 0
    /** آخر التطبيقات بترتيبها حين بدأ التنقل بينها، والظاهر منها الآن. */
    private var trail = emptyList<AppEntry>()
    private var trailAt = 0
    private var trailTime = 0L
    private val edge by lazy { EdgePanel(harf, windows, ::addWindow) }
    private val bubbles by lazy { Bubbles(harf, windows, ::addWindow) }
    private val volume by lazy { VolumeOver(harf, windows, ::addWindow) }
    private val volumeRelay = VolumeRelay { main.post(::showVolume) }
    private val main = Handler(Looper.getMainLooper())
    private val replace = Runnable(::replaceRecents)
    private val lift = Runnable(::uncover)
    private val lookAtBar = Runnable { strip?.requestApplyInsets() }
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val calls = AudioManager.OnModeChangedListener { inCall = it != AudioManager.MODE_NORMAL; guard() }
    /** مكالمة أو منبه يرن. */
    private var ringing = false
    private var lent = false
    /** شريط النظام العلوي فارغ، فيُرسم [StatusLine] مكانه. */
    private var shadeIsOurs = false
    private var barIsOurs by mutableStateOf(false)
    /** هل ما تحت الشريط فاتح؟ null قبل أن يُعرف، أو في جوال لا يقيسه، فيبقى له شريطه. */
    private var overLight by mutableStateOf<Boolean?>(null)
    private val sounds = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(playing: List<AudioPlaybackConfiguration>) {
            val was = ringing
            ringing = playing.any { it.audioAttributes.usage in RINGS }
            if (ringing != was) guard()
        }
    }

    /** قد يتغير الإعداد من خارج حرف، أو تعيده خدمة Shizuku القديمة متأخرة بعد تحديث حرف. */
    private val settings = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) { takePopups(); guard() }
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = checkLock()
    }

    override fun onServiceConnected() {
        // تبقى متصلة بلا شيء: لا شريط ولا منع ولا حواف.
        if (harf.safe) return
        on = true
        running = this
        harf.vm.takesOver = true
        harf.vm.checkNotesAccess()
        if (harf.vm.apps == null) harf.vm.load()
        checkLock()
        audio.addOnModeChangedListener(mainExecutor, calls)
        inCall = audio.mode != AudioManager.MODE_NORMAL
        audio.registerAudioPlaybackCallback(sounds, main)
        sounds.onPlaybackConfigChanged(audio.activePlaybackConfigurations)
        registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT) })
        addStrip()
        takePopups()
        for (uri in listOf(Settings.Secure.getUriFor("navigation_mode"), Settings.Global.getUriFor(SYSTEM_POPUPS))) contentResolver.registerContentObserver(uri, false, settings)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        // أوقفتَها أنت في وضع الأمان، فلا تعود بعده ([restoreTakeover]). ولا يُلمس [LauncherViewModel] فيه.
        if (harf.safe) getSharedPreferences("launcher", MODE_PRIVATE).edit { putBoolean("takesOver", false) }
        // أُوقفت قبل أن يكتمل اتصالها.
        if (!on) return super.onUnbind(intent)
        on = false
        running = null
        // أوقفتَها أنت: الإيقاف القسري ينهي حرف قبل أن يصل إلى هنا.
        harf.vm.takesOver = false
        harf.vm.checkNotesAccess()
        edge.remove()
        bubbles.remove()
        volume.remove()
        Shell.giveVolume()
        main.removeCallbacksAndMessages(null)
        unregisterReceiver(screen)
        contentResolver.unregisterContentObserver(settings)
        audio.removeOnModeChangedListener(calls)
        audio.unregisterAudioPlaybackCallback(sounds)
        for (view in listOfNotNull(strip, popups, cover, bottom, stage)) windows.removeViewImmediate(view)
        strip = null
        bottom = null
        stage = null
        popups = null
        cover = null
        Shell.block(0)
        Shell.watchLight(0, 0, null)
        takePopups()
        return super.onUnbind(intent)
    }

    override fun onInterrupt() = Unit

    /**
     * بطاقتنا وحدها، فلا يظهر كل إشعار مرتين. وما أوقفته أنت قبل حرف يبقى متوقفًا بعده.
     * هذا إعداد يبقى بعد حرف، فلا يُغيَّر إلا و[NotesService] تعرض المكالمة بدله، وShizuku يعيده إن اختفى حرف.
     */
    private fun takePopups() {
        val ours = running === this && Shell.ready && Notes.heard
        val mine = getSharedPreferences("shell", MODE_PRIVATE)
        val had = mine.getBoolean("popups", false)
        if (ours && had) Shell.keepPopups(true)
        if (!mayWriteSettings || if (ours) !systemPopups else !had) return
        Shell.keepPopups(ours)
        Settings.Global.putInt(contentResolver, SYSTEM_POPUPS, if (ours) 0 else 1)
        mine.edit { putBoolean("popups", ours) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val old = strip ?: return
        // ارتفاع شريط الحالة يتغير مع دوران الشاشة ودقتها. أما الوضع الداكن واللغة فلا يغيران مكان شيء، ويكفيهما أن يُعاد الرسم.
        if (screenNow() == placed) return
        hidePopups()
        edge.remove()
        bubbles.remove()
        volume.remove()
        windows.removeViewImmediate(old)
        addStrip()
        dropBottom()
        guard()
    }

    /**
     * يمنع لوحة النظام وشاشة آخر تطبيقاته ويعيدهما حسب ما يجري، ويُنادى مع كل تغيّر.
     * اللوحة تعود ما دام شيء يرن أو مكالمة جارية، فبطاقاتها منها، وما دام الجوال مقفلًا، فصفحة الرمز منها.
     * ولا تُمنع اللوحة ولا المنبثقات إلا و[NotesService] تعمل، فهي التي تفتح شاشة المكالمة والمنبه بدلها.
     * والأزرار الثلاثة لا تُمنع، لأن منعها يخفيها.
     */
    private fun guard(): Deferred<Boolean> {
        // حدث كان في الطريق حين أُوقفت.
        if (running !== this) return Shell.block(0)
        val stops = Shell.stopsShade && Shell.ready
        if (stops) Shell.arm(this, true)
        val shade = stops && Notes.heard && !locked && !ringing && !inCall && !lent && Notes.ringing.isEmpty()
        shadeIsOurs = shade
        barIsOurs = shade && overLight != null && harf.vm.options.barOverApps
        // تطبيق مثبّت على الشاشة لا يُخرج منه إلا بإيماءة النظام.
        val pinned = getSystemService(ActivityManager::class.java).lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
        val gestures = stops && swipes && !locked && !pinned && losses < 2
        asked = (if (shade) SYSTEM_SHADE else 0) or (if (barIsOurs) SYSTEM_MARKS else 0) or (if (gestures) SYSTEM_GESTURES else 0)
        val blocked = Shell.block(asked)
        if (!gestures) dropBottom()
        // لا تُغطى حافة النظام قبل أن يتركها.
        else if (bottom == null) harf.vm.viewModelScope.launch { if (blocked.await() && bottom == null && running === this@Takeover && !locked) addBottom() }
        return blocked
    }

    /** بعد تغيّر حجم الشاشة يُنادى من جديد. */
    private suspend fun watchLight() {
        val bar = windows.maximumWindowMetrics
        val measured = Shell.watchLight(bar.bounds.width(), bar.windowInsets.getInsetsIgnoringVisibility(Type.statusBars()).top) { level ->
            // ما بين الحدين يُبقي اللون كما هو، فلا يتقلب فوق صورة متوسطة.
            main.post { overLight = if (level > .55f) true else if (level < .45f) false else overLight ?: (level > .5f) }
        }.await()
        if (!measured) overLight = null
    }

    private fun checkLock() {
        val was = locked
        locked = !getSystemService(PowerManager::class.java).isInteractive || keyguard.isKeyguardLocked
        if (locked != was) guard()
        // هذه النافذة أعلى من شاشة القفل، فلا يبقى فيها نص رسالة.
        if (locked) { hidePopups(); edge.remove(); bubbles.remove() }
    }

    private fun hidePopups() {
        popups?.let(windows::removeViewImmediate)
        popups = null
        card = false
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (running !== this) return
        checkLock()
        val app = event.packageName?.toString() ?: return
        val name = event.className?.toString().orEmpty()
        // لوحة المفاتيح ونوافذ النظام تظهر فوق التطبيق ولا تحل محله.
        val recents = isRecents(app, name)
        if (!recents && (app == SYSTEM_UI || name.startsWith("android."))) return
        front = app
        stage?.reveal()
        lookSoon()
        main.removeCallbacks(replace)
        if (app == packageName) uncover()
        else if (recents) main.postDelayed(replace, if (swipes) HOLD_MS else 0)
    }

    // ---- آخر التطبيقات

    private val swipes get() = Settings.Secure.getInt(contentResolver, "navigation_mode", 2) != 0

    /** ستارة من خلفيتنا تغطي شاشة النظام فورًا، ريثما تُرسم شاشتنا تحتها. */
    private fun replaceRecents() {
        val backdrop = harf.vm.backdrop ?: return
        if (swipes && !recentsStay()) return
        if (cover == null) cover = ImageView(this).apply {
            setImageBitmap(backdrop.image.asAndroidBitmap())
            scaleType = ImageView.ScaleType.CENTER_CROP
            scaleX = BACKDROP_SCALE
            scaleY = BACKDROP_SCALE
        }.takeIf { place(it, floating("harf cover", LayoutParams.MATCH_PARENT, LayoutParams.FLAG_NOT_TOUCHABLE)) }?.apply {
            alpha = 0f
            animate().alpha(1f).setDuration(120)
        }
        main.removeCallbacks(lift)
        main.postDelayed(lift, COVER_MS)
        startActivity(Intent(this, SwitcherActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
    }

    /** سحبة تُركت قبل أن تكتمل تعيد التطبيق بلا إعلان، فيُسأل سجل الاستخدام: أما زالت الشاشة ظاهرة؟ */
    private fun recentsStay(): Boolean {
        if (!mayReadUsage) return true
        val now = System.currentTimeMillis()
        val events = getSystemService(UsageStatsManager::class.java).queryEvents(now - 10_000, now) ?: return true
        val event = UsageEvents.Event()
        var there = true
        while (events.getNextEvent(event)) if (isRecents(event.packageName.orEmpty(), event.className.orEmpty())) when (event.eventType) {
            UsageEvents.Event.ACTIVITY_RESUMED -> there = true
            UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> there = false
        }
        return there
    }

    private fun uncover() {
        cover?.let(windows::removeViewImmediate)
        cover = null
    }

    // ---- السحب من أسفل

    private fun addBottom() {
        val screen = windows.maximumWindowMetrics
        val density = resources.displayMetrics.density
        // مَن أخفى المقبض من الإعدادات ليس لحافته ارتفاع.
        val height = screen.windowInsets.getInsetsIgnoringVisibility(Type.navigationBars()).bottom.coerceIn((EDGE_DP.first * density).toInt(), (EDGE_DP.last * density).toInt())
        val params = floating("harf home", height).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            // زر إخفاء لوحة المفاتيح وزر تبديلها في الزاويتين.
            width = (screen.bounds.width() * EDGE_WIDTH).toInt()
        }
        bottom = SwipeEdge(this, swiping).takeIf { place(it, params) }?.apply { bare = full }
    }

    /** تطبيق يملأ الشاشة ويخفي شريطها. */
    private val full get() = front != packageName && !windows.maximumWindowMetrics.windowInsets.isVisible(Type.statusBars())

    private fun dropBottom() {
        for (view in listOfNotNull(bottom, stage)) windows.removeViewImmediate(view)
        bottom = null
        stage = null
    }

    private val swiping = object : SwipeEdge.Act {
        private var hinted = 0L
        private var shot: Deferred<ImageBitmap?>? = null

        override fun begins(): Boolean {
            val now = SystemClock.uptimeMillis()
            // لعبة أو فيديو: السحبة الأولى قد تكون من اللعب نفسه.
            if (full && now - hinted > AGAIN_MS) { hinted = now; return false }
            guard()
            if (bottom == null) return false
            stage?.let(windows::removeViewImmediate)
            stage = null
            // من أول اللمسة، فتكون جاهزة حين يتحرك الإصبع.
            val app = front
            shot = if (app == packageName) null else harf.vm.viewModelScope.async { Shell.pictureNow(app) }
            return true
        }

        override fun moves(rise: Float, side: Float) {
            if (stage == null) shot?.let(::openStage)
            stage?.follow(rise, side)
        }

        override fun ends(how: SwipeEnd) {
            if (how != SwipeEnd.Stay) losses = 0
            when (how) {
                SwipeEnd.Stay -> stage?.stay()
                SwipeEnd.Home -> {
                    val icon = harf.vm.opened?.takeIf { it.component.packageName == front }?.let { harf.vm.openedFrom }
                    harf.vm.detours++
                    startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                    stage?.home(icon)
                }
                SwipeEnd.Recents -> {
                    startActivity(Intent(this@Takeover, SwitcherActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                    stage?.recents()
                }
                SwipeEnd.Older -> beside(1)
                SwipeEnd.Newer -> beside(-1)
            }
        }

        override fun taken() { if (++losses >= 2) guard() }
    }

    private fun openStage(shot: Deferred<ImageBitmap?>) {
        val backdrop = harf.vm.backdrop ?: return
        val made = SwipeStage(this, backdrop.image.asAndroidBitmap()) { stage?.let(windows::removeViewImmediate); stage = null }
        if (!place(made, floating("harf swipe", LayoutParams.MATCH_PARENT, LayoutParams.FLAG_NOT_TOUCHABLE))) return
        stage = made
        // بلا صورة، كتطبيق بنك، يبقى التطبيق نفسه ظاهرًا وتعمل السحبة كما هي.
        harf.vm.viewModelScope.launch { shot.await()?.let { if (stage === made) made.show(it.asAndroidBitmap()) } }
    }

    /** إلى التطبيق الذي قبله أو الذي بعده. التنقل المتتابع يبقى على ترتيبه الأول، وإلا رجع كل انزلاق ثانٍ إلى حيث بدأ. */
    private fun beside(way: Int) {
        val now = SystemClock.uptimeMillis()
        val apps = harf.vm.apps.orEmpty()
        harf.vm.viewModelScope.launch {
            if (now - trailTime > TRAIL_MS || trail.getOrNull(trailAt)?.component?.packageName != front) {
                trail = recentApps(apps).sortedByDescending { it.component.packageName == front }
                // من الرئيسية: الأول هو التطبيق السابق نفسه.
                trailAt = if (trail.firstOrNull()?.component?.packageName == front) 0 else -1
            }
            trailTime = now
            val next = trail.getOrNull(trailAt + way)?.takeIf { mayReadUsage }
            if (next == null) { stage?.stay(); return@launch }
            trailAt += way
            harf.vm.detours++
            stage?.aside(way)
            val open = packageManager.getLaunchIntentForPackage(next.component.packageName) ?: return@launch
            startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }
    }

    // ---- اللوحة

    private fun openShade(replyTo: String? = null) = startActivity(
        Intent(this, ShadeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            .putExtra(ShadeActivity.REPLY_TO, replyTo),
    )

    /** ما وُضعت عليه النوافذ. */
    private var placed: Any? = null
    private fun screenNow() = windows.maximumWindowMetrics.let { listOf(it.bounds, it.windowInsets.getInsetsIgnoringVisibility(Type.statusBars()), resources.configuration.densityDpi) }

    private fun addStrip() {
        placed = screenNow()
        val height = windows.maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(Type.statusBars()).top
        strip = addWindow(floating("harf strip", height, LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH), ::watchFall) { view, params -> Strip(view, params) }
        strip?.setOnTouchListener { _, _ -> lookSoon(); false }
    }

    /** كم نزل الإصبع حين أُخذت اللمسة. يُهمل أندرويد مع الإلغاء كل حركة لم تُقرأ بعد، ويبقى مكان الإصبع في الإلغاء نفسه. */
    private var fell = 0f
    private var from = 0f to 0f

    private fun watchFall(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) { fell = 0f; from = event.x to event.y; harf.look(front, hazy = true) }
        // لمسة لم تفتح اللوحة.
        if (event.actionMasked == MotionEvent.ACTION_UP && harf.shade.open == 0f) harf.forget()
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) fell = (event.y - from.second).takeIf { it > abs(event.x - from.first) } ?: 0f
    }

    /** النظام لا يخبر نافذة أعلى من شريط الحالة باختفائه، فيُسأل عنه بعد كل لمسة وكل شاشة. ولا يصل من اللمسة مكانها. */
    private fun lookSoon() {
        main.removeCallbacks(lookAtBar)
        for (after in BAR_MS) main.postDelayed(lookAtBar, after)
    }

    /** شريط شفاف فوق شريط الحالة يلتقط السحب لأسفل. وهو باقٍ دائمًا لأنه يعرف متى يخفي التطبيق شريط الحالة. */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Strip(view: View, params: LayoutParams) {
        val shade = harf.shade
        val vm = harf.vm
        var pulling by remember { mutableStateOf(false) }
        val fullscreen = !WindowInsets.areStatusBarsVisible
        val stops = Shell.stopsShade && Shell.ready
        val ourBar = stops && vm.options.barOverApps
        // شاشات حرف نفسها تخفي شريط النظام وترسم شريطها.
        val seen = !fullscreen && !locked
        LaunchedEffect(ourBar, seen) {
            // آخر لون يبقى حتى يُقاس ما بعده، فلا يعود شريط النظام بينهما.
            if (ourBar && seen) watchLight() else Shell.watchLight(0, 0, null)
            if (!ourBar) overLight = null
        }
        LaunchedEffect(stops, ourBar, overLight == null) { guard() }
        val ourVolume = stops && vm.options.volumeOverApps
        LaunchedEffect(ourVolume) {
            if (!ourVolume) Shell.giveVolume()
            // بعد تحديث حرف قد تتأخر خدمته القديمة في ردها إلى النظام.
            else repeat(VOLUME_TRIES) { if (Shell.takeVolume(volumeRelay).await()) return@LaunchedEffect; delay(AGAIN_MS) }
        }
        // إذن الإعدادات قد يأتي مع Shizuku بعد أن بدأت الخدمة.
        LaunchedEffect(Shell.ready) { takePopups() }
        // في الرئيسية تعمل لوحتها، وعلى القفل تصل اللمسة إلى ما تحت الشريط. وفي الألعاب والفيديو تفتح لوحةُ النظام، فإن مُنعت بقي لنا طرف الشاشة وحده.
        val sliver = fullscreen && stops
        val idle = !pulling && (fullscreen && !stops || locked || inCall || front == packageName)
        val bar = remember { params.height }
        LaunchedEffect(idle, sliver) {
            params.flags = if (idle) params.flags or LayoutParams.FLAG_NOT_TOUCHABLE else params.flags and LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            params.height = if (sliver) minOf(bar, (SLIVER_DP * resources.displayMetrics.density).toInt()) else bar
            windows.updateViewLayout(view, params)
        }
        LaunchedEffect(fullscreen, front) { bottom?.bare = full }
        var hinted by remember { mutableLongStateOf(0) }
        // سحبة سريعة من حافة الشاشة يأخذها النظام من صاحبها ليفتح بها لوحته. فإن مُنعت لوحته فتحت هذه اللمسة لوحتنا.
        var taken by remember { mutableStateOf<Deferred<Boolean>?>(null) }
        val scope = rememberCoroutineScope()
        Box(
            // المراقبة بعد السحب لا قبله: إلغاء اللمسة يبلغ الأخير أولًا، فيُعرف سببه قبل أن ينتهي السحب.
            Modifier.fillMaxSize().draggable(
                rememberDraggableState { if (pulling) shade.drag(it) }, Orientation.Vertical,
                onDragStarted = {
                    // قد يكون التطبيق أخفى الشريط بلا لمسة، فيُترك له. ومع المنع تفتح السحبة الثانية، كما في كل شاشة كاملة.
                    val now = SystemClock.uptimeMillis()
                    if (windows.maximumWindowMetrics.windowInsets.isVisible(Type.statusBars()) || stops && now - hinted < AGAIN_MS) { pulling = true; shade.drag(0f); openShade() }
                    else hinted = now
                },
                onDragStopped = { if (pulling) if (taken?.await() == true) shade.settle(true) else shade.release(it); pulling = false },
            ).pointerInput(stops) {
                if (stops) awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position.y
                    taken = null
                    if (ringing || inCall) return@awaitEachGesture
                    lent = false
                    val blocked = guard()
                    do { val event = awaitPointerEvent(PointerEventPass.Initial) } while (event.changes.any { it.pressed })
                    // رفعٌ مستهلَك قبل أن يصل إلى أحد: لمسة أخذها النظام.
                    if (!shadeIsOurs || currentEvent.changes.none { it.isConsumed }) return@awaitEachGesture
                    taken = blocked
                    // سحبة خاطفة أُخذت قبل أن تصل حركتها، فلم يبدأ السحب أصلًا.
                    val slop = viewConfiguration.touchSlop
                    if (fell > slop && currentEvent.changes.all { abs(it.position.y - down) < slop }) scope.launch { if (blocked.await()) { shade.drag(0f); openShade(); shade.settle(true) } }
                }
            },
        )

        // يختفي دفعة واحدة: شريط النظام يعود في اللحظة نفسها.
        AnimatedVisibility(barIsOurs && seen, enter = fadeIn(tween(160)), exit = ExitTransition.None) {
            val minute by rememberMinute()
            val ink by animateColorAsState(if (overLight == true) Color.Black else Color.White, tween(180), label = "bar ink")
            CompositionLocalProvider(LocalBarIsOurs provides true) { StatusLine(vm, Notes.cards, minute, { ink }, Modifier.behind(islandOpen)) }
        }

        val live = Live.now
        val recording = Live.recording
        // تسجيل لا يُعرف تطبيقه هو في الغالب رسالة صوتية في التطبيق الظاهر حين بدأ.
        val recorder = remember(recording?.since) { recording?.packageName ?: front }
        val source = if (live is Recording) recorder else sourceOf(live).first
        // بطاقة الشحن تنفتح وحدها، فلا تغطي أزرار مكالمة.
        val wanted = live != null && source != front && front != packageName && !fullscreen && !locked && !(inCall && live is PowerMoment)
        LaunchedEffect(wanted) { island = wanted }
        val arrival = Notes.arrival
        LaunchedEffect(arrival) {
            if (arrival != null && !arrival.reply && arrival.note.key !in vm.options.bubbles && !locked && SystemClock.uptimeMillis() - arrival.at < JUST_NOW_MS) {
                // البطاقة تنتظر صورة ما تحتها لحظة، فلا يتبدل لون زجاجها وهي تنزل. وسؤال Shizuku لا ينقطع في منتصفه، فيُسأل جانبًا.
                if (!card) {
                    val sight = scope.async { harf.behind(front, hazy = false) }
                    under = withTimeoutOrNull(SIGHT_MS) { sight.await() }
                }
                passed = arrival.at
                card = true
            }
        }
        // التطبيق تحتها يتمرر ويتبدل، فتُجدَّد صورته ما دامت ظاهرة.
        LaunchedEffect(card, front) {
            while (card) {
                under = harf.behind(front, hazy = false) ?: under.takeIf { front != packageName }
                delay(REFRESH_MS)
            }
            under = null
        }
        // شاشة المكالمة للنظام وحده.
        val over = !fullscreen && !locked && !inCall && front.isNotEmpty() && front != packageName
        val talk = talks(Notes.all, vm.options.bubbles).firstOrNull()
        LaunchedEffect(over && vm.options.edgePanel, front) { edge.show(over && vm.options.edgePanel, front) { floating("harf edge", it) } }
        LaunchedEffect(over && talk != null && talk.packageName != front) {
            bubbles.show(over && talk != null && talk.packageName != front) { floating("harf bubble", LayoutParams.WRAP_CONTENT) }
        }
        val show = (wanted || card) && !locked
        LaunchedEffect(show, popups == null) {
            if (!show) { delay(WINDOW_LEAVE_MS); hidePopups() }
            else if (popups == null) popups = addWindow(floating("harf popups", (POPUPS_DP * resources.displayMetrics.density).toInt(), LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH)) { view, params -> Popups(view, params, { island }, { card }) { card = it } }
        }
    }

    // ---- الإشعار والجزيرة

    /** نافذة أعلى من نوافذ النظام، تُضاف حين يوجد ما يُعرض فقط. ما حول الجزيرة والبطاقة يصل لمسه إلى التطبيق. */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Popups(view: View, params: LayoutParams, island: () -> Boolean, card: () -> Boolean, onCard: (Boolean) -> Unit) {
        val vm = harf.vm
        val backdrop = under ?: vm.backdrop ?: return
        val glass = rememberGlassSource(backdrop, { Offset.Zero }, { 0f }) {}
        var outside by remember { mutableIntStateOf(0) }
        var pill by remember { mutableStateOf(Rect.Zero) }
        var note by remember { mutableStateOf(Rect.Zero) }
        LaunchedEffect(Unit) {
            view.setOnTouchListener { _, event -> if (event.action == MotionEvent.ACTION_OUTSIDE) outside++; false }
        }
        // بطاقة مفتوحة على صورة أو رد قد تطول حتى آخر الشاشة.
        val dropped = card()
        LaunchedEffect(dropped) {
            val height = if (dropped) LayoutParams.MATCH_PARENT else (POPUPS_DP * resources.displayMetrics.density).toInt()
            if (params.height != height) { params.height = height; windows.updateViewLayout(view, params) }
        }
        val touchable = listOfNotNull(pill.takeIf { island() }, note.takeIf { card() })
        LaunchedEffect(touchable) {
            view.rootSurfaceControl?.setTouchableRegion(Region().apply { for (part in touchable) union(part.toAndroidRectF().toRect()) })
        }

        // لا تُرسم هنا، بل ينكسر جزؤها الذي تحت الزجاج.
        val tall = windows.maximumWindowMetrics.bounds.height() / resources.displayMetrics.density
        BackdropImage(backdrop, Modifier.graphicsLayer { alpha = 0f }.wrapContentHeight(Alignment.Top, unbounded = true).height(tall.dp).glassSource(glass), { Offset.Zero }) { 0f }
        // النافذة تفرض ارتفاعها على ما فيها مباشرة، فبلا wrapContentHeight تنزل الجزيرة إلى وسطها.
        Island(vm, Modifier.wrapContentHeight(Alignment.Top).preferredFrameRate(FrameRateCategory.High), shown = island(), outside = outside, onBounds = { pill = it }, open = islandOpen)
        Box(Modifier.fillMaxWidth(), Alignment.TopCenter) {
            Banner(
                vm, glass, quiet = false,
                Modifier.preferredFrameRate(FrameRateCategory.High).windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility).padding(horizontal = 10.dp, vertical = 4.dp)
                    .widthIn(max = 480.dp).onGloballyPositioned { note = it.boundsInWindow() },
                outside, onCard, if (dropped) Notes.arrivals.filter { it.at <= passed } else emptyList(),
            ) {
                harf.shade.settle(true)
                harf.look(front, hazy = true)
                openShade(it.key)
            }
        }
    }

    private fun showVolume() {
        if (running !== this || !getSystemService(PowerManager::class.java).isInteractive) return
        volume.show(front) { floating("harf volume", LayoutParams.MATCH_PARENT, LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH) }
    }

    // ---- النوافذ

    private fun floating(title: String, height: Int, flags: Int = 0) =
        LayoutParams(LayoutParams.MATCH_PARENT, height, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, FLOATING or flags, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
            this.title = title
        }

    /** false إن سحب النظام إذن الخدمة ولم يخبرها بعد، كما يحدث وقت تحديث حرف. يعيد وصلها بعده، ولو انهارت هنا لبقيت متوقفة. */
    private fun place(view: View, params: LayoutParams) = try {
        windows.addView(view, params)
        true
    } catch (_: WindowManager.BadTokenException) {
        false
    }

    private fun addWindow(params: LayoutParams, content: @Composable (View, LayoutParams) -> Unit) = addWindow(params, {}, content)

    private fun addWindow(params: LayoutParams, onTouch: (MotionEvent) -> Unit, content: @Composable (View, LayoutParams) -> Unit): View? {
        val root = object : FrameLayout(this) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean { onTouch(event); return super.dispatchTouchEvent(event) }
        }
        root.setViewTreeLifecycleOwner(owner)
        root.setViewTreeSavedStateRegistryOwner(owner)
        // قياسات الشاشة كلها، فنافذة أعلى من شريط الحالة لا يعطيها النظام ارتفاعه ولا ظهوره.
        root.setOnApplyWindowInsetsListener { _, _ -> windows.maximumWindowMetrics.windowInsets }
        root.addView(ComposeView(this).apply {
            setContent {
                val vm = harf.vm
                HarfTheme(vm.backdrop?.light == true, vm.solidGlass) {
                    CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides owner) { content(root, params) }
                }
            }
        })
        return root.takeIf { place(it, params) }
    }
}

val Context.systemPopups get() = Settings.Global.getInt(contentResolver, SYSTEM_POPUPS, 1) != 0

/** إذن اختياري لا تعطيه الإعدادات، بل يُمنح مرة واحدة عبر Shizuku أو الكمبيوتر. */
val Context.mayWriteSettings get() = checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

val samsung get() = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

/** اسمها في قائمة الرئيسية. وفي إعدادات إمكانية الوصول اسم واحد لكل الجوالات: `takeover_label`. */
val takeoverName get() = if (samsung) "حرف بدل سامسونج" else "حرف بدل واجهة الجوال"

/** بالإذن الاختياري تعمل الخدمة وتتوقف من هنا، وإلا فمن إعدادات إمكانية الوصول، ولا يسمح أندرويد بفتح صفحتها مباشرة. */
suspend fun Context.toggleTakeover(off: Boolean = false) {
    if (!mayWriteSettings) {
        if (!Takeover.on) toast((if (samsung) "التطبيقات المثبتة، ثم " else "اختر ") + getString(R.string.takeover_label))
        return tryStart(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), "تعذّر فتح الإعدادات")
    }
    val me = ComponentName(this, Takeover::class.java)
    val others = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().split(':')
        .filter { it.isNotEmpty() && ComponentName.unflattenFromString(it) != me }
    fun write(services: List<String>) {
        Settings.Secure.putString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, services.joinToString(":"))
        Settings.Secure.putInt(contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, if (services.isEmpty()) 0 else 1)
    }
    val wasOn = Takeover.on
    write(others)
    // خدمة تعطلت تبقى مسجلة كأنها تعمل، ولا يشغّلها النظام ثانية حتى يراها أُوقفت.
    if (!wasOn && !off) { delay(300); write(others + me.flattenToString()) }
}

/** الإعدادات المقيدة: أندرويد يمنع إمكانية الوصول عما ثُبّت من ملف حتى تسمح به من هذه الصفحة. */
fun Context.openOwnInfo() = tryStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()), "تعذّر فتح الإعدادات")

/** ما يطلبه Compose من الشاشة التي ترسمه، لنافذة بلا شاشة. */
private class WindowOwner : SavedStateRegistryOwner, OnBackPressedDispatcherOwner {
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle = LifecycleRegistry(this)
    override val savedStateRegistry get() = saved.savedStateRegistry
    override val onBackPressedDispatcher = OnBackPressedDispatcher()

    init {
        saved.performRestore(null)
        lifecycle.currentState = Lifecycle.State.RESUMED
    }
}
