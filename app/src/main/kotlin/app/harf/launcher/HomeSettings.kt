package app.harf.launcher

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val COLUMN_CHOICES = 3..6
/** 0 يحسبها من ارتفاع الشاشة. */
val ROW_CHOICES = listOf(0) + (4..8)
val ICON_SCALES = 75..115
val ISLAND_DROPS = -8..16

/** إعدادات الشاشة الرئيسية كلها. */
@Composable
fun HomeSettings(vm: LauncherViewModel, glass: GlassSource, onReport: () -> Unit, onClose: () -> Unit) {
    val options = vm.options
    val view = LocalView.current
    DisposableEffect(Unit) { onDispose(vm::forgetShapes) }

    val list = rememberLazyListState()
    GlassSheet(glass, "إعدادات الرئيسية", onClose, head = { Jumps(list, it) }, list = list) { ink ->
        item(key = "look") {
            Group("الأيقونات", ink) {
                Preview(vm, ink)
                Shapes(vm, ink)
                Stepper("الحجم", ink, "${(options.iconScale * 100).roundToInt()}%", options.iconScale * 100 > ICON_SCALES.first + 1, options.iconScale * 100 < ICON_SCALES.last - 1) {
                    options.iconScale = ((options.iconScale * 20).roundToInt() + it) / 20f
                }
                SettingSwitch("الأسماء", ink, options.showNames) { options.showNames = it }
            }
        }
        item(key = "grid") {
            Group("الشبكة", ink) {
                Stepper("أيقونات الصف", ink, "${options.columns}", options.columns > COLUMN_CHOICES.first, options.columns < COLUMN_CHOICES.last) { options.columns += it }
                val row = ROW_CHOICES.indexOf(options.rows).coerceAtLeast(0)
                Stepper("الصفوف", ink, if (options.rows == 0) "تلقائي" else "${options.rows}", row > 0, row < ROW_CHOICES.lastIndex) { options.rows = ROW_CHOICES[row + it] }
                SettingSwitch("قفل الترتيب", ink, options.locked, "لا سحب ولا إزالة ولا مجلدات جديدة") { options.locked = it }
            }
        }
        item(key = "themes") { Group("الخلفيات والثيمات", ink) { Themes(vm, glass, ink) } }
        item(key = "gestures") {
            Group("الإيماءات", ink) {
                GestureRow("السحب لأعلى", ink, options.swipeUp) { options.swipeUp = it }
                GestureRow("ضغطتان على الفراغ", ink, options.doubleTap) { options.doubleTap = it }
                SettingSwitch("الصفحة الجانبية", ink, options.sidePage, "على يمين الصفحة الأولى") { options.sidePage = it }
            }
        }
        item(key = "hidden") {
            Group("التطبيقات المخفية", ink) {
                val hidden = vm.apps.orEmpty().filter { it.key in options.hidden }
                Note(
                    if (hidden.isEmpty()) "لا شيء مخفي. الضغط المطوّل على تطبيق في الدرج يخفيه."
                    else "لا تظهر في الرئيسية ولا الدرج، وتبقى مثبتة وتُفتح من غيرها.",
                    ink,
                )
                for (app in hidden) SettingLine(app.label, ink, icon = app.icon) { ink.Provide { GlassButton(glass, "أظهره") { options.hidden -= app.key } } }
            }
        }
        item(key = "lock") { Group("القفل", ink) { LockItems(vm, glass, ink) } }
        item(key = "over") { Group("فوق التطبيقات", ink) { OverItems(vm, ink) } }
        item(key = "phone") { Group("الجوال", ink) { PhoneItems(vm, ink) } }
        item(key = "backup") { Group("نسخة من الترتيب", ink) { BackupRow(vm, glass, ink) } }
        item(key = "undo") { Group("قبل حذف حرف", ink) { GiveBackRow(vm, glass, ink) } }
        item(key = "report") { Group("تقرير حرف", ink) { Tap("افتح التقرير", ink, detail = "ما يعمل في جوالك وما لا يعمل، في نص واحد تنسخه", action = onReport) } }
    }
}

/** أسماء المجموعات بترتيبها في الورقة. */
private val GROUPS = listOf("الأيقونات", "الشبكة", "الخلفيات", "الإيماءات", "المخفية", "القفل", "فوق التطبيقات", "الجوال", "نسخة", "قبل الحذف", "التقرير")

