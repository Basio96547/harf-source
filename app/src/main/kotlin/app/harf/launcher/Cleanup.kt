package app.harf.launcher

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import android.view.View
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val IDLE_DAYS = 30

/** [days] منذ آخر فتح، أو منذ التثبيت إن لم يوجد سجل. */
class IdleApp(val entry: AppEntry, val days: Int, val bytes: Long)

val Context.mayReadUsage
    get() = getSystemService(AppOpsManager::class.java)
        .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName) == AppOpsManager.MODE_ALLOWED

private fun Context.lastOpened(days: Long): Map<String, Long> {
    val now = System.currentTimeMillis()
    return getSystemService(UsageStatsManager::class.java)
        .queryAndAggregateUsageStats(now - TimeUnit.DAYS.toMillis(days), now).mapValues { it.value.lastTimeUsed }
}

/** آخر ما فتحته أولًا، ومعه وقت آخر استعمال. */
suspend fun Context.lastUsedApps(apps: List<AppEntry>): List<Pair<AppEntry, Long>> = withContext(Dispatchers.IO) {
    val opened = lastOpened(days = 3)
    apps.filter { it.user == Process.myUserHandle() }.distinctBy { it.component.packageName }
        .map { it to (opened[it.component.packageName] ?: 0) }.filter { it.second > 0 }.sortedByDescending { it.second }.take(12)
}

suspend fun Context.recentApps(apps: List<AppEntry>) = lastUsedApps(apps).map { it.first }

/** ما يمكن حذفه ولم يُفتح منذ شهر، الأكبر حجمًا أولًا. */
private suspend fun Context.idleApps(apps: List<AppEntry>): List<IdleApp> = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    val opened = lastOpened(days = 365)
    val storage = getSystemService(StorageStatsManager::class.java)
    apps.filter { it.removable && it.user == Process.myUserHandle() }.distinctBy { it.component.packageName }.mapNotNull { app ->
        val lastOpen = opened[app.component.packageName] ?: 0
        val days = TimeUnit.MILLISECONDS.toDays(now - maxOf(lastOpen, app.installed)).toInt()
        if (days < IDLE_DAYS) return@mapNotNull null
        val bytes = try {
            storage.queryStatsForPackage(StorageManager.UUID_DEFAULT, app.component.packageName, app.user).run { appBytes + dataBytes }
        } catch (_: PackageManager.NameNotFoundException) {
            return@mapNotNull null // حُذف للتو.
        } catch (_: IOException) {
            0
        }
        IdleApp(app, days, bytes)
    }.sortedByDescending { it.bytes }
}

@Composable
fun Cleanup(vm: LauncherViewModel, glass: GlassSource, onClose: () -> Unit) {
    val view = LocalView.current
    val context = view.context
    var allowed by remember { mutableStateOf(context.mayReadUsage) }
    var idle by remember { mutableStateOf<List<IdleApp>?>(null) }
    LifecycleResumeEffect(Unit) {
        allowed = context.mayReadUsage
        onPauseOrDispose {}
    }
    LaunchedEffect(allowed, vm.apps) { if (allowed) idle = context.idleApps(vm.apps.orEmpty()) }

    val detail = MaterialTheme.typography.labelMedium
    val found = idle
    GlassSheet(glass, "تطبيقات لا تستخدمها", onClose, head = { ink ->
        Text(
            when {
                !allowed -> "يحتاج حرف إذنًا ليعرف متى فتحت كل تطبيق آخر مرة. المعلومة تبقى على جوالك."
                found == null -> "يحسب الأحجام…"
                found.isEmpty() -> "كل تطبيقاتك فتحتها خلال الشهر الأخير."
                else -> "لم تفتحها منذ شهر أو أكثر. حذفها كلها يوفّر ${sizeText(found.sumOf { it.bytes })}."
            },
            Modifier, color = ink.color, style = detail,
        )
        if (allowed && found == null) CircularProgressIndicator(Modifier.padding(12.dp).align(Alignment.CenterHorizontally), color = ink.color)
        ink.Provide {
            FlowRow(Modifier.padding(top = 6.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                if (!allowed) GlassButton(glass, "افتح صفحة الإذن") { context.openUsageAccess() }
                if (samsung) GlassButton(glass, "إعداد رام بلس") { context.openMemorySettings() }
            }
        }
    }) { ink ->
        if (allowed) items(found.orEmpty(), key = { it.entry.key }) { app ->
            Row(
                Modifier.animateItem().fillMaxWidth().heightIn(min = 68.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(app.entry.icon, contentDescription = null, Modifier.size(44.dp))
                Column(Modifier.weight(1f)) {
                    Text(app.entry.label, color = ink.color, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    Text("${sizeText(app.bytes)} · لم تفتحه منذ ${monthsText(app.days)}", color = ink.color, style = detail)
                }
                ink.Provide { GlassButton(glass, "احذف") { view.uninstall(app.entry) } }
            }
        }
    }
}

fun Context.openUsageAccess() = try {
    startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, "package:$packageName".toUri()))
} catch (_: ActivityNotFoundException) {
    tryStart(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS), "تعذّر فتح الإعدادات")
}

/**
 * أندرويد ينقل ذاكرة التطبيقات القديمة إلى «رام بلس» بنفسه، ولا يسمح لتطبيق أن يفعل ذلك عنه.
 * فيُفتح إعداده: «العناية بالجهاز»، وإعدادات النظام إن لم توجد. الاسم والميزة لسامسونج وحدها.
 */
private fun Context.openMemorySettings() {
    val care = packageManager.getLaunchIntentForPackage("com.samsung.android.lool")
    if (care != null) toast("الذاكرة ثم RAM Plus")
    tryStart((care ?: Intent(Settings.ACTION_SETTINGS)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "تعذّر فتح الإعدادات")
}

/** النظام يسأل قبل الحذف. */
fun View.uninstall(entry: AppEntry) = tryOpen(entry) {
    context.startActivity(
        Intent(Intent.ACTION_DELETE, "package:${entry.component.packageName}".toUri()).putExtra(Intent.EXTRA_USER, entry.user)
    )
}
