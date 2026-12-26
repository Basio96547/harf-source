package app.harf.launcher

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * آخر التطبيقات بدل شاشة سامسونج، يفتحها [Takeover] فوقها. لا تُغلق نفسها أبدًا قبل أن تغطيها شاشة أخرى،
 * وإلا ظهرت شاشة سامسونج التي تحتها.
 */
class SwitcherActivity : ComponentActivity() {
    private val vm get() = (application as Harf).vm
    /** يزيد مع كل فتح، فتدخل البطاقات من جديد. */
    private var visit by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if ((application as Harf).safe) return finish()
        Frames.watch(this) { Move.Switcher }
        vm.detours++
        stillWindow()
        if (vm.apps == null) vm.load()
        setContent {
            val backdrop = vm.backdrop ?: return@setContent
            LaunchedEffect(backdrop.light) { enableEdgeToEdge(backdrop.light) }
            HarfTheme(backdrop.light, vm.solidGlass) { Switcher(vm, backdrop, visit, goHome = ::goHome) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        visit++
    }

    override fun onResume() {
        super.onResume()
        hideStatusBar()
    }

    override fun onStop() {
        super.onStop()
        // تغيير الوضع الداكن مثلًا يعيد إنشاءها وهي ظاهرة، وإغلاقها حينها يكشف شاشة سامسونج.
        if (!isChangingConfigurations) finish()
    }

    private fun goHome() = startActivity(
        Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
    )
}

private const val ENTER_MS = 680
private const val LEAVE_MS = 200
private const val SWEEP_MS = 420
/** النظام يحفظ صورة التطبيق الذي غادرته للتو بعد فتح هذه الشاشة بلحظة. */
private const val FRESH_MS = 700L
/** إن تأخرت الصورة أكثر من هذا ظهرت بطاقة الأيقونة مكانها ريثما تصل. */
private const val PATIENCE_MS = 150L
/** صورة تظهر مكان أخرى. */
private const val SWAP_MS = 220

/** عرض البطاقة من عرض الشاشة، فيظهر طرف التي قبلها. */
private const val CARD = .68f
private val CORNER = 30.dp
private val HEADER = 56.dp
private val ROOM_ABOVE = 90.dp

/** ما بقي من حركة تستقر بلا ارتداد، من 1 إلى 0، وتبدأ متأخرة بقدر [late]. */
private fun settling(time: Float, late: Float): Float {
    val x = ((time - late) / (1 - late)).coerceIn(0f, 1f)
    return if (x == 1f) 0f else (1 + 8.5f * x) * exp(-8.5f * x)
}

/** مكان البطاقة من المنتصف بعرضها: الأقدم تتباطأ وتدخل تحت التي أحدث منها، والأحدث تخرج يمينًا. */
private fun place(older: Float) = if (older > 0) -.8f * (1 - exp(-1.5f * older)) else -1.2f * older

/** بطاقات متراكبة، الأحدث في المنتصف والأقدم تحتها يسارًا. الضغط يعيدك إلى التطبيق كما تركته، والسحب لأعلى يغلقه، والضغط المطوّل يفتح خياراته. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Switcher(
    vm: LauncherViewModel,
    backdrop: Backdrop,
    visit: Int,
    picture: (suspend (AppEntry) -> ImageBitmap?)? = if (Shell.ready) Shell::picture else null,
    goHome: () -> Unit,
) {
    val view = LocalView.current
    // الضوء ثابت كالرئيسية: الميلان كان يعيد رسم الشاشة كلها ما دامت مفتوحة.
    val tilt = { Offset.Zero }
    val enter = remember(visit) { Animatable(0f) }
    val leave = remember(visit) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val zoom = { leave.value * FAR * AWAY_ZOOM }
    val glass = rememberGlassSource(backdrop, tilt, zoom) { enter.value + leave.value }
    val minute by rememberMinute()
    val bar = WindowInsets.statusBarsIgnoringVisibility.getTop(LocalDensity.current)
    val allowed = remember(visit) { view.context.mayReadUsage }
    var recent by remember { mutableStateOf<List<Pair<AppEntry, Long>>?>(null) }
    var menu by remember { mutableStateOf<Menu?>(null) }
    /** التطبيق الأول من شاشة مقسومة، حتى يُختار الثاني. تخرج بطاقته كأنها أُغلقت، ثم يكون [taken]. */
    var half by remember(visit) { mutableStateOf<AppEntry?>(null) }
    var taken by remember(visit) { mutableStateOf<AppEntry?>(null) }
    val sweep = remember(visit) { Animatable(0f) }
    val options = vm.options
    // القائمة تطفو فوق البطاقات، فينكسر خلفها ما على الشاشة لا الخلفية وحدها.
    val scene = rememberGlassSource(backdrop, tilt) { enter.value + leave.value }
    LaunchedEffect(visit, vm.apps) {
        menu = null
        if (allowed) recent = view.context.lastUsedApps(vm.apps ?: return@LaunchedEffect).filterNot { (app, at) -> options.closed.hides(app.component.packageName, at) }
        enter.animateTo(1f, tween(ENTER_MS, easing = LinearEasing))
    }
    fun dismiss() {
        if (leave.value == 0f && !leave.isRunning) scope.launch {
            leave.animateTo(1f, tween(LEAVE_MS, easing = FastOutLinearInEasing))
            goHome()
        }
    }
    /** بلا Shizuku تختفي البطاقة وحدها، ويبقى التطبيق كما هو. */
    fun close(apps: List<AppEntry>) {
        options.closed = options.closed.closedNow(apps.map { it.component.packageName }, System.currentTimeMillis())
        recent = recent?.filterNot { it.first in apps }
        // لا تُلغى إن أُغلقت الشاشة قبل أن يرد النظام.
        vm.viewModelScope.launch { for (app in apps) Shell.close(app) }
    }
    fun closeAll() {
        val going = recent.orEmpty().map { it.first }.filterNot { it.component.packageName in options.kept }
        scope.launch {
            sweep.animateTo(1f, tween(SWEEP_MS, easing = FastOutLinearInEasing))
            close(going)
            sweep.snapTo(0f)
            if (recent.isNullOrEmpty()) dismiss()
        }
    }
    BackHandler { if (half != null) { half = null; taken = null } else dismiss() }

