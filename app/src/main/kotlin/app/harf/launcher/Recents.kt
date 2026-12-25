package app.harf.launcher

import java.util.concurrent.TimeUnit

/** أقدم مما تعرضه [lastUsedApps]، فلا فائدة من تذكّره. */
private val FORGET_MS = TimeUnit.DAYS.toMillis(4)

/** ما أُغلق من آخر التطبيقات: `الحزمة|الوقت`. سجل الاستخدام لا يعرف الإغلاق، فلولا هذا عادت البطاقة. */
fun Set<String>.closedNow(packageNames: Collection<String>, now: Long): Set<String> =
    filterTo(mutableSetOf()) { it.substringBefore('|') !in packageNames && now - it.closedTime() < FORGET_MS } + packageNames.map { "$it|$now" }

/** أُغلق ولم يُفتح منذ ذلك. */
fun Set<String>.hides(packageName: String, lastUsed: Long) = any { it.substringBefore('|') == packageName && lastUsed <= it.closedTime() }

private fun String.closedTime() = substringAfter('|').toLongOrNull() ?: 0

/** إلى أين تنزاح صفحة [page] من البطاقات حين تُغلق [closing] والظاهرة [current]: -1 نحو الأحدث، و1 نحو الأقدم. والصفحة 0 أقدمها. */
fun slideOf(page: Int, closing: Int, current: Int): Int {
    val older = if (closing == current) closing > 0 else closing < current
    return if (older && page < closing) -1 else if (!older && page > closing) 1 else 0
}

/** الصفحة الظاهرة بعد إزالة [closing]. */
fun pageAfter(closing: Int, current: Int) = if (closing > current) current else (current - 1).coerceAtLeast(0)
