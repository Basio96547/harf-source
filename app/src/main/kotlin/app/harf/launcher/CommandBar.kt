package app.harf.launcher

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** يعيش مع اللوحة: حين تُطوى يُترك الميكروفون ويُنسى السؤال الذي لم تجب عنه. */
@Composable
fun rememberCommander(vm: LauncherViewModel): Commander {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val commander = remember { Commander(vm, view, scope) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { commander.answered(it) }
    DisposableEffect(commander) {
        commander.request = { permission.launch(it) }
        onDispose(commander::close)
    }
    return commander
}

/** «اتصل بأحمد» و«شغّل الوضع الداكن»، كتابة أو كلامًا. والجواب أو السؤال ينزل تحت الحقل نفسه. */
@Composable
fun CommandBar(commander: Commander, glass: GlassSource, modifier: Modifier) {
    val ink = rememberGlassInk(glass)
    val focus = LocalFocusManager.current
    val field = remember { FocusRequester() }
    val listening = commander.ear.listening
    fun submit() {
        focus.clearFocus()
        commander.submit()
    }

    Column(
        modifier
            .fillMaxWidth()
            .glass(glass, 28.dp, ink, READ)
            .clip(RoundedCornerShape(28.dp))
            .clickable(remember { MutableInteractionSource() }, indication = null) { field.requestFocus() },
    ) {
        Row(Modifier.padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            BasicTextField(
                commander.words,
                // بعض لوحات المفاتيح ترسل سطرًا جديدًا بدل «انتقال».
                { typed -> if ('\n' in typed && typed.length == commander.words.length + 1) submit() else commander.type(typed.replace('\n', ' ')) },
                Modifier.weight(1f).focusRequester(field).semantics { contentDescription = "أمر للجوال" },
                textStyle = MaterialTheme.typography.labelLarge.copy(color = ink.color),
                cursorBrush = SolidColor(ink.color),
                readOnly = listening,
                maxLines = 3,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions { submit() },
            ) { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (commander.words.isEmpty()) Text(
                        if (listening) "أسمعك…" else "اكتب أمرًا، مثل «اتصل بأحمد»",
                        color = ink.quiet,
                        autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = MaterialTheme.typography.labelLarge.fontSize),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    inner()
                }
            }
            TalkButton(commander, ink, onSend = ::submit, onTalk = { focus.clearFocus(); commander.listen() })
        }
        AnimatedContent(
            commander.reply,
            transitionSpec = {
                (fadeIn() + scaleIn(spring(dampingRatio = .7f, stiffness = 420f), .92f)) togetherWith fadeOut() using
                    SizeTransform(clip = false) { _, _ -> spring(dampingRatio = .78f, stiffness = 420f) }
            },
            label = "reply",
        ) { reply ->
            if (reply == null) Spacer(Modifier.fillMaxWidth())
            else Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 14.dp), Arrangement.spacedBy(10.dp)) {
                Text(
                    reply.text,
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = ink.color,
                    style = MaterialTheme.typography.labelMedium,
                )
                if (reply.buttons.isNotEmpty()) ink.Provide {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((text, action) in reply.buttons) GlassButton(glass, text, onClick = action)
                    }
                }
            }
        }
    }
}

/** ميكروفون والحقل فارغ، وسهم إرسال حين تكتب. وعند الاستماع تتسع دائرته مع صوتك. */
@Composable
private fun TalkButton(commander: Commander, ink: GlassInk, onSend: () -> Unit, onTalk: () -> Unit) {
    val touches = remember { MutableInteractionSource() }
    val ear = commander.ear
    val send = !ear.listening && commander.words.isNotBlank()
    val loud by animateFloatAsState(if (ear.listening) .3f + .7f * ear.level else 0f, spring(dampingRatio = .6f, stiffness = 500f), label = "loud")
    Box(
        Modifier
            .jelly(touches, depth = .14f)
            .size(48.dp)
            .well(ink, 24.dp)
            .clip(CircleShape)
            .drawBehind { if (loud > .01f) drawCircle(ink.color.copy(alpha = .3f), size.minDimension / 2 * loud.coerceAtMost(1f)) }
            .clickable(touches, indication = null, onClick = if (send) onSend else onTalk),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            send,
            transitionSpec = { (fadeIn() + scaleIn(spring(dampingRatio = .55f, stiffness = 500f), .5f)) togetherWith (fadeOut() + scaleOut(targetScale = .5f)) },
            label = "talk",
        ) { sends ->
            Icon(
                painterResource(if (sends) R.drawable.ic_send else R.drawable.ic_mic),
                if (sends) "نفّذ" else if (ear.listening) "أوقف الاستماع" else "قل أمرًا",
                Modifier.size(24.dp),
                tint = ink.color,
            )
        }
    }
}
