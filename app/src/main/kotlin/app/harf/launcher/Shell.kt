package app.harf.launcher

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.hardware.HardwareBuffer
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.RemoteException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

/** ما فتحته قبل أكثر من هذا يُنقل إلى رام بلس. */
private const val IDLE_MS = 60 * 60_000L

/** Shizuku، اختياري: به تظهر صور التطبيقات في [Switcher]، وتُخزَّن القديمة في رام بلس، ويُجهَّز كود حرف فور تثبيته، ويُبحث عن 4G ([FourthFirst])، ويُشغَّل الوضع الداكن بأمر منك. وبدونه يعمل حرف كله سواهما. */
private const val SHIZUKU = "moe.shizuku.privileged.api"

/**
 * ما يُمنع من واجهة النظام، بقيم `StatusBarManager`. ومع منع لوحته لا ينبثق منه شيء، فالمكالمة والمنبه يرنّان ولا يظهران:
 * يعيدها [Takeover] قبل ذلك، وتفتح [NotesService] شاشتيهما.
 */
const val SYSTEM_SHADE = 0x10000
/** إعداد أندرويد للإشعارات المنبثقة: 1 تظهر و0 لا تظهر. */
const val SYSTEM_POPUPS = "heads_up_notifications_enabled"
/** زر الرئيسية وزر التطبيقات معًا: بمنعهما يترك النظام حافة الشاشة السفلية كلها ويخفي مقبضها. ومنع أحدهما وحده لا يكفي. */
const val SYSTEM_GESTURES = 0x200000 or 0x1000000
/** ساعة الشريط العلوي، وحال الجوال فيه، وأيقونات إشعاراته. */
const val SYSTEM_MARKS = 0x800000 or 0x100000 or 0x20000

/** [Stopped] مثبت ولم يبدأ، و[Refused] رُفض طلب حرف نهائيًا فلا يظهر ثانية. */
enum class Link { Ready, Askable, Refused, Stopped, Absent }

fun Context.openShizuku() { packageManager.getLaunchIntentForPackage(SHIZUKU)?.let { tryStart(it, "تعذّر فتح Shizuku") } }

object Shell {
    private var service by mutableStateOf<IShell?>(null)
    val ready get() = service != null

    /** Shizuku يعمل ولم يأذن لحرف بعد، ولم يُرفض طلبه نهائيًا. */
    var askable by mutableStateOf(false)
        private set
    private var refused by mutableStateOf(false)
    private var check: () -> Unit = {}

    /** يعمل الآن، لكن لا يستطيع أن يبدأ وحده بعد إعادة تشغيل الجوال. */
    var forgets by mutableStateOf(false)
        private set

    /** «امنع واجهة سامسونج»: لوحتها وشاشة آخر تطبيقاتها، ما دامت خدمة [Takeover] تعمل. مفعّل من البداية. */
    var stopsShade by mutableStateOf(false)
        private set

    /** كان حرف يحل محل الواجهة وShizuku يعمل، ولم يُضغط تنبيه توقفه بعد. */
    var armed by mutableStateOf(false)
        private set
    fun arm(context: Context, on: Boolean) {
        if (armed == on) return
        armed = on
        prefs(context).edit { putBoolean("armed", on) }
    }

    private lateinit var button: PowerButton

