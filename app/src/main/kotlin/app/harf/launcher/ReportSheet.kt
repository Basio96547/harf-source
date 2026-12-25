package app.harf.launcher

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

/** ما يعمل في هذا الجوال وما لا يعمل: نص واحد يُنسخ، ولا يخرج من الجوال إلا بيدك. */
@Composable
fun ReportSheet(vm: LauncherViewModel, glass: GlassSource, onClose: () -> Unit) {
    val view = LocalView.current
    val context = view.context
    val answers = remember { Answers(context) }
    val models by produceState<Section?>(null) { value = context.tryModels(vm) }
    var facts by remember { mutableStateOf<List<Section>?>(null) }
    // تخرج لتجرّب شيئًا وترجع، فيُقرأ ما تغيّر.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { facts = context.readFacts(vm) } }
    val sections = facts?.let { known -> models?.let { known + it } }

    GlassSheet(glass, "تقرير حرف", onClose, head = { ink ->
        Text("جرّب ما في القائمة واختر نتيجته، ثم انسخ التقرير وأرسله. لا اسم فيه ولا رقم ولا نص إشعار.", color = ink.color, style = MaterialTheme.typography.labelMedium)
        ink.Provide {
            GlassButton(glass, if (sections == null) "لحظة، أجرّب النماذج…" else "انسخ التقرير") {
                if (sections == null) return@GlassButton
                val text = reportText(context.versionName, sections, answers.all)
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("تقرير حرف", text))
                view.toast("نُسخ التقرير، الصقه في المحادثة")
            }
        }
    }) { ink ->
        items(Check.entries, key = { it.name }) { check ->
            val answer = answers[check]?.works
            SettingLine(check.label, ink, detail = check.detail) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SettingChip("يعمل", ink, answer == true) { answers.toggle(check, true) }
                    SettingChip("لا يعمل", ink, answer == false) { answers.toggle(check, false) }
                }
            }
        }
        items(sections.orEmpty(), key = { it.title }) { part ->
            Column(Modifier.fillMaxWidth().padding(top = 18.dp), Arrangement.spacedBy(6.dp)) {
                Text(part.title, color = ink.quiet, style = MaterialTheme.typography.labelMedium)
                for (line in part.lines) Text(line, color = ink.color, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
