package app.harf.launcher

/** أصناف الإشعارات بترتيب أهميتها، وهو ترتيب مخرج النموذج. */
enum class Notice { Otp, Request, Time, Personal, Transact, System, Promo }

/** ما يُلخَّص من الإشعار: المرسل والنص، واسم التطبيق حين لا يُعرف المرسل. */
class Brief(val title: String, val text: String, val app: String = "")

/** سطر من الملخص، و[about] مكان الإشعار الذي يتحدث عنه، أو null إن كان عددًا فقط. */
class SummaryLine(val text: String, val about: Int?)

/** لا يُلخَّص إلا ما يظهر نصه أصلًا، فما أخفيتَه على شاشة القفل يبقى مخفيًا. */
fun List<Note>.toSummarize(privacy: Privacy) = filter { it.isListed(privacy) && it.showsText(privacy) }

/** أطول سطر يتسع له عرض الشاشة، وأطول اسم فيه. */
private const val LINE = 45
private const val SENDER = 16
private const val MORE = "…"
/** أقل ثقة يُعدّ بها الإشعار إعلانًا أو من النظام فلا يُذكر نصه. */
private const val SURE = .9f

/**
 * سطران من كلام الإشعارات نفسها، الأهم أولًا. لا كلمة فيهما من عند النموذج: هو يصنّف فقط عبر [read]، وتعيد نصيب كل صنف.
 * [notes] الأحدث أولًا، و[showCodes] خاطئة والجوال مقفل: لا رمز تحقق حينها ولا رقم طويل قد يكون رمزًا.
 */
fun summarize(notes: List<Brief>, showCodes: Boolean, read: (title: String, text: String) -> FloatArray): List<SummaryLine> {
    class Item(val at: Int, val note: Brief, val kind: Notice)

    // قبل القص لا بعده، وإلا ظهر أول الرمز.
    fun String.hidden() = if (showCodes) this else replace(LONG_NUMBER, "••••")
    fun lineOf(item: Item, room: Int): String {
        val sender = clip(item.note.title.hidden(), SENDER).ifEmpty { item.note.app }
        if (item.kind == Notice.Otp) {
            val code = if (showCodes) codeIn(item.note.text) else null
            val told = if (code == null) emptyList() else listOf("رمز $sender: ", "رمز: ").filter { it.length + code.length <= room }.map { it + ltr(code) }
            return told.firstOrNull() ?: "رمز تحقق من $sender".takeIf { it.length <= room }.orEmpty()
        }
        val head = if (sender.isEmpty()) "" else "$sender: "
        val left = room - head.length
        val part = bestClause(item.note, item.kind, left, read).hidden()
        return head + if (item.kind == Notice.Time || item.kind == Notice.Transact) aroundTheTime(part, left) else clip(part, left)
    }

    val items = notes.mapIndexed { i, note -> Item(i, note, kindOf(note, read)) }.sortedBy { it.kind }
    val first = items.firstOrNull() ?: return emptyList()
    // رسائل الشخص نفسه تُعد معه ولا تأخذ السطر الثاني من غيره.
    val rest = items.drop(1).filterNot { it.note.title == first.note.title && first.kind != Notice.Otp && it.kind in Notice.Request..Notice.Personal }
    val same = items.size - 1 - rest.size
    val top = if (same == 0) lineOf(first, LINE) else lineOf(first, LINE - " (+$same)".length) + " (${ltr("+$same")})"
    val lines = listOf(SummaryLine(latinDigits(top), first.at))
    val second = rest.firstOrNull { it.kind <= Notice.Transact }
    if (second != null) {
        val left = rest.size - 1
        val line = if (left == 0) lineOf(second, LINE) else lineOf(second, LINE - " · +$left".length) + " · ${ltr("+$left")}"
        return lines + SummaryLine(latinDigits(line), second.at)
    }
    if (rest.isEmpty()) return lines
    val ads = rest.count { it.kind == Notice.Promo }
    val counted = listOfNotNull(
        counted(rest.size - ads, "إشعار", "إشعاران", "إشعارات", "إشعارًا")?.let { "$it نظام" },
        counted(ads, "إعلان", "إعلانان", "إعلانات", "إعلانًا"),
    )
    return lines + SummaryLine(counted.joinToString(" · "), null)
}

private fun kindOf(note: Brief, read: (String, String) -> FloatArray): Notice {
    val normal = normalOf(note.text).text
    val coupon = NOT_CODE in normal
    // رمز التحقق أهم من أن يُترك لثقة النموذج، فشكله وكلماته يكفيان.
    if (!coupon && CODE_TALK in normal && CODE_WORD in normal && codeIn(note.text) != null) return Notice.Otp
    val shares = read(note.title, note.text)
    val kind = Notice.entries[shares.indices.maxBy(shares::get)]
    if (kind == Notice.Otp && coupon) return Notice.Promo
    // «ابعث لي عرض السعر اليوم» من عميل تشبه إعلانًا، والثقة بها أقل. فالمشكوك فيه يُذكر بنصه بعد كل مهم، ولا يُعد بلا نص.
    return if (kind > Notice.Transact && shares[kind.ordinal] < SURE) Notice.Transact else kind
}

