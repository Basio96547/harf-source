package app.harf.launcher

import android.app.Activity
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Process
import android.provider.Settings
import androidx.core.content.edit

/**
 * وضع الأمان: حرف هو الشاشة الرئيسية، فإن أغلقه عطل مرتين متتاليتين عند بدئه بقي الجوال بلا شاشة.
 * عندها لا يُشغَّل شيء مما قد يكون السبب، وتظهر [SafeHome] حتى «أعد المحاولة» أو تحديث حرف.
 * يُعرف ذلك من سجل النظام لا من عدّاد عندنا: العدّاد لا يرى عطل المكتبات ولا التجمّد، ويخلطهما بالإيقاف وإعادة التشغيل.
 */

/** عطل قبل هذه المدة من بدء العملية عطل بدء. */
private const val STARTUP_MS = 60_000L
/** أبعد من هذا بين العطلين، أو منذ آخرهما، فليسا متتاليين. */
private const val CLOSE_MS = 10 * 60_000L
private const val RUNS = 16

/** عملية انتهت من عمليات حرف: أي تثبيت، ومتى بدأت وانتهت، وهل أنهاها عطل. */
data class Run(val build: Long, val started: Long, val died: Long, val crashed: Boolean)

/** [retried] متى ضُغط «أعد المحاولة»، وصفر إن لم يُضغط: عطل البدء بعده مباشرة يكفي مرة. */
fun mustBeSafe(runs: List<Run>, build: Long, retried: Long, now: Long): Boolean {
    val crashes = runs.filter { it.build == build && it.started >= retried }.sortedByDescending { it.died }
        // ما أُنهي مبكرًا لغير عطل (إيقاف أو ذاكرة) لا يُحسب ولا يقطع التتالي، وما عاش طويلًا يقطعه.
        .filter { it.crashed || it.died - it.started >= STARTUP_MS }
        .takeWhile { it.crashed && it.died - it.started < STARTUP_MS }
    val last = crashes.firstOrNull() ?: return false
    if (now - last.died > CLOSE_MS) return false
    if (retried > 0 && last.started - retried < STARTUP_MS) return true
    val before = crashes.getOrNull(1) ?: return false
    return last.died - before.died <= CLOSE_MS
}

private val Context.safety get() = getSharedPreferences("safe", Context.MODE_PRIVATE)
/** يتغير مع كل تثبيت ولو بالرقم نفسه. */
private val Context.build get() = packageManager.getPackageInfo(packageName, 0).lastUpdateTime

/** أول ما يعمل في العملية. ويترك في سجل النظام متى بدأت، فيُعرف لاحقًا كم عاشت. */
fun Context.startsSafe(): Boolean {
    val system = getSystemService(ActivityManager::class.java)
    val build = build
    val now = System.currentTimeMillis()
    system.setProcessStateSummary("$build $now".toByteArray())
    val next = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        // نافذة «توقف التطبيق» قد تبقى دقائق، والنظام يكتب وقت إغلاقها، فيبدو تشغيلًا طويلًا. فيُترك له وقت العطل نفسه.
        try { system.setProcessStateSummary("$build $now ${System.currentTimeMillis()}".toByteArray()) } catch (_: RuntimeException) { }
        next?.uncaughtException(thread, error)
    }
    if (safety.getLong("safe", 0) == build) return true
    val runs = system.getHistoricalProcessExitReasons(packageName, 0, RUNS).filter { it.processName == packageName }.mapNotNull(::runOf)
    if (!mustBeSafe(runs, build, safety.getLong("retried", 0), now)) return false
    safety.edit(commit = true) { putLong("safe", build) }
    return true
}

private fun runOf(exit: ApplicationExitInfo): Run? {
    val crashed = exit.reason == ApplicationExitInfo.REASON_CRASH || exit.reason == ApplicationExitInfo.REASON_CRASH_NATIVE || exit.reason == ApplicationExitInfo.REASON_ANR
    return runOf(exit.processStateSummary?.decodeToString().orEmpty(), exit.timestamp, crashed)
}

/** [summary] ما تركته العملية: التثبيت ومتى بدأت، ومتى تعطلت إن تعطلت. وnull لما لم يتركه حرف. */
fun runOf(summary: String, ended: Long, crashed: Boolean): Run? {
    val left = summary.split(' ').map { it.toLongOrNull() ?: return null }
    return if (left.size < 2) null else Run(left[0], left[1], left.getOrNull(2) ?: ended, crashed)
}

/** ما قد يبقى في الجوال من قبل العطل. منع الواجهة يزول وحده مع العملية. */
fun Harf.standDown() {
    powerButton.reset()
    val shell = getSharedPreferences("shell", Context.MODE_PRIVATE)
    if (shell.getBoolean("popups", false) && mayWriteSettings) {
        Settings.Global.putInt(contentResolver, SYSTEM_POPUPS, 1)
        shell.edit { putBoolean("popups", false) }
    }
}

/** فُتح وضع الأمان منذ آخر تثبيت، للتقرير. */
val Context.wentSafe get() = safety.getLong("safe", 0) == build || safety.getLong("entered", 0) == build

/** يبدأ حرف من جديد بعملية نظيفة. */
fun Activity.tryAgain() {
    safety.edit(commit = true) {
        putLong("entered", build)
        putLong("retried", System.currentTimeMillis())
        remove("safe")
    }
    // بلا اسم الشاشة: باسمها يفتحها النظام في مهمة عادية بجانب الرئيسية، فتصير اثنتين.
    startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    Process.killProcess(Process.myPid())
}
