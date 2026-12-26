package app.harf.launcher

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Color
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// شاشة وضع الأمان: لا تعتمد على شيء من حرف، فأي جزء منه قد يكون سبب العطل.

private class SafeApp(val name: String, val component: ComponentName, val user: UserHandle, val icon: ImageBitmap)

fun ComponentActivity.showSafeHome() {
    val dark = SystemBarStyle.dark(Color.TRANSPARENT)
    enableEdgeToEdge(dark, dark)
    setContent {
        BackHandler {}
        MaterialTheme(darkColorScheme()) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { Surface(Modifier.fillMaxSize()) { SafeHome(this) } }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SafeHome(activity: Activity) {
    val context = LocalContext.current
    val launcher = remember { context.getSystemService(LauncherApps::class.java) }
    var visit by remember { mutableIntStateOf(0) }
    var apps by remember { mutableStateOf(emptyList<SafeApp>()) }
    LifecycleResumeEffect(Unit) {
        visit++
        onPauseOrDispose {}
    }
    LaunchedEffect(visit) { apps = withContext(Dispatchers.IO) { context.safeApps(launcher) } }
    LazyColumn(Modifier.fillMaxSize().safeDrawingPadding()) {
        item(key = "head") {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
                Text("تعطّل حرف مرتين عند بدئه، ففتح شاشة بسيطة.", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ activity.tryAgain() }) { Text("أعد المحاولة") }
                    OutlinedButton({ context.page(Settings.ACTION_HOME_SETTINGS) }) { Text("شاشات أخرى") }
                    OutlinedButton({ context.page(Settings.ACTION_SETTINGS) }) { Text("الإعدادات") }
                }
            }
        }
        items(apps, key = { "${it.component.flattenToString()} ${it.user.hashCode()}" }) { app ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable {
                    try {
                        launcher.startMainActivity(app.component, app.user, null, null)
                    } catch (_: ActivityNotFoundException) {
                        context.failed()
                    } catch (_: SecurityException) {
                        context.failed()
                    }
                }.padding(horizontal = 20.dp),
                Arrangement.spacedBy(16.dp),
                Alignment.CenterVertically,
            ) {
                Image(app.icon, contentDescription = null, Modifier.size(44.dp))
                Text(app.name, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

private fun Context.safeApps(launcher: LauncherApps): List<SafeApp> {
    val density = resources.displayMetrics.densityDpi
    val side = (44 * resources.displayMetrics.density).toInt()
    return getSystemService(UserManager::class.java).userProfiles.flatMap { launcher.getActivityList(null, it) }
        .filter { it.componentName.packageName != packageName }
        .map { SafeApp(it.label.toString(), it.componentName, it.user, it.getBadgedIcon(density).toBitmap(side, side).asImageBitmap()) }
        .sortedBy { it.name.lowercase() }
}

private fun Context.page(action: String) = try {
    startActivity(Intent(action))
} catch (_: ActivityNotFoundException) {
    failed()
}

private fun Context.failed() = Toast.makeText(this, "تعذّر الفتح", Toast.LENGTH_SHORT).show()