// بلا \w و\b و\d: معناها مع العربية في أندرويد غير معناها في اختبارات الكمبيوتر.
private const val GAP = "[^\\p{L}\\p{Nd}_]*"
private val CODE_TALK = Regex("رمز|كود|كلمه المرور|الرقم السري|رقم التحقق|otp|code|تسجيل الدخول|لاتمام|لتاكيد|verif")
private val CODE_WORD = Regex("رمز|كود|otp|code|المرور|السري")
private val NOT_CODE = Regex("خصم|كوبون|قسيمه|discount|off(?![\\p{L}\\p{Nd}_])|promo")
private val CODE = Regex("(?<![0-9.,*#+/:-])(?:[A-Z]{1,3}-)?(?:[0-9]{4,8}|[0-9]{3}[ -][0-9]{3})(?!\\p{Nd}|[.,:/][0-9])")
private val PRICE_BEFORE = Regex("(بمبلغ|مبلغ|بقيمة|المنتهية|تنتهي|ending|sar|usd|\\\$|رقم الطلب|شحنة|حساب رقم)$GAP(ب|بـ|in|with)?$GAP$")
private val PRICE_AFTER = Regex("^\\s*(ريال|ر\\.س|ل\\.س|ليرة|sar|درهم|دولار|\\\$)")
private val LONG_NUMBER = Regex("\\p{Nd}(?:[ -]?\\p{Nd}){3,}")

/** الرمز كاملًا، أو null إن لم يوجد أو وُجد أكثر من واحد: رمز خاطئ أسوأ من لا رمز. */
internal fun codeIn(text: String): String? {
    val plain = latinDigits(text)
    return CODE.findAll(plain).filterNot { found ->
        PRICE_BEFORE in plain.substring(0, found.range.first).takeLast(22).lowercase() ||
            PRICE_AFTER in plain.substring(found.range.last + 1).take(10).lowercase()
    }.map { it.value }.distinct().singleOrNull()
}

private fun String.flat() = replace(Regex("[\\s\\p{Z}]+"), " ").trim()

private val LOOSE_ENDS = setOf("و", "في", "من", "على", "الى", "إلى", "عن", "مع", "ان", "أن", "او", "أو", "ب", "ع", "الساعة", "")

/** يقف عند آخر كلمة كاملة، ولا ينتهي بحرف جر معلّق. */
private fun clip(text: String, room: Int): String {
    val flat = text.flat()
    if (flat.length <= room) return flat
    if (room < 4) return ""
    var length = -1
    val words = flat.split(' ').takeWhile { length += it.length + 1; length + 1 <= room }.toMutableList()
    while (words.isNotEmpty() && words.last().filter { it.isLetterOrDigit() || it == '_' } in LOOSE_ENDS) words.removeAt(words.lastIndex)
    return if (words.isEmpty()) "" else words.joinToString(" ").trimEnd('،', ',', '؛', ':', '-') + MORE
}

private val TIME = Regex("\\p{Nd}|الساعة|اليوم|بكرا|بكرة|غدا|الليلة|الاحد|الأحد|الاثنين|الثلاثاء|الاربعاء|الأربعاء|الخميس|الجمعة|السبت|صباحا|مساء|الصبح|العصر|المغرب|tomorrow|today", RegexOption.IGNORE_CASE)

/** مثل [clip]، لكنه يُبقي الكلمات التي فيها الوقت أو الرقم ولو كانت في الآخر. */
private fun aroundTheTime(text: String, room: Int): String {
    val flat = text.flat()
    if (flat.length <= room) return flat
    val words = flat.split(' ')
    var most = 0
    var best = 0 until 0
    for (start in words.indices) {
        var length = if (start > 0) 1 else 0
        var end = start
        while (end < words.size) {
            val more = words[end].length + if (end > start) 1 else 0
            if (length + more + (if (end < words.lastIndex) 1 else 0) > room) break
            length += more
            end++
        }
        val times = (start until end).count { TIME in words[it] }
        if (times > most) {
            most = times
            best = start until end
        }
    }
    if (most == 0 || best.first == 0) return clip(text, room)
    return MORE + words.slice(best).joinToString(" ") + if (best.last < words.lastIndex) MORE else ""
}

private val CLAUSE_END = Regex("(?<=[؟?!])[\\s\\p{Z}]+|[\\n؛]|(?<!\\p{Nd})[.](?!\\p{Nd})[\\s\\p{Z}]*|،[\\s\\p{Z}]+")

/** من نص لا يتسع له السطر: الجملة التي من أجلها صُنّف هكذا، لا السلام الذي بدأ به. */
private fun bestClause(note: Brief, kind: Notice, room: Int, read: (String, String) -> FloatArray): String {
    if (note.text.length <= room) return note.text
    val clauses = note.text.split(CLAUSE_END).map { it.trim() }.filter { it.length > 2 }
    if (clauses.size < 2) return note.text
    val shares = clauses.map { read(note.title, it)[kind.ordinal] }
    val best = clauses.indices.maxBy { shares[it] - .02 * it }
    return if (shares[best] > .5f) clauses[best] else note.text
}

private fun counted(n: Int, one: String, two: String, few: String, many: String) = when {
    n == 0 -> null
    n == 1 -> one
    n == 2 -> two
    n % 100 in 3..10 -> "$n $few"
    else -> "$n $many"
}
