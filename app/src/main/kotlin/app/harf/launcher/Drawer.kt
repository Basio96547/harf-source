package app.harf.launcher

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.tappableElementIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** يقف فهرس الحروف في الهامش بين آخر عمود وحافة الشاشة، فتبقى الأعمدة حيث هي في الرئيسية. */
private val INDEX = 18.dp
private val FIELD = 56.dp
private const val FOLDER = "مجلد"
/** مدة الوقوف بين تطبيقين حتى يتزحزحا، فلا يهرب من يُراد وضعه في مجلد. */
private const val MAKE_ROOM_MS = 320L

/** بحجم أيقونة الرئيسية، وقد تصغر فيها لتتسع الصفوف. */
fun drawerIcon(width: Dp, vm: LauncherViewModel): Dp {
    vm.homeIcon?.let { return it }
    val options = vm.options
    val cell = (width - SIDE * 2) / options.columns
    return ((cell - 21.dp).coerceAtMost(ICON_DP.dp) * options.iconScale).coerceAtMost(cell - 8.dp)
}

/** اللوحة النازلة تُسحب لأسفل لتُفتح، والدرج عكسها. */
private fun PanelState.pullUp(dy: Float) = -drag(-dy)

private fun PanelState.fromBelow() = object : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource) =
        if (source == NestedScrollSource.UserInput && open < 1f) Offset(0f, pullUp(available.y)) else Offset.Zero

    /** القائمة تتمرر أولًا، وما زاد عند أولها ينزل بالدرج. */
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        if (source == NestedScrollSource.UserInput && available.y > 0) Offset(0f, pullUp(available.y)) else Offset.Zero

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (open == 1f) return Velocity.Zero
        release(-available.y)
        return available
    }
}

/** تطبيق أو مجلد محمول بالإصبع، و[at] مركزه في الشاشة. */
private class Carry(val spot: DrawerSpot, start: Offset) {
    var at by mutableStateOf(start)
    var held by mutableStateOf(true)
    /** الخانة التي يدخلها إن أُفلت الآن. */
    var into by mutableStateOf<DrawerCell?>(null)
}

