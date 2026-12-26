package app.harf.launcher

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Parcelable
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserHandle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class Note(
    val key: String,
    val packageName: String,
    val user: UserHandle,
    val title: String,
    val text: String,
    val time: Long,
    val open: PendingIntent?,
    val autoCancel: Boolean,
    val badge: Boolean,
    val card: Boolean,
    /** إحدى قيم Notification.VISIBILITY، واختيارك في إعدادات الإشعار يسبق اختيار التطبيق. */
    val visibility: Int,
    /** أخفيتَ محتواه وحده في إعدادات الإشعار، فيبقى مخفيًا ولو سمح إعداد القفل العام. */
    val hidden: Boolean = false,
    /** النص كاملًا، ويظهر حين تُفتح البطاقة. */
    val full: String = text,
    val reply: Notification.Action? = null,
    /** بقية أزرار التطبيق، مثل «تمت القراءة». */
    val actions: List<Notification.Action> = emptyList(),
    /** لا يرن: يُعرض في القسم الهادئ وحده. */
    val quiet: Boolean = false,
    /** دائم حتى يزيله تطبيقه، فلا يُسحب. */
    val fixed: Boolean = false,
    /** مكالمة أو منبه يرن الآن: قبل كل شيء، وأزراره ظاهرة. */
    val urgent: Boolean = false,
    val progress: Loading? = null,
    val clock: Ticking? = null,
    /** آخر رسائل المحادثة، الأقدم أولًا. */
    val talk: List<Said> = emptyList(),
    /** صورة المرسل، أو صورة صغيرة أرفقها التطبيق. */
    val face: Icon? = null,
    val picture: Icon? = null,
) {
    /** التطبيق في ملفه: ما يجمع إشعاراته. ونسخة العمل منه مجموعة وحدها. */
    val owner get() = "$packageName|${user.hashCode()}"
}

/** [by] من كتبها في محادثة جماعية، أو «أنت»، و null حين يكفي العنوان. */
class Said(val by: String?, val words: String)

/** [part] من 0 إلى 1، و null حين لا يعرف التطبيق كم بقي. */
class Loading(val part: Float?)

/** عداد يمشي وحده: منذ [base]، أو حتى [base] إن كان [down]. */
class Ticking(val base: Long, val down: Boolean)

const val SNOOZE_MINUTES = 15

/** ما يظهر من النص على شاشة القفل: كله والجوال مفتوح، أو ما يسمح به إعداد النظام، أو لا شيء. */
enum class Privacy { Unlocked, Allowed, Private }

fun Note.isListed(privacy: Privacy) = privacy == Privacy.Unlocked || visibility != Notification.VISIBILITY_SECRET

fun Note.showsText(privacy: Privacy) =
    privacy == Privacy.Unlocked || visibility == Notification.VISIBILITY_PUBLIC || privacy == Privacy.Allowed && !hidden

/** إشعار مهم وصل الآن، أو طُلب الرد عليه من شاشة القفل. */
class Arrival(val note: Note, val reply: Boolean = false) {
    val at = SystemClock.uptimeMillis()
}

/** ما مضى على وصوله أكثر من هذا رأيته أو فات وقته، فلا ينبثق. */
const val JUST_NOW_MS = 2_000L

/** حالة يكتبها [NotesService] وتقرؤها الواجهة، وكلاهما على الخيط الرئيسي. */
object Notes {
    var all by mutableStateOf<List<Note>>(emptyList())
    /** الدائمة: تنزيل ومكالمة ومؤقت وخدمات تعمل. وحدها لأنها تتغير كل ثانية، فلا يُعاد معها ملخص ولا عدّ. */
    var standing by mutableStateOf<List<Note>>(emptyList())
    /** ما وصل للتو، الأحدث آخرًا. قائمة لا قيمة واحدة: قد يصل اثنان بين إطارين، فلا يضيع الأول. */
    var arrivals by mutableStateOf<List<Arrival>>(emptyList())
        private set
    var arrival: Arrival?
        get() = arrivals.lastOrNull()
        set(new) { arrivals = if (new == null) emptyList() else arrivals.filter { new.at - it.at < JUST_NOW_MS } + new }
    /** [NotesService] تعمل، فتفتح شاشة المكالمة والمنبه إن مُنع النظام من إظهارهما. */
    var heard = false
        set(new) { if (field != new) { field = new; Takeover.notesChanged() } }
    /** مفاتيح ما يرن الآن: مكالمة واردة أو منبه. */
    var ringing = emptySet<String>()
        set(new) { if (field != new) { field = new; Takeover.notesChanged() } }
    fun find(key: String) = all.find { it.key == key } ?: standing.find { it.key == key }
    var cancel: (String) -> Unit = {}
    /** يختفي من الجوال كله ثم يعيده النظام. */
    var snooze: (String) -> Unit = {}

    fun badgeOf(app: AppEntry) =
        all.count { it.badge && it.packageName == app.component.packageName && it.user == app.user }

