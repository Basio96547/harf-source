package app.harf.launcher

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.core.content.edit
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/** الحركات التي تُعد إطاراتها. أندرويد يقيس نوافذ الشاشات وحدها، فلا يقيس ما يُرسم فوق التطبيقات كالجزيرة والسحب من الأسفل. */
enum class Move(val label: String) {
    Pages("التنقل بين الصفحات"),
    Open("فتح تطبيق والرجوع منه"),
    Panel("اللوحة في الرئيسية"),
    Drawer("درج التطبيقات"),
    Shade("اللوحة فوق التطبيقات"),
    Switcher("آخر التطبيقات"),
    Lock("شاشة القفل"),
}

/** إطارات حركة: كم رُسم منها، وكم تأخر عن الموعد الذي أعطاه النظام له، وأبطؤها. */
class FrameCount(all: Int = 0, late: Int = 0, worst: Int = 0) {
    var all = all; private set
    var late = late; private set
    /** بأجزاء الألف من الثانية. */
    var worst = worst; private set

    /** [took] و[allowed] بالنانوثانية. */
    fun add(took: Long, allowed: Long) {
        all++
        if (took > allowed) late++
        worst = maxOf(worst, (took / 1_000_000).toInt())
    }

    override fun toString() = "$all $late $worst"
}

/** أعداد [version] وحدها: مقارنة نسختين في عدد واحد لا تقول أيهما أسرع. */
fun Map<Move, FrameCount>.toText(version: Long) = (listOf("$version") + map { (move, count) -> "${move.name} $count" }).joinToString("\n")

fun framesIn(text: String?, version: Long): Map<Move, FrameCount> {
    val lines = text?.split('\n').orEmpty()
    if (lines.firstOrNull() != "$version") return emptyMap()
    return lines.drop(1).mapNotNull { line ->
        val parts = line.split(' ')
        val move = Move.entries.find { it.name == parts[0] } ?: return@mapNotNull null
        val (all, late, worst) = parts.drop(1).mapNotNull(String::toIntOrNull).takeIf { it.size == 3 } ?: return@mapNotNull null
        move to FrameCount(all, late, worst)
    }.toMap()
}

/** يعدّ إطارات الحركات أثناء الاستعمال نفسه، فيقول [reportText] أيها يتقطع. أعداد فقط: لا اسم تطبيق ولا وقت. */
object Frames {
    private val counts = HashMap<Move, FrameCount>()
    private var loaded = false
    private val worker by lazy { Handler(HandlerThread("harf frames", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }.looper) }

    /** ما يتحرك في الرئيسية الآن. يكتبه خيط الرسم ويقرؤه خيط العدّ. */
    @Volatile var home: Move? = null

    @Synchronized
    fun now(context: Context): Map<Move, FrameCount> {
        if (!loaded) counts += framesIn(prefs(context).getString("frames", null), context.version)
        loaded = true
        return HashMap(counts)
    }

    @Synchronized
    private fun add(move: Move, took: Long, allowed: Long) = counts.getOrPut(move, ::FrameCount).add(took, allowed)

    /** [move] تُسأل مع كل إطار، وnull لما لا يُعد. */
    fun watch(activity: ComponentActivity, move: () -> Move?) {
        val listener = Window.OnFrameMetricsAvailableListener { _, frame, _ ->
            // أول إطار في نافذة جديدة بناء لها لا حركة، وأندرويد نفسه يستثنيه.
            if (frame.getMetric(FrameMetrics.FIRST_DRAW_FRAME) != 1L) move()?.let { add(it, frame.getMetric(FrameMetrics.TOTAL_DURATION), frame.getMetric(FrameMetrics.DEADLINE)) }
        }
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                // المحفوظ يُقرأ قبل أول إطار، وإلا حلّ محل ما عُدّ قبله.
                worker.post { now(activity.applicationContext) }
                activity.window.addOnFrameMetricsAvailableListener(listener, worker)
            }

            override fun onStop(owner: LifecycleOwner) {
                activity.window.removeOnFrameMetricsAvailableListener(listener)
                worker.post { save(activity.applicationContext) }
            }
        })
    }

    @Synchronized
    private fun save(context: Context) {
        val text = now(context).toText(context.version)
        prefs(context).edit { putString("frames", text) }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("report", Context.MODE_PRIVATE)
}

val Context.version get() = packageManager.getPackageInfo(packageName, 0).longVersionCode
