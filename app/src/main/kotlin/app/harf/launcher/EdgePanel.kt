package app.harf.launcher

import android.os.Process
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first

/** المقبض خط رفيع، وحوله هامش يلتقطه الإصبع. وهو أقصر من 200، وهي ما يسمح النظام بأخذه من سحبة الرجوع في كل حافة. */
private val HANDLE_TOUCH = 20.dp
private val HANDLE_TALL = 92.dp
private val EDGE_TRAVEL = 120.dp
private val EDGE_WIDE = 78.dp
private val EDGE_ICON = 52.dp
private val PICKER_WIDE = 320.dp
private const val SUGGESTED = 4

/** ما في لوحة الحافة: ما اخترته بترتيبك، ثم المتوقع منه ما لم تختره. */
fun <T> edgeRow(chosen: List<String>, expected: List<String>, hidden: Set<String>, keyOf: (T) -> String, packageOf: (T) -> String, apps: List<T>): Pair<List<T>, List<T>> {
    val byKey = apps.associateBy(keyOf)
    val mine = chosen.mapNotNull(byKey::get)
    val byPackage = apps.groupBy(packageOf)
    return mine to expected.mapNotNull { byPackage[it]?.firstOrNull() }.filter { it !in mine && keyOf(it) !in hidden }.take(SUGGESTED)
}

/**
 * مقبض على الحافة اليمنى فوق أي تطبيق، سحبه للداخل يخرج اللوحة معه، والضغط المطوّل عليه يحرّكه لأعلى ولأسفل.
 * نافذتان من [Takeover]: المقبض بقدره وحده، واللوحة لا تُضاف إلا حين تُسحب.
 */
class EdgePanel(private val harf: Harf, private val windows: WindowManager, private val add: (LayoutParams, @Composable (View, LayoutParams) -> Unit) -> View?) {
    private val density = harf.resources.displayMetrics.density
    private val pull by lazy { PanelState(CoroutineScope(AndroidUiDispatcher.Main), EDGE_TRAVEL.value * density) }
    private var handle: View? = null
    private var panel: View? = null
    /** التطبيق الظاهر تحتها، ليُقسم الشاشة معه. */
    private var front = ""

    /** [params] نافذة شفافة بارتفاع يُعطى لها. */
    fun show(wanted: Boolean, front: String, params: (height: Int) -> LayoutParams) {
        if (!wanted) return remove()
        this.front = front
        if (handle != null) return
        val tall = (HANDLE_TALL.value * density).toInt()
        handle = add(params(tall).apply {
            width = (HANDLE_TOUCH.value * density).toInt()
            gravity = Gravity.TOP or Gravity.RIGHT
            y = topOf(tall)
        }) { view, at -> Handle(view, at) { openPanel(params(LayoutParams.MATCH_PARENT)) } }
    }

    fun remove() {
        for (view in listOfNotNull(handle, panel)) windows.removeViewImmediate(view)
        handle = null
        panel = null
        pull.shut()
    }

    private fun screen() = windows.maximumWindowMetrics.bounds
    private fun topOf(tall: Int) = (screen().height() * harf.vm.options.edgeY - tall / 2f).toInt().coerceIn(0, screen().height() - tall)

    private fun openPanel(params: LayoutParams) {
        // قبل إضافتها، وإلا رأتها نافذتها مطوية فعدّتها أُغلقت.
        pull.drag(0f)
        if (panel == null) harf.look(front)
        if (panel == null) panel = add(params) { _, _ ->
            val backdrop = harf.settled(remember { harf.behind }) ?: return@add
            LaunchedEffect(Unit) {
                snapshotFlow { pull.closed }.first { it }
                panel?.let(windows::removeViewImmediate)
                panel = null
                harf.forget()
            }
            EdgeColumn(harf.vm, backdrop, front, { pull.open }) { pull.settle(false) }
        }
    }