    Box(Modifier.fillMaxSize().preferredFrameRate(FrameRateCategory.High).pointerInput(visit) { detectTapGestures { dismiss() } }) {
        // تكبر مع الخروج إلى حيث تبدأ خلفية الرئيسية، فتتصل الحركتان.
        BackdropImage(backdrop, Modifier.glassSource(glass), tilt, zoom)
        Box(Modifier.fillMaxSize().then(if (menu != null) Modifier.glassSource(scene, behind = glass) else Modifier)) {
            Column(
                Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility).padding(top = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val apps = recent
                Box(Modifier.fillMaxWidth().weight(1f), Alignment.Center) {
                    when {
                        !allowed -> GlassButton(glass, "أظهر آخر التطبيقات هنا") { view.context.openUsageAccess() }
                        apps == null -> Unit
                        apps.isEmpty() -> Empty(glass) { (1 - settling(enter.value, 0f)) * (1 - leave.value) }
                        else -> key(visit) {
                            Deck(
                                apps.filterNot { it.first == taken }, minute.time, glass, { settling(enter.value, it) }, { leave.value }, { sweep.value }, picture, options.kept, half,
                                onClose = { close(listOf(it)) },
                                onTaken = { taken = half },
                                onMenu = { app, from -> if (half == null) menu = Menu(from) { CardItems(vm, app, canSplit = apps.size > 1, onSplit = { half = app }, onFloat = { vm.openFloating(app, view.context, after = LEAVE_MS * 2L); dismiss() }) { close(listOf(app)) } } },
                            ) { app, from ->
                                val first = half
                                if (first == null) vm.launch(app, view, from) else if (first != app) vm.split(view.context, first, app)
                            }
                        }
                    }
                }
                AnimatedVisibility(allowed && Shell.askable && half == null, Modifier.padding(top = 10.dp)) {
                    GlassButton(glass, "أظهر صور التطبيقات", onClick = Shell::ask)
                }
                AnimatedVisibility(options.closeAll && half == null && apps.orEmpty().any { it.first.component.packageName !in options.kept }, Modifier.padding(top = 10.dp)) {
                    GlassButton(glass, if (Shell.ready) "أغلق الكل" else "أخفِ الكل", onClick = ::closeAll)
                }
                AnimatedVisibility(half != null, Modifier.padding(top = 10.dp)) {
                    val ink = rememberGlassInk(glass)
                    val first = remember { half } ?: return@AnimatedVisibility
                    Row(Modifier.inked(ink), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Image(first.icon, first.label, Modifier.size(30.dp))
                        Text("اختر ما يُفتح بجانبه", color = ink.color, style = MaterialTheme.typography.labelLarge)
                    }
                }
                Spacer(Modifier.height(nextAppsHeight()))
            }
            // تنزل المقترحة أثناء اختيار الثاني، فهي تفتح وحدها لا بجانب الأول.
            val offered by animateFloatAsState(if (half == null) 1f else 0f, spring(dampingRatio = .8f, stiffness = 320f), label = "offered")
            NextApps(vm, glass, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.tappableElementIgnoringVisibility.only(WindowInsetsSides.Bottom))) {
                (1 - settling(enter.value, late = .25f)) * (1 - leave.value) * offered
            }
        }
        val island = remember { Animatable(0f) }
        StatusLine(vm, Notes.cards, minute, { glass.inkAt(glass.bounds.copy(bottom = bar.coerceAtLeast(1).toFloat())) }, Modifier.behind(island))
        Island(vm, open = island)
        GlassMenu(scene, menu) { menu = null }
    }
}

