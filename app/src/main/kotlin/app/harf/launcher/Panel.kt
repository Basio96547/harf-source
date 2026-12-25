package app.harf.launcher

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.scrollable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.tappableElementIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.scale
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** كم نزلت اللوحة: من 0 إلى 1، تتبع الإصبع ثم تكمل وحدها. */
class PanelState(private val scope: CoroutineScope, private val travel: Float) {
    var open by mutableFloatStateOf(0f)
        private set
    /** مطوية وساكنة، والإصبع ليس عليها. */
    var closed by mutableStateOf(true)
        private set
    private var wasOpen = false
    private var motion: Job? = null

    /** يعيد ما استُعمل من حركة الإصبع. */
    fun drag(dy: Float): Float {
        motion?.cancel()
        closed = false
        val before = open
        open = (before + dy / travel).coerceIn(0f, 1f)
        return (open - before) * travel
    }

    fun release(velocity: Float) = settle(
        if (abs(velocity) > travel) velocity > 0 else open > if (wasOpen) .8f else .2f,
        velocity / travel,
    )

    fun settle(toOpen: Boolean, velocity: Float = 0f) {
        wasOpen = toOpen
        closed = false
        motion?.cancel()
        motion = scope.launch {
            animate(open, if (toOpen) 1f else 0f, velocity, spring(dampingRatio = .86f, stiffness = 280f)) { value, _ -> open = value.coerceAtLeast(0f) }
            closed = !toOpen
        }
    }

    /** بلا حركة، حين تختفي الرئيسية خلف تطبيق أو تنطفئ الشاشة. */
    fun shut() {
        motion?.cancel()
        wasOpen = false
        open = 0f
        closed = true
    }

    /** تميل نحو الإغلاق مع إيماءة الرجوع. */
    fun lean(back: Float) {
        motion?.cancel()
        closed = false
        open = 1 - LEAN * back
    }

    /** لقائمة داخل اللوحة: ما زاد عند آخرها يرفع اللوحة. */
    val connection = ListEdge({ open < 1f }, { it < 0 }, ::drag, ::release)

    /** لقائمة في صفحات الرئيسية نفسها: ما زاد عند أولها يُنزل اللوحة. */
    val pull = ListEdge({ open > 0f }, { it > 0 }, ::drag, ::release)
}

/** ما يقطعه الإصبع حتى تكتمل اللوحة. */
val PANEL_TRAVEL = 380.dp

@Composable
fun rememberPanelState(): PanelState {
    val scope = rememberCoroutineScope()
    val travel = with(LocalDensity.current) { PANEL_TRAVEL.toPx() }
    return remember { PanelState(scope, travel) }
}