/** يقفز إلى المجموعة، ويتبعها حين تمرر الورقة بيدك. */
@Composable
private fun Jumps(list: LazyListState, ink: GlassInk) {
    val scope = rememberCoroutineScope()
    val row = rememberLazyListState()
    // آخر المجموعات لا تصل إلى أول الورقة، فيبقى المضغوط هو المختار حتى تمررها.
    var asked by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(list) { list.interactionSource.interactions.collect { if (it is DragInteraction.Start) asked = null } }
    val here by remember { derivedStateOf { asked ?: if (list.canScrollForward || !list.canScrollBackward) list.firstVisibleItemIndex else GROUPS.lastIndex } }
    LaunchedEffect(here) { row.animateScrollToItem((here - 1).coerceAtLeast(0)) }
    val side = 22.dp
    LazyRow(
        // تمتد إلى حافتي الورقة، وما حولها داخل هامشها.
        Modifier.layout { measurable, constraints ->
            val out = side.roundToPx()
            val content = measurable.measure(constraints.copy(minWidth = 0, maxWidth = constraints.maxWidth + out * 2))
            layout(constraints.maxWidth, content.height) { content.place(-out, 0) }
        },
        row,
        contentPadding = PaddingValues(horizontal = side),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(GROUPS.size) { i -> SettingChip(GROUPS[i], ink, here == i) { asked = i; scope.launch { list.animateScrollToItem(i) } } }
    }
}

@Composable
private fun Group(title: String, ink: GlassInk, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
    Text(title, Modifier.padding(bottom = 4.dp), color = ink.quiet, style = MaterialTheme.typography.labelMedium)
    content()
}

@Composable
private fun Note(text: String, ink: GlassInk) = Text(text, Modifier.padding(vertical = 4.dp), color = ink.color, style = MaterialTheme.typography.labelMedium)

/** سطر إعداد: اسمه، وما يغيّره في آخره. */
@Composable
fun SettingLine(text: String, ink: GlassInk, modifier: Modifier = Modifier, detail: String? = null, icon: ImageBitmap? = null, end: @Composable () -> Unit) = Row(
    modifier.fillMaxWidth().heightIn(min = 56.dp),
    Arrangement.spacedBy(12.dp),
    Alignment.CenterVertically,
) {
    if (icon != null) Image(icon, contentDescription = null, Modifier.size(40.dp))
    Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
        Text(text, color = ink.color, style = MaterialTheme.typography.labelLarge)
        if (detail != null) Text(detail, color = ink.quiet, style = MaterialTheme.typography.labelMedium)
    }
    end()
}

@Composable
fun SettingSwitch(text: String, ink: GlassInk, on: Boolean, detail: String? = null, onChange: (Boolean) -> Unit) {
    val slide = animateFloatAsState(if (on) 1f else 0f, spring(dampingRatio = .7f, stiffness = 480f), label = "switch")
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    SettingLine(
        text, ink,
        Modifier.clickable(remember { MutableInteractionSource() }, indication = null) { onChange(!on) }.semantics {
            role = Role.Switch
            toggleableState = ToggleableState(on)
            stateDescription = if (on) "يعمل" else "متوقف"
        },
        detail,
    ) {
        Box(Modifier.size(52.dp, 30.dp).well(ink, 15.dp).drawBehind {
            val far = slide.value
            val round = CornerRadius(size.height / 2)
            drawRoundRect(ink.color, cornerRadius = round, alpha = far.coerceIn(0f, 1f))
            val along = lerp(size.height / 2, size.width - size.height / 2, far)
            drawCircle(if (far > .5f) if (ink.dark) Color.White else NIGHT else ink.color, size.height * .34f, Offset(if (rtl) size.width - along else along, size.height / 2))
        })
    }
}

