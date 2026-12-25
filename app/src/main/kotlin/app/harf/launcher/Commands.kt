package app.harf.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.app.SearchManager
import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.core.net.toUri
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** ما يظهر تحت حقل الأوامر. لا يُنفَّذ شيء مما في [buttons] قبل أن تضغطه. */
class Reply(val text: String, val buttons: List<Pair<String, () -> Unit>> = emptyList())

private class Person(val name: String, val number: String)

/** ما يُعرض من الأسماء حين يتشابه أكثر من واحد. */
private const val CHOICES = 4

/**
 * من كلامك إلى فعل. المكالمة والرسالة تُسأل عنهما دائمًا بالاسم والرقم، وحرف لا يتصل ولا يرسل: يفتح الهاتف أو الرسائل جاهزة.
 * والبحث والطريق كذلك، لأن كلامك يذهب بهما إلى تطبيق يتصل بالإنترنت. وغيرها يُسأل عنه حين يشك النموذج.
 */
class Commander(private val vm: LauncherViewModel, private val view: View, private val scope: CoroutineScope) {
    private val context get() = view.context
    /** يعرض سؤال النظام عن إذن، وجوابه يصل إلى [answered]. */
    var request: (permission: String) -> Unit = {}
    private var answer: CompletableDeferred<Boolean>? = null
    private var work: Job? = null

    var words by mutableStateOf("")
        private set
    var reply by mutableStateOf<Reply?>(null)
        private set

