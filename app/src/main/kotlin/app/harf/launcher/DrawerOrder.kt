package app.harf.launcher

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

/** خانة في الدرج المرتّب بيد صاحبه: تطبيق وحده، أو مجلد إن كان فيها أكثر من واحد. */
data class DrawerSpot(val id: String, val keys: List<String>, val name: String = "") {
    val isFolder get() = keys.size > 1
}

private fun alone(key: String) = DrawerSpot(key, listOf(key))

/** الجديد في الآخر، فلا يتحرك ما اعتادت عليه يدك. */
fun List<DrawerSpot>.withNew(keys: List<String>): List<DrawerSpot> {
    val known = flatMapTo(HashSet()) { it.keys }
    return this + keys.filter { it !in known }.map(::alone)
}

/** ما يُعرض: المخفي وما لم يعد مثبتًا يبقى محفوظًا في مكانه ولا يظهر. */
fun List<DrawerSpot>.only(shown: Set<String>) = mapNotNull { spot -> spot.copy(keys = spot.keys.filter(shown::contains)).takeIf { it.keys.isNotEmpty() } }

/** تأخذ [id] مكان [place]، وما بينهما يتزحزح نحو مكانها القديم. */
fun List<DrawerSpot>.moved(id: String, place: String): List<DrawerSpot> {
    val from = indexOfFirst { it.id == id }
    val to = indexOfFirst { it.id == place }
    return if (from < 0 || to < 0) this else toMutableList().apply { add(to, removeAt(from)) }
}

/** يدخل التطبيق [id] في الخانة [into]، فتصير مجلدًا إن لم تكن. */
fun List<DrawerSpot>.joined(id: String, into: String, name: String): List<DrawerSpot> {
    val app = find { it.id == id } ?: return this
    if (id == into || none { it.id == into }) return this
    val fresh = generateSequence(1) { it + 1 }.map { "+$it" }.first { new -> none { it.id == new } }
    return (this - app).map { spot ->
        if (spot.id != into) spot
        else DrawerSpot(if (spot.isFolder) spot.id else fresh, spot.keys + app.keys, if (spot.isFolder) spot.name else name)
    }
}

/** يخرج [key] إلى جانب مجلده. والمجلد الذي بقي فيه تطبيق واحد لا يبقى مجلدًا. */
fun List<DrawerSpot>.released(key: String): List<DrawerSpot> = flatMap { spot ->
    if (!spot.isFolder || key !in spot.keys) return@flatMap listOf(spot)
    val left = spot.keys - key
    listOf(if (left.size == 1) alone(left.single()) else spot.copy(keys = left), alone(key))
}

fun List<DrawerSpot>.renamed(id: String, name: String) = map { if (it.id == id) it.copy(name = name.replace(Regex("\\s+"), " ").trim()) else it }

fun List<DrawerSpot>.toText() = joinToString("\n") { (listOf(it.id, it.name) + it.keys).joinToString("\t") }

/** null إن لم يكن ترتيب درج. */
fun drawerSpots(text: String): List<DrawerSpot>? {
    if (text.isEmpty()) return emptyList()
    val spots = text.split('\n').map { line ->
        val parts = line.split('\t')
        if (parts.size < 3 || parts[0].isEmpty() || parts.drop(2).any(String::isEmpty)) return null
        DrawerSpot(parts[0], parts.drop(2), parts[1])
    }
    return spots.takeIf { all -> all.distinctBy { it.id }.size == all.size && all.flatMap { it.keys }.let { it.distinct().size == it.size } }
}

/** ترتيبك أنت، ويُحفظ مع كل تغيير. فارغ حتى تحرّك أول تطبيق. */
class DrawerOrder(context: Context) {
    private val prefs = context.getSharedPreferences("drawer", Context.MODE_PRIVATE)
    var spots by mutableStateOf(drawerSpots(prefs.getString("spots", null).orEmpty()).orEmpty())
        private set

    fun use(next: List<DrawerSpot>) {
        if (next == spots) return
        spots = next
        prefs.edit { putString("spots", next.toText()) }
    }
}