    @Composable
    private fun Handle(view: View, at: LayoutParams, onOpen: () -> Unit) {
        var lifted by remember { mutableStateOf(false) }
        val grow by animateFloatAsState(if (lifted) 1f else 0f, spring(dampingRatio = .6f, stiffness = 400f), label = "lifted")
        Canvas(
            Modifier.fillMaxSize().systemGestureExclusion()
                .semantics { contentDescription = "لوحة الحافة"; onClick("افتح") { onOpen(); pull.settle(true); true } }
                .pointerInput(Unit) {
                    // تتحرك النافذة مع الإصبع، فالمسافة داخلها هي ما بقي عليها أن تقطعه.
                    detectDragGesturesAfterLongPress(
                        onDragStart = { lifted = true },
                        onDragEnd = { lifted = false; harf.vm.options.edgeY = (at.y + at.height / 2f) / screen().height() },
                        onDragCancel = { lifted = false },
                    ) { change, step ->
                        change.consume()
                        at.y = (at.y + step.y).toInt().coerceIn(0, screen().height() - at.height)
                        windows.updateViewLayout(view, at)
                    }
                }
                .draggable(
                    rememberDraggableState { pull.drag(-it) }, Orientation.Horizontal,
                    onDragStarted = { onOpen() }, onDragStopped = { pull.release(-it) },
                ),
        ) {
            val wide = (4 + 3 * grow).dp.toPx()
            // لا يُعرف لون التطبيق تحته، فهو فاتح وحوله حد داكن يظهران على كل لون.
            val left = size.width - wide - 3.dp.toPx() + pull.open * 12.dp.toPx()
            val corner = CornerRadius(wide / 2)
            drawRoundRect(Color.Black, Offset(left, 0f), Size(wide, size.height), corner, alpha = .22f, style = Stroke(1.5.dp.toPx()))
            drawRoundRect(Color.White, Offset(left, 0f), Size(wide, size.height), corner, alpha = .62f + .3f * grow)
        }
    }
}

