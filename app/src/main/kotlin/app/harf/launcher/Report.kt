package app.harf.launcher

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.content.edit
import java.io.FileNotFoundException
import kotlin.time.measureTime
import kotlin.time.measureTimedValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** ما لا يعرفه إلا من يجرّبه بيده على الجوال. الأسماء تُحفظ، فلا يُعاد تسميتها. */
enum class Check(val label: String, val detail: String) {
    Call("مكالمة واردة", "وأنت داخل تطبيق: رنّت وظهرت شاشتها"),
    Alarm("المنبه", "وأنت داخل تطبيق: رنّ وظهرت شاشته"),
    Finger("البصمة", "تفتح من شاشة قفل حرف"),
    Power("زر التشغيل", "يخفت الشاشة ولا يطفئها، ويعيدها بلا سواد"),
    Down("السحب من أعلى", "داخل تطبيق: تنزل لوحة حرف لا لوحة سامسونج"),
    Volume("لوحة الصوت", "داخل تطبيق: زر الصوت يُظهر لوحة حرف لا لوحة سامسونج"),
    Up("السحب من أسفل", "الرئيسية وآخر التطبيقات من حرف لا من سامسونج"),
    Wifi("شبكة بكلمة مرور", "اتصال جديد من قائمة الواي فاي في اللوحة"),
    Bluetooth("البلوتوث", "وصل جهاز وفصله من اللوحة"),
    Split("تقسيم الشاشة", "من بطاقة في آخر التطبيقات"),
    Float("النافذة العائمة", "من بطاقة في آخر التطبيقات"),
    Close("إغلاق تطبيق", "برفع بطاقته من آخر التطبيقات"),
    Kept("التطبيقات القديمة", "تطبيق تركته أكثر من ساعة يعود كما كان"),
    Lens("مكان الجزيرة", "تغطي فتحة الكاميرا تمامًا"),
    Mic("الميكروفون", "يكتب في اللوحة ما تقوله"),
}

/** جواب [Check] والنسخة التي جُرّب فيها: قد يصلح في نسخة ما كان معطلًا قبلها. */
data class Answer(val works: Boolean, val version: String) {
    override fun toString() = "$works $version"
}

fun answerIn(text: String?): Answer? {
    val (works, version) = text?.split(' ')?.takeIf { it.size == 2 } ?: return null
    return Answer(works.toBooleanStrictOrNull() ?: return null, version)
}

class Answers(context: Context) {
    private val prefs = context.getSharedPreferences("report", Context.MODE_PRIVATE)
    private val version = context.versionName
    private val given = mutableStateMapOf<Check, Answer>().apply { for (check in Check.entries) answerIn(prefs.getString(check.name, null))?.let { put(check, it) } }

    operator fun get(check: Check) = given[check]
    val all: Map<Check, Answer> get() = given

    /** الضغط على الجواب نفسه يمحوه. */
    fun toggle(check: Check, works: Boolean) {
        val answer = Answer(works, version).takeIf { it != given[check] }
        if (answer == null) given -= check else given[check] = answer
        prefs.edit { putString(check.name, answer?.toString()) }
    }
}

class Section(val title: String, val lines: List<String>)

/** ما يُنسخ، وهو نفسه ما يُعرض. */
fun reportText(version: String, sections: List<Section>, answers: Map<Check, Answer>): String {
    fun said(check: Check): String {
        val answer = answers[check] ?: return "${check.label}: لم يُجرَّب"
        return "${check.label}: ${if (answer.works) "يعمل" else "لا يعمل"}" + if (answer.version == version) "" else " (في ${answer.version})"
    }
    val all = sections + Section("بيدك", Check.entries.map(::said))
    return "تقرير حرف $version\n\n" + all.joinToString("\n\n") { part -> (listOf("[${part.title}]") + part.lines.map { "- $it" }).joinToString("\n") }
}

fun frameLines(counts: Map<Move, FrameCount>) = Move.entries.map { move ->
    val count = counts[move]?.takeIf { it.all > 0 } ?: return@map "${move.label}: لم تُستعمل بعد"
    "${move.label}: تأخر ${percent(count.late, count.all)}، وبسرعة 120Hz ${percent(count.fast, count.all)}، وأبطؤها ${count.worst} م.ث. الإطارات ${count.all}"
}

/** نسبة صغيرة لا تظهر صفرًا، فالصفر يعني أنه لم يتأخر شيء. */
private fun percent(part: Int, all: Int) = if (part == 0) "0%" else (part * 100f / all).let { if (it < 1) "أقل من 1%" else "${it.toInt()}%" }

/** ما يمنعه النظام الآن من واجهته، من `dumpsys statusbar`. الشاشة الأولى فيه هي شاشة الجوال. */
fun blockedIn(dump: String): Int? = Regex("mDisabled1=0x([0-9a-fA-F]+)").find(dump)?.groupValues?.get(1)?.toLongOrNull(16)?.toInt()