/** درج كل التطبيقات والبحث، يصعد من أسفل الشاشة مع الإصبع. [search] يفتح لوحة المفاتيح فورًا. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Drawer(vm: LauncherViewModel, glass: GlassSource, panel: PanelState, search: Boolean) {
    val view = LocalView.current
    val focus = LocalFocusManager.current
    val field = remember { FocusRequester() }
    val all = rememberLazyGridState()
    val results = rememberLazyGridState()
    var typed by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf<Menu?>(null) }
    var folder by remember { mutableStateOf<DrawerOpened?>(null) }
    val apps = vm.shownApps
    val names = remember(apps) { NameSearch(apps) { it.label } }
    LaunchedEffect(names) { withContext(Dispatchers.Default) { names.prepare() } }
    val found = remember(typed, names) { if (typed.isBlank()) null else names.find(typed) }
    val connection = remember(panel) { panel.fromBelow() }
    val icon = drawerIcon(with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }, vm)
    // حقل البحث والقائمة والمجلد تكسر الأيقونات التي تحتها، لا الخلفية وحدها.
    val under = rememberGlassSource(glass.backdrop(), glass.tilt) { listOf(panel.open, all.layoutInfo, results.layoutInfo, folder?.open?.value) }
    /** ارتفاع حقل البحث وما تحته، ومنه لوحة المفاتيح. */
    var bar by remember { mutableIntStateOf(0) }
    val room = with(LocalDensity.current) { bar.toDp() } + 12.dp
    /** مكان أول نتيجة، لينمو التطبيق منه حين يُفتح من لوحة المفاتيح. */
    val first = remember { arrayOfNulls<LayoutCoordinates>(1) }

    fun openMenu(entry: AppEntry, from: Rect, inFolder: Boolean = false) {
        menu = Menu(from) { DrawerItems(vm, entry, inFolder) }
    }
    // أنزله الإصبع كله فاختفى قبل أن يرفعه: المرة القادمة يُفتح كأنه جديد.
    DisposableEffect(panel) { onDispose { if (panel.open == 0f) panel.shut() } }
    BackHandler { if (typed.isEmpty()) panel.settle(false) else { typed = ""; focus.clearFocus() } }
    // لوحة المفاتيح بعد أن يصعد الدرج، لا مع أول حركة للإصبع قد يرجع عنها.
    LaunchedEffect(search) {
        if (search) {
            snapshotFlow { panel.open > .5f }.first { it }
            field.requestFocus()
        }
    }
    // تنزل لوحة المفاتيح مع أول نزول الدرج.
    LaunchedEffect(panel) { snapshotFlow { panel.open < .9f }.collect { if (it) focus.clearFocus() } }

    fun Modifier.rise() = graphicsLayer {
        translationY = (1 - panel.open) * PANEL_TRAVEL.toPx()
        alpha = ((panel.open - .12f) / .5f).coerceIn(0f, 1f)
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(focus) { detectTapGestures { focus.clearFocus() } }
            // ما لا يتمرر، كحقل البحث، ينزل بالدرج أيضًا.
            .draggable(rememberDraggableState { panel.pullUp(it) }, Orientation.Vertical, onDragStopped = { panel.release(-it) })
            .nestedScroll(connection),
    ) {
        Box(
            Modifier.fillMaxSize().glassSource(under, behind = glass).rise()
                // يبتعد حين يُفتح مجلد فوقه، ويرجع معه.
                .graphicsLayer {
                    val open = folder?.open?.value ?: 0f
                    scaleX = 1 - .07f * open
                    scaleY = scaleX
                    alpha = (1 - open).coerceIn(0f, 1f)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility),
        ) {
            if (found == null) AllApps(vm, glass, all, icon, room, { entry, from -> openMenu(entry, from) }, onLift = { menu = null }) { id, from -> focus.clearFocus(); folder = DrawerOpened(id, from) }
            else LazyVerticalGrid(
                GridCells.Fixed(vm.options.columns),
                Modifier.fillMaxSize(),
                results,
                contentPadding = PaddingValues(start = SIDE, end = SIDE, top = 8.dp, bottom = room),
                // النتائج القليلة قريبة من الإبهام، فوق حقل البحث.
                verticalArrangement = Arrangement.spacedBy(0.dp, Alignment.Bottom),
            ) {
                if (found.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    val ink = rememberGlassInk(glass)
                    Text("لا يوجد تطبيق بهذا الاسم", Modifier.fillMaxWidth().padding(24.dp).inked(ink), color = ink.color, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
                }
                items(found, key = { it.key }) { entry ->
                    DrawerApp(vm, entry, icon, glass, (if (entry === found.first()) Modifier.onPlaced { first[0] = it } else Modifier).animateItem()) { openMenu(entry, it) }
                }
            }
        }
        SearchField(
            typed, { typed = it }, under, field,
            Modifier
                .align(Alignment.BottomCenter)
                .onSizeChanged { bar = it.height }
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.tappableElementIgnoringVisibility).only(WindowInsetsSides.Bottom))
                .rise(),
        ) {
            found?.firstOrNull()?.let { entry ->
                focus.clearFocus()
                vm.launch(entry, view, first[0]?.takeIf { it.isAttached }?.boundsInWindow()?.iconIn(icon, vm, view) ?: Rect.Zero)
            }
        }
        folder?.let { OpenedFolder(vm, under, it, icon, { entry, from -> openMenu(entry, from, inFolder = true) }) { folder = null } }
        GlassMenu(under, menu) { menu = null }
    }
}

/** مربع الأيقونة داخل خانتها. */
private fun Rect.iconIn(icon: Dp, vm: LauncherViewModel, view: View): Rect {
    val density = view.resources.displayMetrics.density
    val name = if (vm.options.showNames) NAME_DP * density else 0f
    return Rect(center - Offset(0f, name / 2), icon.value * density / 2)
}

private fun cellHeight(icon: Dp, names: Boolean) = icon + if (names) NAME_DP.dp + 12.dp else 16.dp

/** حبر الاسم من لون الخلفية تحته هو، لا تحت الأيقونة. */
@Composable
private fun Modifier.nameInk(ink: GlassInk): Modifier {
    val strip = with(LocalDensity.current) { NAME_DP.dp.toPx() }
    return onGloballyPositioned { ink.bounds = Rect(it.positionInRoot() + Offset(0f, it.size.height - strip), Size(it.size.width.toFloat(), strip)) }
}