@Composable
private fun Stepper(text: String, ink: GlassInk, value: String, less: Boolean, more: Boolean, onStep: (Int) -> Unit) = SettingLine(text, ink) {
    Row(Modifier.well(ink, 22.dp), verticalAlignment = Alignment.CenterVertically) {
        for (step in intArrayOf(-1, 1)) {
            val can = if (step < 0) less else more
            val touches = remember { MutableInteractionSource() }
            if (step > 0) Text(value, Modifier.widthIn(min = 52.dp), color = ink.color, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
            Box(
                Modifier
                    .jelly(touches, depth = .2f)
                    .size(48.dp, 44.dp)
                    .clickable(touches, indication = null, enabled = can, role = Role.Button) { onStep(step) }
                    .semantics { contentDescription = "$text: ${if (step < 0) "أقل" else "أكثر"}" }
                    .drawBehind {
                        val arm = 6.dp.toPx()
                        val line = 2.dp.toPx()
                        val alpha = if (can) 1f else .35f
                        drawRoundRect(ink.color, center - Offset(arm, line / 2), Size(arm * 2, line), CornerRadius(line), alpha = alpha)
                        if (step > 0) drawRoundRect(ink.color, center - Offset(line / 2, arm), Size(line, arm * 2), CornerRadius(line), alpha = alpha)
                    },
            )
        }
    }
}

/** خيار من بضعة: المختار ممتلئ بالحبر. */
@Composable
fun SettingChip(text: String, ink: GlassInk, chosen: Boolean, modifier: Modifier = Modifier, side: Dp = 14.dp, onClick: () -> Unit) {
    val touches = remember { MutableInteractionSource() }
    val fill = animateFloatAsState(if (chosen) 1f else 0f, spring(dampingRatio = .8f, stiffness = 420f), label = "chip")
    Box(
        modifier
            .jelly(touches, depth = .08f)
            .heightIn(min = 40.dp)
            .well(ink, 20.dp)
            .drawBehind { drawRoundRect(ink.color, cornerRadius = CornerRadius(size.height / 2), alpha = fill.value.coerceIn(0f, 1f)) }
            .clip(CircleShape)
            .clickable(touches, indication = null, role = Role.RadioButton, onClick = onClick)
            .semantics { selected = chosen }
            .padding(horizontal = side),
        contentAlignment = Alignment.Center,
    ) {
        val type = MaterialTheme.typography.labelMedium
        Text(text, color = if (chosen) if (ink.dark) Color.White else NIGHT else ink.color, autoSize = TextAutoSize.StepBased(10.sp, type.fontSize), style = type, maxLines = 1)
    }
}

@Composable
private fun GestureRow(text: String, ink: GlassInk, chosen: Gesture, onChoose: (Gesture) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SettingLine(text, ink, Modifier.clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { open = !open }) {
        AnimatedContent(chosen.label, transitionSpec = { swap() }, label = "gesture") { Text(it, color = ink.quiet, style = MaterialTheme.typography.labelLarge) }
    }
    AnimatedVisibility(open) {
        FlowRow(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
            for (gesture in Gesture.entries) SettingChip(gesture.label, ink, gesture == chosen) { onChoose(gesture); open = false }
        }
    }
}

/** أول صف من الرئيسية مصغّرًا بقدر ما تتسع له اللوحة، ويتغير مع كل خيار. */
@Composable
private fun Preview(vm: LauncherViewModel, ink: GlassInk) {
    val options = vm.options
    val screen = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val shown = (vm.dock + vm.shownApps).distinct().take(options.columns)
    BoxWithConstraints(Modifier.padding(vertical = 8.dp).fillMaxWidth().well(ink, 24.dp).padding(horizontal = 6.dp, vertical = 14.dp)) {
        val ratio = maxWidth / (screen - SIDE * 2)
        val icon by animateDpAsState(drawerIcon(screen, vm) * ratio, spring(dampingRatio = .7f, stiffness = 420f), label = "icon")
        Row(Modifier.fillMaxWidth()) {
            for (app in shown) Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Image(app.icon, contentDescription = null, Modifier.size(icon))
                AnimatedVisibility(options.showNames) {
                    Text(app.label, Modifier.padding(top = 4.dp, start = 2.dp, end = 2.dp), color = ink.color, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** [count] من تطبيقات الشريط السفلي بكل شكل، للمعاينة قبل الاختيار. */
@Composable
private fun rememberSamples(vm: LauncherViewModel, count: Int, size: Int): Map<IconShape, List<ImageBitmap>> {
    val density = LocalView.current.resources.displayMetrics.densityDpi
    val apps = vm.dock.ifEmpty { vm.shownApps }.take(count).map { it.key }
    val samples by produceState(emptyMap<IconShape, List<ImageBitmap>>(), apps, size) {
        value = withContext(Dispatchers.IO) {
            val icons = vm.apps.orEmpty().filter { it.key in apps }.sortedBy { apps.indexOf(it.key) }.mapNotNull { app ->
                vm.launcherApps.getActivityList(app.component.packageName, app.user).orEmpty().find { it.componentName == app.component }?.getIcon(density)
            }
            IconShape.entries.associateWith { shape -> icons.map { appIcon(it, size, shape).asImageBitmap() } }
        }
    }
    return samples
}

@Composable
private fun Shapes(vm: LauncherViewModel, ink: GlassInk) {
    val samples = rememberSamples(vm, 1, with(LocalDensity.current) { 52.dp.roundToPx() })
    Row(Modifier.padding(vertical = 8.dp).fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        for (shape in IconShape.entries) {
            val touches = remember { MutableInteractionSource() }
            Column(
                Modifier.weight(1f).jelly(touches).clickable(touches, indication = null, role = Role.RadioButton) { vm.options.iconShape = shape },
                Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(52.dp)) { samples[shape]?.firstOrNull()?.let { Image(it, contentDescription = null, Modifier.fillMaxSize()) } }
                SettingChip(shape.brief, ink, vm.options.iconShape == shape, Modifier.fillMaxWidth(), side = 6.dp) { vm.options.iconShape = shape }
            }
        }
    }
}

/** أربعة في سطر واحد لا يتسع لأسمائها الكاملة. */
private val IconShape.brief get() = when (this) {
    IconShape.Rounded -> "مربع"
    IconShape.Original -> "الأصلي"
    else -> label
}

@Composable
private fun Themes(vm: LauncherViewModel, glass: GlassSource, ink: GlassInk) {
    val view = LocalView.current
    val samples = rememberSamples(vm, 4, with(LocalDensity.current) { 18.dp.roundToPx() })
    var photos by remember { mutableStateOf(0) }
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) vm.setBackdrop(uri) { view.toast("تعذّر فتح هذه الصورة") }
    }
    fun pick() = try {
        picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
    } catch (_: ActivityNotFoundException) {
        view.toast("لا يوجد معرض صور على الجهاز")
    }
    // صورته أولًا ثم المرسومة، وتبدأ القائمة عند المختار.
    val choices = listOf(null) + Theme.entries
    LazyRow(
        Modifier.padding(vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)),
        rememberLazyListState((choices.indexOf(vm.theme) - 1).coerceAtLeast(0)),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(choices, key = { it?.name ?: "photo" }) { theme ->
            val chosen = vm.theme == theme
            // صورة جديدة تعني خلفية جديدة، فتُقرأ معاينتها معها.
            val image by produceState<ImageBitmap?>(null, theme, if (theme == null) vm.backdrop else null) { value = vm.preview(theme) }
            val touches = remember { MutableInteractionSource() }
            Column(
                Modifier.jelly(touches).clickable(touches, indication = null, role = Role.RadioButton) {
                    if (theme != null) vm.wear(theme) else if (!chosen && vm.photoFile.exists()) vm.wear(null) else pick()
                }.semantics { selected = chosen },
                Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.size(96.dp, 200.dp).well(ink, 20.dp).clip(RoundedCornerShape(20.dp)).then(if (chosen) Modifier.border(3.dp, ink.color, RoundedCornerShape(20.dp)) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    image?.let { Image(it, contentDescription = null, Modifier.fillMaxSize().padding(if (chosen) 3.dp else 0.dp).clip(RoundedCornerShape(if (chosen) 17.dp else 20.dp)), contentScale = ContentScale.Crop) }
                    if (theme == null && image == null) Text("اختر صورة", color = ink.color, style = MaterialTheme.typography.labelMedium)
                    else Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp), Arrangement.spacedBy(3.dp)) {
                        for (icon in samples[theme?.icons ?: vm.options.iconShape].orEmpty()) Image(icon, contentDescription = null, Modifier.size(18.dp))
                    }
                }
                Text(theme?.label ?: "صورتك", color = ink.color, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
    Note("لكل ثيم خلفية وشكل أيقونات، ثم غيّر الشكل كما تحب.", ink)
    ink.Provide {
        FlowRow(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
            // وبلا صورة سابقة تفتح البطاقة الأولى المعرض بنفسها.
            if (remember(vm.backdrop) { vm.photoFile.exists() }) GlassButton(glass, "غيّر صورتك", onClick = ::pick)
            if (vm.lockScreen) GlassButton(glass, "ضع الخلفية لصفحة الرمز") { vm.dressSystemLock { view.toast(if (it) "صارت خلفية صفحة الرمز" else "رفض الجوال تغيير خلفية القفل") } }
        }
    }
}

@Composable
private fun BackupRow(vm: LauncherViewModel, glass: GlassSource, ink: GlassInk) {
    val view = LocalView.current
    val resolver = view.context.contentResolver
    val scope = rememberCoroutineScope()
    val save = rememberLauncherForActivityResult(CreateDocument("text/plain")) { uri: Uri? ->
        if (uri != null) scope.launch {
            val text = vm.backup().toText()
            val saved = withContext(Dispatchers.IO) {
                try {
                    resolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } != null
                } catch (_: IOException) {
                    false
                }
            }
            view.toast(if (saved) "حُفظت النسخة" else "تعذّر الحفظ في هذا المكان")
        }
    }
    val open = rememberLauncherForActivityResult(OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                try {
                    resolver.openInputStream(uri)?.use { it.readNBytes(BACKUP_LIMIT) }
                } catch (_: IOException) {
                    null
                }
            }
            view.toast(if (bytes == null) "تعذّر فتح هذا الملف" else vm.restore(String(bytes)) ?: "عاد ترتيبك كما حفظته")
        }
    }
    fun ask(launch: () -> Unit) = try {
        launch()
    } catch (_: ActivityNotFoundException) {
        view.toast("لا يوجد تطبيق ملفات على الجهاز")
    }
    Note("ملف واحد فيه الترتيب والمجلدات وهذه الخيارات والتطبيقات المخفية.", ink)
    Note("الأدوات والخلفية ليست في الملف، فأضِفها بيدك بعده.", ink)
    ink.Provide {
        Row(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
            GlassButton(glass, "احفظ نسخة") { ask { save.launch("harf-${LocalDate.now()}.txt") } }
            GlassButton(glass, "استعد نسخة") { ask { open.launch(arrayOf("text/plain", "application/octet-stream")) } }
        }
    }
}

/** يُسأل قبله، كما قبل إطفاء الجوال. */
@Composable
private fun GiveBackRow(vm: LauncherViewModel, glass: GlassSource, ink: GlassInk) {
    var asked by rememberSaveable { mutableStateOf(false) }
    Tap("أرجع كل شيء كما كان", ink, detail = "واجهة الجوال وإشعاراته المنبثقة وزر التشغيل") { asked = true }
    if (asked) {
        Note("تتوقف خدمة حرف ومنع الواجهة وخفوت زر التشغيل. يُرجَع كل شيء الآن؟", ink)
        ink.Provide {
            Row(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
                GlassButton(glass, "تراجع") { asked = false }
                GlassButton(glass, "أرجعه") { asked = false; vm.giveBack() }
            }
        }
    }
    if (vm.givingBack) Note("لحظة…", ink)
    val left = vm.notGivenBack ?: return
    if (left.isEmpty()) Note("عاد كل شيء، ويمكنك حذف حرف.", ink) else for (line in left) Note(line, ink)
    Note("يبقى كما هو: ما بدّلته بنفسك من أزرار اللوحة، وخلفية القفل إن غيّرتها، وتشغيل Shizuku التلقائي.", ink)
}

@Composable
fun Tap(text: String, ink: GlassInk, value: String? = null, detail: String? = null, action: () -> Unit) =
    SettingLine(text, ink, Modifier.clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = action), detail) {
        if (value != null) AnimatedContent(value, transitionSpec = { swap() }, label = "value") { Text(it, color = ink.quiet, style = MaterialTheme.typography.labelLarge) }
    }

