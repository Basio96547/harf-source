package app.harf.launcher

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.tappableElementIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAbsoluteAlignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** التكبير يخفي الحواف التي يكشفها الميلان، وهو واحد في كل الشاشات حتى لا تقفز الصورة بينها. */
const val BACKDROP_SCALE = 1.08f
/** كم تنزاح مع أقصى ميلان. */
val BACKDROP_SHIFT = 14.dp

@Composable
fun BackdropImage(backdrop: Backdrop, modifier: Modifier, tilt: () -> Offset, zoom: () -> Float) = Image(
    backdrop.image,
    contentDescription = null,
    modifier.fillMaxSize().graphicsLayer {
        scaleX = BACKDROP_SCALE + zoom()
        scaleY = scaleX
        translationX = tilt().x * -BACKDROP_SHIFT.toPx()
        translationY = tilt().y * -BACKDROP_SHIFT.toPx()
    },
    contentScale = ContentScale.Crop,
)

/** اللوحة والدرج تتبعان الإصبع، وما سواهما ينتظر نهاية السحبة. */
private const val FLICK = 60
private const val UNDO_MS = 5_000L

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(vm: LauncherViewModel, backdrop: Backdrop, isDefaultHome: Boolean, onRequestDefault: () -> Unit) {
    // الضوء ثابت هنا: ميلان الجوال في اليد كان يعيد رسم الشاشة كلها بلا توقف، فتسخن وتتقطع.
    val tilt = { Offset.Zero }
    val entrance = rememberEntrance(vm.entrance, ready = vm.apps != null)
    val panel = rememberPanelState()
    val drawer = rememberPanelState()
    val away = rememberAway(vm) { panel.open > 0f || drawer.open > 0f }
    // الخلفية الجديدة تظهر فوق التي قبلها، ثم تُترك القديمة.
    var before by remember { mutableStateOf(backdrop) }
    val fresh = remember(backdrop) { Animatable(if (before === backdrop) 1f else 0f) }
    LaunchedEffect(fresh) { fresh.animateTo(1f, spring(stiffness = 260f)); before = backdrop }
    val zoom = { entrance.left * ENTRANCE_ZOOM + away.clock.value * AWAY_ZOOM }
    val glass = rememberGlassSource(backdrop, tilt, { if (before === backdrop) zoom() else null }) { entrance.left + away.clock.value + panel.open + drawer.open + fresh.value }
    val bar = WindowInsets.statusBarsIgnoringVisibility.getTop(LocalDensity.current)
    val over by remember { derivedStateOf { glass.inkAt(glass.bounds.copy(bottom = bar.coerceAtLeast(1).toFloat())) } }
    val ink by animateColorAsState(over, label = "bar")
    val minute by rememberMinute()
    var cleaning by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var setup by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf(false) }
    val offersSetup = vm.missing.isNotEmpty() && !vm.setupHidden
    val shizukuStopped = rememberStopNotice(vm)
    val hasPrompt = offersSetup || !isDefaultHome || shizukuStopped
    /** الصفحة التي تُضاف إليها الأداة المختارة. */
    var widgetsFor by remember { mutableStateOf<Int?>(null) }
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> if (uri != null) vm.setBackdrop(uri) { view.toast("تعذّر فتح هذه الصورة") } }
    fun pick() = try {
        picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
    } catch (_: ActivityNotFoundException) {
        view.toast("لا يوجد معرض صور على الجهاز")
    }
    val pager = rememberPagerState(if (vm.options.sidePage) 1 else 0) { (if (vm.options.sidePage) 1 else 0) + (vm.board?.pages?.size ?: 1) }
    val desk = remember(pager) { Desk(vm, pager, glass, entrance, away, scope, view) }
    val showPanel by remember { derivedStateOf { panel.open > 0f } }
    val showDrawer by remember { derivedStateOf { drawer.open > 0f } }
    val showEdit by remember { derivedStateOf { desk.editing || desk.edit.value > 0f } }
    // الإشعار الواصل يطفو فوق الأيقونات، فينكسر خلفه كل ما في الشاشة لا الخلفية وحدها.
    val scene = rememberGlassSource(backdrop, tilt) { listOf(entrance.left, away.clock.value, panel.open, drawer.open, pager.currentPageOffsetFraction, fresh.value, desk.edit.value, desk.folder?.open?.value) }
    LaunchedEffect(vm.entrance, vm.homePresses) {
        desk.rest()
        settings = false
        setup = false
        report = false
        widgetsFor = null
        launch { drawer.settle(false) }
        panel.settle(false)
    }
    LaunchedEffect(pager) {
        snapshotFlow { if (away.clock.isRunning) Move.Open else if (showPanel) Move.Panel else if (showDrawer) Move.Drawer else if (pager.isScrollInProgress) Move.Pages else null }
            .collect { Frames.home = it }
    }
    LifecycleStartEffect(panel) { onStopOrDispose { panel.shut(); drawer.shut() } }
    LaunchedEffect(desk.editing) { desk.edit.animateTo(if (desk.editing) 1f else 0f, spring(dampingRatio = .86f, stiffness = 300f)) }

    fun act(gesture: Gesture) = when (gesture) {
        Gesture.None -> Unit
        Gesture.Drawer -> drawer.settle(true)
        Gesture.Panel -> panel.settle(true)
        Gesture.Edit -> desk.editing = true
        // تنطفئ ويقفلها النظام، ثم يوقظها حرف خافتة كما بعد زر التشغيل.
        Gesture.Dim -> when {
            Takeover.lockPhone() -> Unit
            Shell.ready -> { scope.launch { (view.context.applicationContext as Harf).powerButton.sleep() }; Unit }
            else -> view.toast("فعّل «$takeoverName» أولًا")
        }
    }

    // السحبة لما هو مفتوح حين نزلت الإصبع ولو أُغلق في منتصفها، فلا يفتح إغلاق اللوحة الدرج.
    // وإن لم يكن شيء مفتوحًا فمن أول حركة: لأسفل للوحة دائمًا، ولأعلى لما اخترته.
    val swipe = remember { object { var up: Boolean? = null; var way = 0f } }
    fun touched() {
        swipe.up = if (panel.open > .05f) false else if (drawer.open > .05f) true else null
        swipe.way = 0f
    }
    fun swiped(dy: Float) {
        val up = swipe.up ?: (dy < 0).also { swipe.up = it }
        if (up && (desk.folder != null || desk.editing)) return
        swipe.way += dy
        if (!up) panel.drag(dy)
        else if (drawer.open > 0f) drawer.drag(-dy)
        else if (vm.options.swipeUp == Gesture.Drawer) drawer.drag(-dy)
    }
    fun released(speed: Float) {
        val up = swipe.up ?: return
        when {
            !up -> panel.release(speed)
            !drawer.closed -> drawer.release(-speed)
            swipe.way < -FLICK * view.resources.displayMetrics.density && speed <= 0 -> act(vm.options.swipeUp)
        }
    }

    // أعلى تردد ما دام شيء يتحرك، ثم يعود القرار للنظام حين تسكن الشاشة.
    Box(
        Modifier.fillMaxSize().preferredFrameRate(FrameRateCategory.High)
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial); touched() } }
            .draggable(rememberDraggableState { swiped(it) }, Orientation.Vertical, onDragStopped = { released(it) }),
    ) {
        Box(Modifier.fillMaxSize().glassSource(scene)) {
            Box(Modifier.fillMaxSize().glassSource(glass)) {
                if (before !== backdrop) BackdropImage(before, Modifier, tilt, zoom)
                BackdropImage(backdrop, Modifier.graphicsLayer { alpha = fresh.value }, tilt, zoom)
            }
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        // بعد أن تختفي لا تُحسب أماكن الأيقونات مع بقية السحبة.
                        val covered = maxOf(panel.open, drawer.open).coerceIn(0f, 1 / 2.6f)
                        alpha = (1 - covered * 2.6f).coerceIn(0f, 1f)
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        scaleX = 1 - .08f * covered
                        scaleY = scaleX
                    }
                    .windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    // مكان الأزرار الثلاثة وحدها، أما مع الإيماءات فينزل الشريط السفلي إلى الحافة كجانبيه.
                    .windowInsetsPadding(WindowInsets.tappableElementIgnoringVisibility.only(WindowInsetsSides.Bottom))
                    .padding(top = 8.dp, bottom = DOCK_BOTTOM)
                    .nestedScroll(panel.pull),
            ) {
                val options = vm.options
                val density = LocalDensity.current
                val layout = remember(maxWidth, maxHeight, density, hasPrompt, options.columns, options.rows, options.iconScale, options.showNames) {
                    Layout(maxWidth, maxHeight, hasPrompt, options, density).also { desk.layout = it; vm.homeIcon = it.icon; vm.fit(it.columns, it.rows); vm.widgets.cells = Cells(it.columns, it.rows, it.cellWidth.value, it.cellHeight.value) }
                }
                val filled by remember { derivedStateOf { vm.apps != null && vm.board != null } }
                if (filled) {
                    Pages(desk, layout, isDefaultHome, {
                        if (shizukuStopped) GlassButton(glass, "توقف Shizuku وعادت ${if (samsung) "واجهة سامسونج" else "واجهة الجوال"}") { Shell.arm(view.context, false); vm.detours++; view.context.openShizuku() }
                        else if (offersSetup) GlassButton(glass, "شغّل $takeoverName") { setup = true }
                        else if (hasPrompt) GlassButton(glass, "اجعله شاشتك الرئيسية", onClick = onRequestDefault)
                    }, ::act) { at ->
                        desk.menu = Menu(at) { HomeItems(vm, { desk.editing = true }, { settings = true }, { setup = true }) { cleaning = true } }
                    }
                    if (showEdit) EditMode(desk, layout, ::pick, { widgetsFor = it }) { settings = true }
                }
            }
        }
        val still = !showPanel && !showDrawer && !showEdit && !settings && !setup && !report
        // ارتداد الرجوع ينزل تحت الصفر وهو يتحرك، فلا يكفي أن يُسأل عن موضعه.
        val built = rememberPanelCopy(still, shown = { showPanel }) { pager.isScrollInProgress || entrance.left > 0f || away.clock.isRunning || away.clock.value > 0f }
        if (showPanel || built.ready) key(built.copy) { UntilStopped { Panel(vm, glass, panel, shown = showPanel) } }
        if (showDrawer) Drawer(vm, glass, drawer)
        val island = remember { Animatable(0f) }
        StatusLine(vm, Notes.cards, minute, { ink }, Modifier.behind(island), enters = vm.entrance)
        Island(vm, open = island)
        if (cleaning) Cleanup(vm, scene) { cleaning = false }
        if (settings) HomeSettings(vm, scene, onReport = { settings = false; report = true }) { settings = false }
        if (report) ReportSheet(vm, scene) { report = false }
        if (setup) Setup(vm, scene, onRequestDefault) { setup = false }
        widgetsFor?.let { page ->
            WidgetPicker(vm, scene, onPick = { tile ->
                vm.place(tile, page)
                desk.editing = false
                scope.launch { vm.board?.pageOf(tile.mark)?.let { pager.animateScrollToPage(desk.first + it) } }
            }) { widgetsFor = null }
        }
        SidePicker(vm, scene)
        Undo(vm, scene, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.tappableElementIgnoringVisibility.only(WindowInsetsSides.Bottom)).padding(bottom = dockIcon(screenWidth()) + DOCK_ROOM + DOCK_BOTTOM + 4.dp))
        GlassMenu(scene, desk.menu) { desk.menu = null }
        // في اللوحة مقبض الصوت نفسه يتحرك.
        if (!showPanel) VolumePanel(scene, Modifier.align(BiasAbsoluteAlignment(1f, -.4f)))
        OpeningCard(away)
        // مع [Takeover] يُعرض الإشعار في نافذة أعلى من الشاشة، لأن نافذة النظام تغطي ما يُرسم هنا.
        Banner(vm, scene, quiet = showPanel || Takeover.on, Modifier.windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility).padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

