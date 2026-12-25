package app.harf.launcher

import java.util.zip.CRC32

private const val MARK = "harf-backup"
private const val VERSION = 1
/** ترتيب مئات التطبيقات لا يبلغ عُشر هذا، فما زاد عليه ملف آخر. */
const val BACKUP_LIMIT = 1_000_000

/** [options] من [Options.changed]، و[layout] نص الشاشة الرئيسية كما تكتبه هي. */
data class Backup(val options: Map<String, Any>, val drawer: List<DrawerSpot>, val layout: String)

/** رسالته تُقال كما هي. */
class BadBackup(message: String) : Exception(message)

private fun broken() = BadBackup("الملف ناقص أو تغيّر ما فيه، فلم يُستعَد منه شيء")

/** سطر فيه الصيغة وبصمة ما بعدها، ثم ثلاثة أجزاء يسبق كلًا منها عدد أسطره. */
fun Backup.toText(): String {
    val saved = options.toSortedMap().map { (name, value) -> optionLine(name, value) }
    val body = listOf("options" to saved, "drawer" to drawer.toText().linesOrNone(), "layout" to layout.linesOrNone())
        .joinToString("\n") { (name, lines) -> (listOf("$name ${lines.size}") + lines).joinToString("\n") }
    return "$MARK $VERSION ${stamp(body)}\n$body"
}

fun readBackup(text: String): Backup {
    val head = text.substringBefore('\n').split(' ')
    if (head.size < 2 || head[0] != MARK) throw BadBackup("هذا الملف ليس نسخة ترتيب من حرف")
    val version = head[1].toIntOrNull() ?: throw broken()
    if (version > VERSION) throw BadBackup("حفظت هذا الملف نسخة أحدث من حرف. حدّث حرفًا ثم أعد المحاولة")
    val body = text.substringAfter('\n', "")
    if (version < 1 || head.getOrNull(2) != stamp(body)) throw broken()

    val lines = body.split('\n').iterator()
    fun part(name: String): List<String> {
        val count = (if (lines.hasNext()) lines.next() else throw broken()).removePrefix("$name ").toIntOrNull() ?: throw broken()
        return List(count) { if (lines.hasNext()) lines.next() else throw broken() }
    }
    return Backup(
        options = part("options").associate { it.toOption() ?: throw broken() },
        drawer = drawerSpots(part("drawer").joinToString("\n")) ?: throw broken(),
        layout = part("layout").joinToString("\n"),
    )
}

private fun String.linesOrNone() = if (isEmpty()) emptyList() else split('\n')
private fun stamp(body: String) = String.format(java.util.Locale.ROOT, "%08x", CRC32().apply { update(body.toByteArray()) }.value)

private fun optionLine(name: String, value: Any): String {
    val (kind, parts) = when (value) {
        is Boolean -> "b" to listOf("$value")
        is Int -> "i" to listOf("$value")
        is Float -> "f" to listOf("$value")
        is Set<*> -> "s" to value.map { "$it" }.sorted()
        else -> "t" to listOf("$value")
    }
    return (listOf(name, kind) + parts.map(::escape)).joinToString("\t")
}

private fun String.toOption(): Pair<String, Any>? {
    val parts = split('\t')
    if (parts.size < 2 || parts[0].isEmpty()) return null
    val values = parts.drop(2).map(::unescape)
    if (parts[1] == "s") return parts[0] to values.toSet()
    val value = values.singleOrNull() ?: return null
    return when (parts[1]) {
        "b" -> value.toBooleanStrictOrNull()
        "i" -> value.toIntOrNull()
        "f" -> value.toFloatOrNull()
        "t" -> value
        else -> null
    }?.let { parts[0] to it }
}

private fun escape(text: String) = text.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t")
private fun unescape(text: String) = Regex("""\\(.)""").replace(text) { found ->
    when (val c = found.groupValues[1]) { "n" -> "\n"; "t" -> "\t"; else -> c }
}

fun LauncherViewModel.backup() = Backup(options.changed(), drawerOrder.spots, layoutText())

/** سبب الرفض، أو null إن عاد كل شيء. وإن رُفض فلا يتغيّر شيء. */
fun LauncherViewModel.restore(text: String): String? {
    val saved = try { readBackup(text) } catch (e: BadBackup) { return e.message }
    val before = backup()
    // الخيارات أولًا، لأن أماكن الترتيب تُحسب بعدد أعمدته.
    val fits = try {
        options.restore(saved.options)
        useLayout(saved.layout)
    } catch (_: ClassCastException) {
        false // خيار باسم معروف وقيمة من نوع آخر.
    }
    if (!fits) {
        options.restore(before.options)
        useLayout(before.layout)
        return broken().message
    }
    drawerOrder.use(saved.drawer)
    return null
}