/**
 * تنزل من أعلى الشاشة فوق الرئيسية: الوقت والمفاتيح السريعة ثم الأوامر ثم ما يعمل الآن ثم الإشعارات وملخصها، كل عنصر بعد الذي قبله.
 * وقائمة الواي فاي أو البلوتوث تأخذ مكان ما تحت الوقت حتى تُغلق.
 * [replyTo] مفتاح إشعار تُفتح بطاقته وحقل الرد جاهز.
 * وبلا [shown] تُبنى وتُقاس ولا توضع على الشاشة، فلا يبقى لأول السحبة إلا رسمها.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Panel(vm: LauncherViewModel, glass: GlassSource, panel: PanelState, replyTo: String? = null, shown: Boolean = true) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var expanded by remember { mutableStateOf(replyTo) }
    /** تطبيقات فُتحت مجموعتها. */
    var unfolded by remember { mutableStateOf(Notes.all.filter { it.key == replyTo }.map(Note::owner).toSet()) }
    var editing by remember { mutableStateOf(false) }
    /** الواي فاي أو البلوتوث، تأخذ قائمته مكان ما تحت الرأس. */
    var near by remember { mutableStateOf<Toggle?>(null) }
    // مع إشعارات تنتظر يبدأ المشغّل سطرًا واحدًا، فيظهر أولها بلا تمرير. وضغطة تفتحه كاملًا.
    val crowded = remember(shown) { Notes.cards.isNotEmpty() }
    var song by remember(shown) { mutableStateOf(false) }
    val commander = rememberCommander(vm)
    val summary = rememberSummary(vm, shown)
    val list = rememberLazyListState()
    /** مفاتيح ما في القائمة بترتيبه، ليُعرف مكان بطاقة لم تُرسم بعد. */
    val order = remember { mutableListOf<Any>() }
    // ما تحت المفاتيح يُبنى بعدها، عنصر مع كل إطار، وهو لا يظهر قبل ثلث السحبة. فلا يحمل إطار واحد كل البطاقات.
    var room by remember { mutableIntStateOf(if (replyTo == null) ABOVE_FOLD else Int.MAX_VALUE) }
    LaunchedEffect(near) {
        if (near != null) return@LaunchedEffect
        while (room < ON_SCREEN) { withFrameNanos {}; room++ }
        room = Int.MAX_VALUE
    }
    fun turn(to: Toggle?) {
        // ما كان تحت المفاتيح يعود على دفعات كأول مرة.
        if (to == null) room = ABOVE_FOLD
        near = to
        list.requestScrollToItem(0)
    }
    if (!shown && near != null) SideEffect { turn(null) }
    fun back() { if (near != null) turn(null) else if (editing) editing = false else panel.settle(false) }
    // يُسجَّل حين تظهر لا حين تُبنى: آخر من يُسجَّل يُسأل أولًا، فلا يذهب الرجوع إلى مجلد مفتوح تحتها.
    if (shown) BackLean(lean = { if (near == null && !editing) panel.lean(it) }, stay = { if (near == null && !editing) panel.settle(true) }, back = ::back)
    // الشريط السفلي يكسر الإشعارات التي تمر تحته، لا الخلفية وحدها.
    val under = rememberGlassSource(glass.backdrop(), glass.tilt) { panel.open to list.layoutInfo }
    var strip by remember { mutableIntStateOf(0) }

    // البطاقة التي تُفتح قرب الأسفل ترتفع وهي تكبر، فتبقى أزرارها فوق الشريط السفلي. سحب الإصبع يوقف ذلك.
    // والشريط قد يظهر بعد البطاقة، فيُعاد الرفع حين يُعرف ارتفاعه.
    LaunchedEffect(expanded, strip > 0) {
        val key = expanded ?: return@LaunchedEffect
        withTimeoutOrNull(1000) {
            snapshotFlow {
                list.layoutInfo.run { visibleItemsInfo.find { it.key == key }?.let { minOf(it.offset + it.size - (viewportEndOffset - afterContentPadding), it.offset) } ?: 0 }
            }.collect { if (it > 0) list.scrollBy(it.toFloat()) }
        }
    }

    val drop = Modifier.drops(panel)
    // عدسة كل سطح تنمو وهو ينزل.
    val depth = remember(panel) { { ((panel.open - .1f) * 1.6f).coerceIn(0f, 1f) } }

    Box(
        (if (shown) Modifier else Modifier.unplaced())
            .fillMaxSize()
            .pointerInput(panel) { detectTapGestures { focus.clearFocus(); back() } }
            .nestedScroll(panel.connection),
    ) {
        CompositionLocalProvider(LocalGlassDepth provides depth) {
            LazyColumn(
                Modifier.fillMaxSize().fadesAtTop(WindowInsets.systemBarsIgnoringVisibility.getTop(LocalDensity.current)) { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }
                    .glassSource(under, behind = glass).imePadding().windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility),
                list,
                // آخر إشعار يتمرر حتى يظهر كله فوق الشريط السفلي.
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 18.dp, bottom = 24.dp + with(LocalDensity.current) { strip.toDp() }),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                order.clear()
                fun put(key: Any, content: @Composable LazyItemScope.(Modifier) -> Unit) {
                    if (order.size >= room) return
                    order += key
                    item(key) { content(drop) }
                }
                put("head") { PanelHead(glass, editing, drop) { editing = near != null || !editing; if (near != null) turn(null) } }
                near?.let { toggle ->
                    put("near") { NearCard(toggle, glass, it.animateItem(placementSpec = SETTLE)) { turn(null) } }
                    return@LazyColumn
                }
                put("toggles") { Toggles(vm, glass, editing, shown, onList = ::turn, close = { panel.settle(false) }, drop) }
                if (editing) put("how") {
                    val ink = rememberGlassInk(glass)
                    Text(
                        "اضغط المفتاح لتخفيه أو تظهره، واسحبه لتنقله",
                        Modifier.animateItem().fillMaxWidth().inked(ink), color = ink.color, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium,
                    )
                }
                if (editing) put("apps") { MoreButtons(vm, glass, Modifier.animateItem()) }
                put(LEVELS) { Levels(glass, shown, it.padding(vertical = 4.dp)) }

                put("command") { CommandBar(commander, glass, it) }
                // ما يتحرك بلا توقف لا يعمل وهي مخفية.
                if (shown) Live.media?.let { media -> put("media") { MediaCard(vm, media, song || !crowded, it.animateItem(placementSpec = SETTLE)) { song = true } } }
                val notes = Notes.cards
                val hushed = Notes.hushed
                fun card(note: Note, group: List<Note> = listOf(note), onUnfold: (() -> Unit)? = null) = put(note.key) {
                    NoteCard(
                        vm, glass, note, showText = true, expanded == note.key, it.animateItem(placementSpec = SETTLE),
                        onExpand = { expanded = if (expanded == note.key) null else note.key },
                        act = { it() },
                        startReplying = note.key == replyTo,
                        group = group,
                        onUnfold = onUnfold,
                    )
                }
                if (summary != null) put("summary") {
                    SummaryCard(summary, glass, it.animateItem(placementSpec = SETTLE)) { key ->
                        expanded = key
                        unfolded = unfolded + notes.filter { it.key == key }.map(Note::owner)
                        // المجموعة التي فُتحت للتو تدخل القائمة مع الإطار التالي.
                        scope.launch { withFrameNanos {}; order.indexOf(key).let { if (it >= 0) list.animateScrollToItem(it) } }
                    }
                }
                if (shown) for (note in Notes.live) card(note)
                if (!vm.hasNotesAccess) put("hint") { NotesHint(glass, it.animateItem(), onOpen = { view.context.openNotesAccess() }) }
                else if (notes.isEmpty() && hushed.isEmpty() && Notes.live.isEmpty()) put("empty") {
                    val ink = rememberGlassInk(glass)
                    Text(
                        "لا توجد إشعارات",
                        it.animateItem().fillMaxWidth().padding(top = 36.dp).inked(ink),
                        color = ink.color,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                for ((owner, group) in notes.groupBy(Note::owner)) {
                    if (group.size > 1 && owner !in unfolded) {
                        card(group.first(), group) { unfolded = unfolded + owner }
                        continue
                    }
                    if (group.size > 1) put(owner) { place ->
                        Title(glass, vm.appOf(group.first())?.label ?: "إشعارات", place.animateItem(placementSpec = SETTLE), "اطوِ") { unfolded = unfolded - owner }
                    }
                    for (note in group) card(note)
                }
                if (hushed.isNotEmpty()) put("hushed") { Title(glass, "صامتة", it.animateItem(placementSpec = SETTLE).padding(top = 6.dp)) }
                for (note in hushed) card(note)

                // الأزرار تحت آخر إشعار.
                val clearable = notes + hushed.filter { !it.fixed }
                if (clearable.size > 1) put("clear") {
                    Row(it.animateItem().fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
                        GlassButton(glass, "امسح الكل") {
                            // يُكمل ولو أُغلقت اللوحة في منتصفه.
                            vm.viewModelScope.launch { for (note in clearable) { Notes.cancel(note.key); delay(55) } }
                        }
                    }
                }
                // بعد الإشعارات، فأولها يظهر بلا تمرير ولو كانت أغنية تعمل.
                put("recents") { Recents(vm, glass, it.animateItem(placementSpec = SETTLE).padding(top = 6.dp)) }
            }
        }
        // والجوال بالعرض لا يبقى له إلا القليل.
        if (LocalWindowInfo.current.containerSize.height > with(LocalDensity.current) { 480.dp.toPx() }) NextApps(
            // السحب من فوقه يمرر القائمة كالسحب عليها.
            vm, under, Modifier.align(Alignment.BottomCenter).scrollable(list, Orientation.Vertical, reverseDirection = true).windowInsetsPadding(WindowInsets.tappableElementIgnoringVisibility.only(WindowInsetsSides.Bottom)).onSizeChanged { strip = it.height }, learn = shown,
        ) { panel.open }
        // مرّ مقبض الصوت إلى الأعلى، فتظهر لوحته مع الأزرار.
        val passed by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.run { isNotEmpty() && none { it.key == LEVELS } } } }
        if (passed) VolumePanel(under, Modifier.align(BiasAbsoluteAlignment(1f, -.4f)))
    }
}