@Composable
private fun LockItems(vm: LauncherViewModel, glass: GlassSource, ink: GlassInk) {
    SettingSwitch("شاشة قفل حرف", ink, vm.lockScreen) { vm.toggleLockScreen() }
    if (!vm.lockScreen) return
    Tap("أيقونة القفل", ink, vm.lockKind?.label ?: "تلقائية", action = vm::nextLockKind)
    SettingSwitch("الخفوت عند الإطفاء", ink, vm.staysDim) { vm.toggleStaysDim() }
    PowerSwitch(vm, ink)
    val widgets = vm.widgets
    if (widgets.lock == null) Tap("أداة في شاشة القفل", ink, "أضِفها", "يراها من يمسك جوالك وهو مقفل") { widgets.choosing = widgets::fillLock }
    else Tap("أداة في شاشة القفل", ink, "أزِلها") { widgets.fillLock(null) }
    ink.Provide { CornerSettings(vm, glass, Modifier.padding(vertical = 10.dp)) }
}

/** أندرويد يمنع إمكانية الوصول عما ثُبّت من ملف حتى تسمح به. */
@Composable
fun RestrictedTap(ink: GlassInk) {
    val context = LocalView.current.context
    Tap("إن رفض الجوال تشغيله", ink, detail = "افتح صفحة حرف، ثم ⋮، ثم اسمح بالإعدادات المقيدة") { context.openOwnInfo() }
}

