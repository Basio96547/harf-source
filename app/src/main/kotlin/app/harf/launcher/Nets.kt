package app.harf.launcher

import android.net.wifi.WifiConfiguration.KeyMgmt
import android.net.wifi.WifiInfo
import android.os.Parcel
import android.os.Parcelable
import java.util.BitSet

/** ما تطلبه الشبكة ممن يتصل بها أول مرة. [Account] شبكة عمل باسم وشهادة، تُضبط من الإعدادات. */
enum class Lock { None, Password, Account }

/** حال الجوال مع شبكة أو جهاز. */
enum class Tie { Apart, Joining, Joined }

/** بث نقطة واحدة. [ssid] كما يكتبه النظام: الاسم بين علامتي تنصيص، أو بايتاته بالست عشري إن لم يكن نصًا. */
class Beacon(val ssid: String, val securities: List<Int>, val waves: Int)

/** شبكة محفوظة في الجوال. [trouble] سبب فشل آخر اتصال بها، بأرقام `NetworkSelectionStatus`. */
class Known(val id: Int, val ssid: String, val security: Int, val trouble: Int = 0)

/** ما يتصل به الجوال الآن، أو في طريقه إليه. */
class Current(val id: Int, val ssid: String, val security: Int, val waves: Int, val tie: Tie)

const val UNSAVED = -1

/** شبكة في القائمة، بكل نقاطها معًا. [security] ما يُحفظ لها إن اتصلت بها أول مرة، بأرقام [WifiInfo]. */
data class Net(val ssid: String, val security: Int, val waves: Int, val id: Int = UNSAVED, val tie: Tie = Tie.Apart, val trouble: Int = 0) : Parcelable {
    /** الاسم نفسه بحماية مختلفة شبكة أخرى. */
    val key get() = "$ssid ${familyOf(security)}"
    val name get() = nameOf(ssid)
    val saved get() = id != UNSAVED
    val lock get() = lockOf(security)
    /** محفوظة بكلمة مرور خاطئة، فلا ينفع الاتصال بها قبل كتابتها من جديد. */
    val needsKey get() = lock == Lock.Password && (!saved || trouble == WRONG_PASSWORD)

    constructor(from: Parcel) : this(from.readString()!!, from.readInt(), from.readInt(), from.readInt(), Tie.entries[from.readInt()], from.readInt())

    override fun writeToParcel(to: Parcel, flags: Int) {
        to.writeString(ssid); to.writeInt(security); to.writeInt(waves); to.writeInt(id); to.writeInt(tie.ordinal); to.writeInt(trouble)
    }

    override fun describeContents() = 0

    companion object {
        @JvmField val CREATOR = creator(::Net) { arrayOfNulls<Net>(it) }
    }
}

/** جهاز مقترن. [kind] صنفه في `BluetoothClass.Device`، و[battery] سالبة إن لم يقلها. */
data class Paired(val address: String, val name: String, val kind: Int, val battery: Int, val joined: Boolean) : Parcelable {
    constructor(from: Parcel) : this(from.readString()!!, from.readString()!!, from.readInt(), from.readInt(), from.readBoolean())

    override fun writeToParcel(to: Parcel, flags: Int) {
        to.writeString(address); to.writeString(name); to.writeInt(kind); to.writeInt(battery); to.writeBoolean(joined)
    }

    override fun describeContents() = 0

    companion object {
        @JvmField val CREATOR = creator(::Paired) { arrayOfNulls<Paired>(it) }
    }
}

private fun <T> creator(read: (Parcel) -> T, room: (Int) -> Array<T?>) = object : Parcelable.Creator<T> {
    override fun createFromParcel(from: Parcel) = read(from)
    override fun newArray(size: Int) = room(size)
}

/** قوة الإشارة بأقواس الشريط العلوي نفسها: من 0 إلى 3. */
fun wavesOf(dbm: Int) = when {
    dbm >= -57 -> 3
    dbm >= -67 -> 2
    dbm >= -77 -> 1
    else -> 0
}

/** نقطة قد تبث WPA2 وWPA3 معًا، أو المفتوحة ومشفّرتها، وهي للناس شبكة واحدة. */
fun familyOf(security: Int) = when (security) {
    WifiInfo.SECURITY_TYPE_OWE -> WifiInfo.SECURITY_TYPE_OPEN
    WifiInfo.SECURITY_TYPE_SAE -> WifiInfo.SECURITY_TYPE_PSK
    WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE, WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE_192_BIT -> WifiInfo.SECURITY_TYPE_EAP
    else -> security
}

private fun lockOf(security: Int) = when (familyOf(security)) {
    WifiInfo.SECURITY_TYPE_OPEN -> Lock.None
    WifiInfo.SECURITY_TYPE_PSK, WifiInfo.SECURITY_TYPE_WEP -> Lock.Password
    else -> Lock.Account
}

/** نوع حماية شبكة محفوظة: يصفها النظام بعلامات لا برقم. */
fun securityOf(keys: BitSet, wep: Boolean) = when {
    keys[KeyMgmt.WPA_PSK] -> WifiInfo.SECURITY_TYPE_PSK
    keys[KeyMgmt.SAE] -> WifiInfo.SECURITY_TYPE_SAE
    keys[KeyMgmt.OWE] -> WifiInfo.SECURITY_TYPE_OWE
    keys[KeyMgmt.WPA_EAP] || keys[KeyMgmt.IEEE8021X] || keys[KeyMgmt.SUITE_B_192] -> WifiInfo.SECURITY_TYPE_EAP
    keys[KeyMgmt.NONE] -> if (wep) WifiInfo.SECURITY_TYPE_WEP else WifiInfo.SECURITY_TYPE_OPEN
    else -> WifiInfo.SECURITY_TYPE_UNKNOWN
}