/** [open] من 0 خارج الشاشة إلى 1. و[front] حزمة التطبيق الظاهر تحتها. */
@Composable
fun EdgeColumn(vm: LauncherViewModel, backdrop: Backdrop, front: String, open: () -> Float, close: () -> Unit) {
    val view = LocalView.current
    val options = vm.options
    LaunchedEffect(vm.apps) { vm.apps?.let { Habits.update(view.context, it) } }
    val glass = rememberGlassSource(backdrop, { Offset.Zero }, { 0f }) { open() }
    val scene = rememberGlassSource(backdrop, { Offset.Zero }) { open() }
    val ink = rememberGlassInk(glass)
    var choosing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<Menu?>(null) }
    val apps = vm.apps.orEmpty()
    val (mine, expected) = remember(apps, options.edgeApps, options.hidden, Habits.order) {
        edgeRow(options.edgeApps, Habits.order, options.hidden, { it.key }, { it.component.packageName }, apps)
    }
    fun toggle(app: AppEntry) { options.edgeApps = if (app.key in options.edgeApps) options.edgeApps - app.key else options.edgeApps + app.key }

    Box(Modifier.fillMaxSize().preferredFrameRate(FrameRateCategory.High).pointerInput(Unit) { detectTapGestures { close() } }) {
        BackdropImage(backdrop, Modifier.graphicsLayer { alpha = 0f }.glassSource(glass), { Offset.Zero }) { 0f }
        Box(if (menu != null) Modifier.fillMaxSize().glassSource(scene, behind = glass) else Modifier.fillMaxSize()) {
            AnimatedContent(
                choosing,
                Modifier
                    .layout { measurable, constraints ->
                        val gap = 8.dp.roundToPx()
                        val margin = 56.dp.roundToPx()
                        val card = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = constraints.maxWidth - gap * 2, maxHeight = (constraints.maxHeight - margin * 2).coerceAtLeast(0)))
                        // مركزها عند المقبض ما وسعها المكان.
                        val top = (constraints.maxHeight * options.edgeY - card.height / 2f).toInt().coerceIn(margin, (constraints.maxHeight - margin - card.height).coerceAtLeast(margin))
                        layout(constraints.maxWidth, constraints.maxHeight) { card.place(constraints.maxWidth - card.width - gap, top) }
                    }
                    .graphicsLayer {
                        translationX = (1 - open()) * (size.width + 24.dp.toPx())
                        scaleX = .82f + .18f * open()
                        scaleY = scaleX
                        transformOrigin = TransformOrigin(1f, .5f)
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    }
                    .glass(glass, 30.dp, ink, blur = 24.dp, calm = .5f)
                    .clip(RoundedCornerShape(30.dp))
                    .pointerInput(Unit) { detectTapGestures {} },
                transitionSpec = { swap() }, label = "edge",
            ) { all ->
                ink.Provide {
                    if (all) Column(Modifier.width(PICKER_WIDE).padding(horizontal = 14.dp, vertical = 14.dp), Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Text("تطبيقات لوحة الحافة", color = ink.color, style = MaterialTheme.typography.labelLarge)
                            GlassButton(glass, "تم") { choosing = false }
                        }
                        AppPicker(vm, ink, { it.key in options.edgeApps }, Modifier.heightIn(max = 440.dp), ::toggle)
                    } else LazyColumn(Modifier.width(EDGE_WIDE), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        fun shown(list: List<AppEntry>) = items(list, key = { it.key }) { app ->
                            val touches = remember { MutableInteractionSource() }
                            var bounds by remember { mutableStateOf(Rect.Zero) }
                            Image(
                                app.icon, app.label,
                                Modifier.animateItem().jelly(touches, depth = .14f).size(EDGE_ICON).onGloballyPositioned { bounds = it.boundsInWindow() }
                                    .combinedClickable(
                                        touches, indication = null, onLongClickLabel = "خيارات",
                                        onLongClick = { menu = Menu(bounds) { EdgeItems(vm, app, front, close) { toggle(app) } } },
                                    ) { vm.launch(app, view, bounds); close() },
                            )
                        }
                        shown(mine)
                        if (mine.isNotEmpty() && expected.isNotEmpty()) item(key = "line") {
                            Box(Modifier.animateItem().size(34.dp, 2.dp).drawBehind { drawRoundRect(ink.color, alpha = .3f, cornerRadius = CornerRadius(size.height / 2)) })
                        }
                        shown(expected)
                        item(key = "add") {
                            val touches = remember { MutableInteractionSource() }
                            Box(
                                Modifier.animateItem().jelly(touches, depth = .14f).size(44.dp).well(ink, 22.dp)
                                    .combinedClickable(touches, indication = null) { choosing = true }.semantics { contentDescription = "اختر تطبيقات اللوحة" },
                                Alignment.Center,
                            ) { Icon(painterResource(R.drawable.ic_add), contentDescription = null, Modifier.size(22.dp), tint = ink.color) }
                        }
                    }
                }
            }
        }
        GlassMenu(scene, menu) { menu = null }
    }
}

@Composable
private fun MenuScope.EdgeItems(vm: LauncherViewModel, app: AppEntry, front: String, close: () -> Unit, onToggle: () -> Unit) {
    val context = LocalView.current.context
    val beside = vm.apps?.find { it.component.packageName == front && it.user == Process.myUserHandle() }
    if (context.hasFloating) Item("نافذة عائمة") { vm.openFloating(app, context); close() }
    if (beside != null && beside.component.packageName != app.component.packageName && app.splits) Item("بجانب ${beside.label}") { vm.split(context, null, app); close() }
    Item(if (app.key in vm.options.edgeApps) "أزِله من اللوحة" else "أبقِه في اللوحة", action = onToggle)
}