@Composable
fun PowerSwitch(vm: LauncherViewModel, ink: GlassInk) {
    val button = (LocalView.current.context.applicationContext as Harf).powerButton
    if (vm.lockScreen && vm.staysDim && (Shell.ready || button.on)) SettingSwitch("زر التشغيل يخفت بلا إطفاء", ink, button.on) { vm.viewModelScope.launch { button.toggle() } }
}

/** ما يظهر فوق التطبيقات الأخرى، وكله من [Takeover]. */
@Composable
private fun OverItems(vm: LauncherViewModel, ink: GlassInk) {
    val context = LocalView.current.context
    val options = vm.options
    SettingSwitch(takeoverName, ink, Takeover.on, "اللوحة وآخر التطبيقات والإشعارات المنبثقة") {
        vm.viewModelScope.launch {
            if (Shell.ready && !context.mayWriteSettings) Shell.allowSettings(context)
            context.toggleTakeover()
        }
    }
    if (!Takeover.on) {
        if (!context.mayWriteSettings) RestrictedTap(ink)
        return
    }
    if (Shell.ready) SettingSwitch(if (samsung) "امنع واجهة سامسونج" else "امنع واجهة الجوال", ink, Shell.stopsShade, "لوحتها من الأعلى وآخر تطبيقاتها من الأسفل") { vm.viewModelScope.launch { Shell.toggleStopsShade(context) } }
    if (Shell.ready && Shell.stopsShade) Tap(if (samsung) "افتح لوحة سامسونج مرة" else "افتح لوحة الجوال مرة", ink, action = Shell::openShade)
    if (Shell.ready && Shell.stopsShade) SettingSwitch("شريط حرف داخل التطبيقات", ink, options.barOverApps, "الوقت والبطارية والإشعارات في الأعلى") { options.barOverApps = it }
    if (Shell.ready && Shell.stopsShade) SettingSwitch("لوحة صوت حرف داخل التطبيقات", ink, options.volumeOverApps, "لصوت الوسائط، والرنين والمكالمات للجوال") { options.volumeOverApps = it }
    SettingSwitch("لوحة الحافة", ink, options.edgePanel, "اسحب مقبضها من جانب الشاشة") { options.edgePanel = it }
    SettingSwitch("زر «أغلق الكل»", ink, options.closeAll, "إعادة فتح التطبيقات تتعب المعالج أكثر من إبقائها") { options.closeAll = it }
}

@Composable
private fun PhoneItems(vm: LauncherViewModel, ink: GlassInk) {
    val context = LocalView.current.context
    SettingSwitch("تقليل الشفافية", ink, vm.solidGlass) { vm.toggleSolidGlass() }
    val drop = vm.options.islandDrop
    Stepper("إنزال الجزيرة", ink, if (drop > 0) "+$drop" else "$drop", drop > ISLAND_DROPS.first, drop < ISLAND_DROPS.last) { vm.options.islandDrop += it }
    SettingSwitch("4G أولًا", ink, vm.options.fourthFirst, if (Shell.ready) "إن بقي الجوال على 3G بحث حرف عن 4G من حين لآخر" else "يحتاج Shizuku ليعمل") { vm.options.fourthFirst = it }
    if (Shell.askable) Tap("اربط حرف بـ Shizuku", ink, action = Shell::ask)
    BootTap(vm, ink)
}

@Composable
fun BootTap(vm: LauncherViewModel, ink: GlassInk) {
    val context = LocalView.current.context
    if (Shell.forgets) Tap("شغّل Shizuku تلقائيًا", ink) { vm.viewModelScope.launch { Shell.startOnBoot(context) } }
}