    fun start(context: Context, button: PowerButton) {
        this.button = button
        stopsShade = prefs(context).getBoolean("blocks", true)
        armed = prefs(context).getBoolean("armed", false)
        val version = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt()
        val args = Shizuku.UserServiceArgs(ComponentName(context, ShellService::class.java)).daemon(false).processNameSuffix("shell").version(version)
        // [Takeover] لا يسمع بتوقف Shizuku ولا بعودته، فيُخبر: تعود المنبثقات وحافة النظام، أو يعود المنع.
        fun gone() { service = null; forgets = false; button.connect(null); Takeover.notesChanged() }
        val link = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                service = IShell.Stub.asInterface(binder)
                // تُترجم وقت التثبيت (tools/embed-profile.sh)، وهذا لجوال تخطّى ذلك. ومع المترجَمة لا يفعل شيئًا.
                try { service?.speedUp(name.packageName) } catch (_: RemoteException) { }
                button.connect(service)
                checkBoot(context)
                Takeover.notesChanged()
            }
            override fun onServiceDisconnected(name: ComponentName) { gone() }
        }
        check = {
            val granted = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            refused = !granted && Shizuku.shouldShowRequestPermissionRationale()
            askable = !granted && !refused
            if (granted) Shizuku.bindUserService(args, link)
        }
        Shizuku.addRequestPermissionResultListener { _, _ -> check() }
        Shizuku.addBinderDeadListener { askable = false; refused = false; gone() }
        Shizuku.addBinderReceivedListenerSticky { if (!Shizuku.isPreV11()) check() }
    }

    fun ask() = Shizuku.requestPermission(0)

    /** الإذن من قائمة Shizuku نفسه لا يصل خبره إلى حرف. */
    fun look() { if (!ready && Shizuku.pingBinder() && !Shizuku.isPreV11()) check() }

    fun link(context: Context) = when {
        ready -> Link.Ready
        askable -> Link.Askable
        refused -> Link.Refused
        context.packageManager.getLaunchIntentForPackage(SHIZUKU) != null -> Link.Stopped
        else -> Link.Absent
    }

    /** كل ما في [Part] بضغطة، ومعه منع لوحة النظام أثناء السحب. */
    suspend fun setUp(context: Context) {
        withContext(Dispatchers.IO) { try { service?.setUp(context.packageName) } catch (_: RemoteException) { } }
        if (!Takeover.on) context.toggleTakeover()
        if (!stopsShade) toggleStopsShade(context)
        Takeover.notesChanged()
    }

    suspend fun keepHome(context: Context) = withContext(Dispatchers.IO) { try { service?.keepHome(context.packageName) } catch (_: RemoteException) { } }

    private fun checkBoot(context: Context) {
        forgets = ready && context.packageManager.checkPermission(Manifest.permission.WRITE_SECURE_SETTINGS, SHIZUKU) != PackageManager.PERMISSION_GRANTED
    }

    /** Shizuku من نسخة 13.6 يعيد تشغيل نفسه بالتصحيح اللاسلكي إن مُنح هذا الإذن، ولا يمنحه لنفسه. */
    suspend fun startOnBoot(context: Context) {
        val version = context.packageManager.getPackageInfo(SHIZUKU, 0).versionName.orEmpty().split(".").map { it.toIntOrNull() ?: 0 }
        if (version[0] < 13 || version[0] == 13 && (version.getOrNull(1) ?: 0) < 6) return context.toast("حدّث Shizuku إلى 13.6 أو أحدث، ثم أعد المحاولة")
        withContext(Dispatchers.IO) { try { service?.allowSettings(SHIZUKU) } catch (_: RemoteException) { } }
        checkBoot(context)
        context.toast(if (forgets) "رفض الجوال ذلك" else "سيبدأ Shizuku وحده متى كان الواي فاي متصلًا")
    }

    suspend fun picture(app: AppEntry) = pictureFrom { it.picture(app.component.packageName) }

    /** التطبيق الظاهر كما هو الآن. */
    suspend fun pictureNow(packageName: String) = pictureFrom { it.pictureNow(packageName) }

    private suspend fun pictureFrom(ask: (IShell) -> Bundle?): ImageBitmap? = withContext(Dispatchers.IO) {
        try {
            val found = service?.let(ask) ?: return@withContext null
            found.getParcelable(ShellService.PIXELS, HardwareBuffer::class.java)?.use {
                Bitmap.wrapHardwareBuffer(it, ColorSpace.get(ColorSpace.Named.entries[found.getInt(ShellService.COLORS).coerceAtLeast(0)]))?.asImageBitmap()
            }
        } catch (_: RemoteException) { null } catch (_: RuntimeException) { null }
    }

    /** يمنح حرف إذن تعديل الإعدادات الذي يحتاجه [toggleTakeover] و[PowerButton]. */
    suspend fun allowSettings(context: Context) = withContext(Dispatchers.IO) {
        try { service?.allowSettings(context.packageName) } catch (_: RemoteException) { }
        withContext(Dispatchers.Main) { Takeover.notesChanged() }
    }

    suspend fun powerButton(): String? = withContext(Dispatchers.IO) {
        try { service?.powerButton() } catch (_: RemoteException) { null }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("shell", 0)

    suspend fun toggleStopsShade(context: Context) {
        // إلغاء منع غير موجود لا أثر له، لكن النظام يرفضه ممن لا يحق له المنع.
        if (!stopsShade && !block(0).await()) return context.toast("لا يسمح هذا الجوال بمنع واجهته")
        stopsShade = !stopsShade
        prefs(context).edit { putBoolean("blocks", stopsShade) }
    }

    /** يطفئ المنع ويُبقيه مطفأ، ولو كان Shizuku متوقفًا. */
    fun releaseShade(context: Context) {
        stopsShade = false
        prefs(context).edit { putBoolean("blocks", false) }
        arm(context, false)
    }

    private val alive = Binder()
    private val inTurn = CoroutineScope(Dispatchers.IO.limitedParallelism(1))

    /** [what] من [SYSTEM_SHADE] و[SYSTEM_GESTURES] و[SYSTEM_MARKS] يُمنع حتى يُطلب غيره، وتُنفَّذ الطلبات بترتيبها. يعيد false إن رفض النظام أو غاب Shizuku. */
    fun block(what: Int) = inTurn.async { try { service?.block(alive, what) == true } catch (_: RemoteException) { false } }

    /** إن اختفى حرف وقد أوقف نوافذ النظام المنبثقة أعادتها الخدمة، فلا يبقى الجوال بلا منبثقات. */
    fun keepPopups(taken: Boolean) = inTurn.async { try { service?.keepPopups(taken) } catch (_: RemoteException) { } }

    /** إضاءة أعلى الشاشة من 0 إلى 1 كلما تغيّرت، من خيط آخر. null يوقفها، وfalse إن لم يقدر الجوال. */
    fun watchLight(width: Int, height: Int, onLight: ((Float) -> Unit)?) = inTurn.async {
        val listener = onLight?.let { object : ILight.Stub() { override fun light(level: Float) = it(level) } }
        try { service?.watchLight(listener, width, height) == true } catch (_: RemoteException) { false }
    }

    /** لوحة الصوت فوق التطبيقات. false إن لم يقدر الجوال، أو لم تعد إليه بعدُ من خدمة قديمة. */
    fun takeVolume(relay: VolumeRelay) = inTurn.async {
        try { service?.takeVolume(relay, relay.system)?.also { relay.system = it } != null } catch (_: RemoteException) { false }
    }
    fun giveVolume() = inTurn.launch { try { service?.giveVolume() } catch (_: RemoteException) { } }

    /** لوحة النظام نفسها، لزر في لوحتنا. */
    fun openShade() {
        Takeover.lendShade()
        inTurn.launch { try { service?.openShade() } catch (_: RemoteException) { } }
    }

    suspend fun night(on: Boolean) = withContext(Dispatchers.IO) {
        try { service?.night(on) } catch (_: RemoteException) { }
    }

    /** شبكة أو طيران بلا صفحة إعدادات. false إن رفض الجوال أو كان Shizuku متوقفًا. */
    suspend fun turn(toggle: Toggle, on: Boolean): Boolean {
        val shell = service ?: return false
        return withContext(Dispatchers.IO) { try { shell.turn(toggle.name, on) } catch (_: RemoteException) { false } }
    }

    // لـ[PhoneTiles].
    suspend fun tiles() = asked { tiles() }
    suspend fun lit() = asked { lit() }?.mapNotNull(Toggle::of)?.toSet()
    /** بترتيبه مع [block]، ففتح لوحة الجوال لحظة يرفع المنع ثم يعيده. */
    suspend fun press(tile: PhoneTile) = inTurn.async { try { service?.pressTile(tile.component, tile.idle) == true } catch (_: RemoteException) { false } }.await()

    // لقائمتي الواي فاي والبلوتوث. null أو false: رفض الجوال، أو توقف Shizuku.
    private suspend fun <T> asked(question: IShell.() -> T): T? = withContext(Dispatchers.IO) { try { service?.question() } catch (_: RemoteException) { null } }

    suspend fun nets(scan: Boolean) = asked { nets(scan) }
    /** [key] من [keyOf] لشبكة تُحفظ أول مرة أو تغيّرت كلمة مرورها، وبدونه لمحفوظة أو مفتوحة. */
    suspend fun join(net: Net, key: String? = null) = asked { join(net.id, net.ssid, net.security, key) } == true
    suspend fun forget(net: Net) = asked { forget(net.id) } == true
    suspend fun leave(net: Net) = asked { leave(net.ssid) } == true
    suspend fun paired() = asked { paired() }
    suspend fun link(device: Paired, on: Boolean) = asked { link(device.address, on) } == true

    // لـ[FourthFirst].
    suspend fun generations(sub: Int) = asked { generations(sub) }?.takeIf { it >= 0 }
    suspend fun allow(sub: Int, allowed: Long) = asked { allow(sub, allowed) } == true
    suspend fun seek(sub: Int, allowed: Long, without: Long) = asked { seek(sub, allowed, without) } == true

    // لـ[readFacts]، وnull إن رفض الجوال أو كان Shizuku متوقفًا.
    suspend fun blocked() = asked { blocked() }?.takeIf { it >= 0 }
    suspend fun compiled(context: Context) = asked { compiled(context.packageName) }

    suspend fun close(app: AppEntry): Boolean = withContext(Dispatchers.IO) {
        try { service?.close(app.component.packageName) == true } catch (_: RemoteException) { false }
    }

    suspend fun turnOff(restart: Boolean) = withContext(Dispatchers.IO) {
        try { service?.turnOff(restart) } catch (_: RemoteException) { }
    }

    suspend fun screenshot() = withContext(Dispatchers.IO) {
        try { service?.screenshot() } catch (_: RemoteException) { }
    }

    /** ما خُزّن ومتى كان آخر فتح له حينها. */
    private val stored = mutableMapOf<String, Long>()

    /** يُستدعى والشاشة مطفأة، فلا يشعر به شيء على الشاشة. */
    suspend fun storeIdleApps(context: Context, apps: List<AppEntry>, kept: Set<String>) {
        if (!ready || !context.mayReadUsage) return
        val now = System.currentTimeMillis()
        val idle = context.lastUsedApps(apps).filter { now - it.second > IDLE_MS }.map { (app, opened) -> app.component.packageName to opened }
            .filter { (name) -> name != Live.media?.packageName && name != Live.recording?.packageName && name !in kept }
            // خُزّن ولم يُفتح بعدها: لا يُعاد مع كل انطفاء للشاشة.
            .filter { (name, opened) -> stored.put(name, opened) != opened }.map { it.first }
        try { service?.store(idle) } catch (_: RemoteException) { }
    }
}