/** [holds] تعني أن الضغط المطوّل هنا، لا في القائمة كلها كما في [arranging]. */
@Composable
private fun DrawerApp(vm: LauncherViewModel, entry: AppEntry, icon: Dp, glass: GlassSource, modifier: Modifier = Modifier, holds: Boolean = true, onMenu: (Rect) -> Unit) {
    val view = LocalView.current
    val ink = rememberGlassInk(glass)
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val hold by rememberUpdatedState(onMenu)
    fun open() { place[0]?.takeIf { it.isAttached }?.let { hold(it.boundsInRoot().iconIn(icon, vm, view)) } }
    val names = vm.options.showNames
    AppItem(
        vm, entry, icon, ::open,
        modifier
            .onPlaced { place[0] = it }
            .nameInk(ink)
            .then(if (!holds) Modifier else Modifier.pointerInput(entry) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    open()
                    // بقية اللمسة لا تفتح التطبيق ولا تمرر القائمة.
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            })
            .fillMaxWidth()
            .height(cellHeight(icon, names)),
        nameInk = if (names) ({ ink.color }) else null,
    )
}

@Composable
private fun AllApps(vm: LauncherViewModel, glass: GlassSource, grid: LazyGridState, icon: Dp, room: Dp, onMenu: (AppEntry, Rect) -> Unit, onLift: () -> Unit, onFolder: (String, Rect) -> Unit) {
    val view = LocalView.current
    val columns = vm.options.columns
    val custom = vm.options.drawerSort == DrawerSort.Custom
    val apps = vm.shownApps
    val next = rememberNext(vm, columns)
    val sections = remember(apps) { apps.groupBy { it.section }.toList() }
    // المقترحة ثم الترتيب، وقبل كل حرف عنوانه.
    val top = (if (next.isEmpty()) 0 else 1) + 1
    val starts = remember(sections, top) { sections.runningFold(top) { at, (_, of) -> at + 1 + of.size } }
    val byKey = remember(apps) { apps.associateBy { it.key } }
    val spots = remember(vm.drawerOrder.spots, vm.apps, byKey) { vm.savedOrder().only(byKey.keys) }
    var carry by remember { mutableStateOf<Carry?>(null) }
    val wide = Modifier.fillMaxWidth()
    // المقترحة قد تُحسب بعد فتح الدرج، فتدخل فوق أول القائمة ولا يراها أحد.
    DisposableEffect(next.isEmpty()) {
        if (grid.firstVisibleItemIndex == 0 && grid.firstVisibleItemScrollOffset == 0) grid.requestScrollToItem(0)
        onDispose {}
    }

    Box(Modifier.fillMaxSize()) {
        carry?.into?.let { JoinPlate(it, icon, glass) }
        LazyVerticalGrid(
            GridCells.Fixed(columns),
            Modifier.fillMaxSize().then(if (custom) Modifier.arranging(vm, grid, icon, { carry }, { carry = it; if (it != null) onLift() }, onMenu) else Modifier),
            grid,
            contentPadding = PaddingValues(start = SIDE, end = SIDE, top = 8.dp, bottom = room),
        ) {
            if (next.isNotEmpty()) item("next", { GridItemSpan(maxLineSpan) }) { Suggested(vm, next, columns, icon, glass, onMenu) }
            item("sort", { GridItemSpan(maxLineSpan) }) { Sort(vm, glass, wide) }
            if (custom) items(spots, key = { it.id }) { spot ->
                val moving = Modifier
                    .animateItem(fadeInSpec = spring(stiffness = 400f), placementSpec = spring(.8f, 400f), fadeOutSpec = spring(stiffness = 400f))
                    .graphicsLayer { if (carry?.spot?.id == spot.id) alpha = 0f }
                val inside = spot.keys.mapNotNull(byKey::get)
                if (spot.isFolder) DrawerFolder(vm, spot, icon, glass, moving) { onFolder(spot.id, it) }
                else byKey[spot.keys.single()]?.let { entry -> DrawerApp(vm, entry, icon, glass, moving, holds = false) { onMenu(entry, it) } }
            } else for ((letter, of) in sections) {
                item("letter $letter", { GridItemSpan(maxLineSpan) }) {
                    val ink = rememberGlassInk(glass)
                    Text(letter.shown, wide.padding(start = 14.dp, top = 10.dp).inked(ink), color = ink.color, style = MaterialTheme.typography.labelLarge)
                }
                items(of, key = { it.key }) { entry -> DrawerApp(vm, entry, icon, glass, Modifier.animateItem()) { onMenu(entry, it) } }
            }
        }
        if (!custom) LetterIndex(
            sections.map { it.first.shown }, glass,
            Modifier.align(Alignment.CenterEnd).padding(top = 8.dp, bottom = room),
        ) { i ->
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            grid.requestScrollToItem(starts[i])
        }
        carry?.let { Carried(vm, it, byKey, icon, glass) }
    }
}

