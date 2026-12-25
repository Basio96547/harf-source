package app.harf.launcher

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** أقدم ما يُحفظ من الفتحات، نحو شهر من الاستعمال. */
private const val KEPT = 2_000

/** عاداتك في فتح التطبيقات: سجلها في ملف خاص بحرف، وما يُتوقع فتحه الآن. لا يخرج منها شيء من الجوال. */
object Habits {
    /** أسماء الحزم، الأرجح أولًا. */
    var order by mutableStateOf<List<String>>(emptyList())
        private set
    /** أين حُسب الترتيب، أو لماذا تعذّر على معالج الذكاء. */
    var origin by mutableStateOf("")
        private set

    private val turn = Mutex()
    private var openings: List<Opening>? = null
    private var net: HabitNet? = null
    private var npu: Npu? = null
    /** مكتبة لم تُحمَّل لن تُحمَّل قبل إعادة تشغيل حرف. */
    private var missing: String? = null

    suspend fun update(context: Context, apps: List<AppEntry>) = withContext(Dispatchers.Default) {
        turn.withLock {
            if (!context.mayReadUsage) {
                order = emptyList()
                return@withLock
            }
            val known = openings ?: context.savedOpenings()
            val fresh = context.openingsSince(known.lastOrNull(), apps)
            val all = (known + fresh).takeLast(KEPT)
            openings = all
            if (fresh.isNotEmpty()) context.openingsFile.writeText(all.joinToString("\n") { "${it.time} ${it.app}" })
            if (all.isEmpty()) return@withLock
            val net = net?.takeIf { fresh.isEmpty() } ?: HabitNet(all).also { net = it }
            rank(context, net)
        }
    }

    /**
     * أيّهما أصدق على سجل هذا الجوال، الشبكة أم الأكثر فتحًا؟ للتقرير وحده ولا يغيّر الترتيب،
     * فيُحسب حين يُفتح. [apps] ما يمكن أن يظهر في الشريط.
     */
    suspend fun accuracy(context: Context, apps: List<AppEntry>): Accuracy? = withContext(Dispatchers.Default) {
        // القفل لأخذ السجل وحده، فلا ينتظر الشريط انتهاء القياس.
        val log = turn.withLock { openings }.takeIf { context.mayReadUsage } ?: return@withContext null
        val shown = apps.filter { it.user == Process.myUserHandle() }.map { it.component.packageName }.toSet()
        accuracyOf(judge(log, shown, COLUMNS))
    }

    /** الترتيب من معالج الذكاء وحده. وإن تعذّر لا تُحسب الشبكة على غيره، بل يبقى الأكثر فتحًا أولًا. */
    private fun rank(context: Context, net: HabitNet) {
        fun mostOpened(reason: String?) {
            order = net.apps
            origin = "الأكثر فتحًا، فمعالج الذكاء NPU لم يعمل: ${reason.orEmpty().trim().take(110)}"
        }
        missing?.let { return mostOpened(it) }
        // عطل داخل مكتبات المعالج يغلق اللانشر نفسه، فبعد مرتين متتاليتين لا تُعاد المحاولة حتى التحديث التالي.
        val crashes = context.getSharedPreferences("npu", Context.MODE_PRIVATE)
        val version = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toString()
        val starting = npu == null
        if (starting) {
            val before = crashes.getInt(version, 0)
            if (before >= 2) return mostOpened("أغلق حرفًا مرتين")
            crashes.edit(commit = true) { putInt(version, before + 1) }
            mostOpened("لم يُجب بعد")
        }
        try {
            val scores = (npu ?: Npu(context).also { npu = it }).scores(net.context(System.currentTimeMillis() / 1000), net.weights)
            order = net.apps.indices.sortedByDescending { scores.of[it].toInt() and 0xFFFF }.map(net.apps::get)
            origin = String.format(Locale.US, "حسبها معالج الذكاء NPU في %s خلال %.1f م.ث", Build.SOC_MODEL, scores.millis)
        } catch (e: OrtException) {
            npu = null
            mostOpened(loggedReason() ?: e.message)
        } catch (e: LinkageError) {
            missing = (e.cause ?: e).message.orEmpty()
            mostOpened(missing)
        }
        if (starting) crashes.edit { remove(version) }
    }
}

private class Npu(context: Context) {
    private val environment = OrtEnvironment.getEnvironment()
    private val session = npuSession(context.asset("habit.onnx"))

    class Scores(val of: ShortArray, val millis: Double)

    fun scores(input: ByteBuffer, weights: ByteBuffer): Scores = tensor(input, 1, NET_INPUTS).use { context ->
        tensor(weights, NET_INPUTS, NET_APPS).use { learned ->
            val start = System.nanoTime()
            session.run(mapOf("context" to context, "weights" to learned)).use { result ->
                val millis = (System.nanoTime() - start) / 1e6
                Scores(ShortArray(NET_APPS).also { (result[0] as OnnxTensor).shortBuffer.get(it) }, millis)
            }
        }
    }

    private fun tensor(bytes: ByteBuffer, rows: Int, columns: Int) =
        OnnxTensor.createTensor(environment, bytes, longArrayOf(rows.toLong(), columns.toLong()), OnnxJavaType.UINT8)
}

/** سبب فشل المعالج تكتبه مكتبة ONNX في سجل النظام وحده، ورسالة خطئها عامة. والتطبيق يقرأ سجله هو بلا إذن. */
fun loggedReason(): String? = try {
    ProcessBuilder("logcat", "-d", "-v", "raw", "--pid=${Process.myPid()}", "onnxruntime:E", "*:S").start().inputStream.bufferedReader()
        .useLines { lines -> lines.lastOrNull { REASON in it } }?.substringAfter(REASON)
} catch (_: IOException) {
    null
}

private const val REASON = "SetupBackend failed"

/** في مجلد لا ينسخه أندرويد احتياطيًا إلى السحابة. */
private val Context.openingsFile get() = File(noBackupFilesDir, "openings")

private fun Context.savedOpenings(): List<Opening> = if (!openingsFile.exists()) emptyList() else openingsFile.readLines().mapNotNull { line ->
    val (time, app) = line.split(' ').takeIf { it.size == 2 } ?: return@mapNotNull null
    time.toLongOrNull()?.let { Opening(it, app) }
}

/** أندرويد يحتفظ بالأحداث أيامًا قليلة. والرجوع إلى التطبيق نفسه بعد قليل ليس فتحة جديدة. */
private fun Context.openingsSince(last: Opening?, apps: List<AppEntry>): List<Opening> {
    val mine = apps.filter { it.user == Process.myUserHandle() }.map { it.component.packageName }.toSet()
    val events = getSystemService(UsageStatsManager::class.java)
        .queryEvents(((last?.time ?: 0) + 1) * 1000, System.currentTimeMillis()) ?: return emptyList()
    val event = UsageEvents.Event()
    var previous = last
    return buildList {
        while (events.getNextEvent(event)) {
            if (event.eventType != UsageEvents.Event.ACTIVITY_RESUMED || event.packageName !in mine) continue
            val time = event.timeStamp / 1000
            if (event.packageName == previous?.app && time - previous.time <= CHAIN_SECONDS) continue
            previous = Opening(time, event.packageName).also(::add)
        }
    }
}