private fun Modifier.unplaced() = clearAndSetSemantics {}.layout { content, limits -> content.measure(limits).run { layout(width, height) {} } }

/**
 * يظهر حين تبلغ حافة اللوحة النازلة مكانه من الشاشة، لا قبلها.
 * والكل ينزل بالمقدار نفسه، فلا يمر شيء فوق جاره.
 */
private fun Modifier.drops(panel: PanelState) = this then Drops(panel)

private data class Drops(val panel: PanelState) : ModifierNodeElement<DropsNode>() {
    override fun create() = DropsNode(panel)
    override fun update(node: DropsNode) { node.panel = panel }
}

private class DropsNode(var panel: PanelState) : Modifier.Node(), LayoutModifierNode, LayoutAwareModifierNode {
    private var top = 0f
    private var screen = 0f
    private val layer: GraphicsLayerScope.() -> Unit = {
        val open = panel.open.coerceAtMost(1f)
        val reach = REVEAL.toPx()
        // ما تحت آخر الشاشة يكتمل مع اكتمال النزول، فيكون ظاهرًا حين يُمرَّر إليه.
        val here = ((open * screen - top.coerceAtMost(screen - reach)) / reach).coerceIn(0f, 1f)
        translationY = (open - 1) * LAG.toPx()
        scaleX = .9f + .1f * here
        scaleY = scaleX
        alpha = here
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        top = coordinates.positionInRoot().y
        screen = coordinates.findRootCoordinates().size.height.toFloat()
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints) =
        measurable.measure(constraints).run { layout(width, height) { placeWithLayer(0, 0, layerBlock = layer) } }
}

