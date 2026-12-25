package app.harf.launcher

import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** بين قراءة وأخرى والقائمة ظاهرة، وكل كم قراءة يبدأ بحث عن الشبكات: نحو 10 ثوان كإعدادات الجوال. */
private const val LOOK_MS = 1_500L
private const val SCAN_EVERY = 7
/** أطول ما يُنتظر جهاز بلوتوث حتى يجيب، وما يأخذه تشغيل الواي فاي أو البلوتوث. */
private const val DEVICE_MS = 12_000L
private const val WAKE_MS = 6_000L

/** لهما قائمة داخل اللوحة ما دام Shizuku يعمل، ولغيرهما صفحة النظام. */
val Toggle.hasList get() = this == Toggle.Wifi || this == Toggle.Bluetooth

/** يعمل فعلًا: مع الطيران يكتب النظام في إعداد الواي فاي 3، أي متوقف. */
private fun Context.isOn(toggle: Toggle) =
    if (toggle == Toggle.Wifi) Settings.Global.getInt(contentResolver, Settings.Global.WIFI_ON, 0) in 1..2
    else getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true

/**
 * شبكات الواي فاي أو أجهزة البلوتوث، مكان ما تحت رأس اللوحة.
 * كل ما تقرؤه من النظام يبدأ معها وينتهي معها: لا بحث ولا انتظار وهي مغلقة أو الشاشة مطفأة.
 */
@Composable
fun NearCard(toggle: Toggle, glass: GlassSource, modifier: Modifier, onBack: () -> Unit) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val ink = rememberGlassInk(glass)
    Column(
        modifier
            .fillMaxWidth()
            .glass(glass, 26.dp, ink, READ)
            .clip(RoundedCornerShape(26.dp))
            // الضغط بين الصفوف لا يغلق القائمة.
            .pointerInput(Unit) { detectTapGestures { focus.clearFocus() } }
            .animateContentSize(spring(dampingRatio = .8f, stiffness = 320f))
            .padding(vertical = 8.dp),
    ) {
        // سهمه فوق علامات الصفوف، وعنوانه فوق أسمائها.
        Row(Modifier.padding(start = 6.dp, end = 18.dp, bottom = 4.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
            val touches = remember { MutableInteractionSource() }
            Box(
                Modifier.jelly(touches, depth = .14f).size(48.dp).clip(CircleShape).clickable(touches, indication = null, role = Role.Button, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(R.drawable.ic_expand), "رجوع", Modifier.size(24.dp).graphicsLayer { rotationZ = -90f }, tint = ink.color) }
            Text(toggle.label, Modifier.semantics { heading() }, color = ink.color, style = MaterialTheme.typography.bodyLarge)
        }
        ink.Provide { if (toggle == Toggle.Wifi) Networks(glass, ink) else Devices(glass, ink) }
        Line(
            "كل الإعدادات", ink, if (toggle == Toggle.Bluetooth) "ومنها يُقرن جهاز جديد" else null,
            start = { Icon(painterResource(R.drawable.ic_gear), contentDescription = null, Modifier.size(22.dp), tint = ink.color) },
        ) { context.openPage(toggle) }
    }
}

/** يقرأ عند ظهور القائمة ثم كل [LOOK_MS]، ويسكن مع انطفاء الشاشة. [look] يُعطى رقم القراءة. */
@Composable
private fun Looking(look: suspend (Int) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var round = 0
            while (true) {
                look(round++)
                delay(LOOK_MS)
            }
        }
    }
}

/** حال قائمة الشبكات. كلمة المرور تمر من هنا ولا تبقى. */
@Stable
private class NetList(private val scope: CoroutineScope) {
    private var found by mutableStateOf<List<Net>?>(null)
    var refused by mutableStateOf(false)
        private set
    /** ما فُتح تحت صفها حقل كلمة المرور، أو أزرارها إن كانت المتصلة. */
    var open by mutableStateOf<Net?>(null)
    var wanted by mutableStateOf<Net?>(null)
        private set
    var trial by mutableStateOf<Trial?>(null)
        private set
    private var since = 0L