/** المتصلة أولًا ثم الأقوى. وبين متساويتين المحفوظة ثم الاسم، فلا تتبادل الصفوف أماكنها مع كل قراءة. */
fun netsOf(seen: List<Beacon>, known: List<Known>, now: Current?): List<Net> {
    val found = LinkedHashMap<String, Net>()
    for (beacon in seen) if (!isNameless(beacon.ssid)) for ((_, types) in beacon.securities.groupBy(::familyOf)) {
        // الأقدم من نوعي الشبكة الواحدة أصغرهما رقمًا، والنظام يرقّيه وحده حين يقدر.
        val net = Net(beacon.ssid, types.min(), beacon.waves)
        val before = found[net.key]
        found[net.key] = if (before == null) net else before.copy(security = minOf(before.security, net.security), waves = maxOf(before.waves, net.waves))
    }
    for (one in known) {
        val key = Net(one.ssid, one.security, 0).key
        found[key]?.let { found[key] = it.copy(id = one.id, trouble = one.trouble) }
    }
    if (now != null && !isNameless(now.ssid)) {
        val here = known.find { it.id == now.id }
        val net = Net(now.ssid, here?.security ?: now.security, now.waves, now.id, now.tie, here?.trouble ?: 0)
        // المخفية لا اسم لها في البث، فتظهر هنا وحدها.
        found[net.key] = found[net.key]?.copy(id = now.id, tie = now.tie, waves = now.waves) ?: net
    }
    return found.values.sortedWith(compareByDescending<Net> { it.tie }.thenByDescending { it.waves }.thenByDescending { it.saved }.thenBy { it.name }.thenBy { it.key })
}

private fun bare(ssid: String) = if (ssid.length > 1 && ssid.first() == '"' && ssid.last() == '"') ssid.substring(1, ssid.length - 1) else ssid

/** شبكة مخفية: بلا اسم، أو بأصفار مكانه. والنظام يقول `<unknown ssid>` حين لا يعرف. */
private fun isNameless(ssid: String) = bare(ssid).all { it == '\u0000' } || ssid == "<unknown ssid>" || ssid.matches(Regex("(00)+"))

/** الاسم للقراءة: بلا محارف خفية يصنع بها أحدهم اسمًا معكوسًا أو فارغًا. */
private fun nameOf(ssid: String) = bare(ssid)
    .filterNot { it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' || it == '\u200E' || it == '\u200F' || it == '\u061C' }
    .trim().ifEmpty { "شبكة بلا اسم" }

private val HEX = Regex("[0-9a-fA-F]+")

/** كلمة المرور كما يقبلها النظام لهذه الحماية: نص بين علامتي تنصيص، أو مفتاح جاهز بالست عشري. null إن لم تصلح لها. */
fun keyOf(password: String, security: Int): String? {
    val length = password.toByteArray().size
    val hex = HEX.matches(password)
    return when (security) {
        WifiInfo.SECURITY_TYPE_PSK -> if (hex && length == 64) password else if (length in 8..63) "\"$password\"" else null
        WifiInfo.SECURITY_TYPE_SAE -> if (length in 1..128) "\"$password\"" else null
        WifiInfo.SECURITY_TYPE_WEP -> if (hex && length in setOf(10, 26, 32)) password else if (length in setOf(5, 13, 16)) "\"$password\"" else null
        else -> null
    }
}

// أسباب `NetworkSelectionStatus` المخفية التي لها هنا معنى.
const val AUTHENTICATION_FAILED = 2
const val WRONG_PASSWORD = 8
const val NOT_FOUND = 11
/** ما يُقرأ من عدّاداتها: يصفّرها النظام مع كل طلب اتصال، فما فيها بعده يخصه. */
val TROUBLES = listOf(WRONG_PASSWORD, AUTHENTICATION_FAILED, NOT_FOUND, 1, 3)

/** أين وصل اتصال طلبته أنت. */
enum class Trial(val label: String) { Going("يتصل…"), Done("متصل"), WrongKey("كلمة المرور خاطئة"), Away("خارج النطاق"), Failed("تعذّر الاتصال") }

/** أطول ما يأخذه اتصال ناجح، وما تغيبه شبكة عن البث قبل أن تُعد بعيدة. */
private const val LONGEST_MS = 25_000L
private const val MISSING_MS = 8_000L

/** [net] المطلوبة كما في آخر قراءة، أو null إن غابت عنها. و[waited] منذ الطلب. */
fun trialOf(net: Net?, waited: Long) = when {
    net == null -> if (waited > MISSING_MS) Trial.Away else Trial.Going
    net.tie == Tie.Joined -> Trial.Done
    net.trouble == NOT_FOUND -> Trial.Away
    net.lock == Lock.Password && (net.trouble == WRONG_PASSWORD || net.trouble == AUTHENTICATION_FAILED) -> Trial.WrongKey
    net.trouble != 0 || waited > LONGEST_MS -> Trial.Failed
    else -> Trial.Going
}

/** سطر الحال تحت اسمها. null إن لم يكن هناك ما يقال. */
fun Net.says(trial: Trial?) = when {
    tie == Tie.Joined -> Trial.Done.label
    trial != null && trial != Trial.Done -> trial.label
    tie == Tie.Joining -> Trial.Going.label
    saved && trouble == WRONG_PASSWORD -> Trial.WrongKey.label
    saved -> "محفوظة"
    lock == Lock.Account -> "تُضبط من الإعدادات"
    else -> null
}