    val cards get() = all.filter { it.card }.sortedByDescending { it.time }
    /** ما يحدث الآن، المكالمة والمنبه أولًا. */
    val live get() = standing.filter { !it.quiet }.sortedWith(compareBy<Note> { !it.urgent }.thenByDescending { it.time })
    val hushed get() = (all + standing).filter { it.quiet }.sortedByDescending { it.time }
}

private val RINGING = setOf(Notification.CATEGORY_CALL, Notification.CATEGORY_ALARM)

class NotesService : NotificationListenerService() {
    private var live: LiveWatcher? = null
    /** ما فُتحت شاشته، فلا تعود مع كل تحديث لإشعاره. */
    private val rung = mutableSetOf<String>()

    override fun onListenerConnected() {
        // في وضع الأمان لا يُقرأ إشعار، والنظام يعرض المكالمة والمنبه بنفسه.
        if ((application as Harf).safe) return
        live?.stop()
        live = LiveWatcher(this).apply {
            start()
            activeNotifications.orEmpty().forEach(::onPosted)
        }
        Notes.cancel = ::cancelNotification
        Notes.snooze = { snoozeNotification(it, SNOOZE_MINUTES * 60_000L) }
        val (fixed, rest) = activeNotifications.orEmpty().mapNotNull { it.toNote(currentRanking) }.partition { it.fixed }
        Notes.standing = fixed
        Notes.all = rest
        Notes.heard = true
    }

    override fun onListenerDisconnected() {
        Notes.heard = false
        live?.stop()
        live = null
        Notes.cancel = {}
        Notes.snooze = {}
        Notes.all = emptyList()
        Notes.standing = emptyList()
        Notes.ringing = emptySet()
    }

    // إشعار التنزيل يتحدث عدة مرات في الثانية، فلا تُقرأ القائمة كلها من النظام مع كل تحديث.
    override fun onNotificationPosted(sbn: StatusBarNotification, ranking: RankingMap?) {
        if ((application as Harf).safe) return
        live?.onPosted(sbn)
        val old = Notes.find(sbn.key)
        val note = sbn.toNote(ranking)
        // قد يبدأ دائمًا ثم يصير عاديًا، كتنزيل اكتمل. وما لم يتغير من القائمتين لا يُكتب.
        if (note?.fixed == true || Notes.standing.any { it.key == sbn.key })
            Notes.standing = Notes.standing.filter { it.key != sbn.key } + listOfNotNull(note?.takeIf { it.fixed })
        if (old?.fixed == false || note?.fixed == false)
            Notes.all = Notes.all.filter { it.key != sbn.key } + listOfNotNull(note?.takeIf { !it.fixed })
        // كما يفعل النظام: المهم وحده ينبثق، والتحديث الصامت لا ينبثق ثانية.
        val rank = Ranking().takeIf { ranking?.getRanking(sbn.key, it) == true } ?: return
        // رُدّ عليها أو أُجّل المنبه: قد يرن بالمفتاح نفسه ثانية.
        if (rank.importance < NotificationManager.IMPORTANCE_HIGH || !rank.matchesInterruptionFilter()) return hush(sbn.key)
        val opened = ring(sbn)
        val silentUpdate = old != null && sbn.notification.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0
        // الدائم له مكانه في اللوحة والجزيرة، إلا إن كان النظام سينبثق به لأول مرة وقد مُنع، كمنبه تطبيق لا يعلن أنه منبه.
        val pops = note?.card == true && !silentUpdate || note?.fixed == true && old == null && !opened && Takeover.hidesSystem(this)
        if (note != null && pops) Notes.arrival = Arrival(note)
    }

    /**
     * المكالمة الواردة والمنبّه وشاشة قفل حرف ظاهرة: يراها النظام تطبيقًا مفتوحًا فوق قفله، فيكتفي ببطاقة صغيرة فوق شاشة خافتة.
     * فتُفتح شاشتهما الكاملة من هنا. وإن كانت الشاشة مطفأة فتحها النظام.
     * وكذلك والجوال مفتوح إن مُنعت لوحة النظام ([Takeover.hidesSystem])، فمعها لا تظهر حتى البطاقة. ومرة واحدة لكل رنين، لا مع كل تحديث لإشعاره.
     * يعيد true إن فتحها.
     */
    private fun ring(sbn: StatusBarNotification): Boolean {
        val notification = sbn.notification
        val incoming = notification.extras.getInt(Notification.EXTRA_CALL_TYPE) == Notification.CallStyle.CALL_TYPE_INCOMING
        val screen = notification.fullScreenIntent ?: notification.contentIntent.takeIf { incoming }
        val rings = incoming || notification.fullScreenIntent != null && notification.category in RINGING
        if (rings) Notes.ringing += sbn.key else hush(sbn.key)
        val hidden = (application as Harf).lockUp || rings && Takeover.hidesSystem(this)
        return screen != null && hidden && getSystemService(PowerManager::class.java).isInteractive && rung.add(sbn.key) && send(screen)
    }