/** ألف القاموس تُكتب بهمزتها. */
private val Char.shown get() = if (this == 'ا') "أ" else "$this"

/** ترتيبه المحفوظ وفيه كل التطبيقات، حتى المخفي منها. */
private fun LauncherViewModel.savedOrder() = drawerOrder.spots.withNew(apps.orEmpty().map { it.key })

@Composable
private fun Suggested(vm: LauncherViewModel, next: List<AppEntry>, columns: Int, icon: Dp, glass: GlassSource, onMenu: (AppEntry, Rect) -> Unit) = Row(
    Modifier.padding(bottom = 8.dp).fillMaxWidth().semantics { contentDescription = "مقترحة" }.glass(glass, DOCK_CORNER).padding(top = 10.dp, bottom = 4.dp),
) {
    for (entry in next) DrawerApp(vm, entry, icon, glass, Modifier.weight(1f)) { onMenu(entry, it) }
    if (next.size < columns) Box(Modifier.weight((columns - next.size).toFloat()))
}

@Composable
private fun Sort(vm: LauncherViewModel, glass: GlassSource, modifier: Modifier) = Row(
    modifier.padding(horizontal = 8.dp).heightIn(min = 44.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    val ink = rememberGlassInk(glass)
    Row(Modifier.glass(glass, 20.dp, ink)) {
        for (sort in DrawerSort.entries) {
            val chosen = vm.options.drawerSort == sort
            val fill = animateFloatAsState(if (chosen) 1f else 0f, spring(dampingRatio = .8f, stiffness = 420f), label = "sort")
            Text(
                sort.label,
                Modifier
                    .drawBehind { drawRoundRect(ink.color, cornerRadius = CornerRadius(size.height / 2), alpha = fill.value.coerceIn(0f, 1f)) }
                    .clip(CircleShape)
                    .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.RadioButton) { vm.options.drawerSort = sort }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                color = if (chosen) if (ink.dark) Color.White else NIGHT else ink.color,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
    if (vm.options.drawerSort == DrawerSort.Custom && vm.drawerOrder.spots.isEmpty()) {
        val hint = rememberGlassInk(glass)
        Text("اسحب تطبيقًا لترتيبه، أو فوق آخر لمجلد", Modifier.inked(hint), color = hint.color, style = MaterialTheme.typography.labelMedium)
    }
}

/** حروف الأقسام على الحافة: الإصبع يمر عليها فتقفز القائمة إلى الحرف، ويظهر كبيرًا بجانبه. */
@Composable
private fun LetterIndex(letters: List<String>, glass: GlassSource, modifier: Modifier, onLetter: (Int) -> Unit) {
    var at by remember { mutableStateOf<Int?>(null) }
    var tall by remember { mutableIntStateOf(1) }
    val count = letters.size
    val pick by rememberUpdatedState(onLetter)
    if (count < 2) return
    Box(modifier) {
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .width(INDEX)
                .onSizeChanged { tall = it.height.coerceAtLeast(1) }
                .pointerInput(count) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fun touch(y: Float) {
                            val now = (y / tall * count).toInt().coerceIn(0, count - 1)
                            if (now != at) { at = now; pick(now) }
                        }
                        touch(down.position.y)
                        down.consume()
                        try {
                            do {
                                val event = awaitPointerEvent()
                                event.changes.forEach { it.consume() }
                                event.changes.find { it.id == down.id }?.let { touch(it.position.y) }
                            } while (event.changes.any { it.pressed })
                        } finally {
                            at = null
                        }
                    }
                },
        ) {
            for ((i, letter) in letters.withIndex()) {
                val ink = rememberGlassInk(glass)
                Box(Modifier.weight(1f, fill = false).heightIn(max = 19.dp).fillMaxWidth().inked(ink).semantics { onClick(letter) { pick(i); true } }, contentAlignment = Alignment.Center) {
                    Text(letter, Modifier.wrapContentHeight(unbounded = true), color = ink.color, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
        val grow by animateFloatAsState(if (at != null) 1f else 0f, spring(dampingRatio = .7f, stiffness = 480f), label = "bubble")
        var last by remember { mutableIntStateOf(0) }
        at?.let { last = it }
        if (grow > .01f) {
            val ink = rememberGlassInk(glass)
            val slide by animateFloatAsState((last + .5f) / count, spring(dampingRatio = .8f, stiffness = 700f), label = "slide")
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = -INDEX - 34.dp) // خارج الإصبع.
                    .graphicsLayer {
                        translationY = slide * tall - size.height / 2
                        scaleX = grow
                        scaleY = grow
                        transformOrigin = TransformOrigin(0f, .5f)
                    }
                    .size(58.dp)
                    .glass(glass, 29.dp, ink),
                contentAlignment = Alignment.Center,
            ) { Text(letters.getOrElse(last) { "" }, color = ink.color, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 28.sp)) }
        }
    }
}

/** كمجلد الرئيسية الصغير، بلا ألوان. */
@Composable
private fun DrawerFolder(vm: LauncherViewModel, spot: DrawerSpot, icon: Dp, glass: GlassSource, modifier: Modifier, onOpen: (Rect) -> Unit) {
    val view = LocalView.current
    val touches = remember { MutableInteractionSource() }
    val ink = rememberGlassInk(glass)
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Box(
        modifier
            .onPlaced { place[0] = it }
            .nameInk(ink)
            .clickable(touches, indication = null) { place[0]?.takeIf { it.isAttached }?.let { onOpen(it.boundsInRoot().iconIn(icon, vm, view)) } }
            .semantics { contentDescription = "مجلد ${spot.name}" }
            .fillMaxWidth()
            .height(cellHeight(icon, vm.options.showNames)),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.jelly(touches, depth = .14f)) {
                FolderFace(vm, spot.tile, glass, icon * FOLDER_ROUND, Modifier.size(icon))
                CountBadge { spot.keys.mapNotNull(vm::entry).sumOf(Notes::badgeOf) }
            }
            if (vm.options.showNames) IconName(spot.name) { ink.color }
        }
    }
}

