package app.harf.launcher

import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

/** ما يحل به حرف محل واجهة الجوال. كل جزء إذن لا يمنحه أندرويد إلا من صفحته، أو كلها معًا عبر Shizuku. */
enum class Part(val label: String, val detail: String) {
    Home("الشاشة الرئيسية", "زر الرئيسية يفتح حرف"),
    Over("اللوحة وآخر التطبيقات", "يفتحهما حرف فوق كل التطبيقات"),
    Notes("الإشعارات", "في لوحة حرف وعلى القفل والأيقونات"),
    Usage("سجل التطبيقات", "يرتّب آخر التطبيقات ويتوقّع ما ستفتحه"),
}

/** ما يفتحه زر الرئيسية فعلًا. بعد عطل واحد يمسح أندرويد اختيار الشاشة ويسأل عنها من جديد، ودورها ما زال مكتوبًا لحرف. */
private val Context.opensHome
    get() = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == packageName

val Context.holdsHomeRole get() = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)

/** يعيد ما مسحه العطل. ومن اختار شاشة غير حرف انتقل الدور إليها، فلا يُلمس اختياره. */
suspend fun Harf.restoreHome() {
    if (!Shell.ready || !holdsHomeRole || opensHome) return
    Shell.keepHome(this)
    vm.recheckNotesAccess()
}

fun Context.has(part: Part) = when (part) {
    Part.Home -> opensHome
    Part.Over -> Takeover.on || takeoverListed
    Part.Notes -> getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(ComponentName(this, NotesService::class.java))
    Part.Usage -> mayReadUsage
}

/** ما بقي من [Part]، وزر واحد يشغّله كله إن كان Shizuku يعمل. */
@Composable
fun Setup(vm: LauncherViewModel, glass: GlassSource, onRequestDefault: () -> Unit, onClose: () -> Unit) {
    val context = LocalView.current.context
    // ضُغط الزر قبل أن يأذن Shizuku لحرف: يُكمل وحده بعد الإذن.
    var wanted by remember { mutableStateOf(false) }
    LaunchedEffect(wanted, Shell.ready) {
        if (!wanted || !Shell.ready) return@LaunchedEffect
        // يُكمل ولو أُغلقت اللوحة، فلا يتوقف في منتصفه.
        vm.viewModelScope.launch { Shell.setUp(context); vm.checkNotesAccess() }.join()
        wanted = false
    }
    fun open(part: Part) = when (part) {
        Part.Home -> onRequestDefault()
        Part.Over -> { vm.viewModelScope.launch { context.toggleTakeover() }; Unit }
        Part.Notes -> context.openNotesAccess()
        Part.Usage -> context.openUsageAccess()
    }

    GlassSheet(glass, takeoverName, onClose) { ink ->
        val left = vm.missing
        item(key = "all") {
            Column(Modifier.padding(bottom = 8.dp).animateContentSize()) {
                val link = Shell.link(context)
                Text(
                    when {
                        left.isEmpty() -> "كل شيء يعمل."
                        link == Link.Absent -> "شغّل كل سطر من صفحته في الإعدادات."
                        link == Link.Stopped -> "افتح Shizuku واضغط «بدء»، ثم ارجع إلى هنا. أو شغّل كل سطر بنفسك."
                        link == Link.Refused -> "اسمح لحرف في قائمة تطبيقات Shizuku، ثم ارجع إلى هنا. أو شغّل كل سطر بنفسك."
                        else -> "ضغطة واحدة تشغّل ما بقي بصلاحية Shizuku، وتمنع لوحة الجوال القديمة ما دام إصبعك يسحب من الأعلى."
                    },
                    color = ink.color, style = MaterialTheme.typography.labelMedium,
                )
                if (left.isNotEmpty() && link != Link.Absent) ink.Provide {
                    Column(Modifier.padding(top = 10.dp)) {
                        if (link == Link.Ready || link == Link.Askable) GlassButton(glass, if (wanted) "لحظة…" else "شغّل الكل") {
                            wanted = true
                            if (link == Link.Askable) Shell.ask()
                        } else GlassButton(glass, "افتح Shizuku") { context.openShizuku() }
                    }
                }
            }
        }
        for (part in Part.entries) item(key = part.name) {
            val done = part !in left
            SettingLine(part.label, ink, if (done) Modifier else Modifier.clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { open(part) }, part.detail) {
                if (done) Icon(painterResource(R.drawable.ic_done), "يعمل", Modifier.size(22.dp), tint = ink.color)
                else Text("شغّل", color = ink.color, style = MaterialTheme.typography.labelLarge)
            }
        }
        if (Part.Over in left && !context.mayWriteSettings) item(key = "restricted") { RestrictedTap(ink) }
        item(key = "shizuku") { Column { PowerSwitch(vm, ink); BootTap(vm, ink) } }
        if (left.isNotEmpty() && !vm.setupHidden) item(key = "hide") {
            Tap("أخفِ الزر من الرئيسية", ink, detail = "ويبقى في قائمة الضغط المطوّل على الفراغ") { vm.hideSetup(); onClose() }
        }
    }
}

/** مسجلة في إعدادات النظام، ولو لم تبدأ بعد إعادة تشغيل الجوال. */
val Context.takeoverListed
    get() = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().split(':')
        .any { ComponentName.unflattenFromString(it) == ComponentName(this, Takeover::class.java) }

/** إيقاف حرف قسرًا، كما تفعل العناية بالجهاز، يوقف [Takeover] ولا يعيدها النظام. فتعود هنا ما دمت لم توقفها أنت. */
suspend fun Harf.restoreTakeover() {
    if (!Takeover.on && vm.takesOver && mayWriteSettings) toggleTakeover()
}
