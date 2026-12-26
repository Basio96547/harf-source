package app.harf.launcher

import android.content.Intent
import android.icu.text.SimpleDateFormat
import android.icu.util.ULocale
import android.provider.Settings
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import java.util.Locale

/** أعلى اللوحة: الوقت والتاريخ، وتحرير المفاتيح والإعدادات والطاقة. */
@Composable
fun PanelHead(glass: GlassSource, editing: Boolean, modifier: Modifier, onEdit: () -> Unit) = Row(modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    val context = LocalContext.current
    val now by rememberMinute()
    val (time, day, date) = remember(now) {
        fun part(pattern: String) = SimpleDateFormat(pattern, ULocale.forLanguageTag("ar-${Locale.getDefault().country.ifEmpty { "SA" }}-u-nu-latn")).format(now)
        Triple(latinDigits(DateFormat.format(if (DateFormat.is24HourFormat(context)) "H:mm" else "h:mm", now).toString()), part("EEEE"), part("d MMMM"))
    }
    val ink = rememberGlassInk(glass)
    val type = MaterialTheme.typography
    // الأزرار تأخذ مكانها أولًا، فلا يضغطها خط كبير.
    Row(Modifier.weight(1f).inked(ink), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        FixedHeight { Text(
            time,
            color = ink.color, style = TextStyle(fontFamily = Ruqaa, fontSize = 46.sp, lineHeight = 52.sp), maxLines = 1,
        ) }
        Column {
            Text(day, color = ink.color, autoSize = TextAutoSize.StepBased(11.sp, type.labelLarge.fontSize), style = type.labelLarge.copy(lineHeight = 22.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(date, color = ink.color, autoSize = TextAutoSize.StepBased(10.sp, type.labelMedium.fontSize), style = type.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Seen(ink)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        HeadButton(glass, if (editing) "تم" else "رتّب المفاتيح", if (editing) R.drawable.ic_done else R.drawable.ic_edit, editing, onClick = onEdit)
        HeadButton(glass, "إعدادات الجوال", R.drawable.ic_gear) { context.tryStart(Intent(Settings.ACTION_SETTINGS), "تعذّر فتح الإعدادات") }
        HeadButton(glass, "الطاقة", R.drawable.ic_power) { context.openPowerCard() }
    }
}

/** الكاميرا والميكروفون باسميهما، فوق النقطتين اللتين في الشريط العلوي. */
@Composable
private fun Seen(ink: GlassInk) {
    val context = LocalContext.current
    val status = remember { (context.applicationContext as Harf).status }
    LifecycleStartEffect(status) {
        status.start()
        onStopOrDispose { status.stop() }
    }
    val what = listOfNotNull(if (status.inUse.camera) "الكاميرا" to CAMERA_IN_USE else null, if (status.inUse.mic) "الميكروفون" to MIC_IN_USE else null)
    AnimatedContent(what, transitionSpec = { swap() }, label = "seen") { all ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((name, color) in all) Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).drawBehind { drawCircle(color) })
                Text(name, color = ink.color, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}

@Composable
fun HeadButton(glass: GlassSource, label: String, icon: Int, lit: Boolean = false, calm: Float = 0f, state: String? = null, onClick: () -> Unit) {
    val touches = remember { MutableInteractionSource() }
    val ink = rememberGlassInk(glass)
    val fill by animateFloatAsState(if (lit) 1f else 0f, spring(dampingRatio = .7f, stiffness = 320f), label = "fill")
    Box(
        Modifier.size(48.dp).glass(glass, 24.dp, ink, blur = if (calm > 0) 26.dp else 2.dp, calm = calm, touch = rememberGlassTouch(touches)).clip(CircleShape)
            .drawBehind { if (fill > .01f) drawCircle(ink.color, size.minDimension / 2 * fill.coerceAtMost(1f)) }
            .clickable(touches, indication = null, onClick = onClick)
            .semantics { if (state != null) stateDescription = state },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(icon, transitionSpec = { swap() }, label = label) {
            Icon(painterResource(it), { lerp(ink.color, if (ink.dark) Color.White else NIGHT, fill.coerceIn(0f, 1f)) }, label, Modifier.size(24.dp))
        }
    }
}
