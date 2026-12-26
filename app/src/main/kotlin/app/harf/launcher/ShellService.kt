package app.harf.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.app.ActivityManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Rect
import android.hardware.HardwareBuffer
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.IInterface
import android.os.Looper
import android.os.RemoteException
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.lang.reflect.InvocationTargetException
import kotlin.system.exitProcess

/** أطول ما تُنتظر لوحة النظام حتى تُفتح أو تُغلق، وكم بين سؤالين عنها. */
private const val SHADE_MS = 3_000L
private const val SHADE_LOOK_MS = 40L

/** جدولا إعدادي «راحة العينين» و«خفت إضافي» واسماهما. */
private val EYES_AT = if (samsung) arrayOf("system", "blue_light_filter") else arrayOf("secure", "night_display_activated")
private val DIM_AT = arrayOf("secure", "reduce_bright_colors_activated")

/** يكفي لوصول الصورة إلى حرف قبل ترك نسختها هنا. */
private const val HANDOVER_MS = 5_000L

/** أندرويد 17 نقل صور التطبيقات إلى `TaskSnapshotManager`، وصارت `getHardwareBuffer` فيها ترجع فارغة دائمًا. */
private val newPictures = Build.VERSION.SDK_INT >= 37
/** `TaskSnapshotManager.RESOLUTION_HIGH` */
private const val SHARP = 1
private const val MOST_TASKS = 5
/** `TelephonyManager.ALLOWED_NETWORK_TYPES_REASON_USER`: ما اختاره صاحب الجوال من إعداداته. */
private const val CHOSEN = 0
private const val SEEK_MS = 15_000L
private const val SEEK_LOOK_MS = 500L

/** يعمل في عملية مستقلة يشغّلها Shizuku بصلاحيات ADB لا داخل حرف، فما هنا لا يُسمح به لتطبيق عادي. */
@SuppressLint("PrivateApi")
class ShellService : IShell.Stub() {
    private val main = Handler(Looper.getMainLooper())
    private val tasks by lazy { Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!! }

    // إن توقف Shizuku أنهاها مباشرة بلا [destroy].
    init { Runtime.getRuntime().addShutdownHook(Thread(::giveVolume)) }

