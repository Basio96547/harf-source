package app.harf.launcher

import android.view.HapticFeedbackConstants
import android.view.View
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
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.tappableElementIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val FIELD = 56.dp
/** ما يبقى من تطبيقات الحروف الأخرى حين تختار حرفًا. */
private const val UNLIT = .2f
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

/** القائمة تتمرر أولًا، وما زاد عند أولها ينزل بالدرج. */
private fun PanelState.fromBelow() = ListEdge({ open < 1f }, { it > 0 }, ::pullUp) { release(-it) }

/** تطبيق أو مجلد محمول بالإصبع، و[at] مركزه في الشاشة. */
private class Carry(val spot: DrawerSpot, start: Offset) {
    var at by mutableStateOf(start)
    var held by mutableStateOf(true)
    /** الخانة التي يدخلها إن أُفلت الآن. */
    var into by mutableStateOf<DrawerCell?>(null)
}

/** حرف اخترته من [Letters]: تطبيقاته تبقى وغيرها يخفت، حتى تمرر القائمة أو تضغط فراغًا. */
private class Spelling {
    var letter by mutableStateOf<Char?>(null)
    /** «ترتيبي» يُعرض أبجديًا ما دام هذا، ثم يعود إلى [place]. */
    var open by mutableStateOf(false)
    var place = 0 to 0
}

/** درج كل التطبيقات، يصعد من أسفل الشاشة مع الإصبع. وحروفه في أسفله تقود إلى أي تطبيق بلا كتابة. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Drawer(vm: LauncherViewModel, glass: GlassSource, panel: PanelState, stops: Stops) {
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    val grid = rememberLazyGridState()
    var menu by remember { mutableStateOf<Menu?>(null) }
    var folder by remember { mutableStateOf<DrawerOpened?>(null) }
    val spelling = remember { Spelling() }
    val connection = remember(panel) { panel.fromBelow() }
    val columns = vm.options.columns
    val icon = drawerIcon(with(density) { LocalWindowInfo.current.containerSize.width.toDp() }, vm)
    val next = rememberNext(vm, columns)
    val apps = vm.shownApps
    val sections = remember(apps) { apps.groupBy { it.section }.toList() }
    // الحروف والقائمة والمجلد تكسر الأيقونات التي تحتها، لا الخلفية وحدها.
    val under = rememberGlassSource(glass.backdrop(), glass.tilt) { listOf(panel.open, grid.layoutInfo, folder?.open?.value, spelling.letter) }
    /** ارتفاع سطح الحروف وما تحته. */
    var bar by remember { mutableIntStateOf(0) }
    val room = with(density) { bar.toDp() } + 12.dp

    fun openMenu(entry: AppEntry, from: Rect, inFolder: Boolean = false) {
        menu = Menu(from) { DrawerItems(vm, entry, inFolder) }
    }
    fun unspell() {
        spelling.letter = null
        if (!spelling.open) return
        spelling.open = false
        if (vm.options.drawerSort == DrawerSort.Custom) grid.requestScrollToItem(spelling.place.first, spelling.place.second)
    }
    fun spell(letter: Char) {
        if (!spelling.open) spelling.place = grid.firstVisibleItemIndex to grid.firstVisibleItemScrollOffset
        spelling.open = true
        spelling.letter = letter
        val at = sections.indexOfFirst { it.first == letter }
        if (at < 0) return
        // المقترحة ثم الترتيب، وقبل كل حرف عنوانه.
        val start = (if (next.isEmpty()) 0 else 1) + 1 + sections.take(at).sumOf { it.second.size + 1 }
        // في ثلث الشاشة الأوسط، أقرب إلى الإبهام، إلا حرفًا تطبيقاته أكثر من أن تتسع تحته.
        val lines = (sections[at].second.size + columns - 1) / columns
        val tall = with(density) { (cellHeight(icon, vm.options.showNames) * lines + room + 48.dp).toPx() }
        val high = grid.layoutInfo.viewportSize.height
        grid.requestScrollToItem(start, -(high - tall).coerceIn(0f, high * .3f).toInt())
    }
    // التمرير يعيد الأبجدي كما كان، فيغلق الرجوع بعده الدرج. و«ترتيبي» يبقى أبجديًا حتى الرجوع، لأن تبديله تحت الإصبع يضيع مكانها.
    LaunchedEffect(grid) {
        grid.interactionSource.interactions.collect {
            if (it !is DragInteraction.Start) return@collect
            spelling.letter = null
            if (vm.options.drawerSort != DrawerSort.Custom) spelling.open = false
        }
    }
    // أنزله الإصبع كله فاختفى قبل أن يرفعه: المرة القادمة يُفتح كأنه جديد.
    DisposableEffect(panel) { onDispose { if (panel.open == 0f) panel.shut() } }
    BackLean(
        lean = { if (!spelling.open) panel.lean(it) },
        stay = { if (!spelling.open) panel.settle(true) },
        back = { if (spelling.open) unspell() else panel.settle(false) },
    )
    // تنزل لوحة المفاتيح، إن كان اسم مجلد يُكتب، مع أول نزول الدرج.
    LaunchedEffect(panel) { snapshotFlow { panel.open < .9f }.collect { if (it) focus.clearFocus() } }

    fun Modifier.rise() = graphicsLayer {
        translationY = (1 - panel.open) * PANEL_TRAVEL.toPx()
        alpha = ((panel.open - .12f) / .5f).coerceIn(0f, 1f)
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { focus.clearFocus(); unspell() } }
            // ما لا يتمرر ينزل بالدرج أيضًا.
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
            AllApps(vm, glass, grid, icon, room, next, sections, spelling, ::unspell, { entry, from -> openMenu(entry, from) }, onLift = { menu = null }) { id, from -> focus.clearFocus(); folder = DrawerOpened(id, from) }
        }
        if (sections.size > 1) {
            val ink = rememberGlassInk(under)
            val buttons = WindowInsets.tappableElementIgnoringVisibility.getBottom(density)
            DisposableEffect(stops) { onDispose { stops.letters = null } }
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .onSizeChanged { bar = it.height }
                    // قبل أن يصعد: مكان سطره حين يستقر.
                    .onGloballyPositioned {
                        val (left, top) = it.positionInRoot()
                        val side = with(density) { (SIDE + LETTERS_SIDE).toPx() }
                        val bottom = top + it.size.height - buttons - with(density) { (DOCK_BOTTOM + LETTERS_ABOVE).toPx() }
                        stops.letters = Stop(density.underline(left + side, left + it.size.width - side, bottom), Lit(.5f, .5f)) { ink.color }
                    }
                    .windowInsetsPadding(WindowInsets.tappableElementIgnoringVisibility.only(WindowInsetsSides.Bottom))
                    .rise()
                    .padding(start = SIDE, end = SIDE, bottom = DOCK_BOTTOM)
                    .fillMaxWidth()
                    .heightIn(min = FIELD)
                    .glass(under, FIELD / 2, ink, READ, calm = .3f)
                    .padding(horizontal = LETTERS_SIDE, vertical = LETTERS_ABOVE),
                Alignment.Center,
            ) {
                var at by remember { mutableFloatStateOf(0f) }
                Column {
                    Letters(remember(sections) { sections.map { it.first } }, ink, picked = spelling::letter, bubble = under, onAt = { at = it }, onPick = ::spell)
                    LettersLine(ink, panel, spelling.letter != null) { at }
                }
            }
        }
        folder?.let { OpenedFolder(vm, under, it, icon, { entry, from -> openMenu(entry, from, inFolder = true) }) { folder = null } }
        GlassMenu(under, menu) { menu = null }
    }
}