/** ما تقطعه الحافة بعد أول العنصر حتى يكتمل ظهوره. */
private val REVEAL = 110.dp
/** ما يتأخره المحتوى عن مكانه في أول السحبة. */
private val LAG = 64.dp
/** الوقت والمفاتيح والمقبضان. */
private const val ABOVE_FOLD = 3
/** أكثر ما يظهر معًا من عناصر القائمة. */
private const val ON_SCREEN = 12
private const val LEVELS = "levels"
private val SETTLE = spring<IntOffset>(dampingRatio = .75f, stiffness = 380f)

/** عنوان صغير فوق قسم من القائمة. */
@Composable
private fun Title(glass: GlassSource, text: String, modifier: Modifier, action: String? = null, onAction: () -> Unit = {}) =
    Row(modifier.fillMaxWidth().padding(horizontal = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        val ink = rememberGlassInk(glass)
        Text(text, Modifier.weight(1f, fill = false).inked(ink).semantics { heading() }, color = ink.color, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (action != null) GlassButton(glass, action, onClick = onAction)
    }

/** مشغّل [Island] نفسه، فوق ألوان الغلاف. وبلا [full] سطر واحد تفتحه الضغطة عبر [onFull]. */
@Composable
private fun MediaCard(vm: LauncherViewModel, media: Playing, full: Boolean, modifier: Modifier, onFull: () -> Unit) {
    val context = LocalView.current.context
    val touches = remember { MutableInteractionSource() }
    // غلاف مصغّر إلى بضع نقاط ثم مكبّر: تموّج ألوانه بلا كلفة تمويه.
    val colors = remember(media.art) { media.art?.asAndroidBitmap()?.scale(5, 3)?.asImageBitmap() }
    val tall by animateDpAsState(if (!full) 76.dp else if (media.duration > 0) 156.dp else 122.dp, spring(dampingRatio = .8f, stiffness = 420f), label = "tall")
    FixedHeight { Box(
        modifier.jelly(touches, depth = .03f).fillMaxWidth().height(tall).clip(RoundedCornerShape(26.dp))
            .drawBehind {
                drawRect(NIGHT)
                if (colors != null) drawImage(colors, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low)
                drawRect(Color.Black, alpha = .55f)
            }
            .clickable(touches, indication = null) { if (!full) onFull() else media.open?.let { context.send(it) } }
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        AnimatedContent(full, transitionSpec = { swap() }, label = "player") { if (it) Player(vm, media) else PlayerLine(vm, media) }
    } }
}

/** آخر ما عُرض، فتبدأ به اللوحة التالية بدل صف يظهر فجأة ويدفع ما تحته. */
private var lastRecent = emptyList<AppEntry>()

/**
 * آخر التطبيقات، والضغط يرجعك إلى التطبيق كما تركته.
 * بلا زر إغلاق عمدًا: إعادة فتح تطبيق أُغلق تكلّف المعالج أكثر من بقائه في الذاكرة.
 */
/** أي تطبيق يصير زرًا بين المفاتيح، والضغط عليه ثانية يزيله. */
@Composable
private fun MoreButtons(vm: LauncherViewModel, glass: GlassSource, modifier: Modifier) {
    val ink = rememberGlassInk(glass)
    val options = vm.options
    Column(modifier.fillMaxWidth().glass(glass, 26.dp, ink, READ).clip(RoundedCornerShape(26.dp)).padding(start = 14.dp, end = 14.dp, top = 14.dp), Arrangement.spacedBy(6.dp)) {
        Text("أضف تطبيقًا إلى الأزرار", Modifier.semantics { heading() }, color = ink.color, style = MaterialTheme.typography.labelLarge)
        AppPicker(vm, ink, { it.key in options.toggles }, Modifier.heightIn(max = 300.dp)) { app ->
            options.toggles = if (app.key in options.toggles) options.toggles - app.key else options.toggles + app.key
        }
    }
}

@Composable
private fun Recents(vm: LauncherViewModel, glass: GlassSource, modifier: Modifier) {
    val view = LocalView.current
    var allowed by remember { mutableStateOf(view.context.mayReadUsage) }
    var recent by remember { mutableStateOf(lastRecent.filter { it in vm.apps.orEmpty() }) }
    LifecycleResumeEffect(Unit) {
        allowed = view.context.mayReadUsage
        onPauseOrDispose {}
    }
    LaunchedEffect(allowed, vm.apps) { if (allowed) recent = view.context.recentApps(vm.apps.orEmpty()).also { lastRecent = it } }

    if (!allowed) Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        GlassButton(glass, "أظهر آخر التطبيقات هنا") { view.context.openUsageAccess() }
    } else AnimatedVisibility(recent.isNotEmpty(), modifier, enter = expandVertically(spring(dampingRatio = .72f, stiffness = 420f))) { LazyRow(
        Modifier.fillMaxWidth().glass(glass, 26.dp).clip(RoundedCornerShape(26.dp)),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(recent, key = { it.key }) { app ->
            val touches = remember { MutableInteractionSource() }
            var bounds by remember { mutableStateOf(Rect.Zero) }
            Image(
                app.icon, app.label,
                Modifier
                    .animateItem()
                    .jelly(touches, depth = .14f)
                    .size(52.dp)
                    .onGloballyPositioned { bounds = it.boundsInWindow() }
                    .clickable(touches, indication = null) { vm.launch(app, view, bounds) },
            )
        }
    } }
}