private const val FOLDER_ROUND = .29f
private val DrawerSpot.tile get() = FolderTile(id, name, keys)

/** سطح يظهر تحت ما سيستقبل المحمول. */
@Composable
private fun JoinPlate(into: DrawerCell, icon: Dp, glass: GlassSource) {
    val grown = remember(into.id) { Animatable(.6f) }
    LaunchedEffect(grown) { grown.animateTo(1f, spring(dampingRatio = .6f, stiffness = 420f)) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().onPlaced { origin = it.positionInRoot() }) {
        Box(
            Modifier.align(AbsoluteAlignment.TopLeft)
                .graphicsLayer {
                    translationX = into.center.x - origin.x - size.width / 2
                    translationY = into.center.y - origin.y - size.height / 2
                    scaleX = grown.value
                    scaleY = grown.value
                }
                .size(icon * 1.26f)
                .glass(glass, icon * FOLDER_ROUND * 1.26f),
        )
    }
}

/** خانة في الشاشة ومركز أيقونتها، و[over] أن المحمول فوقها لا بجانبها. */
private data class DrawerCell(val id: String, val center: Offset, val over: Boolean = false)

/**
 * الترتيب بالسحب: الوقوف بين تطبيقين يفسح المكان، والإفلات فوق تطبيق يصنع مجلدًا.
 * اللمسة على القائمة كلها لا على الخانة، لأن الخانة قد تخرج من الشاشة والإصبع يحملها.
 */