/** ما يأخذه السطر تحت الحروف، وما بين الحروف وحافة سطحها. */
private val UNDERLINE = 10.dp
private val LETTERS_SIDE = 14.dp
private val LETTERS_ABOVE = 4.dp

private fun Density.underline(left: Float, right: Float, bottom: Float) =
    4.dp.toPx().let { thick -> (bottom - (UNDERLINE.toPx() + thick) / 2).let { Line(Offset(right, it), Offset(left, it), thick) } }

/** سطر تحت الحروف: هو الرف نفسه وقد صعد قليلًا. ومع حرف مختار يخفت كالحروف إلا ما تحته، ووسطه [at]. */
@Composable
private fun LettersLine(ink: GlassInk, panel: PanelState, picked: Boolean, at: () -> Float) {
    val lit = animateFloatAsState(if (picked) 1f else 0f, spring(stiffness = 420f), label = "lit")
    val slide = animateFloatAsState(at(), spring(dampingRatio = .8f, stiffness = 700f), label = "slide")
    Spacer(
        Modifier.fillMaxWidth().height(UNDERLINE).drawBehind {
            if (panel.open < 1f) return@drawBehind
            val half = 11.dp.toPx() * lit.value / size.width
            val middle = 1 - slide.value / size.width
            write(Pen(underline(0f, size.width, size.height), ink.color.copy(alpha = 1 - .6f * lit.value), ink.color, Lit(middle - half, middle + half)))
        },
    )
}

/** ما ليس من أي حرف. */
@Composable
private fun Modifier.unlit(spelling: Spelling) = lit(spelling, ' ')