@Composable
private fun MenuScope.CardItems(vm: LauncherViewModel, app: AppEntry, canSplit: Boolean, onSplit: () -> Unit, onFloat: () -> Unit, onClose: () -> Unit) {
    val context = LocalView.current.context
    val name = app.component.packageName
    val kept = name in vm.options.kept
    if (canSplit && app.splits) Item("قسّم الشاشة", action = onSplit)
    if (context.hasFloating) Item("نافذة عائمة", action = onFloat)
    Item("أبقِه مفتوحًا", if (kept) "نعم" else "لا") { vm.options.run { this.kept = if (kept) this.kept - name else this.kept + name } }
    if (kept) return
    Item(if (Shell.ready) "أغلق التطبيق" else "أخفِ البطاقة", alert = Shell.ready, action = onClose)
    if (!Shell.ready) Text(
        "إغلاق التطبيق نفسه يحتاج Shizuku",
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp), color = ink.quiet, style = MaterialTheme.typography.labelMedium,
    )
}

/** بطاقتان من زجاج فارغتان، كأنهما في انتظار ما ستفتحه. */
@Composable
private fun Empty(glass: GlassSource, shown: () -> Float) {
    val ink = rememberGlassInk(glass)
    Column(
        Modifier.graphicsLayer { alpha = shown(); translationY = (1 - shown()) * 30.dp.toPx(); compositingStrategy = CompositingStrategy.ModulateAlpha },
        Arrangement.spacedBy(22.dp), Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(132.dp, 150.dp)) {
            Box(Modifier.align(Alignment.CenterEnd).graphicsLayer { alpha = .55f; compositingStrategy = CompositingStrategy.ModulateAlpha }.size(76.dp, 116.dp).glass(glass, 20.dp))
            Box(Modifier.align(Alignment.CenterStart).size(92.dp, 146.dp).glass(glass, 22.dp, blur = READ))
        }
        Text("لا شيء مفتوح", Modifier.inked(ink), color = ink.color, style = MaterialTheme.typography.labelLarge)
    }
}

