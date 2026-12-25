package app.harf.launcher

import android.content.pm.LauncherApps
import android.content.pm.LauncherApps.ShortcutQuery
import android.content.pm.ShortcutInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SHORTCUTS = 4
private const val SHORTCUT_DP = 28

private class Shortcut(val info: ShortcutInfo, val icon: ImageBitmap?)

/** الثابتة أولًا ثم ما يرتّبه التطبيق. والنظام لا يعطيها إلا للشاشة الرئيسية المختارة، فبغيرها لا شيء. */
private fun LauncherApps.shortcutsOf(entry: AppEntry, dpi: Int, size: Int): List<Shortcut> = try {
    if (!hasShortcutHostPermission()) emptyList()
    else getShortcuts(ShortcutQuery().setActivity(entry.component).setQueryFlags(ShortcutQuery.FLAG_MATCH_MANIFEST or ShortcutQuery.FLAG_MATCH_DYNAMIC), entry.user).orEmpty()
        .filter { it.isEnabled && !it.shortLabel.isNullOrBlank() }
        .sortedWith(compareBy({ !it.isDeclaredInManifest }, { it.rank }))
        .take(SHORTCUTS)
        .map { Shortcut(it, getShortcutIconDrawable(it, dpi)?.toBitmap(size, size)?.asImageBitmap()) }
} catch (_: SecurityException) {
    emptyList()
} catch (_: IllegalStateException) {
    emptyList() // ملف شخصي مقفل.
}

/** اختصارات التطبيق نفسه في قائمة أيقونته. */
@Composable
fun MenuScope.ShortcutItems(vm: LauncherViewModel, entry: AppEntry) {
    val view = LocalView.current
    val shortcuts by produceState(emptyList<Shortcut>(), entry) {
        val metrics = view.resources.displayMetrics
        value = withContext(Dispatchers.IO) { vm.launcherApps.shortcutsOf(entry, metrics.densityDpi, (SHORTCUT_DP * metrics.density).toInt()) }
    }
    for (shortcut in shortcuts) Item(shortcut.info.shortLabel.toString(), icon = shortcut.icon) {
        vm.detours++
        vm.viewModelScope.launch {
            val opened = withContext(Dispatchers.IO) {
                try {
                    vm.launcherApps.startShortcut(shortcut.info, null, null)
                    true
                } catch (_: RuntimeException) {
                    false
                }
            }
            if (!opened) view.toast("تعذّر فتح ${entry.label}")
        }
    }
    if (shortcuts.isNotEmpty()) Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().height(1.dp).background(ink.color.copy(alpha = .18f)))
}
