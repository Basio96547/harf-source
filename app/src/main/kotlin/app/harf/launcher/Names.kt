package app.harf.launcher

// «انستا» قد تكون مكتوبة Instagram، و«أحمد» قد يكون محفوظًا Ahmed: تُقارن الكلمات أولًا، ثم لفظها.

/** [close] خاطئة حين لا يجمعهما إلا كلمة واحدة أو أول اللفظ، فيُسأل قبل فتحه. */
class Matches<T>(val found: List<T>, val close: Boolean)

/** أقرب ما في [from] إلى [spoken]: المطابق وحده إن وُجد، وإلا فالدرجة التي بعده. */
fun <T> bestMatches(spoken: String, from: List<T>, nameOf: (T) -> String): Matches<T> {
    val said = RENAMED[normalize(spoken)] ?: spoken
    val words = nameWords(said)
    val whole = words.joinToString("")
    val sound = soundOf(said)
    if (whole.isEmpty()) return Matches(emptyList(), false)
    val steps = listOf<Pair<Boolean, (String) -> Boolean>>(
        true to { name: String -> nameWords(name).joinToString("") == whole },
        true to { name: String -> nameWords(name).let { it.containsAll(words) || it.joinToString("").startsWith(whole) } },
        true to { name: String -> sound.length > 1 && soundOf(name) == sound && vowelsAgree(said, name) },
        (sound.length > 2) to { name: String -> sound.length > 1 && soundOf(name).startsWith(sound) && vowelsAgree(said, name) },
        // «الدكتور مازن» محفوظ «مازن العيادة».
        false to { name: String -> nameWords(name).any(words::contains) },
    )
    for ((close, fits) in steps) {
        val found = from.filter { fits(nameOf(it)) }
        if (found.isNotEmpty()) return Matches(found.sortedByDescending { nameWords(nameOf(it)).firstOrNull() == words.first() }, close)
    }
    return Matches(emptyList(), false)
}

/** ما زال اسمه القديم على الألسن. */
internal val RENAMED = mapOf("تويتر" to "x")

internal fun nameWords(name: String) = normalize(name).replace("ء", "").split(' ').filter(String::isNotEmpty)
    .map { if (it.startsWith("ال") && it.length > 4) it.drop(2) else it }

private val LATIN = listOf(
    "([a-z])\\1" to "$1", "wh" to "w", "ph" to "f", "chr" to "kr", "[cs]h" to "ش", "[kg]h" to "k", "th" to "t", "x" to "ks", "c(?=[eiy])" to "s",
).map { (from, to) -> Regex(from) to to }

/** الكلمات متصلة، وما يُكتب فيها بحرفين لاتينيين حرف واحد. */
internal fun folded(words: List<String>) = LATIN.fold(words.joinToString("")) { text, (from, to) -> text.replace(from, to) }

/** كل حرفين يتبادلان في النقل بين اللغتين حرف واحد، وnull لما لا يُسمع إلا حركة. */
internal fun consonant(c: Char): Char? = when (c) {
    in "تطثt" -> 'ت'
    in "كقغجخgkqjc" -> 'ك'
    in "سصزذظsz" -> 'س'
    in "دضd" -> 'د'
    in "بbp" -> 'ب'
    in "فfv" -> 'ف'
    in "حهh" -> 'ه'
    in "لl" -> 'ل'
    in "رr" -> 'ر'
    in "مm" -> 'م'
    in "نn" -> 'ن'
    in "اويعaeiouwy" -> null
    else -> c
}

/** الحروف الساكنة وحدها. */
internal fun soundOf(name: String): String = folded(nameWords(name)).mapNotNull(::consonant).joinToString("").trimEnd('ه')

/** «كريم» و«كروم» ساكنهما واحد، وكذلك «محمد» و«محمود»: الواو والياء المكتوبتان تفرّقان بينهما. */
internal fun vowelsAgree(one: String, other: String): Boolean {
    fun long(name: String): Pair<Boolean, Set<Char>> {
        val letters = nameWords(name).joinToString("")
        if (letters.none { it in 'a'..'z' }) return true to letters.drop(1).filter { it in "وي" }.toSet()
        val heard = letters.removeSuffix("e")
        return false to setOfNotNull('و'.takeIf { heard.any("ouw"::contains) }, 'ي'.takeIf { heard.any("iye"::contains) })
    }
    val (arabic, vowels) = long(one)
    val (otherArabic, otherVowels) = long(other)
    // اللاتينية تكتب الحركات القصيرة أيضًا، فزيادتها لا تعني شيئًا.
    return if (arabic && otherArabic) vowels == otherVowels else (!arabic || otherVowels.containsAll(vowels)) && (!otherArabic || vowels.containsAll(otherVowels))
}