/** [entering] ما بقي من الدخول لعنصر يتأخر بقدر معيّن، و[leaving] ما مضى من الخروج إلى الرئيسية، و[sweeping] من إغلاق الكل. */
@Composable
private fun Deck(
    apps: List<Pair<AppEntry, Long>>,
    now: Long,
    glass: GlassSource,
    entering: (late: Float) -> Float,
    leaving: () -> Float,
    sweeping: () -> Float,
    picture: (suspend (AppEntry) -> ImageBitmap?)?,
    kept: Set<String>,
    half: AppEntry?,
    onClose: (AppEntry) -> Unit,
    onTaken: () -> Unit,
    onMenu: (AppEntry, from: Rect) -> Unit,
    onOpen: (AppEntry, from: Rect) -> Unit,
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val screen = LocalWindowInfo.current.containerSize
    val shape = screen.width / screen.height.coerceAtLeast(1).toFloat()
    val width = minOf(maxWidth * CARD, (maxHeight - HEADER) * shape)
    // ما يُرسم لاحقًا يعلو ما قبله، فالأقدم أول الصفحات لتبقى تحت، والاتجاه معكوس ليبقى الأحدث يمينًا.
    val pages = remember(apps) { apps.asReversed() }
    val state = rememberPagerState(pages.lastIndex) { pages.size }
    val ink = rememberGlassInk(glass)
    val scope = rememberCoroutineScope()
    /** الصفحة التي تُغلق الآن، وكم اقتربت جاراتها لتأخذ مكانها. */
    var closing by remember { mutableIntStateOf(-1) }
    val filled = remember { Animatable(0f) }
    Spacer(Modifier.align(Alignment.Center).size(width, width / shape + HEADER).padding(bottom = width / shape).inked(ink))
    HorizontalPager(
        state,
        // يعلو مكانه، وإلا قُصت البطاقة وهي خارجة من أعلى الشاشة.
        Modifier.layout { measurable, constraints ->
            val above = ROOM_ABOVE.roundToPx()
            val deck = measurable.measure(constraints.copy(minHeight = constraints.maxHeight + above, maxHeight = constraints.maxHeight + above))
            layout(deck.width, constraints.maxHeight) { deck.place(0, -above) }
        },
        contentPadding = PaddingValues(start = (maxWidth - width) / 2, end = (maxWidth - width) / 2, top = ROOM_ABOVE),
        pageSize = PageSize.Fixed(width),
        beyondViewportPageCount = 1,
        flingBehavior = PagerDefaults.flingBehavior(state, PagerSnapDistance.atMost(5)),
        reverseLayout = true,
        userScrollEnabled = closing < 0,
        key = { pages[it].first.key },
    ) { page ->
        val (app, at) = pages[page]
        val order = pages.lastIndex - page
        val stays = app.component.packageName in kept
        fun older() = state.older(page) + if (closing < 0) 0f else slideOf(page, closing, state.currentPage) * filled.value
        /** تنفرش القديمة من تحت الأحدث. */
        fun closed() = if (order == 0) 0f else entering((order.coerceAtMost(3)) * .07f)
        var bounds by remember { mutableStateOf(Rect.Zero) }
        val touches = remember { MutableInteractionSource() }
        val pulled = remember { Animatable(0f) }
        fun away(speed: Float, then: () -> Unit = { onClose(app) }) {
            if (closing >= 0) return
            closing = page
            scope.launch {
                coroutineScope {
                    launch { filled.animateTo(1f, spring(dampingRatio = .9f, stiffness = 260f)) }
                    launch { pulled.animateTo(-screen.height.toFloat(), spring(dampingRatio = 1f, stiffness = 200f, visibilityThreshold = 24f), speed.coerceAtMost(0f)) }
                }
                // معًا في إطار واحد، فلا تقفز الجارة.
                state.requestScrollToPage(pageAfter(page, state.currentPage))
                then()
                filled.snapTo(0f)
                closing = -1
                pulled.snapTo(0f)
            }
        }
        LaunchedEffect(half == app) { if (half == app) away(0f, onTaken) }
        Column(
            Modifier
                .absoluteOffset { IntOffset(((older() + place(older()) * (1 - closed())) * width.toPx()).roundToInt(), 0) }
                .graphicsLayer {
                    val left = entering(0f)
                    val far = older().coerceAtLeast(0f)
                    val swept = if (stays) 0f else (sweeping() * 1.3f - order.coerceAtMost(2) * .15f).coerceIn(0f, 1f)
                    translationY = left * 46.dp.toPx() + leaving() * 90.dp.toPx() + pulled.value - swept * screen.height
                    scaleX = (1 - .07f * (1 - exp(-1.5f * far))) * (1 - .07f * left) * (1 - .12f * leaving())
                    scaleY = scaleX
                    alpha = ((1 - left) * 2f).coerceAtMost(1f) * (1 - leaving())
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .jelly(touches, depth = .03f)
                .width(width)
                .draggable(
                    rememberDraggableState { dy ->
                        // ما أبقيته مفتوحًا، والسحب لأسفل، يقاومان الإصبع.
                        val free = !stays && pulled.value + dy < 0
                        scope.follow(pulled, pulled.value + if (free) dy else dy * .2f)
                    },
                    Orientation.Vertical,
                    enabled = closing < 0 && half == null,
                    onDragStopped = { speed ->
                        val far = -pulled.value > bounds.height * .3f && speed < bounds.height
                        if (!stays && (far || speed < -bounds.height * 1.5f)) away(speed)
                        else scope.launch { pulled.animateTo(0f, spring(dampingRatio = .72f, stiffness = 380f), speed) }
                    },
                )
                .semantics { if (!stays) customActions = listOf(CustomAccessibilityAction(if (Shell.ready) "أغلق التطبيق" else "أخفِ البطاقة") { away(0f); true }) }
                .combinedClickable(
                    touches, indication = null, role = Role.Button, onLongClickLabel = "خيارات",
                    onLongClick = { onMenu(app, bounds.copy(bottom = bounds.top)) },
                ) { onOpen(app, bounds) },
        ) {
            Row(
                // اسم الظاهرة وحدها، فلا تتكدس الأيقونات والأسماء فوق البطاقات المتراكبة.
                Modifier.height(HEADER).fillMaxWidth().padding(horizontal = 8.dp).graphicsLayer {
                    alpha = (1 - abs(older()) * 1.9f).coerceIn(0f, 1f)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
            ) {
                Image(app.icon, contentDescription = null, Modifier.size(36.dp))
                Text(app.label, Modifier.weight(1f), color = ink.color, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (stays) Icon(painterResource(R.drawable.ic_kept), "مُبقى مفتوحًا", Modifier.size(18.dp), tint = ink.color)
                Text(agoText(now - at), color = ink.color, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            Card(app, order == 0, glass, picture, Modifier.size(width, width / shape).onGloballyPositioned { bounds = it.boundsInWindow() })
        }
    }
}

/** بُعد الصفحة عن المنتصف: موجب للأقدم من الظاهرة وسالب للأحدث. */
private fun PagerState.older(page: Int) = currentPage - page + currentPageOffsetFraction

/** صورة التطبيق فوق بطاقة زجاجية بأيقونته، فتبقى البطاقة إن لم توجد صورة. */
@Composable
private fun Card(app: AppEntry, latest: Boolean, glass: GlassSource, picture: (suspend (AppEntry) -> ImageBitmap?)?, modifier: Modifier) {
    val shape = RoundedCornerShape(CORNER)
    var shot by remember { mutableStateOf<ImageBitmap?>(null) }
    val shown = remember { Animatable(0f) }
    var patient by remember { mutableStateOf(picture != null) }
    LaunchedEffect(Unit) {
        delay(PATIENCE_MS)
        patient = false
    }
    // يُقرأ وحده أثناء التركيب، فلا تُركَّب البطاقة مع كل إطار من ظهور الصورة.
    val whole by remember { derivedStateOf { shown.value >= 1f } }
    val late by animateFloatAsState(if (patient) 0f else 1f, tween(SWAP_MS), label = "late")
    LaunchedEffect(picture) {
        if (picture == null) return@LaunchedEffect
        shot = picture(app)
        // وصلت قبل أن يظهر شيء مكانها، فلا داعي لتدرّج.
        if (patient) shown.snapTo(1f) else shown.animateTo(1f, tween(SWAP_MS))
        if (latest) {
            delay(FRESH_MS)
            picture(app)?.let { shot = it }
        }
    }
    Box(modifier, Alignment.Center) {
        if (!patient && (shot == null || !whole)) Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = late; compositingStrategy = CompositingStrategy.ModulateAlpha }.glass(glass, CORNER, blur = READ),
            Alignment.Center,
        ) {
            Image(app.icon, contentDescription = null, Modifier.size(82.dp))
        }
        shot?.let {
            // الصورة المجددة تظهر فوق القديمة، ثم تُترك القديمة.
            AnimatedContent(
                it,
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = shown.value }
                    .shadow(14.dp, shape, ambientColor = NIGHT, spotColor = NIGHT)
                    .clip(shape)
                    .border(1.dp, Color.White.copy(alpha = .3f), shape),
                transitionSpec = { fadeIn(tween(SWAP_MS)) togetherWith fadeOut(snap(SWAP_MS)) },
                label = "shot",
            ) { picture -> Image(picture, contentDescription = null, Modifier.fillMaxSize(), Alignment.TopCenter, ContentScale.Crop) }
        }
    }
}