    /** null قبل أول قراءة. وما تكتب كلمة مروره أو تتصل به يبقى ولو غاب عن البث. */
    val nets get() = found?.let { all -> all + listOfNotNull(open, wanted).distinctBy { it.key }.filter { kept -> all.none { it.key == kept.key } } }

    fun trialOf(net: Net) = trial.takeIf { wanted?.key == net.key }

    suspend fun look(scan: Boolean) {
        val now = Shell.nets(scan)
        refused = now == null
        if (now == null) return
        val before = found
        // لا يتحرك صف وأنت تكتب تحته.
        found = if (open == null || before == null) now else now.sortedBy { net -> before.indexOfFirst { it.key == net.key }.let { if (it < 0) before.size else it } }
        val tried = wanted ?: return
        if (trial == Trial.WrongKey) return
        val net = now.find { it.key == tried.key }
        trial = trialOf(net, SystemClock.elapsedRealtime() - since)
        when (trial) {
            Trial.Done -> { wanted = null; trial = null }
            Trial.WrongKey -> {
                // لم تكن محفوظة قبل محاولتك، فلا تبقى في الجوال بكلمة خاطئة.
                if (!tried.saved && net != null) Shell.forget(net)
                open = tried
            }
            else -> Unit
        }
    }

    fun press(net: Net, onSettings: () -> Unit) {
        when {
            trialOf(net) == Trial.Going || net.tie == Tie.Joining -> Unit
            open?.key == net.key -> open = null
            net.tie == Tie.Joined || net.needsKey || trialOf(net) == Trial.WrongKey -> open = net
            net.lock == Lock.Account && !net.saved -> onSettings()
            else -> join(net)
        }
    }

    fun join(net: Net, key: String? = null) {
        open = null
        wanted = net
        trial = Trial.Going
        since = SystemClock.elapsedRealtime()
        scope.launch { if (!Shell.join(net, key) && wanted === net) trial = Trial.Failed }
    }

    fun leave(net: Net, forget: Boolean) {
        open = null
        scope.launch {
            if (forget) Shell.forget(net) else Shell.leave(net)
            look(scan = false)
        }
    }
}

@Composable
private fun Networks(glass: GlassSource, ink: GlassInk) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val list = remember { NetList(scope) }
    var on by remember { mutableStateOf(context.isOn(Toggle.Wifi)) }
    Looking { round ->
        on = context.isOn(Toggle.Wifi)
        if (on) list.look(scan = round % SCAN_EVERY == 0)
    }
    val nets = list.nets
    when {
        !on -> Off(Toggle.Wifi, glass, ink)
        list.refused -> Words("لا يعرض الجوال شبكاته هنا الآن", ink)
        nets.isNullOrEmpty() -> Words("يبحث عن الشبكات…", ink)
        else -> for (net in nets) key(net.key) {
            val open = list.open?.key == net.key
            val label = isolated(net.name)
            Line(
                label, ink, net.says(list.trialOf(net)),
                start = { Waves(net.waves, ink) },
                end = {
                    if (net.tie == Tie.Joined) Icon(painterResource(R.drawable.ic_done), contentDescription = null, Modifier.size(22.dp), tint = ink.color)
                    else if (net.lock != Lock.None) Icon(painterResource(R.drawable.ic_kept), "محمية", Modifier.size(20.dp), tint = ink.color)
                },
                more = if (!open) null else ({
                    if (net.tie == Tie.Joined) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassButton(glass, "اقطع الاتصال") { list.leave(net, forget = false) }
                        if (net.saved) GlassButton(glass, "انسَ الشبكة") { list.leave(net, forget = true) }
                    } else KeyField(glass, ink, net) { list.join(net, it) }
                }),
            ) { list.press(net) { context.openPage(Toggle.Wifi) } }
        }
    }
}