    val ear: Ear = Ear(
        view.context,
        scope,
        expected = {
            val people = if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) context.people() else emptyList()
            expectedWords(vm.apps.orEmpty().map { it.label }) to expectedPeople(people.map { it.name })
        },
        heard = { said, last ->
            words = said
            if (last) submit()
        },
        told = { reason, fix ->
            reply = Reply(reason, if (fix == null) emptyList() else listOf("نزّلها" to { fix(); say("طلبتها من الجوال، وقد يسألك قبل التنزيل") }, NO))
        },
    )
    private val NO get() = "لا" to { reply = null }

    private fun say(text: String) { reply = Reply(text) }
    private fun ask(question: String, yes: String, action: () -> Unit) { reply = Reply(question, listOf(yes to action, NO)) }
    private fun begin(step: suspend () -> Unit) {
        work?.cancel()
        work = scope.launch { step() }
    }

    fun answered(granted: Boolean) { answer?.complete(granted) }

    fun close() = ear.stop()

    /** كلام جديد يلغي السؤال عن الذي قبله، حتى لا تقول «نعم» لغير ما تراه. */
    fun type(text: String) {
        work?.cancel()
        words = text
        reply = null
    }

    fun submit() {
        val said = words.trim()
        if (said.isEmpty()) return
        ear.stop()
        begin {
            try {
                follow(Words.order(context, said))
            } catch (e: NpuMissing) {
                say("لا أستطيع فهم الأوامر الآن. ${e.message}")
            }
        }
    }

    fun listen() {
        if (ear.listening) return ear.stop()
        begin {
            if (allowed(Manifest.permission.RECORD_AUDIO)) {
                reply = null
                words = ""
                ear.start()
            } else needs("لا أسمعك بلا إذن الميكروفون. اكتب الأمر، أو اسمح به.")
        }
    }

    /** يُطلب الإذن حين يحتاجه أمرك أول مرة، لا قبله. */
    private suspend fun allowed(permission: String): Boolean {
        if (context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) return true
        val waited = CompletableDeferred<Boolean>().also { answer = it }
        request(permission)
        return waited.await()
    }

    /** بعد الرفض مرتين لا يعرض النظام سؤاله، فلا يبقى إلا صفحة الأذونات. */
    private fun needs(reason: String) { reply = Reply(reason, listOf("أذونات حرف" to { context.openOwnInfo() }, NO)) }

    private fun open(intent: Intent, failure: String): Boolean = try {
        context.startActivity(intent)
        words = ""
        reply = null
        true
    } catch (_: ActivityNotFoundException) {
        say(failure)
        false
    } catch (_: SecurityException) {
        say(failure)
        false
    }

    private suspend fun follow(order: Order) {
        val command = order.command
        fun said(slot: Slot) = order.slots.getValue(slot)
        when {
            command == Command.None -> say("لم أفهم هذا أمرًا للجوال. جرّب «اتصل بأحمد» أو «شغّل الكشاف».")
            !order.complete -> say("فهمت «${command.says}» ولم أفهم ${command.slots.first().says}. اكتبه كاملًا.")
            command == Command.Call || command == Command.Message -> reach(order)
            command == Command.OpenApp -> openApp(said(Slot.App), order.sure)
            command == Command.Alarm -> alarm(said(Slot.Time), order.sure)
            command == Command.Timer -> timer(said(Slot.Time), order.sure)
            command == Command.Search -> said(Slot.Text).let { query ->
                ask("البحث في الويب عن «$query»؟", "ابحث") {
                    open(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query), "لا يوجد تطبيق يبحث في الويب")
                }
            }
            command == Command.Navigate -> said(Slot.Text).let { place ->
                ask("الطريق إلى «$place»؟", "افتح الخرائط") { open(Intent(Intent.ACTION_VIEW, "geo:0,0?q=${Uri.encode(place)}".toUri()), "لا يوجد تطبيق خرائط") }
            }
            order.sure -> perform(command)
            else -> ask("${command.says}؟", "نعم") { begin { perform(command) } }
        }
    }

    private suspend fun perform(command: Command) {
        reply = null
        val result = context.perform(command)
        words = ""
        reply = result?.let { Reply(it) }
    }

    private suspend fun reach(order: Order) {
        val named = order.slots[Slot.Contact]
        val text = order.slots[Slot.Text].orEmpty()
        val call = order.command == Command.Call
        val number = dialable(order.slots[Slot.Time] ?: named.orEmpty())
        if (number != null) return confirm(Person("", number), call, text)
        if (named == null) return say("لم أفهم الرقم «${order.slots[Slot.Time]}»")
        if (!allowed(Manifest.permission.READ_CONTACTS)) return needs("لا أعرف رقم «$named» بلا إذن جهات الاتصال. يُقرأ على جوالك ولا يخرج منه.")
        val people = bestMatches(named, context.people()) { it.name }.found
        when (people.size) {
            0 -> say("لا أجد «$named» في جهات الاتصال")
            1 -> confirm(people.first(), call, text)
            else -> reply = Reply(
                (if (call) "بمن أتصل؟" else "لمن الرسالة؟") + if (people.size > CHOICES) " وجدت ${people.size}، فإن لم تره فاكتب الاسم كاملًا." else "",
                people.take(CHOICES).map { person -> "${person.name}  ${ltr(person.number)}" to { reach(person, call, text) } } + NO,
            )
        }
    }

    private fun confirm(person: Person, call: Boolean, text: String) {
        val who = if (person.name.isEmpty()) "الرقم ${ltr(person.number)}" else "«${person.name}» على ${ltr(person.number)}"
        if (call) ask("الاتصال بـ $who؟", "اتصل") { reach(person, call, text) }
        else ask("رسالة إلى $who${if (text.isEmpty()) "" else ": «$text»"}؟ تراجعها في تطبيق الرسائل وترسلها أنت.", "افتح الرسالة") { reach(person, call, text) }
    }

    private fun reach(person: Person, call: Boolean, text: String) {
        if (call) open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", person.number, null)), "لا يوجد تطبيق هاتف")
        else open(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", person.number, null)).putExtra("sms_body", text), "لا يوجد تطبيق رسائل")
    }

    private fun openApp(name: String, sure: Boolean) {
        val apps = bestMatches(name, vm.apps.orEmpty()) { it.label }
        fun start(app: AppEntry) {
            words = ""
            reply = null
            vm.launch(app, view, Rect.Zero)
        }
        when {
            apps.found.size > 1 -> reply = Reply("أيها أفتح؟", apps.found.take(CHOICES).map { app -> app.label to { start(app) } } + NO)
            apps.found.size == 1 && apps.close && sure -> start(apps.found.first())
            apps.found.size == 1 -> ask("فتح «${apps.found.first().label}»؟", "افتح") { start(apps.found.first()) }
            // اسمه «الضبط» في جوال و«الإعدادات» في آخر.
            "اعدادات" in normalize(name) || "ضبط" in normalize(name) -> open(Intent(Settings.ACTION_SETTINGS), "تعذّر فتح الإعدادات")
            else -> say("لا أجد تطبيقًا باسم «$name»")
        }
    }

    private fun alarm(said: String, sure: Boolean) {
        val time = spokenAlarm(said, LocalDate.now()) ?: return askClock("لم أفهم الوقت «$said».")
        if (time.certain) setAlarm(time, sure)
        else reply = Reply("صباحًا أم مساءً؟", listOf(time, time.other).map { it.text to { setAlarm(it, sure = true) } } + NO)
    }

    private fun setAlarm(time: AlarmTime, sure: Boolean) {
        if (time.day != null && time.day != time.rings(LocalDateTime.now())) return askClock("تطبيق الساعة لا يقبل مني إلا أقرب ${time.text}، وأنت تريد يومًا آخر.")
        fun set() {
            val alarm = Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, time.hour).putExtra(AlarmClock.EXTRA_MINUTES, time.minute)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (open(alarm, NO_CLOCK)) say("طلبت من الساعة منبهًا ${time.text}")
        }
        if (sure) set() else ask("منبه ${time.text}؟", "اضبطه", ::set)
    }

    private fun askClock(reason: String) = ask("$reason تفتح الساعة وتختاره منها؟", "افتح الساعة") { open(Intent(AlarmClock.ACTION_SET_ALARM), NO_CLOCK) }

    private fun timer(said: String, sure: Boolean) {
        val seconds = spokenDuration(said)
        fun set() {
            val timer = Intent(AlarmClock.ACTION_SET_TIMER)
            if (seconds != null) timer.putExtra(AlarmClock.EXTRA_LENGTH, seconds).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (open(timer, NO_CLOCK) && seconds != null) say("طلبت من الساعة مؤقتًا ${durationText(seconds)}")
        }
        if (seconds == null) ask("لم أفهم المدة «$said». تفتح المؤقت وتختارها منه؟", "افتح المؤقت", ::set)
        else if (sure) set() else ask("مؤقت ${durationText(seconds)}؟", "اضبطه", ::set)
    }
}

