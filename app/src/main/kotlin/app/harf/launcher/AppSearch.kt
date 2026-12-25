package app.harf.launcher

// البحث في الدرج: ما كُتب أولًا، ثم ما يُلفظ مثله، فيجد «انستا» Instagram من أول حروفها.

/** الأقرب أولًا، والمتساويان على ترتيبهما في [from]. */
class NameSearch<T>(from: List<T>, nameOf: (T) -> String) {
    private val names = from.map { it to Written(nameOf(it)) }

    /** يُحسب نطق الأسماء قبل أول حرف، بعيدًا عن رسم الشاشة. */
    fun prepare() = names.forEach { (_, name) -> name.sound; name.tails }

    fun find(typed: String): List<T> {
        val wanted = Written(RENAMED[normalize(typed)] ?: typed)
        if (wanted.raw.isEmpty()) return emptyList()
        return names.mapNotNull { (item, name) -> wanted.distanceTo(name)?.let { it to item } }.sortedBy { it.first }.map { it.second }
    }
}

private fun Char.isLatin() = this in 'a'..'z'

private class Written(private val text: String) {
    val raw = normalize(text).replace("ء", "").replace(" ", "")
    private val words = nameWords(text)
    private val whole = words.joinToString("")
    private val latin = raw.any(Char::isLatin)
    val sound by lazy { soundOf(text) }
    private val all by lazy { folded(words) }
    /** من كل كلمة إلى آخر الاسم، اللاتينية وحدها ثم العربية وحدها. */
    val tails by lazy { listOf(true, false).associateWith { kind -> words.filter { it.any(Char::isLatin) == kind }.let { part -> part.indices.map { folded(part.drop(it)) } } } }

    /** كم يبعد [name] عما كُتب هنا، وnull إن لم يكن هو. */
    fun distanceTo(name: Written): Int? = when {
        name.raw == raw || name.whole == whole -> 0
        name.raw.startsWith(raw) || name.whole.startsWith(whole) -> 1
        words.all { word -> name.words.any { it.startsWith(word) } } -> 2
        raw.length > 1 && (raw in name.raw || whole in name.whole) -> 3
        raw.length > 1 && name.tails.getValue(!latin).any { if (latin) heard(it, all, latinTyped = true) else heard(all, it, latinTyped = false) } -> 4
        sound.length > 1 && (name.sound == sound || sound.length > 2 && name.sound.startsWith(sound)) && vowelsAgree(text, name.text) -> 5
        else -> null
    }
}

/** هل يُقرأ أول الاسم كما كُتب؟ العربية تكتب حروف المد وحدها، فما زاد في اللاتينية من حركات يُتجاوز. */
private fun heard(arabic: String, latin: String, latinTyped: Boolean): Boolean {
    val letters = arabic.replace("وو", "و").replace("يي", "ي")
    // «تشات» هي chat، و«تويتش» تُسمع تاؤها.
    return reads(letters, latin, latinTyped) || "تش" in letters && reads(letters.replace("تش", "ش"), latin.replace("tش", "ش"), latinTyped)
}

private fun reads(letters: String, sounds: String, latinTyped: Boolean): Boolean {
    fun fits(i: Int, j: Int): Boolean {
        if (if (latinTyped) j == sounds.length else i == letters.length) return true
        if (i == letters.length || j == sounds.length) return false
        val (letter, sound) = letters[i] to sounds[j]
        val vowel = consonant(sound) == null
        if (consonant(letter) != null) {
            if (consonant(letter) == consonant(sound) && fits(i + 1, j + 1)) return true
        } else {
            val same = when (letter) {
                'و' -> sound in "ouw"
                'ي' -> sound in "iyea"
                else -> sound in "aeiy" || j == 0 && vowel
            }
            // آخر ما كُتب قد يتبعه ما يغيّر صوته: «يوتي» ثم «يوتيوب».
            if ((same || vowel && i == letters.lastIndex) && fits(i + 1, j + 1)) return true
            // «اوبر» و«يوتيوب»: الأول يحمل صوت الذي بعده. و«اكسبوكس» ألفها ليست في Xbox.
            if (letters.getOrNull(i + 1)?.let { it in "وي" } == true || i == 0 && letter == 'ا' && !vowel) if (fits(i + 1, j)) return true
        }
        return vowel && j > 0 && fits(i, j + 1)
    }
    return fits(0, 0)
}