    /** خدمة نظام لا يعرضها أندرويد للتطبيقات. */
    private fun hidden(name: String, type: String) =
        asInterface(Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, name) as IBinder, type)
    private fun asInterface(binder: IBinder, type: String): Any =
        Class.forName("$type\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)

    override fun destroy() {
        restorePower()
        restorePopups()
        restoreGenerations()
        exitProcess(0)
    }

    /** آخر ما ظهر من التطبيق كما حفظه النظام. لا صورة لشاشة محمية، كتطبيقات البنوك. */
    override fun picture(packageName: String) = hand(packageName, ::shotOf)

    override fun pictureNow(packageName: String) = hand(packageName) { (if (newPictures) pictures else tasks).call("takeTaskSnapshot", it) }

    private fun hand(packageName: String, take: (Int) -> Any?): Bundle? = try {
        val shot = taskOf(packageName)?.let(take)?.takeIf { it.call("isRealSnapshot") == true }
        shot?.let {
            val pixels = pixelsOf(it)
            main.postDelayed({ pixels.close(); if (newPictures) it.call("closeBuffer") }, HANDOVER_MS)
            Bundle().apply {
                putParcelable(PIXELS, pixels)
                putInt(COLORS, (it.call("getColorSpace") as ColorSpace).id)
            }
        }
    } catch (e: Exception) { // دوال النظام المخفية تتغير بين نسخه وعند سامسونج. فشلها يعني بلا صورة فقط، ولا يُسقط الخدمة وحرف معها.
        Log.w("harf", "no picture of $packageName", e)
        null
    }

    /** ينقل ذاكرة تطبيقات متوقفة إلى الذاكرة المضغوطة ورام بلس، وتبقى مفتوحة. */
    override fun store(packageNames: List<String>) = packageNames.forEach { run("am", "compact", "full", it) }

    /** يكفي مرة واحدة، ويبقى حتى يُحذف حرف. */
    override fun allowSettings(packageName: String) { run("pm", "grant", packageName, Manifest.permission.WRITE_SECURE_SETTINGS) }

    /** ما رفضه الجوال هنا يبقى زره في [Setup] يفتح صفحته. */
    override fun setUp(packageName: String) {
        allowSettings(packageName)
        run("cmd", "appops", "set", packageName, "ACCESS_RESTRICTED_SETTINGS", "allow")
        run("cmd", "appops", "set", packageName, "GET_USAGE_STATS", "allow")
        run("cmd", "notification", "allow_listener", "$packageName/${NotesService::class.java.name}")
        keepHome(packageName)
    }

    override fun keepHome(packageName: String) { run("cmd", "role", "add-role-holder", RoleManager.ROLE_HOME, packageName) }

    /** يجهّز كود التطبيق كاملًا للمعالج، ولا يفعل شيئًا إن كان مجهّزًا. */
    override fun speedUp(packageName: String) { run("cmd", "package", "compile", "-m", "speed-profile", packageName) }

    private val statusBar by lazy { hidden("statusbar", "com.android.internal.statusbar.IStatusBarService") }
    /** المنع مربوط بهذا، فيلغيه النظام وحده إن انتهت هذه العملية. */
    private val blockToken = Binder()
    private var blockOwner: IBinder? = null
    private var blocking = 0

    @Synchronized
    override fun block(owner: IBinder, what: Int): Boolean = try {
        if (blockOwner == null) {
            // اختفى حرف، ولو بحذفه: يعود كل شيء إلى النظام.
            owner.linkToDeath({ block(owner, 0); blockOwner = null; restorePopups(); giveVolume() }, 0)
            blockOwner = owner
        }
        stop(what and (SYSTEM_SHADE or SYSTEM_GESTURES or SYSTEM_MARKS))
        blocking = what
        true
    } catch (e: Exception) { // دالة مخفية كما في [picture]، أو حرف اختفى قبل أن يُربط به المنع.
        Log.w("harf", "not blocked", e)
        false
    }

    private fun stop(what: Int) { statusBar.call("disable", what, blockToken, "com.android.shell") }

    override fun tiles() = tilesIn(run("settings", "get", "secure", "sysui_qs_tiles"), run("dumpsys", "activity", "service", "com.android.systemui/.SystemUIService", "QSTileHost"))

    override fun lit() = buildList {
        fun lit(where: Array<String>) = run("cmd", "settings", "get", *where).trim() == "1"
        if (lit(EYES_AT)) add(Toggle.Eyes.name)
        if (lit(DIM_AT)) add(Toggle.Dim.name)
        if (tried(false) { shares() }) add(Toggle.Hotspot.name)
    }

    /**
     * ضغطة الزر الخامل تنتظر حتى تُفتح لوحة النظام (`TileLifecycleManager.onClick`)، وقد تُفتح بعد ساعة. فتُفتح هنا وتُغلق بعدها، ويكمل النظام ربطه.
     * [Synchronized] مع [block]: إن اختفى حرف في هذه اللحظة رُفع المنع بعدها لا قبلها.
     */
    @Synchronized
    override fun pressTile(component: String, idle: Boolean): Boolean = try {
        run("cmd", "statusbar", "click-tile", component)
        if (idle) {
            if (blocking and SYSTEM_SHADE != 0) stop(blocking and SYSTEM_SHADE.inv())
            try {
                run("cmd", "statusbar", "expand-settings")
                shadeIs(open = true)
                // إغلاق يسبق فتحها يضيع، فتبقى مفتوحة فوق كل شيء.
                for (attempt in 1..3) { run("cmd", "statusbar", "collapse"); if (shadeIs(open = false)) break }
            } finally { if (blocking and SYSTEM_SHADE != 0) stop(blocking) }
        }
        true
    } catch (e: Exception) { // دالة مخفية كما في [picture].
        Log.w("harf", "tile not pressed", e)
        false
    }

    /** ينتظر حتى تصير لوحة النظام كما في [open]، وتُعرف من النافذة التي بيدها اللمس. false إن طال ذلك. */
    private fun shadeIs(open: Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + SHADE_MS
        while (("NotificationShade" in run("dumpsys", "window", "displays").substringAfter("mCurrentFocus=", "").substringBefore('\n')) != open) {
            if (SystemClock.uptimeMillis() > end) return false
            Thread.sleep(SHADE_LOOK_MS)
        }
        return true
    }

    /** [block] يعيد true إن لم يعترض النظام، وهذا ما فعله حقًا. */
    override fun blocked() = blockedIn(run("dumpsys", "statusbar")) ?: -1

    override fun compiled(packageName: String) = compiledIn(run("pm", "art", "dump", packageName))

    private var popupsTaken = false

    @Synchronized
    override fun keepPopups(taken: Boolean) { popupsTaken = taken }

    /** كما في [restorePower]. */
    @Synchronized
    private fun restorePopups() {
        if (!popupsTaken) return
        popupsTaken = false
        run("settings", "put", "global", SYSTEM_POPUPS, "1")
    }

    private var light: LightUnder? = null

    override fun watchLight(listener: ILight?, width: Int, height: Int): Boolean = try {
        light?.stop()
        light = null
        if (listener != null) light = LightUnder(Rect(0, 0, width, height)) { level ->
            try { listener.light(level) } catch (_: RemoteException) { light?.stop(); light = null }
        }.apply { start() }
        true
    } catch (e: Exception) { // دالة مخفية كما في [picture].
        Log.w("harf", "no light", e)
        false
    } catch (e: LinkageError) { // الصنف نفسه غير موجود في هذا الجوال.
        Log.w("harf", "no light", e)
        false
    }

    override fun openShade() { run("cmd", "statusbar", "expand-notifications") }

    /** الوضع الداكن للجوال كله، ولا يسمح أندرويد به لتطبيق عادي. */
    override fun night(on: Boolean) { run("cmd", "uimode", "night", if (on) "yes" else "no") }

    /** أوامر النظام نفسه للشبكات، ولا يسمح أندرويد بها لتطبيق عادي. */
    override fun turn(toggle: String, on: Boolean): Boolean {
        val command = when (toggle) {
            Toggle.Hotspot.name -> return tried(false) { share(on) }
            Toggle.Eyes.name -> arrayOf("cmd", "settings", "put", *EYES_AT, if (on) "1" else "0")
            Toggle.Dim.name -> arrayOf("cmd", "settings", "put", *DIM_AT, if (on) "1" else "0")
            Toggle.Wifi.name -> arrayOf("cmd", "wifi", "set-wifi-enabled", if (on) "enabled" else "disabled")
            Toggle.Data.name -> arrayOf("cmd", "phone", "data", if (on) "enable" else "disable")
            Toggle.Bluetooth.name -> arrayOf("cmd", "bluetooth_manager", if (on) "enable" else "disable")
            Toggle.Airplane.name -> arrayOf("cmd", "connectivity", "airplane-mode", if (on) "enable" else "disable")
            Toggle.Rotate.name -> arrayOf("cmd", "settings", "put", "system", Settings.System.ACCELEROMETER_ROTATION, if (on) "1" else "0")
            Toggle.Location.name -> arrayOf("cmd", "location", "set-location-enabled", "$on")
            Toggle.Saver.name -> arrayOf("cmd", "power", "set-mode", if (on) "1" else "0")
            Toggle.Nfc.name -> arrayOf("svc", "nfc", if (on) "enable" else "disable")
            else -> return false
        }
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val said = process.inputStream.bufferedReader().readText()
        // مفتاح سامسونج نفسه يكتب الإعداد ثم يخبر خدمته (`BlueLightFilterTile.setMode`).
        if (toggle == Toggle.Eyes.name && samsung) run("am", "startservice", "-n", "com.samsung.android.bluelightfilter/.BlueLightFilterService", "--ei", "BLUE_LIGHT_FILTER_SERVICE_TYPE", if (on) "21" else "22")
        return (process.waitFor() == 0).also { if (!it) Log.w("harf", "${command.joinToString(" ")}: $said") }
    }

    private fun run(vararg command: String): String {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val said = process.inputStream.bufferedReader().readText()
        if (process.waitFor() != 0) Log.w("harf", "${command.joinToString(" ")}: $said")
        return said
    }

    override fun powerButton() = run("settings", "get", "global", POWER_SETTING).trim().takeIf { it.toIntOrNull() != null }

    private var listener: IPowerPress? = null
    private var reads: Boolean? = null
    private var powerChanged = false
    private var powerWas: String? = null

    override fun watchPower(listener: IPowerPress, changed: Boolean, was: String?): Boolean {
        powerChanged = changed
        powerWas = was
        this.listener = listener
        // اختفى حرف، بتعطل أو حذف، والزر قد يكون بلا عمل: يعود إلى أصله.
        try { listener.asBinder().linkToDeath(::restorePower, 0) } catch (_: RemoteException) { restorePower(); return false }
        reads?.let { return it }
        val keys = PowerKeys { down -> try { this.listener?.power(down) } catch (_: RemoteException) { } }
        return keys.start(run("getevent", "-p"), onLost = ::destroy).also { reads = it }
    }

    override fun sleep() { run("input", "keyevent", "SLEEP") }

    /** قد يناديها اختفاء حرف وإنهاء الخدمة معًا، ولا تنتهي الخدمة قبل أن تكتمل. */
    @Synchronized
    private fun restorePower() {
        if (!powerChanged) return
        powerChanged = false
        powerWas?.let { run("settings", "put", "global", POWER_SETTING, it) } ?: run("settings", "delete", "global", POWER_SETTING)
    }

    /** قد تكون للتطبيق أكثر من بطاقة عند النظام. */
    override fun close(packageName: String): Boolean = try {
        var closed = false
        repeat(MOST_TASKS) { closed = tasks.call("removeTask", taskOf(packageName) ?: return closed) == true }
        closed
    } catch (e: Exception) { // كما في [picture].
        Log.w("harf", "could not close $packageName", e)
        false
    }

    private val phone by lazy { hidden("phone", "com.android.internal.telephony.ITelephony") }

    /** دوال مخفية كما في [picture]. */
    private fun <T> phoned(refused: T, what: Any.() -> T): T = try {
        phone.what()
    } catch (e: Exception) {
        Log.w("harf", "phone", e)
        refused
    }

    override fun generations(sub: Int) = phoned(-1L) { call("getAllowedNetworkTypesForReason", sub, CHOSEN) as Long }
    override fun allow(sub: Int, allowed: Long) = phoned(false) { call("setAllowedNetworkTypesForReason", sub, CHOSEN, allowed) == true }

    private var cut: Pair<Int, Long>? = null

    override fun seek(sub: Int, allowed: Long, without: Long): Boolean {
        synchronized(this) { cut = sub to allowed }
        try {
            if (!allow(sub, without)) return false
            repeat((SEEK_MS / SEEK_LOOK_MS).toInt()) {
                Thread.sleep(SEEK_LOOK_MS)
                if (generationOf(phoned(0) { call("getDataNetworkTypeForSubscriber", sub, "com.android.shell", null) as Int }, 0)?.old == false) return true
            }
            return false
        } finally {
            restoreGenerations()
        }
    }

    /** كما في [restorePower]. */
    @Synchronized
    private fun restoreGenerations() {
        val (sub, allowed) = cut ?: return
        cut = null
        allow(sub, allowed)
    }

    private val audio by lazy { hidden("audio", "android.media.IAudioService") }
    private fun volumePanel() = (audio.call("getVolumeController") as IInterface?)?.asBinder()?.takeIf { it.isBinderAlive }
    private var relay: IBinder? = null
    private var systemVolume: IBinder? = null

    @Synchronized
    override fun takeVolume(relay: IBinder, system: IBinder?): IBinder? = try {
        val called = Class.forName("$VOLUME_PANEL\$Stub").getMethod("getDefaultTransactionName", Int::class.java).invoke(null, VOLUME_CALL)
        val now = volumePanel()
        // بلا لوحة تُعاد له لا يُؤخذ منه شيء.
        (if (now == relay) system else now)?.takeIf { called == "volumeChanged" }?.also {
            systemVolume = it
            this.relay = relay
            val ours = asInterface(relay, VOLUME_PANEL)
            audio.call("setVolumeController", ours)
            // ما دامت اللوحة في علمه مخفية يعدّ كل ضغطة طلبًا لإظهارها، ولا يغيّر الصوت.
            audio.call("notifyVolumeControllerVisible", ours, true)
        }
    } catch (e: Exception) { // دوال مخفية كما في [picture].
        Log.w("harf", "volume not taken", e)
        null
    }

    @Synchronized
    override fun giveVolume() {
        val system = systemVolume ?: return
        systemVolume = null
        try {
            // قد تكون خدمة حرف الجديدة أخذتها، أو سجّلت واجهة النظام لوحة جديدة بعد تعطلها.
            if (volumePanel().let { it == null || it == relay }) audio.call("setVolumeController", asInterface(system, VOLUME_PANEL))
        } catch (e: Exception) {
            Log.w("harf", "volume not returned", e)
        }
    }

    override fun turnOff(restart: Boolean) { run("svc", "power", if (restart) "reboot" else "shutdown") }

    override fun screenshot() { run("input", "keyevent", "SYSRQ") }

    private fun shotOf(task: Int): Any? {
        if (!newPictures) return tasks.call("getTaskSnapshot", task)
        return pictures.javaClass.getMethod("getTaskSnapshot", Int::class.java, Int::class.java).invoke(pictures, task, SHARP)
    }

    private val pictures by lazy { Class.forName("android.window.TaskSnapshotManager").getMethod("getInstance").invoke(null)!! }

    private fun pixelsOf(shot: Any): HardwareBuffer =
        if (newPictures) (shot.javaClass.getMethod("wrapToBitmap").invoke(shot) as Bitmap).hardwareBuffer
        else shot.call("getHardwareBuffer") as HardwareBuffer

    private fun taskOf(packageName: String): Int? {
        // نسخة العمل أو المجلد الآمن من التطبيق نفسه لا تظهر صورتها هنا.
        val user = Binder.getCallingUid() / 100_000
        val recent = tasks.call("getRecentTasks", 60, ActivityManager.RECENT_IGNORE_UNAVAILABLE, user)!!.call("getList") as List<*>
        val task = recent.filterNotNull().firstOrNull { it.field("userId") == user && (it.field("baseIntent") as Intent).component?.packageName == packageName }
        return task?.field("taskId") as Int?
    }

    private val nets by lazy { ShellNets() }

    /** بلا رسالة الخطأ: لا يصل إلى السجل اسم شبكة ولا جهاز ولا كلمة مرور. */
    private fun <T> tried(refused: T, what: ShellNets.() -> T): T = try {
        nets.what()
    } catch (e: Exception) { // دوال مخفية كما في [picture].
        Log.w("harf", "nets: ${(e as? InvocationTargetException)?.targetException?.javaClass ?: e.javaClass}")
        refused
    }

    override fun nets(scan: Boolean): List<Net>? = tried(null) { nets(scan) }
    override fun join(id: Int, ssid: String, security: Int, key: String?) = tried(false) { join(id, ssid, security, key) }
    override fun forget(id: Int) = tried(false) { forget(id) }
    override fun leave(ssid: String) = tried(false) { leave(ssid) }
    override fun paired(): List<Paired>? = tried(null) { paired() }
    override fun link(address: String, on: Boolean) = tried(false) { link(address, on) }

    private fun Any.field(name: String): Any? = javaClass.getField(name).get(this)

    companion object {
        const val PIXELS = "pixels"
        const val COLORS = "colors"
    }
}

/** المعطيات التي تزيدها نسخة من أندرويد أو سامسونج في آخر الدالة خيارات منطقية تُترك مطفأة. */
internal fun Any.call(name: String, vararg given: Any?): Any? {
    val method = javaClass.methods.first { it.name == name && it.parameterCount >= given.size }
    return method.invoke(this, *given, *arrayOfNulls<Any?>(method.parameterCount - given.size).apply { fill(false) })
}