/** كيف جهّز أندرويد كود التطبيق ومتى، من `pm art dump`. */
fun compiledIn(dump: String): String? {
    val status = Regex("""\[status=([\w-]+)]""").find(dump)?.groupValues?.get(1) ?: return null
    val reason = Regex("""\[reason=([\w-]+)]""").find(dump)?.groupValues?.get(1)
    return if (reason == null) status else "$status ($reason)"
}

private val PARTS = listOf("لوحة النظام" to SYSTEM_SHADE, "إيماءاته السفلية" to SYSTEM_GESTURES, "ساعته وأيقوناته" to SYSTEM_MARKS)

/** [asked] ما طلب حرف منعه الآن، و[real] ما منعه النظام فعلًا، أو null إن لم يُعرف. */
fun blockLines(asked: Int, real: Int?) = PARTS.map { (name, flags) ->
    val wanted = asked and flags == flags
    val done = real?.let { it and flags == flags }
    "$name: " + when {
        done == null -> if (wanted) "طُلب منعها، ولا يُعرف جواب النظام" else "لم يُطلب منعها الآن"
        wanted && done -> "ممنوعة كما طلب حرف"
        wanted -> "طُلب منعها ورفض النظام"
        done -> "ممنوعة بلا طلب من حرف"
        else -> "لم يُطلب منعها الآن"
    }
}

fun lasted(millis: Long): String {
    val minutes = millis / 60_000
    return if (minutes < 60) "$minutes د" else "${minutes / 60} س و${minutes % 60} د"
}

/** يفتح كل نموذج ويسأله مرتين: الأولى تشمل فتحه، والثانية زمنه وحده. الجمل مصنوعة هنا، فلا يُقرأ إشعار ولا أمر منك. */
suspend fun Context.tryModels(vm: LauncherViewModel): Section {
    suspend fun lineOf(name: String, ask: suspend () -> Boolean): String = try {
        val before = Debug.getPss()
        val (right, first) = measureTimedValue { ask() }
        val next = measureTime { ask() }
        val grew = (Debug.getPss() - before) / 1024
        "$name: يعمل على NPU${if (right) "" else "، لكن جوابه خاطئ"}. أول مرة ${first.inWholeMilliseconds} م.ث، ثم ${next.inWholeMilliseconds} م.ث" + if (grew > 0) "، وزادت الذاكرة $grew MB" else ""
    } catch (e: NpuMissing) {
        "$name: لا يعمل. ${e.message}"
    }
    return withContext(Dispatchers.Default) {
        // ما صُنّف يُحفظ ولا يُسأل عنه النموذج ثانية، فلكل سؤال رقمه.
        var turn = SystemClock.uptimeMillis()
        val lines = listOf(
            lineOf("الأوامر") { Words.order(this@tryModels, "افتح الكاميرا").command == Command.Camera },
            lineOf("ملخص الإشعارات") { Words.summary(this@tryModels, listOf(Brief("", "نلتقي مساء اليوم عند الباب ${turn++}")), showCodes = true).isNotEmpty() },
        )
        val accuracy = vm.apps?.let {
            Habits.update(this@tryModels, it)
            Habits.accuracy(this@tryModels, vm.shownApps)
        }
        Section("النماذج", lines + "توقّع التطبيق: ${Habits.origin.ifEmpty { "لم يُحسب، وينقصه سجل التطبيقات أو أن تفتح تطبيقًا" }}" + accuracyLine(accuracy) + "الكلام: ${earLine()}")
    }
}

/** أرقام وحدها، بلا اسم تطبيق. */
fun accuracyLine(accuracy: Accuracy?) = "دقة التوقع: " + when {
    accuracy == null -> "لم تُقَس، فلا سجل"
    accuracy.openings < JUDGE_MIN -> "السجل لا يكفي بعد، ${accuracy.openings} من $JUDGE_MIN فتحة"
    else -> "الشبكة ${accuracy.net * 100 / accuracy.openings}% والأكثر فتحًا ${accuracy.most * 100 / accuracy.openings}% في ${accuracy.openings} فتحة"
}

/** لا يُفتح نموذج الكلام هنا، فشرطه أن يعمل مع الميكروفون وحده. يُقال ما حدث حين استعملته. */
private fun Context.earLine(): String {
    try { assets.openFd("ear.onnx").close() } catch (_: FileNotFoundException) { return "ليس في هذه النسخة" }
    return getSharedPreferences("report", Context.MODE_PRIVATE).getString("ear", null) ?: "لم يُستعمل بعد، اضغط الميكروفون في اللوحة وقل أمرًا"
}

/** يناديها السمع نفسه: زمنه، أو سبب فشله. لا شيء مما قلته. */
fun Context.noteEar(what: String) = getSharedPreferences("report", Context.MODE_PRIVATE).edit { putString("ear", "$what (في $versionName)") }