/** لا تُحفظ مع حال الشاشة، وتُمحى حين يُغلق الحقل. ونوع الحقل يمنع لوحة المفاتيح من تعلّمها. */
@Composable
private fun KeyField(glass: GlassSource, ink: GlassInk, net: Net, onJoin: (key: String) -> Unit) {
    var words by remember { mutableStateOf("") }
    var seen by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val key = keyOf(words, net.security)
    fun join() { if (key != null) onJoin(key) }
    LaunchedEffect(field) { field.requestFocus() }
    // الزر على سطر الحقل لا تحته: ما يرتفع فوق لوحة المفاتيح هو الحقل وحده.
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            words, { words = it },
            Modifier.weight(1f).focusRequester(field).semantics { contentDescription = "كلمة مرور ${net.name}" },
            textStyle = MaterialTheme.typography.labelLarge.copy(color = ink.color, textDirection = TextDirection.Ltr, textAlign = TextAlign.Right),
            cursorBrush = SolidColor(ink.color),
            singleLine = true,
            visualTransformation = if (seen) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions { join() },
        ) { inner ->
            Row(Modifier.heightIn(min = 48.dp).well(ink, 24.dp).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f), Alignment.CenterStart) {
                    if (words.isEmpty()) Text("كلمة المرور", color = ink.quiet, style = MaterialTheme.typography.labelLarge)
                    inner()
                }
                val touches = remember { MutableInteractionSource() }
                Box(Modifier.jelly(touches, depth = .14f).size(48.dp).clickable(touches, indication = null) { seen = !seen }, Alignment.Center) {
                    Icon(painterResource(if (seen) R.drawable.ic_eye_off else R.drawable.ic_eye), if (seen) "أخفِ كلمة المرور" else "أظهر كلمة المرور", Modifier.size(22.dp), tint = ink.color)
                }
            }
        }
        // يظهر حين يكتمل ما يقبله الجوال، وأقله 8 في أغلب الشبكات.
        AnimatedVisibility(key != null) { Box(Modifier.padding(start = 8.dp)) { GlassButton(glass, "اتصل", onClick = ::join) } }
    }
}

/** جهاز طلبت وصله أو فصله. [failed] لم يجب. */
private data class Asked(val address: String, val on: Boolean, val since: Long, val failed: Boolean = false)

@Composable
private fun Devices(glass: GlassSource, ink: GlassInk) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(context.isOn(Toggle.Bluetooth)) }
    var devices by remember { mutableStateOf<List<Paired>?>(null) }
    var refused by remember { mutableStateOf(false) }
    var asked by remember { mutableStateOf<Asked?>(null) }
    Looking {
        on = context.isOn(Toggle.Bluetooth)
        if (!on) return@Looking
        val now = Shell.paired()
        refused = now == null
        devices = now ?: devices
        asked = asked?.let { was ->
            if (devices?.find { it.address == was.address }?.joined == was.on) null
            else was.copy(failed = was.failed || SystemClock.elapsedRealtime() - was.since > DEVICE_MS)
        }
    }
    when {
        !on -> Off(Toggle.Bluetooth, glass, ink)
        refused -> Words("لا يعرض الجوال أجهزته هنا الآن", ink)
        devices?.isEmpty() == true -> Words("لا أجهزة مقترنة بالجوال", ink)
        else -> for (device in devices.orEmpty()) key(device.address) {
            val mine = asked?.takeIf { it.address == device.address }
            Line(
                isolated(device.name), ink,
                when {
                    mine?.failed == true -> if (mine.on) "لم يستجب الجهاز" else "تعذّر الفصل"
                    mine != null -> if (mine.on) "يتصل…" else "يُفصل…"
                    device.joined -> "متصل"
                    else -> null
                },
                start = { Icon(painterResource(iconOf(device.kind)), contentDescription = null, Modifier.size(22.dp), tint = ink.color) },
                end = {
                    if (device.battery in 0..100) Text(ltr("${device.battery}%"), Modifier.semantics { contentDescription = "بطاريته ${device.battery}%" }, color = ink.color, style = MaterialTheme.typography.labelMedium)
                    if (device.joined) Icon(painterResource(R.drawable.ic_done), contentDescription = null, Modifier.size(22.dp), tint = ink.color)
                },
            ) {
                if (mine != null && !mine.failed) return@Line
                val ask = Asked(device.address, !device.joined, SystemClock.elapsedRealtime())
                asked = ask
                scope.launch { if (!Shell.link(device, ask.on) && asked == ask) asked = ask.copy(failed = true) }
            }
        }
    }
}

