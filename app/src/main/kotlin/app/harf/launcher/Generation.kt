package app.harf.launcher

import android.media.AudioManager
import android.os.SystemClock
import android.telephony.SubscriptionManager
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** جيل شبكة الجوال كما يُكتب في الشريط العلوي. ومع [old] يُبحث عن 4G. */
enum class Generation(val label: String, val old: Boolean = false) {
    Second("2G", old = true), SecondPlus("2G+", old = true), Third("3G", old = true), ThirdPlus("3G+", old = true),
    Fourth("4G"), FourthPlus("4G+"), Fifth("5G"), FifthPlus("5G+"),
}

/** [type] ما يتصل به الجوال، و[shown] ما تريد الشركة أن يُعرض بدله: 4G+ و5G فوق شبكة 4G لا يُعرفان إلا منه. */
fun generationOf(type: Int, shown: Int): Generation? = when (shown) {
    TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO -> Generation.FourthPlus
    TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA -> Generation.Fifth
    TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> Generation.FifthPlus
    else -> when (type) {
        TelephonyManager.NETWORK_TYPE_GPRS, TelephonyManager.NETWORK_TYPE_GSM -> Generation.Second
        TelephonyManager.NETWORK_TYPE_EDGE -> Generation.SecondPlus
        TelephonyManager.NETWORK_TYPE_UMTS, TelephonyManager.NETWORK_TYPE_TD_SCDMA -> Generation.Third
        TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA, TelephonyManager.NETWORK_TYPE_HSPA, TelephonyManager.NETWORK_TYPE_HSPAP -> Generation.ThirdPlus
        TelephonyManager.NETWORK_TYPE_LTE -> Generation.Fourth
        TelephonyManager.NETWORK_TYPE_NR -> Generation.Fifth
        else -> null // بلا شبكة، أو المكالمات عبر الواي فاي.
    }
}

private fun bits(vararg types: Int) = types.fold(0L) { all, type -> all or (1L shl type - 1) }
private val THIRD = bits(
    TelephonyManager.NETWORK_TYPE_UMTS, TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA,
    TelephonyManager.NETWORK_TYPE_HSPA, TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_TD_SCDMA,
)
private val SECOND = bits(TelephonyManager.NETWORK_TYPE_GPRS, TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_GSM)

/** ما اخترتَه في إعدادات الجوال بلا 3G. وnull إن لم يكن فيه 4G يُبحث عنها، أو 3G يُبعد، أو 2G تصل عليها المكالمة أثناء البحث. */
fun withoutThird(allowed: Long): Long? =
    (allowed and THIRD.inv()).takeIf { it != allowed && allowed and bits(TelephonyManager.NETWORK_TYPE_LTE) != 0L && allowed and SECOND != 0L }

private const val SETTLE_MS = 15_000L
private const val FIRST_MS = 60_000L
private const val MOST_MS = 30 * 60_000L
/** بقي على 4G هذه المدة: المكان تغيّر أو نفع البحث، فلا يُحسب ما فشل قبلها. */
private const val HELD_MS = 10 * 60_000L
private const val LOOK_MS = 5_000L

/** البحث يبطئ البيانات ثواني، فيتباعد ما دام لا ينفع. */
fun seekWait(misses: Int) = minOf(FIRST_MS shl misses.coerceAtMost(10), MOST_MS)

/**
 * 4G أولًا: يبقى الجوال أحيانًا على 3G لأن إشارتها أقوى، و4G موجودة. فيُبعد 3G لحظات عبر Shizuku ليبحث الجوال عن غيرها، ثم يعود كل شيء مسموحًا.
 * تبقى 2G مسموحة أثناء البحث، و3G بعده: حيث لا تمر المكالمات على 4G لا يرن الجوال بدونهما.
 */
class FourthFirst(private val app: Harf) {
    private val prefs = app.getSharedPreferences("generation", 0)
    private var misses = 0
    private var next = 0L
    private var foundAt = 0L

    /** لا يُبحث إلا وأنت تستعمل بيانات الجوال والشاشة مضيئة: غير ذلك تعب للبطارية بلا فائدة. */
    private fun wanted() = Shell.ready && app.vm.options.fourthFirst &&
        app.status.run { seen && data && !plane && generation?.old == true }

    suspend fun run() = coroutineScope {
        launch { snapshotFlow { Shell.ready }.collectLatest { if (it) settle() } }
        snapshotFlow(::wanted).collectLatest { wanted ->
            if (!wanted) return@collectLatest
            if (foundAt > 0 && SystemClock.elapsedRealtime() - foundAt > HELD_MS) { misses = 0; next = 0 }
            foundAt = 0
            delay(SETTLE_MS)
            while (true) {
                delay(next - SystemClock.elapsedRealtime())
                if (app.audio.mode != AudioManager.MODE_NORMAL || app.isRinging || Notes.ringing.isNotEmpty()) { delay(LOOK_MS); continue }
                // يتغيّر الجيل أثناء البحث فيُلغى هذا، ولا يجوز أن يُترك بلا إعادة.
                withContext(NonCancellable) { seek() }
            }
        }
    }

    private suspend fun seek() {
        next = SystemClock.elapsedRealtime() + seekWait(misses++)
        val sub = SubscriptionManager.getActiveDataSubscriptionId()
        if (sub == SubscriptionManager.INVALID_SUBSCRIPTION_ID || !settle()) return
        val allowed = Shell.generations(sub) ?: return
        val without = withoutThird(allowed) ?: return
        // يُكتب قبل التغيير: إن انطفأ الجوال أثناء البحث أعادها حرف حين يعود.
        withContext(Dispatchers.IO) { prefs.edit(commit = true) { putInt("sub", sub); putLong("allowed", allowed) } }
        val found = Shell.seek(sub, allowed, without)
        if (found) foundAt = SystemClock.elapsedRealtime()
        prefs.edit { putInt("tries", tries + 1); if (found) putInt("finds", finds + 1) }
        settle()
    }

    val tries get() = prefs.getInt("tries", 0)
    val finds get() = prefs.getInt("finds", 0)

    /** يتأكد أن ما اخترتَه في إعدادات الجوال عاد كما كان. false إن بقي ناقصًا. */
    suspend fun settle(): Boolean {
        val allowed = prefs.getLong("allowed", 0)
        if (allowed == 0L) return true
        val sub = prefs.getInt("sub", 0)
        if (Shell.generations(sub) != allowed) Shell.allow(sub, allowed)
        val back = Shell.generations(sub) == allowed
        if (back) prefs.edit { remove("allowed"); remove("sub") }
        return back
    }
}