/** حال الجوال وحرف الآن، بلا اسم تطبيق ولا شبكة ولا جهة اتصال. */
suspend fun Context.readFacts(vm: LauncherViewModel): List<Section> {
    val link = Shell.link(this)
    val version = versionName
    val harf = applicationContext as Harf
    return withContext(Dispatchers.IO) {
        val power = getSystemService(PowerManager::class.java)
        val phone = listOf(
            "${Build.MANUFACTURER} ${Build.MODEL}، أندرويد ${Build.VERSION.RELEASE}، ${Build.DISPLAY}",
            "الجوال يعمل منذ ${lasted(SystemClock.elapsedRealtime())}، وحرف منذ ${lasted(SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime())}",
            "ذاكرة حرف: ${Debug.getPss() / 1024} MB",
            "توفير الطاقة: ${if (power.isPowerSaveMode) "يعمل" else "متوقف"}",
            "وضع الأمان: ${if (wentSafe) "فُتح" else "لم يُفتح"} في هذه النسخة",
            "تجهيز كود حرف: ${Shell.compiled(this@readFacts) ?: "لا يُعرف بلا Shizuku"}",
        ) + exits()
        val place = listOf(
            "Shizuku: ${link.says}" + if (Shell.forgets) "، ولا يبدأ وحده بعد إعادة التشغيل" else "",
            if (vm.missing.isEmpty()) "أذونات حرف كاملة" else "ينقص حرف: ${vm.missing.joinToString("، ") { it.label }}",
            "خدمة الإشعارات: ${if (Notes.heard) "تعمل" else "متوقفة"}",
            "منع واجهة سامسونج: ${if (Shell.stopsShade) "مشغّل" else "مطفأ"}",
        ) + blockLines(Takeover.asked, Shell.blocked()) + listOf(
            "الإشعارات المنبثقة من النظام: ${if (systemPopups) "تعمل" else "متوقفة"}",
            "لمسات أخذها النظام من حافة حرف السفلية: ${Takeover.lost}",
            "لون الشريط العلوي داخل التطبيقات: ${if (Takeover.seesLight) "يُقاس" else "لم يُقَس بعد"}",
            "شبكة الجوال: ${harf.status.generation?.label ?: "لا تُعرف"}، و«4G أولًا» ${if (vm.options.fourthFirst) "مشغّل" else "مطفأ"}: مرات البحث ${harf.fourthFirst.tries}، ووجدها في ${harf.fourthFirst.finds}",
            tilesLine(Shell.tiles()),
            "زر التشغيل: ${if (harf.powerButton.on) "يخفت بلا إطفاء" else "كما في سامسونج"}، وقيمته ${Shell.powerButton() ?: "غير معروفة"}",
        )
        listOf(Section("الجوال", phone), Section("مكان سامسونج", place), Section("الحركة في نسخة $version", frameLines(Frames.now(this@readFacts))))
    }
}

/** أزرار لوحة الجوال بعددها، ومفاتيح النظام التي لا يعرفها حرف بأسمائها عند سامسونج. ولا اسم تطبيق. */
fun tilesLine(rows: List<String>?): String {
    if (rows.isNullOrEmpty()) return "أزرار لوحة الجوال: لم تُقرأ"
    val (apps, own) = rows.partition { it.startsWith("custom(") }
    val strange = own.map { it.substringBeforeLast(' ') }.filter { toggleOf(it) == null }
    return "أزرار لوحة الجوال: ${rows.size}، منها ${apps.size} لتطبيقات، وعُرف حال ${rows.count { !it.endsWith(" -1") }}" + if (strange.isEmpty()) "" else "، ولا يعرف حرف منها ${strange.joinToString("، ")}"
}

private val Link.says get() = when (this) {
    Link.Ready -> "يعمل"
    Link.Askable -> "يعمل ولم يأذن لحرف"
    Link.Refused -> "رفض حرف"
    Link.Stopped -> "متوقف"
    Link.Absent -> "غير مثبت"
}

private const val EXITS = 5

/** لماذا توقف حرف في المرات الأخيرة: كلها لحظات تظهر فيها واجهة سامسونج. */
private fun Context.exits(): List<String> {
    val now = System.currentTimeMillis()
    val exits = getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(packageName, 0, EXITS)
    if (exits.isEmpty()) return listOf("لم يتوقف حرف منذ تثبيته")
    return exits.map { "توقف حرف قبل ${lasted(now - it.timestamp)}: ${reasonOf(it.reason)}" }
}

fun reasonOf(reason: Int) = when (reason) {
    ApplicationExitInfo.REASON_CRASH -> "عطل في حرف"
    ApplicationExitInfo.REASON_CRASH_NATIVE -> "عطل في مكتبة"
    ApplicationExitInfo.REASON_ANR -> "تجمّد"
    ApplicationExitInfo.REASON_LOW_MEMORY -> "امتلاء الذاكرة"
    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "استهلاك زائد"
    ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> "أُوقف من الجوال"
    ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "تحديث حرف"
    ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "تغيّر إذن"
    else -> "سبب رقمه $reason"
}

val Context.versionName get() = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