private fun iconOf(kind: Int) = when (kind) {
    BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER, BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO, BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO,
    BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO -> R.drawable.ic_speaker
    else -> if (kind and 0x1F00 == BluetoothClass.Device.Major.AUDIO_VIDEO) R.drawable.ic_headphones else R.drawable.ic_bluetooth
}

/** اسم كتبه غيرك، قد يكون بأي لغة: يأخذ مكانه من السطر ولا يقلب ما حوله. */
private fun isolated(name: String) = "\u2068$name\u2069"

@Composable
private fun Off(toggle: Toggle, glass: GlassSource, ink: GlassInk) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var waking by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 18.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(if (toggle == Toggle.Wifi) "الواي فاي متوقف" else "البلوتوث متوقف", color = ink.color, style = MaterialTheme.typography.labelLarge)
        GlassButton(glass, if (waking) "لحظة…" else "شغّله") {
            if (waking) return@GlassButton
            waking = true
            scope.launch {
                if (Shell.turn(toggle, true)) delay(WAKE_MS) else context.openPage(toggle)
                waking = false
            }
        }
    }
}

@Composable
private fun Words(text: String, ink: GlassInk) =
    Text(text, Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = ink.color, style = MaterialTheme.typography.labelMedium)

/** صف في القائمة: ما يدل عليه، واسمه وحاله، وعلامته. و[more] ينفتح تحته. */
@Composable
private fun Line(
    text: String, ink: GlassInk, detail: String? = null,
    start: @Composable () -> Unit, end: @Composable () -> Unit = {}, more: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) = Column(Modifier.fillMaxWidth()) {
    val touches = remember { MutableInteractionSource() }
    val type = MaterialTheme.typography
    Row(
        Modifier
            .jelly(touches, depth = .04f)
            .fillMaxWidth()
            .clickable(touches, indication = null, role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 18.dp, vertical = 6.dp),
        Arrangement.spacedBy(14.dp),
        Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), Alignment.Center) { start() }
        Column(Modifier.weight(1f)) {
            Text(text, color = ink.color, style = type.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            AnimatedContent(detail, transitionSpec = { swap() }, label = "state") {
                if (it != null) Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = ink.quiet, style = type.labelMedium, maxLines = 1)
            }
        }
        end()
    }
    // يبقى ما فيه حتى يكتمل إغلاقه.
    val last = remember { arrayOfNulls<@Composable () -> Unit>(1) }
    if (more != null) last[0] = more
    AnimatedVisibility(more != null, enter = expandVertically(spring(dampingRatio = .8f, stiffness = 420f)) + fadeIn(), exit = shrinkVertically(spring(stiffness = 700f)) + fadeOut()) {
        Box(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 2.dp, bottom = 10.dp)) { last[0]?.invoke() }
    }
}

/** إشارة الشبكة كما في الشريط العلوي: نقطة وثلاثة أقواس يضيء منها بقدر قوتها. */
@Composable
private fun Waves(level: Int, ink: GlassInk) = Canvas(Modifier.size(22.dp, 17.dp).semantics { contentDescription = "إشارتها ${ltr("$level/3")}" }) {
    val foot = Offset(size.width / 2, size.height * .93f)
    val line = size.height * .13f
    drawCircle(ink.color, line * .95f, foot.copy(y = foot.y - line * .5f))
    for (i in 1..3) {
        val r = size.height * (.07f + .265f * i)
        drawArc(ink.color, 226f, 88f, false, foot - Offset(r, r), Size(r * 2, r * 2), if (i <= level) 1f else .3f, Stroke(line, cap = StrokeCap.Round))
    }
}