/** تطبيقات الحرف المختار تبقى كما هي، وغيرها يخفت. */
@Composable
private fun Modifier.lit(spelling: Spelling, section: Char): Modifier {
    val on by remember(spelling, section) { derivedStateOf { spelling.letter.let { it == null || it == section } } }
    val light = animateFloatAsState(if (on) 1f else UNLIT, spring(stiffness = 700f), label = "lit")
    return graphicsLayer {
        alpha = light.value
        compositingStrategy = CompositingStrategy.ModulateAlpha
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
private fun AllApps(
    vm: LauncherViewModel,
    glass: GlassSource,
    grid: LazyGridState,
    icon: Dp,
    room: Dp,
    next: List<AppEntry>,
    sections: List<Pair<Char, List<AppEntry>>>,
    spelling: Spelling,
    onSpelled: () -> Unit,
    onMenu: (AppEntry, Rect) -> Unit,
    onLift: () -> Unit,
    onFolder: (String, Rect) -> Unit,
) {
    val columns = vm.options.columns
    val custom = vm.options.drawerSort == DrawerSort.Custom && !spelling.open
    val apps = vm.shownApps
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
            Modifier.fillMaxSize().fadesAtTop { grid.firstVisibleItemIndex to grid.firstVisibleItemScrollOffset }.then(if (custom) Modifier.arranging(vm, grid, icon, { carry }, { carry = it; if (it != null) onLift() }, onMenu) else Modifier),
            grid,
            contentPadding = PaddingValues(start = SIDE, end = SIDE, top = 8.dp, bottom = room),
        ) {
            if (next.isNotEmpty()) item("next", { GridItemSpan(maxLineSpan) }) { Suggested(vm, next, columns, icon, glass, Modifier.unlit(spelling), onMenu) }
            item("sort", { GridItemSpan(maxLineSpan) }) { Sort(vm, glass, if (custom) DrawerSort.Custom else DrawerSort.Name, wide.unlit(spelling)) { vm.options.drawerSort = it; onSpelled() } }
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
                    Text(letter.shown, wide.lit(spelling, letter).padding(start = 14.dp, top = 10.dp).inked(ink), color = ink.color, style = MaterialTheme.typography.labelLarge)
                }
                items(of, key = { it.key }) { entry -> DrawerApp(vm, entry, icon, glass, Modifier.animateItem().lit(spelling, letter)) { onMenu(entry, it) } }
            }
        }
        carry?.let { Carried(vm, it, byKey, icon, glass) }
    }
}

/** ترتيبه المحفوظ وفيه كل التطبيقات، حتى المخفي منها. */
private fun LauncherViewModel.savedOrder() = drawerOrder.spots.withNew(apps.orEmpty().map { it.key })

@Composable
private fun Suggested(vm: LauncherViewModel, next: List<AppEntry>, columns: Int, icon: Dp, glass: GlassSource, modifier: Modifier, onMenu: (AppEntry, Rect) -> Unit) = Row(
    modifier.padding(bottom = 8.dp).fillMaxWidth().semantics { contentDescription = "مقترحة" }.glass(glass, DOCK_CORNER).padding(top = 10.dp, bottom = 4.dp),
) {
    for (entry in next) DrawerApp(vm, entry, icon, glass, Modifier.weight(1f)) { onMenu(entry, it) }
    if (next.size < columns) Box(Modifier.weight((columns - next.size).toFloat()))
}

@Composable
private fun Sort(vm: LauncherViewModel, glass: GlassSource, now: DrawerSort, modifier: Modifier, onChoose: (DrawerSort) -> Unit) = Row(
    modifier.padding(horizontal = 8.dp).heightIn(min = 44.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    val ink = rememberGlassInk(glass)
    Row(Modifier.glass(glass, 20.dp, ink)) {
        for (sort in DrawerSort.entries) {
            val chosen = now == sort
            val fill = animateFloatAsState(if (chosen) 1f else 0f, spring(dampingRatio = .8f, stiffness = 420f), label = "sort")
            Text(
                sort.label,
                Modifier
                    .drawBehind { drawRoundRect(ink.color, cornerRadius = CornerRadius(size.height / 2), alpha = fill.value.coerceIn(0f, 1f)) }
                    .clip(CircleShape)
                    .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.RadioButton) { onChoose(sort) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                color = if (chosen) if (ink.dark) Color.White else NIGHT else ink.color,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
    if (now == DrawerSort.Custom && vm.drawerOrder.spots.isEmpty()) {
        val hint = rememberGlassInk(glass)
        Text("اسحب تطبيقًا لترتيبه، أو فوق آخر لمجلد", Modifier.inked(hint), color = hint.color, style = MaterialTheme.typography.labelMedium)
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
    val scope = rememberCoroutineScope()
    BackLean(!opened.closing, { scope.follow(opened.open, 1 - LEAN * it) }, { scope.launch { opened.open.animateTo(1f, spring(dampingRatio = .8f, stiffness = 330f)) } }) { opened.closing = true }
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