private const val NO_CLOCK = "لا يوجد تطبيق ساعة يقبل هذا"

/** «٠٥٥ ١٢٣ ٤٥٦٧» إلى رقم يُطلب، وnull لما فيه غير الأرقام. */
internal fun dialable(said: String): String? = latinDigits(said).filterNot { it in " -()/." }
    .takeIf { number -> number.count(Char::isDigit) >= 3 && number.removePrefix("+").all(Char::isDigit) }

/** كل من له رقم. الرقم المحفوظ من تطبيقين أو برمز الدولة وبدونه يظهر مرة واحدة. */
private suspend fun Context.people(): List<Person> = withContext(Dispatchers.IO) {
    contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, "${Phone.IS_SUPER_PRIMARY} DESC")?.use { rows ->
        buildList {
            while (rows.moveToNext()) {
                val name = rows.getString(0) ?: continue
                val number = dialable(rows.getString(1).orEmpty()) ?: continue
                add(Person(name, number))
            }
        }
    }.orEmpty().distinctBy { it.name to it.number.takeLast(9) }
}

/** ما حدث فعلًا، أو null حين فُتحت صفحة أو قيل السبب: لا يقال «تم» لما لم يتم. */
private suspend fun Context.perform(command: Command): String? {
    fun page(action: String) = tryStart(Intent(action), "لا توجد هذه الصفحة على جهازك")
    fun ring(mode: Int) = try {
        audio.ringerMode = mode
        audio.ringerMode == mode
    } catch (_: SecurityException) {
        page(Settings.ACTION_SOUND_SETTINGS) // الدخول في الصامت والخروج منه يحتاجان إذن الإشعارات.
        false
    }
    suspend fun quiet(on: Boolean): Boolean {
        if (Toggle.Quiet in togglesOn() == on) return true
        press(Toggle.Quiet, isOn = !on)
        delay(300)
        return Toggle.Quiet in togglesOn() == on
    }
    fun louder(way: Int): Boolean {
        val most = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val next = audio.getStreamVolume(AudioManager.STREAM_MUSIC) + way * (most / 5).coerceAtLeast(1)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, next.coerceIn(0, most), AudioManager.FLAG_SHOW_UI)
        return true
    }
    fun player(key: Int): String {
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) audio.dispatchMediaKeyEvent(KeyEvent(action, key))
        return "أُرسل الطلب إلى المشغّل"
    }
    val done = when (command) {
        Command.TorchOn, Command.TorchOff -> Torch(this).set(command == Command.TorchOn)
        Command.DndOn, Command.DndOff -> quiet(command == Command.DndOn)
        Command.Vibrate -> ring(AudioManager.RINGER_MODE_VIBRATE)
        Command.Sound -> ring(AudioManager.RINGER_MODE_NORMAL)
        Command.Silent -> ring(AudioManager.RINGER_MODE_SILENT)
        Command.DarkOn, Command.DarkOff -> {
            val changed = setNight(command == Command.DarkOn)
            if (!changed) {
                toast("غيّره من هنا: لا يسمح أندرويد لحرف به إلا مع Shizuku")
                page(Settings.ACTION_DISPLAY_SETTINGS)
            }
            changed
        }
        Command.BrightUp, Command.BrightDown -> {
            val changed = stepBrightness(if (command == Command.BrightUp) .2f else -.2f)
            if (!changed) page(Settings.ACTION_DISPLAY_SETTINGS)
            changed
        }
        Command.VolumeUp -> louder(1)
        Command.VolumeDown -> louder(-1)
        Command.Play -> return player(KeyEvent.KEYCODE_MEDIA_PLAY)
        Command.Pause -> return player(KeyEvent.KEYCODE_MEDIA_PAUSE)
        Command.Next -> return player(KeyEvent.KEYCODE_MEDIA_NEXT)
        Command.Wifi -> return null.also { press(Toggle.Wifi, isOn = false) }
        Command.Bluetooth -> return null.also { press(Toggle.Bluetooth, isOn = false) }
        Command.Data -> return null.also { press(Toggle.Data, isOn = false) }
        Command.Airplane -> return null.also { press(Toggle.Airplane, isOn = false) }
        Command.Camera -> return null.also { page(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA) }
        else -> return null
    }
    return if (done) "تم ${command.says}" else null
}