@Composable
private fun Modifier.arranging(vm: LauncherViewModel, grid: LazyGridState, icon: Dp, carry: () -> Carry?, onCarry: (Carry?) -> Unit, onMenu: (AppEntry, Rect) -> Unit): Modifier {
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var place by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val showMenu by rememberUpdatedState(onMenu)
    val side = with(density) { icon.toPx() }

    /** مراكز الأيقونات في خاناتها، لا حيث وصلت حركتها. */
    fun cells(): List<DrawerCell> {
        val origin = place?.takeIf { it.isAttached }?.positionInRoot() ?: return emptyList()
        val corner = origin + Offset(with(density) { SIDE.toPx() }, grid.layoutInfo.beforeContentPadding.toFloat())
        return grid.layoutInfo.visibleItemsInfo.filter { it.span == 1 }.map { cell ->
            val size = cell.size.toSize()
            val names = if (vm.options.showNames) with(density) { NAME_DP.dp.toPx() } else 0f
            DrawerCell(cell.key as String, corner + Offset(cell.offset.x + size.width / 2, cell.offset.y + (size.height - names) / 2))
        }
    }

    fun target(at: Offset, spot: DrawerSpot): DrawerCell? {
        val near = cells().minByOrNull { (it.center - at).getDistance() }?.takeIf { it.id != spot.id && (it.center - at).getDistance() < side } ?: return null
        return near.copy(over = !spot.isFolder && (near.center - at).getDistance() < side * .42f)
    }

    /** القائمة تتبع أول تطبيق ظاهر فيها، فلو نُقل ما قبله قفزت صفًا تحت الإصبع. */
    fun put(spots: List<DrawerSpot>) {
        grid.requestScrollToItem(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
        vm.drawerOrder.use(spots)
    }

    val now = carry()
    LaunchedEffect(now) {
        val icon = now ?: return@LaunchedEffect
        launch {
            // عند الحافتين تتمرر القائمة تحت الأيقونة المحمولة.
            val edge = with(density) { 90.dp.toPx() }
            val step = with(density) { 9.dp.toPx() }
            snapshotFlow {
                val area = place?.takeIf { it.isAttached }?.boundsInRoot()
                if (area == null || !icon.held) 0f
                else (((icon.at.y - (area.bottom - edge * 1.6f)).coerceAtLeast(0f) + (icon.at.y - (area.top + edge)).coerceAtMost(0f)) / edge).coerceIn(-1f, 1f)
            }.collectLatest { past ->
                while (past != 0f) {
                    withFrameNanos {}
                    if (grid.scrollBy(past * step) == 0f) break // آخر القائمة.
                }
            }
        }
        launch {
            snapshotFlow { if (icon.held) target(icon.at, icon.spot) else null }.collectLatest { found ->
                icon.into = found?.takeIf { it.over }
                if (found == null || found.over) return@collectLatest
                delay(MAKE_ROOM_MS)
                put(vm.savedOrder().moved(icon.spot.id, found.id))
            }
        }
    }

    suspend fun drop(icon: Carry) {
        val last = target(icon.at, icon.spot)
        icon.held = false
        icon.into = null
        if (last != null) put(
            if (last.over) vm.savedOrder().joined(icon.spot.id, last.id, FOLDER) else vm.savedOrder().moved(icon.spot.id, last.id),
        )
        try {
            withFrameNanos {} // حتى تُحسب الخانات بعد التغيير.
            val home = vm.drawerOrder.spots.find { icon.spot.keys.first() in it.keys }?.id ?: icon.spot.id
            cells().find { it.id == home }?.let { cell -> animate(Offset.VectorConverter, icon.at, cell.center, animationSpec = spring(.8f, 500f)) { at, _ -> icon.at = at } }
        } finally {
            if (carry() === icon) onCarry(null)
        }
    }

    return onPlaced { place = it }.pointerInput(grid, icon) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            val origin = place?.positionInRoot() ?: return@awaitEachGesture
            val cell = cells().find { (it.center - (down.position + origin)).getDistance() < side * .75f } ?: return@awaitEachGesture
            val spot = vm.savedOrder().only(vm.shownApps.map { it.key }.toSet()).find { it.id == cell.id } ?: return@awaitEachGesture
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            val entry = if (spot.isFolder) null else vm.shownApps.find { it.key == spot.keys.single() }
            if (entry != null) showMenu(entry, Rect(cell.center, side / 2))
            val grip = cell.center - (down.position + origin)
            var icon: Carry? = null
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                    val finger = event.changes.find { it.id == down.id }
                    if (finger == null || !finger.pressed) break
                    if (icon == null && (finger.position - down.position).getDistance() > viewConfiguration.touchSlop) icon = Carry(spot, cell.center).also(onCarry)
                    icon?.at = finger.position + origin + grip
                }
            } finally {
                icon?.let { scope.launch { drop(it) } }
            }
        }
    }
}