/** يظهر بعد إزالة شيء من الرئيسية، وتعيده ضغطة قبل أن يختفي. */
@Composable
private fun Undo(vm: LauncherViewModel, glass: GlassSource, modifier: Modifier) {
    val now = vm.removed
    var last by remember { mutableStateOf(now) }
    if (now != null) last = now
    val shown = remember { Animatable(0f) }
    LaunchedEffect(now) {
        shown.animateTo(if (now != null) 1f else 0f, spring(dampingRatio = .8f, stiffness = 420f))
        if (now == null) last = null else { delay(UNDO_MS); vm.letGo() }
    }
    val removed = last ?: return
    val ink = rememberGlassInk(glass)
    Row(
        modifier
            .graphicsLayer {
                translationY = (1 - shown.value) * 28.dp.toPx()
                alpha = shown.value.coerceIn(0f, 1f)
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .semantics { liveRegion = LiveRegionMode.Polite }
            .glass(glass, 30.dp, ink, READ)
            .padding(start = 20.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        Arrangement.spacedBy(14.dp),
        Alignment.CenterVertically,
    ) {
        Text(removed.said, Modifier.widthIn(max = 220.dp), color = ink.color, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        ink.Provide { GlassButton(glass, "تراجع") { vm.undo() } }
    }
}

/**
 * تُبنى اللوحة بعد أن تسكن الرئيسية لحظة، قبل أن تُسحب. والخروج إلى تطبيق لا يهدمها: هدمها وبناؤها يقطعان
 * حركتي الفتح والرجوع، فتبقى النسخة نفسها وتُجدَّد حين تسكن بعد الرجوع، فلا تبقى بما فات.
 */
@Composable
private fun rememberPanelCopy(still: Boolean, shown: () -> Boolean, moving: () -> Boolean): PanelCopy {
    val panel = remember { PanelCopy() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LifecycleResumeEffect(panel) { onPauseOrDispose { panel.left(shown()) } }
    LaunchedEffect(still) {
        if (!still) panel.busy(shown())
        else lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(REST_MS)
            snapshotFlow(moving).first { !it }
            panel.rested()
        }
    }
    return panel
}

private const val REST_MS = 250L

@Composable
private fun Pages(desk: Desk, layout: Layout, isDefaultHome: Boolean, prompt: @Composable () -> Unit, act: (Gesture) -> Unit, onHomeMenu: (from: Rect) -> Unit) {
    val vm = desk.vm
    val pager = desk.pager
    val entrance = desk.entrance
    val first = desk.first
    LaunchedEffect(vm.entrance) { pager.scrollToPage(desk.first) }
    LaunchedEffect(vm.homePresses) { pager.animateScrollToPage(desk.first) }
    BackToFirst(desk, isDefaultHome)
    LaunchedEffect(desk.carried) { desk.carried?.let { desk.follow(it) } }

    Box(
        Modifier
            .fillMaxSize()
            // عند الوضع وحده، لا مع كل إطار من سحب اللوحة.
            .onPlaced { desk.origin = it.positionInRoot() }
            .pointerInput(desk) { with(desk) { hold(onHomeMenu) } }
            .pointerInput(desk) { detectTapGestures(onDoubleTap = { if (desk.folder == null) act(vm.options.doubleTap) }) }
            .shrinksIntoCard(desk),
    ) {
        // الصفحات البعيدة تُجهَّز واحدة واحدة بعد أن تسكن الشاشة، فلا يُركَّب شيء أثناء التقليب.
        var ready by remember { mutableIntStateOf(1) }
        LaunchedEffect(pager.pageCount) {
            while (ready < pager.pageCount) {
                delay(if (ready == 1) 1_200 else 150)
                ready++
            }
        }
        // يبتعد كله قليلًا حين يُفتح مجلد فوقه، ويرجع معه.
        Box(Modifier.fillMaxSize().graphicsLayer {
            val open = desk.folder?.open?.value ?: 0f
            scaleX = 1 - .07f * open
            scaleY = scaleX
            alpha = (1 - open).coerceIn(0f, 1f)
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }) {
            FoldPlate(desk, layout)
            HorizontalPager(
                pager, Modifier.fillMaxSize(), beyondViewportPageCount = ready,
                key = { i -> if (i < desk.first) "side" else vm.board?.pages?.getOrNull(i - desk.first)?.id ?: "none $i" },
            ) { i ->
                if (i >= first) vm.board?.pages?.getOrNull(i - first)?.let { Sheet(desk, layout, it) }
                else if (ready > 1) SidePage(vm, desk.glass, Modifier.fillMaxSize())
            }
            // فوق الصفحات لا تحتها، وإلا أخذت هي لمسته.
            if (layout.top > 0.dp) Box(Modifier.fillMaxWidth().height(PROMPT), contentAlignment = Alignment.Center) { prompt() }
            // الشريط ونقاطه لصفحات الأيقونات، فتخرج معها حين تأتي الصفحة الجانبية.
            Column(Modifier.align(Alignment.BottomCenter).graphicsLayer { translationX = -size.width * (desk.first - pager.currentPage - pager.currentPageOffsetFraction).coerceIn(0f, 1f) }) {
                with(entrance) {
                    PageDots(
                        desk,
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .height(DOTS)
                            .enter(0f, 1f)
                            .semantics { onLongClick("خيارات الشاشة") { onHomeMenu(Rect(desk.origin, 0f)); true } },
                    )
                    Box(Modifier.enter(0f, 1f).padding(horizontal = SIDE).fillMaxWidth().height(layout.dock).glass(desk.glass, DOCK_CORNER)) {
                        LazyRow(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center, userScrollEnabled = false) {
                            items(vm.dock, key = { it.key }) { entry ->
                                AppItem(
                                    vm, entry, layout.icon, { desk.dockMenu(entry) },
                                    Modifier
                                        .animateItem(fadeInSpec = spring(stiffness = 400f), placementSpec = spring(.8f, 400f), fadeOutSpec = spring(stiffness = 400f))
                                        .graphicsLayer {
                                            with(desk.away) { leave(entry) }
                                            if (desk.carries(entry.key)) alpha = 0f
                                        }
                                        .width(layout.dockCell)
                                        .height(layout.dock),
                                )
                            }
                        }
                    }
                }
            }
        }
        desk.framed?.let { WidgetEdge(desk, layout, it) }
        desk.folder?.let { FolderView(desk, layout, it) }
        desk.carried?.let { InHand(desk, layout, it) }
    }
}

/** صفحة واحدة. لا يعاد تركيبها إلا إن تغيّر ما فيها هي. */
@Composable
private fun Sheet(desk: Desk, layout: Layout, page: Page) {
    // ما غادر الصفحة يذوب في مكانه بدل أن يختفي فجأة.
    val leaving = remember { mutableStateListOf<Placed>() }
    val last = remember { arrayOf(page.tiles) }
    val first = remember { booleanArrayOf(true) }
    if (last[0] !== page.tiles) {
        val here = page.tiles.map { it.tile.mark }.toSet()
        leaving.removeAll { it.tile.mark in here }
        leaving += last[0].filter { old -> old.tile.mark !in here && desk.carried?.tile?.mark != old.tile.mark && leaving.none { it.tile.mark == old.tile.mark } }
        last[0] = page.tiles
    }
    Box(Modifier.fillMaxSize(), contentAlignment = AbsoluteAlignment.TopLeft) {
        for (placed in page.tiles) key(placed.tile.mark) { Seat(desk, layout, page.id, placed, arrives = !first[0]) }
        for (placed in leaving) key("gone " + placed.tile.mark) { Seat(desk, layout, page.id, placed, arrives = false) { leaving -= placed } }
    }
    SideEffect { first[0] = false }
}

/** بلاطة في خانتها. طبقة واحدة تجمع حركاتها كلها، فتتحرك بلا أن يُعاد قياس شيء. */
@Composable
private fun Seat(desk: Desk, layout: Layout, pageId: Int, placed: Placed, arrives: Boolean, onGone: (() -> Unit)? = null) {
    val vm = desk.vm
    val mark = placed.tile.mark
    val area = remember(layout, placed) { layout.area(placed) }
    val at = remember { Animatable(area.topLeft, Offset.VectorConverter) }
    LaunchedEffect(area) { if (desk.carries(mark)) at.snapTo(area.topLeft) else at.animateTo(area.topLeft, spring(.8f, 400f)) }
    val shown = remember { Animatable(if (arrives) 0f else 1f) }
    LaunchedEffect(Unit) {
        shown.animateTo(if (onGone == null) 1f else 0f, spring(stiffness = 400f))
        onGone?.invoke()
    }
    // تطبيق حُذف للتو يذوب بأيقونته.
    val entry = (placed.tile as? AppTile)?.let { tile ->
        val kept = remember { arrayOfNulls<AppEntry>(1) }
        (vm.entry(tile.key) ?: kept[0]).also { kept[0] = it }
    }
    val under by remember(layout, placed) {
        derivedStateOf {
            val plate = layout.plate(placed).translate(desk.origin)
            desk.glass.inkAt(Rect(plate.left, plate.bottom, plate.right, plate.bottom + (area.bottom - area.top) * .2f))
        }
    }
    val nameInk = animateColorAsState(under, label = "name")
    val side = (layout.columns - placed.tile.across) / 2f - placed.column
    val height = placed.row - (layout.rows - placed.tile.down) / 2f
    val size = with(LocalDensity.current) { area.width.toDp() to area.height.toDp() }
    Box(
        Modifier
            .graphicsLayer {
                // صفحة لا تُرى لا تتحرك أيقوناتها، وإلا حُسبت كل الصفحات مع كل إطار.
                if (vm.board?.pages?.getOrNull(desk.page)?.id == pageId) {
                    with(desk.entrance) { enter(side * .5f, height * .35f) }
                    with(desk.away) { leave(entry) }
                }
                translationX += at.value.x
                translationY += at.value.y
                alpha *= shown.value
                if (desk.carries(mark)) alpha = 0f
            }
            .size(size.first, size.second),
    ) {
        when (val tile = placed.tile) {
            is AppTile -> if (entry != null) AppItem(vm, entry, layout.icon, { desk.menuFor(mark) }, Modifier.fillMaxSize(), nameInk = if (layout.names) ({ nameInk.value }) else null)
            is FolderTile -> FolderItem(desk, layout, placed, tile, { nameInk.value }, Modifier.fillMaxSize())
            is WidgetTile -> {
                val picture = rememberGraphicsLayer()
                DisposableEffect(mark, picture) {
                    desk.pictures[mark] = picture
                    onDispose { desk.pictures.remove(mark, picture) }
                }
                WidgetView(vm, tile, Modifier.fillMaxSize().padding(WIDGET_EDGE).drawWithContent {
                    picture.record { this@drawWithContent.drawContent() }
                    drawLayer(picture)
                })
            }
        }
    }
}

/** سطح يظهر تحت الأيقونة أو المجلد الذي سيستقبل ما في يدك. */
@Composable
private fun FoldPlate(desk: Desk, layout: Layout) {
    val into = desk.carried?.into ?: return
    val grown = remember(into) { Animatable(.6f) }
    LaunchedEffect(grown) { grown.animateTo(1f, spring(dampingRatio = .6f, stiffness = 420f)) }
    val plate = layout.plate(into).inflate(layout.iconPx * .13f)
    val (width, height) = with(LocalDensity.current) { plate.width.toDp() to plate.height.toDp() }
    Box(Modifier.fillMaxSize(), contentAlignment = AbsoluteAlignment.TopLeft) {
        Box(
            Modifier.absoluteOffset { IntOffset(plate.left.roundToInt(), plate.top.roundToInt()) }
                .graphicsLayer {
                    scaleX = grown.value
                    scaleY = grown.value
                }
                .size(width, height)
                .glass(desk.glass, layout.folderCorner(into.tile.down > 1) * 1.26f),
        )
    }
}

/** الإطار حول الأداة، وزر إزالتها تحته أو فوقه. */
@Composable
private fun WidgetEdge(desk: Desk, layout: Layout, mark: String) {
    val vm = desk.vm
    BackHandler { desk.framed = null }
    val placed = vm.board?.find(mark) ?: return
    // كل مقاس يُجرَّب على الترتيب الأول، فيعود الجيران إن صغرت بعد أن كبرت.
    val before = remember(mark) { vm.board }
    val page = desk.page
    val area = layout.area(placed)
    val (width, height) = with(LocalDensity.current) { area.width.toDp() to area.height.toDp() }
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { desk.framed = null } }, contentAlignment = AbsoluteAlignment.TopLeft) {
        WidgetFrame(vm, placed, desk.glass, Modifier.absoluteOffset { IntOffset(area.left.roundToInt(), area.top.roundToInt()) }.size(width, height)) { to ->
            before?.move(to.tile, page, to.column, to.row)?.let(vm::keep)
        }
        Box(Modifier.layout { measurable, constraints ->
            val button = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
            layout(constraints.maxWidth, constraints.maxHeight) {
                val gap = 12.dp.roundToPx()
                val below = area.bottom.roundToInt() + gap
                val y = if (below + button.height < constraints.maxHeight) below else (area.top.roundToInt() - gap - button.height).coerceAtLeast(gap)
                button.place((area.center.x.roundToInt() - button.width / 2).coerceIn(gap, constraints.maxWidth - button.width - gap), y)
            }
        }) {
            GlassButton(desk.glass, "أزِل الأداة") {
                desk.framed = null
                vm.take(placed.tile)
            }
        }
    }
}

/** ما تحمله الإصبع، فوق كل شيء. يكبر حين يُرفع ويعود إلى حجمه وهو ينزل إلى مكانه، أو يصغر داخل مجلد. */
@Composable
private fun InHand(desk: Desk, layout: Layout, icon: Carried) {
    val lift = remember(icon) { Animatable(1f) }
    LaunchedEffect(icon, icon.held, icon.ends) {
        lift.animateTo(if (!icon.held) icon.ends else if (icon.entry != null) 1.14f else 1.05f, spring(dampingRatio = if (icon.ends < .5f) 1f else .65f, stiffness = 480f))
    }
    val (width, height) = with(LocalDensity.current) { icon.plate.width.toDp() to icon.plate.height.toDp() }
    Box(Modifier.fillMaxSize(), contentAlignment = AbsoluteAlignment.TopLeft) {
        Box(Modifier.graphicsLayer {
            translationX = icon.at.x - size.width / 2
            translationY = icon.at.y - size.height / 2
            scaleX = lift.value
            scaleY = scaleX
        }) {
            val picture = icon.picture
            when {
                icon.entry != null -> Image(icon.entry.icon, contentDescription = null, Modifier.size(width))
                icon.tile is FolderTile -> FolderFace(desk.vm, icon.tile, desk.glass, layout.folderCorner(icon.tile.big), Modifier.size(width, height))
                picture != null -> Image(picture, contentDescription = null)
            }
        }
    }
}

/** الرجوع من الشاشة الرئيسية الافتراضية لا يذهب إلى أي مكان. دالة مستقلة، فلا يعيد تغيّر الصفحة تركيب الشاشة كلها. */
@Composable
private fun BackToFirst(desk: Desk, isDefaultHome: Boolean) {
    val scope = rememberCoroutineScope()
    BackHandler(isDefaultHome || desk.page != 0) { scope.launch { desk.pager.animateScrollToPage(desk.first) } }
}

/** نقطة الصفحة الحالية تسيل نحو جارتها مع حركة الإصبع. */
@Composable
private fun PageDots(desk: Desk, modifier: Modifier) {
    val glass = desk.glass
    val pager = desk.pager
    val ink = rememberGlassInk(glass)
    // تُقرأ عند القياس والرسم وحدهما.
    val pages = animateFloatAsState((pager.pageCount - desk.first).toFloat(), spring(stiffness = 400f), label = "pages")
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .layout { measurable, constraints ->
                    val width = (14 * pages.value + 24).dp.roundToPx()
                    val pill = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                    layout(width, pill.height) { pill.place(0, 0) }
                }
                .height(22.dp)
                .glass(glass, 11.dp, ink)
                .semantics { contentDescription = "الصفحة ${desk.page + 1} من ${pager.pageCount - desk.first}" }
                .graphicsLayer() // حتى لا يُعاد رسم الزجاج مع كل حركة للنقاط.
                .drawBehind {
                    val now = desk.page + pager.currentPageOffsetFraction
                    val dot = 6.dp.toPx()
                    val gap = 7.dp.toPx()
                    // نقطة صفحة جديدة تنمو في آخر الصف مع اتساعه.
                    fun near(i: Int) = (1 - abs(now - i)).coerceIn(0f, 1f)
                    fun grown(i: Int) = (pages.value - i).coerceIn(0f, 1f)
                    fun wide(i: Int) = (dot + near(i) * dot * 1.4f) * grown(i)
                    val count = ceil(pages.value).toInt()
                    var x = (size.width + (0 until count).sumOf { (wide(it) + gap * grown(it)).toDouble() }.toFloat() - gap) / 2
                    for (i in 0 until count) {
                        drawRoundRect(ink.color.copy(alpha = (.45f + .55f * near(i)) * grown(i)), Offset(x - wide(i), (size.height - dot) / 2), Size(wide(i), dot), CornerRadius(dot / 2))
                        x -= wide(i) + gap * grown(i)
                    }
                },
        )
    }
}

@Composable
private fun MenuScope.HomeItems(vm: LauncherViewModel, onEdit: () -> Unit, onSettings: () -> Unit, onSetup: () -> Unit, onCleanup: () -> Unit) {
    Item("تحرير الشاشة", action = onEdit)
    Item("إعدادات الرئيسية", action = onSettings)
    Item("تطبيقات لا تستخدمها", action = onCleanup)
    if (vm.missing.isNotEmpty()) Item("شغّل $takeoverName", action = onSetup)
}
