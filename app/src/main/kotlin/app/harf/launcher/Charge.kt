package app.harf.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.Executors

private const val CHARGING_MS = 4_000L
private const val LOW_MS = 9_000L
private const val SAVED_MS = 900L
private val LOW_LEVELS = listOf(15, 5)

/** ما يظهر في [Island] حين يبدأ الشحن أو تنزل البطارية إلى 15% و5%. [fullIn] ما بقي حتى تمتلئ، إن عرفه الجوال. */
class PowerMoment(val level: Int, val charging: Boolean, val fullIn: Long?) {
    val text get() = if (!charging) "البطارية توشك أن تنفد" else fullText(level, fullIn)
}

fun fullText(level: Int, fullIn: Long?) = if (level >= 100) "اكتمل الشحن" else if (fullIn == null) "يشحن" else "يمتلئ بعد ${spanText(fullIn)}"

data class Battery(val level: Int, val plugged: Boolean)

enum class BatteryNews { Plugged, Low }

/** ما تغير بين قراءتين. ولو انخفضت وحرف لا ينظر، فالخبر عند أول نظرة. */
fun batteryNews(was: Battery?, now: Battery): BatteryNews? = when {
    was == null -> null
    now.plugged -> if (was.plugged) null else BatteryNews.Plugged
    LOW_LEVELS.any { now.level <= it && was.level > it } -> BatteryNews.Low
    else -> null
}

/** ينظر إلى البطارية والشاشة مضيئة وحدها، والنظام هو من يخبره بتغيرها. */
class Charge(private val context: Context) {
    /** كم بقي حتى تمتلئ، ولا يعرفه الجوال إلا بعد دقائق من الشحن. */
    var fullIn by mutableStateOf<Long?>(null)
        private set
    private var last: Battery? = null
    private var watching = false
    private val main = Handler(Looper.getMainLooper())
    private val calls = Executors.newSingleThreadExecutor()
    private val pass = Runnable { Live.power = null }

    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            changed(Battery(level, intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0))
        }
    }

    fun watch(on: Boolean) {
        if (on == watching) return
        watching = on
        if (on) context.registerReceiver(changes, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) else {
            context.unregisterReceiver(changes)
            main.removeCallbacks(pass)
            pass.run()
        }
    }

    private fun changed(now: Battery) {
        val news = batteryNews(last, now)
        last = now
        // سُحب الشاحن.
        if (!now.plugged) { fullIn = null; if (Live.power?.charging == true) pass.run() }
        if (!now.plugged && news == null) return
        calls.execute {
            val left = if (now.plugged) context.getSystemService(BatteryManager::class.java).computeChargeTimeRemaining().takeIf { it > 0 } else null
            main.post {
                if (last?.plugged != now.plugged || !watching) return@post
                fullIn = left
                if (news == null) return@post
                Live.power = PowerMoment(now.level, now.plugged, left)
                main.removeCallbacks(pass)
                main.postDelayed(pass, if (now.plugged) CHARGING_MS else LOW_MS)
            }
        }
    }
}

/** بإذن الإعدادات يعمل التوفير فورًا، وإلا فمن صفحته. وإن لم يستجب الجوال فُتحت الصفحة أيضًا. */
fun Context.savePower() {
    fun page() = tryStart(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "تعذّر فتح الإعدادات")
    if (!mayWriteSettings) return page()
    Settings.Global.putInt(contentResolver, "low_power", 1)
    Handler(Looper.getMainLooper()).postDelayed({ if (!getSystemService(PowerManager::class.java).isPowerSaveMode) page() }, SAVED_MS)
}