@Composable
private fun Carried(vm: LauncherViewModel, carry: Carry, byKey: Map<String, AppEntry>, icon: Dp, glass: GlassSource) {
    val lift = remember(carry) { Animatable(1f) }
    LaunchedEffect(carry, carry.held) { lift.animateTo(if (carry.held) 1.14f else 1f, spring(dampingRatio = .65f, stiffness = 480f)) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().onPlaced { origin = it.positionInRoot() }) {
        val float = Modifier.align(AbsoluteAlignment.TopLeft).size(icon).graphicsLayer {
            translationX = carry.at.x - origin.x - size.width / 2
            translationY = carry.at.y - origin.y - size.height / 2
            scaleX = lift.value
            scaleY = scaleX
        }
        if (carry.spot.isFolder) FolderFace(vm, carry.spot.tile, glass, icon * FOLDER_ROUND, float)
        else byKey[carry.spot.keys.single()]?.let { Image(it.icon, contentDescription = null, float) }
    }
}

@Composable
private fun SearchField(typed: String, onType: (String) -> Unit, glass: GlassSource, field: FocusRequester, modifier: Modifier, onEnter: () -> Unit) {
    val ink = rememberGlassInk(glass)
    var writing by remember { mutableStateOf(false) }
    Row(
        modifier
            .padding(start = SIDE, end = SIDE, bottom = DOCK_BOTTOM)
            .fillMaxWidth()
            .heightIn(min = FIELD)
            .glass(glass, FIELD / 2, ink, READ, calm = .3f)
            .clip(CircleShape)
            .clickable(remember { MutableInteractionSource() }, indication = null) { field.requestFocus() }
            .padding(start = 22.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            typed, onType,
            Modifier.weight(1f).focusRequester(field).onFocusChanged { writing = it.isFocused }.semantics { contentDescription = "ابحث عن تطبيق" },
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = ink.color),
            cursorBrush = SolidColor(ink.color),
            singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions { onEnter() },
        ) { inner ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (typed.isEmpty()) Text("ابحث في تطبيقاتك", color = ink.quiet, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                inner()
            }
        }
        if (typed.isNotEmpty()) Box(
            Modifier.size(44.dp).clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { onType("") }.semantics { contentDescription = "امسح" }.drawBehind {
                val arm = 5.dp.toPx()
                for (side in intArrayOf(-1, 1)) drawLine(ink.color, center + Offset(-arm * side, -arm), center + Offset(arm * side, arm), 2.dp.toPx(), StrokeCap.Round)
            },
        )
    }
}

/** المجلد المفتوح، و[from] سطحه في القائمة. */
private class DrawerOpened(val id: String, val from: Rect) {
    val open = Animatable(0f)
    var closing by mutableStateOf(false)
}

