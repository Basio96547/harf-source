package app.harf.launcher

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** سطر من الملخص و[key] الإشعار الذي يتحدث عنه. وحين لا يعمل النموذج فسطر واحد يقول السبب، و[detail] تفصيله. */
class Summary(val lines: List<Pair<String, String?>>, val privacy: Privacy, val works: Boolean = true, val detail: String? = null)

/** ملخص ما في اللوحة، أو null حين لا يلزم: إشعار واحد يلخّص نفسه. لا يُحفظ خارج اللوحة، فلا يبقى فيه رمز بعد القفل. */
@Composable
fun rememberSummary(vm: LauncherViewModel, wanted: Boolean = true): Summary? {
    val context = LocalContext.current
    var privacy by remember { mutableStateOf(context.currentPrivacy()) }
    LifecycleResumeEffect(Unit) {
        privacy = context.currentPrivacy()
        onPauseOrDispose {}
    }
    val summary by produceState<Summary?>(null, Notes.all, privacy, vm.apps == null, wanted) {
        if (!wanted) return@produceState
        if (value?.privacy != privacy) value = null
        // أول نداء يجهّز قواعد التلخيص كلها، فلا يوقف سحبة اللوحة.
        val notes = withContext(Dispatchers.Default) { Notes.cards.toSummarize(privacy) }
        value = if (notes.size < 2) null else try {
            val lines = Words.summary(context, notes.map { Brief(it.title, it.text, vm.appOf(it)?.label.orEmpty()) }, showCodes = privacy == Privacy.Unlocked)
            Summary(lines.map { line -> line.text to line.about?.let { notes[it].key } }, privacy)
        } catch (e: NpuMissing) {
            Summary(listOf("لا ملخص الآن: ${e.message}" to null), privacy, works = false, e.detail)
        }
    }
    return summary?.takeIf { it.works || !Words.hushed }
}

/** سطران فوق البطاقات، الأهم أولًا وبخط أكبر. الضغط على سطر يفتح بطاقته عبر [onOpen]. */
@Composable
fun SummaryCard(summary: Summary, glass: GlassSource, modifier: Modifier, onOpen: (key: String) -> Unit) {
    val ink = rememberGlassInk(glass)
    val view = LocalView.current
    Box(
        modifier
            .fillMaxWidth()
            .glass(glass, 26.dp, ink, READ)
            .clip(RoundedCornerShape(26.dp))
            // بين السطرين لا يُطوى شيء. وسبب الغياب يُخفى بضغطة، والمطوّلة تعرض تفصيله.
            .combinedClickable(remember { MutableInteractionSource() }, indication = null, onLongClick = summary.detail?.let { { view.toast(it) } }) { if (!summary.works) Words.hushed = true }
            .padding(vertical = 8.dp),
    ) {
        AnimatedContent(
            // إشعار جديد لم يغيّر السطرين لا يحرّكهما.
            rememberSame(summary, by = summary.lines.map { it.first }),
            transitionSpec = { fadeIn() togetherWith fadeOut() using SizeTransform(clip = false) { _, _ -> spring(dampingRatio = .78f, stiffness = 420f) } },
            label = "summary",
        ) {
            val shown = it.value
            Column(Modifier.fillMaxWidth()) {
                if (!shown.works) Text(
                    shown.lines.first().first,
                    Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
                    color = ink.color,
                    style = MaterialTheme.typography.labelMedium,
                ) else shown.lines.forEachIndexed { i, (line, key) -> Line(line, first = i == 0, ink, onClick = key?.let { { onOpen(it) } }) }
            }
        }
    }
}

@Composable
private fun Line(text: String, first: Boolean, ink: GlassInk, onClick: (() -> Unit)?) {
    val touches = remember { MutableInteractionSource() }
    val type = MaterialTheme.typography
    Box(
        Modifier
            .jelly(touches, depth = .04f)
            .fillMaxWidth()
            .then(if (onClick == null) Modifier else Modifier.clickable(touches, indication = null, onClick = onClick))
            .heightIn(min = if (onClick == null) 34.dp else 44.dp)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        // أطول سطر 45 حرفًا، فيصغر قليلًا بدل أن يُقص آخره وفيه الوقت.
        val largest = if (first) type.labelLarge.fontSize else type.labelMedium.fontSize
        Text(
            text,
            color = ink.color,
            style = if (first) type.labelLarge else type.labelMedium,
            autoSize = TextAutoSize.StepBased(minFontSize = if (first) 13.sp else 11.sp, maxFontSize = largest),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
