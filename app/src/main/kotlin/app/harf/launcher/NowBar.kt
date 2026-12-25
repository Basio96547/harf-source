package app.harf.launcher

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.icu.text.SimpleDateFormat
import android.icu.util.ULocale
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.util.Calendar
import java.util.Date

/** ما يعمل الآن بين زري القفل: أغنية وزر إيقافها، ومؤقت. الضغط يفتح تطبيقه بعد فتح القفل. */
@Composable
fun NowBar(vm: LauncherViewModel, glass: GlassSource, media: Playing?, timer: Countdown?, modifier: Modifier, act: (then: () -> Unit) -> Unit) {
    val view = LocalView.current
    val ink = rememberGlassInk(glass)
    val touches = remember { MutableInteractionSource() }
    var bounds by remember { mutableStateOf(Rect.Zero) }
    fun open() {
        val (packageName, request) = sourceOf(media ?: timer)
        val app = vm.apps?.find { it.component.packageName == packageName }
        if (app != null) act { vm.launch(app, view, bounds, request) } else if (request != null) act { view.context.send(request) }
    }
    Row(
        modifier.onGloballyPositioned { bounds = it.boundsInWindow() }.fillMaxWidth().height(56.dp).glass(glass, 28.dp, ink, READ, touch = rememberGlassTouch(touches)).clip(CircleShape)
            .clickable(touches, indication = null, onClick = ::open).padding(horizontal = 10.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        if (media != null) Cover(vm, media, 36.dp, 11.dp) else Icon(painterResource(R.drawable.ic_snooze), contentDescription = null, Modifier.size(26.dp), tint = ink.color)
        val title = media?.title?.ifEmpty { "يعمل الآن" } ?: timer?.title.orEmpty().ifEmpty { "مؤقت" }
        AnimatedContent(title, Modifier.weight(1f), transitionSpec = { swap() }, label = "title") {
            val type = MaterialTheme.typography
            Text(it, Modifier.fillMaxWidth(), color = ink.color, style = if (media == null) type.labelLarge else type.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (timer != null) Left(timer, if (media == null) 18f else 13f, ink.color, short = media != null)
        if (media != null) {
            val taps = remember { MutableInteractionSource() }
            val pause by animateFloatAsState(if (media.isPlaying) 1f else 0f, spring(.6f, 420f), label = "pause")
            Box(
                Modifier.jelly(taps, depth = .2f).size(44.dp).clip(CircleShape).clickable(taps, indication = null, onClick = media::toggle)
                    .semantics { contentDescription = if (media.isPlaying) "أوقف مؤقتًا" else "شغّل" },
                Alignment.Center,
            ) { Canvas(Modifier.size(22.dp)) { playPause(pause, ink.color) } }
        }
    }
}

/** تحت ساعة القفل: المنبّه القادم، وكم يبقى حتى تمتلئ البطارية. مستواها في الشريط العلوي أصلًا. */
@Composable
fun Glances(charge: Charge, status: PhoneStatus, now: Date, ink: () -> Color, act: (then: () -> Unit) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val alarms = remember { context.getSystemService(AlarmManager::class.java) }
    var alarm by remember { mutableStateOf(alarms.nextAlarmClock) }
    LifecycleResumeEffect(Unit) {
        val changes = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { alarm = alarms.nextAlarmClock }
        }
        context.registerReceiver(changes, IntentFilter(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED))
        alarm = alarms.nextAlarmClock
        onPauseOrDispose { context.unregisterReceiver(changes) }
    }
    val rings = alarm?.takeIf { it.triggerTime > now.time }
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        if (rings != null) Glance(R.drawable.ic_alarm, alarmText(rings.triggerTime, now.time, DateFormat.is24HourFormat(context)), "المنبّه القادم", ink) {
            rings.showIntent?.let { act { context.send(it) } }
        }
        if (status.charging) Glance(R.drawable.ic_bolt, fullText(status.battery, charge.fullIn), null, ink)
    }
}

@Composable
private fun Glance(icon: Int, text: String, about: String?, ink: () -> Color, onClick: (() -> Unit)? = null) {
    val touches = remember { MutableInteractionSource() }
    Row(
        (if (onClick == null) Modifier else Modifier.jelly(touches, depth = .1f).clickable(touches, indication = null, onClick = onClick))
            .height(32.dp).semantics(mergeDescendants = true) { if (about != null) contentDescription = "$about $text" },
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), { ink() }, contentDescription = null, Modifier.size(18.dp))
        BasicText(text, style = MaterialTheme.typography.labelMedium, maxLines = 1, color = { ink() })
    }
}

/** «7:00»، ومعه «غدًا» أو اسم اليوم إن لم يكن اليوم. */
fun alarmText(at: Long, now: Long, wide: Boolean): String {
    val locale = ULocale.forLanguageTag("ar-u-nu-latn")
    val time = SimpleDateFormat(if (wide) "HH:mm" else "h:mm", locale).format(Date(at))
    fun day(ms: Long) = Calendar.getInstance().run { timeInMillis = ms; set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); timeInMillis / 1000 }
    // ظهرًا إلى ظهر، ولو تغيرت الساعة صيفًا.
    val days = Math.round((day(at) - day(now)) / 86_400.0)
    return when (days) {
        0L -> time
        1L -> "غدًا $time"
        else -> "${SimpleDateFormat("EEEE", locale).format(Date(at))} $time"
    }
}