/** ينمو من سطحه ويعود إليه كمجلد الرئيسية. اسمه يُغيَّر في مكانه، والضغط خارجه يغلقه. */
@Composable
private fun OpenedFolder(vm: LauncherViewModel, glass: GlassSource, opened: DrawerOpened, icon: Dp, onMenu: (AppEntry, Rect) -> Unit, onGone: () -> Unit) {
    val now = remember(vm.drawerOrder.spots, vm.shownApps) { vm.drawerOrder.spots.only(vm.shownApps.map { it.key }.toSet()).find { it.id == opened.id && it.isFolder } }
    // خرج منه ما قبل الأخير فلم يبقَ مجلدًا: يكمل حركة إغلاقه بآخر ما كان فيه.
    val last = remember(opened) { arrayOf(now) }
    if (now != null) last[0] = now
    LaunchedEffect(opened, now == null) { if (now == null) opened.closing = true }
    LaunchedEffect(opened, opened.closing) {
        opened.open.animateTo(if (opened.closing) 0f else 1f, spring(dampingRatio = if (opened.closing) .92f else .8f, stiffness = 330f))
        if (opened.closing) onGone()
    }
    val spot = last[0] ?: return
    val focus = LocalFocusManager.current
    LaunchedEffect(opened.closing) { if (opened.closing) focus.clearFocus() }
    BackHandler(!opened.closing) { opened.closing = true }
    val ink = rememberGlassInk(glass)
    var card by remember { mutableStateOf(Rect.Zero) }
    var name by remember(spot.id) { mutableStateOf(spot.name) }
    val style = MaterialTheme.typography.bodyLarge.copy(color = ink.color, textAlign = TextAlign.Center)
    Box(
        Modifier.fillMaxSize().then(if (opened.closing) Modifier else Modifier.pointerInput(opened) { detectTapGestures { opened.closing = true } }).imePadding().padding(horizontal = 20.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .onPlaced { card = Rect(it.positionInRoot(), it.size.toSize()) }
                .graphicsLayer {
                    val far = opened.open.value
                    scaleX = lerp(opened.from.width / size.width, 1f, far)
                    scaleY = lerp(opened.from.height / size.height, 1f, far)
                    val gap = opened.from.center - card.center
                    translationX = gap.x * (1 - far)
                    translationY = gap.y * (1 - far)
                    alpha = (far * 3).coerceIn(0f, 1f)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .widthIn(max = 384.dp)
                .fillMaxWidth()
                .glass(glass, 36.dp, ink, READ)
                .pointerInput(Unit) { detectTapGestures { focus.clearFocus() } }
                .padding(horizontal = 12.dp, vertical = 16.dp),
            Arrangement.spacedBy(12.dp),
        ) {
            BasicTextField(
                name,
                { name = it.replace('\n', ' '); vm.drawerOrder.use(vm.drawerOrder.spots.renamed(spot.id, name.trim().ifEmpty { FOLDER })) },
                Modifier.fillMaxWidth().heightIn(min = 44.dp).semantics { contentDescription = "اسم المجلد" },
                textStyle = style,
                cursorBrush = SolidColor(ink.color),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions { focus.clearFocus() },
            ) { inner ->
                Box(contentAlignment = Alignment.Center) {
                    if (name.isEmpty()) Text(FOLDER, style = style, color = ink.quiet)
                    inner()
                }
            }
            ink.Provide {
                LazyVerticalGrid(GridCells.Fixed(4), Modifier.heightIn(max = 440.dp)) {
                    items(spot.keys.mapNotNull(vm::entry), key = { it.key }) { app ->
                        DrawerApp(vm, app, minOf(icon, 64.dp), glass, Modifier.animateItem()) { onMenu(app, it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuScope.DrawerItems(vm: LauncherViewModel, entry: AppEntry, inFolder: Boolean) {
    val view = LocalView.current
    ShortcutItems(vm, entry)
    if (inFolder) Item("أخرِجه من المجلد") { vm.drawerOrder.use(vm.drawerOrder.spots.released(entry.key)) }
    val home = remember(vm.pages, vm.dock) {
        entry in vm.dock || vm.pages.any { page -> page.any { (tile) -> tile is AppTile && tile.key == entry.key || tile is FolderTile && entry.key in tile.keys } }
    }
    if (!home) Item("أضِف إلى الرئيسية") { view.toast(if (vm.place(AppTile(entry.key))) "أُضيف إلى الرئيسية" else "تعذّرت إضافته") }
    Item("أخفِ التطبيق") {
        vm.options.hidden += entry.key
        view.toast("تجده في إعدادات الرئيسية، ضمن التطبيقات المخفية")
    }
    Item("معلومات التطبيق") { view.tryOpen(entry) { vm.launcherApps.startAppDetailsActivity(entry.component, entry.user, null, null) } }
    if (entry.removable) Item("إلغاء التثبيت", alert = true) { view.uninstall(entry) }
}