/**
 * الوضع الداكن للجوال كله يحتاج صلاحية ليست لتطبيق عادي. مع Shizuku يغيّره أمر النظام نفسه.
 * ومع إذن تعديل الإعدادات وحده يُكتب الاختيار، ولا يقرؤه النظام إلا عند خروجه من وضع السيارة، فيدخله حرف ويخرج فورًا.
 */
@SuppressLint("WrongConstant") // الصفر مقبول، والقيمة التي يريدها الفاحص تُخرجك من التطبيق الذي أنت فيه.
suspend fun Context.setNight(on: Boolean): Boolean {
    val modes = getSystemService(UiModeManager::class.java)
    val wanted = if (on) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO
    if (modes.nightMode == wanted) return true
    Shell.night(on)
    // بعض الجوالات تسمح به مباشرة، ومن لا تسمح تتجاهله بلا خطأ.
    try {
        if (modes.nightMode != wanted) modes.nightMode = wanted
    } catch (_: SecurityException) { }
    if (modes.nightMode == wanted) return true
    if (!mayWriteSettings) return false
    val before = Settings.Secure.getInt(contentResolver, NIGHT_SETTING, UiModeManager.MODE_NIGHT_NO)
    Settings.Secure.putInt(contentResolver, NIGHT_SETTING, wanted)
    modes.enableCarMode(0)
    modes.disableCarMode(0)
    val changed = modes.nightMode == wanted
    if (!changed) Settings.Secure.putInt(contentResolver, NIGHT_SETTING, before)
    return changed
}

private const val NIGHT_SETTING = "ui_night_mode"

/** خمس الإضاءة كما تراها العين لا كما تُقاس. بلا الإذن الاختياري تُفتح صفحة الشاشة. */
private fun Context.stepBrightness(step: Float): Boolean {
    if (!mayWriteSettings) return false
    val now = brightnessPart(Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128))
    val next = brightnessRaw((now + step).coerceIn(.1f, 1f))
    return try {
        Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, next)
    } catch (_: SecurityException) {
        false
    }
}