    private fun hush(key: String) {
        rung -= key
        Notes.ringing -= key
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, ranking: RankingMap?) {
        hush(sbn.key)
        live?.onRemoved(sbn.key)
        if (Notes.standing.any { it.key == sbn.key }) Notes.standing = Notes.standing.filter { it.key != sbn.key }
        else Notes.all = Notes.all.filter { it.key != sbn.key }
    }

    /** null لما لا يُعرض كإشعار: ملخص المجموعة يكرر أبناءه، والمشغّل له بطاقته، وما كان دائمًا بلا نص. */
    private fun StatusBarNotification.toNote(rankings: RankingMap?): Note? {
        val flags = notification.flags
        val extras = notification.extras
        val media = extras.containsKey(Notification.EXTRA_MEDIA_SESSION)
        if (flags and Notification.FLAG_GROUP_SUMMARY != 0 || packageName == this@NotesService.packageName || media && !isClearable) return null
        val ranking = Ranking().takeIf { rankings?.getRanking(key, it) == true }
        fun extra(name: String) = extras.getCharSequence(name)?.toString().orEmpty().trim()
        val title = extra(Notification.EXTRA_TITLE)
        val text = extra(Notification.EXTRA_TEXT)
        val hasWords = (title + text).isNotEmpty()
        if (!isClearable && !hasWords) return null
        val (replies, others) = notification.actions.orEmpty().filter { it.title != null && it.actionIntent != null }
            .partition { action -> action.remoteInputs.orEmpty().any { it.allowFreeFormInput } }
        val override = ranking?.lockscreenVisibilityOverride?.takeIf { it != Ranking.VISIBILITY_NO_OVERRIDE }
        val loud = (ranking?.importance ?: NotificationManager.IMPORTANCE_DEFAULT) >= NotificationManager.IMPORTANCE_DEFAULT
        val said = Notification.MessagingStyle.Message.getMessagesFromBundleArray(extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java))
        val me = extras.getParcelable(Notification.EXTRA_MESSAGING_PERSON, Person::class.java)
        fun Notification.MessagingStyle.Message.other() = senderPerson?.takeIf { me == null || it.key != me.key || it.name?.toString() != me.name?.toString() }
        val group = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
        // المنبه القادم بعد ساعات له الفئة نفسها، لكنه لا يرن.
        val urgent = !isClearable && (notification.category == Notification.CATEGORY_CALL || notification.category == Notification.CATEGORY_ALARM && loud)
        val progress = extras.progress()
        // بلا وقت بداية لا شيء يُعد.
        val clock = Ticking(notification.`when`, extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
            .takeIf { extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) && it.base > 0 }
        return Note(
            key, packageName, user, title, text, postTime,
            open = notification.contentIntent,
            autoCancel = flags and Notification.FLAG_AUTO_CANCEL != 0,
            badge = isClearable && ranking?.canShowBadge() ?: true,
            card = isClearable && hasWords && loud,
            visibility = override ?: notification.visibility,
            hidden = override == Notification.VISIBILITY_PRIVATE,
            full = extra(Notification.EXTRA_BIG_TEXT).ifEmpty { text },
            reply = replies.firstOrNull(),
            actions = others.filter { it.remoteInputs.isNullOrEmpty() }.take(3),
            quiet = hasWords && !media && if (isClearable) !loud else !urgent && progress == null && clock == null,
            fixed = !isClearable,
            urgent = urgent,
            progress = progress,
            clock = clock,
            talk = said.takeLast(TALK).filter { !it.text.isNullOrBlank() }.map { message ->
                val by = message.other()
                Said(if (by == null) "أنت" else by.name?.toString().takeIf { group }, message.text.toString().trim())
            },
            face = notification.getLargeIcon() ?: said.asReversed().firstNotNullOfOrNull { it.other() }?.icon,
            picture = extras.getParcelable(Notification.EXTRA_PICTURE_ICON, Icon::class.java)
                ?: extras.getParcelable(Notification.EXTRA_PICTURE, Bitmap::class.java)?.let(Icon::createWithBitmap),
        )
    }
}

/** ما يكفي من المحادثة لتفهم آخر رسالة. */
private const val TALK = 4

private fun Bundle.progress(): Loading? {
    if (getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)) return Loading(null)
    val whole = getInt(Notification.EXTRA_PROGRESS_MAX)
    return if (whole <= 0) null else Loading((getInt(Notification.EXTRA_PROGRESS) / whole.toFloat()).coerceIn(0f, 1f))
}

fun Context.currentPrivacy() = when {
    !keyguard.isDeviceLocked -> Privacy.Unlocked
    systemShowsTextWhenLocked() -> Privacy.Allowed
    else -> Privacy.Private
}

/** اختيارك في إعدادات سامسونج: هل يظهر نص الإشعارات والجوال مقفل؟ عند الشك يبقى مخفيًا. */
fun Context.systemShowsTextWhenLocked() = try {
    Settings.Secure.getInt(contentResolver, "lock_screen_allow_private_notifications", 0) == 1
} catch (_: SecurityException) {
    false
}
