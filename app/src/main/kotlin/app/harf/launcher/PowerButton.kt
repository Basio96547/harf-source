package app.harf.launcher

import android.app.role.RoleManager
import android.os.Handler
import android.os.Looper
import android.os.RemoteException
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** `Settings.Global.POWER_BUTTON_SHORT_PRESS`: ما يفعله النظام عند ضغط زر التشغيل ضغطة قصيرة. */
const val POWER_SETTING = "power_button_short_press"
private const val DO_NOTHING = 0
/** يقفل والشاشة مضيئة. وعلى شاشة القفل يطفئ. */
private const val LOCK_OR_SLEEP = 6
private const val CONFIRM_MS = 5_000L

/** ما يُكتب ليعود الزر كما كان. لا يُكتب ما يعطّله أبدًا: عندها قيمة النظام نفسه. */
fun powerBack(was: String?) = was?.takeIf { it.toIntOrNull() != DO_NOTHING }

/**
 * زر التشغيل يخفت الشاشة بدل أن يطفئها. لا يوصله أندرويد إلى أي تطبيق، فيخبر به [ShellService]، ويتغير ما يفعله النظام معه:
 * خارج القفل يقفل فقط، وعلى شاشة قفل حرف لا يفعل شيئًا فينوّرها حرف أو يخفتها.
 * اختياري، ويعود الزر إلى أصله كلما غاب Shizuku أو بدأ حرف من جديد، فلا يبقى معطلًا.
 */
class PowerButton(private val app: Harf) {
    private val prefs = app.getSharedPreferences("power", 0)
    private val writes = CoroutineScope(Dispatchers.IO.limitedParallelism(1))
    private val main = Handler(Looper.getMainLooper())
    private val scope = MainScope()

    var on by mutableStateOf(prefs.getBoolean("on", false))
        private set
    /** شاشة قفل حرف هي الظاهرة والجوال مقفل. */
    var onLock = false
        set(new) { if (field != new) { field = new; refresh() } }
    private var written: Int? = null
    private var counts = false
    private var misses = 0

    private val presses = object : IPowerPress.Stub() {
        override fun power(down: Boolean) {
            main.post {
                // الضغطة التي أيقظت الشاشة ليست له. ولا يُسأل هل الجوال مقفل، فقد يسبق قفل النظام وصولَ الضغطة إلى هنا.
                if (down) counts = written != null && app.isAwake
                else if (counts) app.powerPressed()
            }
        }
    }

    /** عند بدء حرف وإطفاء الجوال، فقد يبقى ما كُتب سابقًا. */
    fun reset() { if (on) write(null) }

    private var shell: IShell? = null
    private var reads = false

    /** null حين ينقطع Shizuku. */
    fun connect(to: IShell?) {
        shell = to
        reads = false
        refresh()
        if (to != null) scope.launch { watch(to) }
    }

    /** يُبلَّغ [ShellService] قبل أي تغيير، فيعرف كيف يعيد الزر إلى أصله إن اختفى حرف. */
    private suspend fun watch(to: IShell) {
        val was = powerBack(prefs.getString("was", null))
        val changes = on
        val answer = withContext(Dispatchers.IO) { try { to.watchPower(presses, changes, was) } catch (_: RemoteException) { false } }
        if (shell !== to) return
        reads = answer
        refresh()
    }

    fun refresh() {
        val may = on && reads && app.mayWriteSettings && app.vm.lockScreen && app.vm.staysDim && !app.dimmer.saving &&
            app.keyguard.isDeviceSecure && app.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)
        val wanted = if (!may) null else if (onLock) DO_NOTHING else LOCK_OR_SLEEP
        if (wanted != written) write(wanted)
    }

    /** يحتاج Shizuku، ومنه الإذن بتغيير الإعداد. */
    suspend fun toggle() {
        if (!on) {
            if (!app.mayWriteSettings) Shell.allowSettings(app)
            if (!app.mayWriteSettings) return app.toast("لم يسمح الجوال بتغيير زر التشغيل")
            prefs.edit { putString("was", Shell.powerButton()) }
        }
        on = !on
        prefs.edit { putBoolean("on", on) }
        shell?.let { watch(it) } ?: refresh()
        if (on && !reads) app.toast("تعذّرت قراءة زر التشغيل في هذا الجوال")
    }

    /** يطفئ الخيار ويعيد ما كان في الجوال، ثم يقرؤه. */
    suspend fun restore(): Restored {
        if (!prefs.contains("on")) return Restored.Untouched
        val target = powerBack(prefs.getString("was", null))
        val before = read()
        val wasOn = on
        on = false
        prefs.edit { putBoolean("on", false) }
        shell?.let { watch(it) }
        written = null
        // أطفأتَه من قبل ولم يبقَ من قيمتيه شيء: ما في الزر الآن اختيارك.
        if (!wasOn && before?.second?.toIntOrNull().let { it != DO_NOTHING && it != LOCK_OR_SLEEP }) return Restored.Untouched
        write(null).join()
        val after = read() ?: return Restored.Unknown
        return if (after.second == target) Restored.Back else Restored.Still
    }

    /** القيمة الآن داخل زوج، وnull إن تعذّرت قراءتها: أندرويد قد يمنع التطبيق من قراءة إعداد مخفي. */
    private suspend fun read(): Pair<Boolean, String?>? =
        if (shell != null) true to Shell.powerButton()
        else try { true to Settings.Global.getString(app.contentResolver, POWER_SETTING) } catch (_: SecurityException) { null }

    /** قد لا يفهم نظام الشركة الأمر بالقفل. لا تبقى شاشة قفل حرف فوق جوال مفتوح: ينام الجوال فيُقفل، وإن تكرر عاد الزر إلى أصله. */
    suspend fun confirmLock() {
        val done = withTimeoutOrNull(CONFIRM_MS) { while (app.isAwake && !app.keyguard.isKeyguardLocked) delay(30) }
        if (done != null) { misses = 0; return }
        if (++misses == 2 && on) {
            misses = 0
            toggle()
            app.toast("هذا الجوال لا يقفل والشاشة مضيئة، فعاد زر التشغيل كما كان")
        }
        sleep()
    }

    suspend fun sleep() = withContext(Dispatchers.IO) { try { shell?.sleep() } catch (_: RemoteException) { } }

    /** null يعيد ما كان في الجوال قبل حرف. */
    private fun write(value: Int?): Job {
        written = value
        val text = value?.toString() ?: powerBack(prefs.getString("was", null))
        return writes.launch {
            try { Settings.Global.putString(app.contentResolver, POWER_SETTING, text) } catch (_: SecurityException) { }
        }
    }
}
