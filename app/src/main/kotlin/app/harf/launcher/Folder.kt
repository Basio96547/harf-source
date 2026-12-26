package app.harf.launcher

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** ألوان المجلدات بأسمائها، و0 زجاج بلا لون. */
private val TINTS = listOf(
    "بلا لون" to Color.Transparent,
    "أزرق" to Color(0xFF2F7DF6),
    "أخضر" to Color(0xFF22A861),
    "أصفر" to Color(0xFFF2B705),
    "برتقالي" to Color(0xFFF07A1C),
    "أحمر" to Color(0xFFE0405A),
    "بنفسجي" to Color(0xFF8A56E8),
)
private const val TINT = .34f
/** أيقونات سطح المجلد الكبير التي تُفتح منه، والخانة التاسعة تفتح المجلد. */
private const val DIRECT = 8
private const val PER_ROW = 4
private val CARD_CORNER = 36.dp

val FolderTile.title get() = name.ifBlank { "مجلد" }

/** أيقونات ما في المجلد. المصغّرة منها تحتاج نسخًا أصغر جاهزة، وإلا ظهرت حوافها مسننة. */
@Composable
fun LauncherViewModel.iconsOf(folder: FolderTile): List<ImageBitmap> {
    val entries = folder.keys.mapNotNull(::entry)
    return remember(entries) { entries.map { it.icon.apply { asAndroidBitmap().setHasMipMap(true) } } }
}

/** لون المجلد طبقة خفيفة على الزجاج، تترك حافته المضيئة. */
private fun Modifier.tinted(tint: Int, corner: Density.() -> Float) = drawBehind {
    val color = TINTS.getOrNull(tint)?.second ?: return@drawBehind
    val rim = 1.dp.toPx()
    drawRoundRect(color, Offset(rim, rim), Size(size.width - rim * 2, size.height - rim * 2), CornerRadius(corner() - rim), alpha = if (color == Color.Transparent) 0f else TINT)
}

/** مكان كل أيقونة على سطح مجلد بهذا المقاس، من اليمين. */
private fun faceOf(size: Size, count: Int, big: Boolean): List<Rect> {
    val side = if (big || count > 4) 3 else 2
    val edge = size.minDimension * if (big) .05f else .1f
    val cell = Size((size.width - edge * 2) / side, (size.height - edge * 2) / side)
    val half = cell.minDimension * if (big) .38f else .43f
    return List(count.coerceIn(0, side * side)) { i ->
        Rect(Offset(size.width - edge - cell.width * (i % side + .5f), edge + cell.height * (i / side + .5f)), half)
    }
}

private fun DrawScope.icon(icon: ImageBitmap, into: Rect, alpha: Float) = drawImage(
    icon,
    dstOffset = IntOffset(into.left.roundToInt(), into.top.roundToInt()),
    dstSize = IntSize(into.width.roundToInt(), into.height.roundToInt()),
    alpha = alpha,
    filterQuality = FilterQuality.Medium,
)

/** سطح المجلد كما يظهر في الصفحة، ليُرسم حيث لا يُضغط. */
fun DrawScope.folderFace(icons: List<ImageBitmap>, big: Boolean, on: Size = size, alpha: Float = 1f) {
    val face = faceOf(on, if (big) DIRECT + 1 else icons.size, big)
    for ((i, into) in face.withIndex()) {
        if (big && i == DIRECT) for ((n, small) in faceOf(into.size, icons.size - DIRECT, false).withIndex()) icon(icons[DIRECT + n], small.translate(into.topLeft), alpha)
        else icon(icons.getOrNull(i) ?: continue, into, alpha)
    }
}

/** زجاج المجلد وأيقوناته، بلا لمس. */
@Composable
fun FolderFace(vm: LauncherViewModel, folder: FolderTile, glass: GlassSource, corner: Dp, modifier: Modifier) {
    val icons = vm.iconsOf(folder)
    Box(modifier.glass(glass, corner).tinted(folder.tint) { corner.toPx() }.drawBehind { folderFace(icons, folder.big) })
}

fun Layout.folderCorner(big: Boolean) = if (big) minOf(DOCK_CORNER, icon * .5f) else icon * .29f

/** مجلد في الصفحة. الصغير يُفتح بالضغط، والكبير تُفتح تطبيقاته منه مباشرة وخانته الأخيرة تفتحه. */
@Composable
fun FolderItem(desk: Desk, layout: Layout, placed: Placed, folder: FolderTile, nameInk: () -> Color, modifier: Modifier) {
    val vm = desk.vm
    val touches = remember { MutableInteractionSource() }
    val open = { desk.folder = OpenFolder(folder.id) }
    Box(
        modifier
            .clickable(touches, indication = null, onClick = open)
            .semantics {
                contentDescription = "مجلد ${folder.title}"
                onLongClick("خيارات") { desk.menuFor(folder.id); true }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val corner = layout.folderCorner(folder.big)
            // ما دام مفتوحًا فسطحه هو البطاقة الكبيرة.
            val here = Modifier.graphicsLayer { if (desk.folder?.id == folder.id) alpha = 0f }
            if (folder.big) {
                val plate = remember(layout, placed) { layout.plate(placed).size }
                val size = with(LocalDensity.current) { plate.width.toDp() to plate.height.toDp() }
                Box(here.jelly(touches, depth = .04f).size(size.first, size.second).glass(desk.glass, corner).tinted(folder.tint) { corner.toPx() }) {
                    BigFace(desk, folder, plate, open)
                }
            } else Box(here.jelly(touches, depth = .14f)) {
                FolderFace(vm, folder, desk.glass, corner, Modifier.size(layout.icon))
                CountBadge { folder.keys.mapNotNull(vm::entry).sumOf(Notes::badgeOf) }
            }
            if (layout.names) IconName(folder.title, nameInk)
        }
    }
}

@Composable
private fun BigFace(desk: Desk, folder: FolderTile, plate: Size, onOpen: () -> Unit) {
    val vm = desk.vm
    val view = LocalView.current
    val density = LocalDensity.current
    val entries = folder.keys.mapNotNull(vm::entry)
    val places = remember(plate) { faceOf(plate, DIRECT + 1, big = true) }
    fun at(i: Int) = with(density) { Modifier.absoluteOffset(places[i].left.toDp(), places[i].top.toDp()).size(places[i].width.toDp()) }
    Box(Modifier.fillMaxSize(), contentAlignment = AbsoluteAlignment.TopLeft) {
        for ((i, entry) in entries.take(DIRECT).withIndex()) {
            val touches = remember(entry.key) { MutableInteractionSource() }
            val place = remember(entry.key) { arrayOfNulls<LayoutCoordinates>(1) }
            Box(at(i).jelly(touches, depth = .14f)) {
                Image(
                    entry.icon, entry.label,
                    Modifier
                        .fillMaxSize()
                        .onPlaced { place[0] = it }
                        .clickable(touches, indication = null) { vm.launch(entry, view, place[0]?.takeIf { it.isAttached }?.boundsInWindow() ?: Rect.Zero) },
                )
                CountBadge { Notes.badgeOf(entry) }
            }
        }
        val rest = vm.iconsOf(folder).drop(DIRECT)
        val ink = rememberGlassInk(desk.glass)
        Box(
            at(DIRECT)
                .inked(ink)
                .clickable(null, indication = null, role = Role.Button, onClick = onOpen)
                .semantics { contentDescription = "افتح مجلد ${folder.title}" }
                .drawBehind { for ((n, small) in faceOf(size, rest.size, false).withIndex()) icon(rest[n], small, 1f) },
            contentAlignment = Alignment.Center,
        ) {
            if (rest.isEmpty()) Icon(painterResource(R.drawable.ic_expand), contentDescription = null, Modifier.size(24.dp), tint = ink.color)
        }
    }
}

/** ما يُفتح فوق الصفحات. الأماكن من أعلى الشاشة كلها. */
class OpenFolder(val id: String) {
    val open = Animatable(0f)
    var closing by mutableStateOf(false)
        private set
    var card by mutableStateOf(Rect.Zero)
    internal val places = mutableMapOf<String, LayoutCoordinates>()

    fun close() { closing = true }
    fun placeOf(key: String) = places[key]?.takeIf { it.isAttached }?.boundsInRoot()
    /** لا شيء والمجلد في طريقه إلى الإغلاق. */
    fun keyAt(at: Offset) = if (closing) null else places.keys.find { key -> placeOf(key)?.contains(at) == true }
}

/** ينمو المجلد من أيقونته بنابض واحد ويعود إليها: اسمه وتطبيقاته ولونه وزر الإضافة. */
@Composable
fun FolderView(desk: Desk, layout: Layout, open: OpenFolder) {
    val vm = desk.vm
    val now = vm.board?.find(open.id)
    // خرج منه ما قبل الأخير فلم يبقَ مجلدًا: يكمل حركة إغلاقه بآخر ما كان فيه.
    val last = remember(open) { arrayOf(now) }
    if (now != null) last[0] = now
    val placed = last[0]
    LaunchedEffect(open, now == null) { if (now == null) open.close() }
    LaunchedEffect(open, open.closing) {
        open.open.animateTo(if (open.closing) 0f else 1f, spring(dampingRatio = if (open.closing) .92f else .8f, stiffness = 330f))
        if (open.closing && desk.folder === open) desk.folder = null
    }
    val folder = placed?.tile as? FolderTile ?: return
    val scope = rememberCoroutineScope()
    BackLean(!open.closing, { scope.follow(open.open, 1 - LEAN * it) }, { scope.launch { open.open.animateTo(1f, spring(dampingRatio = .8f, stiffness = 330f)) } }, open::close)
    val ink = rememberGlassInk(desk.glass)
    val focus = LocalFocusManager.current
    LaunchedEffect(open.closing) { if (open.closing) focus.clearFocus() }
    val icons = vm.iconsOf(folder)
    val from = layout.plate(placed)
    var adding by remember { mutableStateOf(false) }
    // تبدأ باستدارة أيقونته كما تُرى، والتصغير يصغّر الاستدارة معه فتُكبَّر بقدره.
    val density = LocalDensity.current
    val round = {
        val far = open.open.value
        with(density) { lerp(layout.folderCorner(folder.big).toPx(), CARD_CORNER.toPx(), far) } / lerp(from.width / open.card.width.coerceAtLeast(1f), 1f, far)
    }

    Box(
        // وهو يُغلق لا يحجب اللمس عن الصفحات التي تحته.
        Modifier.fillMaxSize().then(if (open.closing) Modifier else Modifier.pointerInput(open) { detectTapGestures { open.close() } }).imePadding().padding(horizontal = 20.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .onPlaced { open.card = Rect(it.positionInRoot(), it.size.toSize()) }
                .graphicsLayer {
                    val far = open.open.value
                    scaleX = lerp(from.width / size.width, 1f, far)
                    scaleY = lerp(from.height / size.height, 1f, far)
                    val gap = from.center + desk.origin - open.card.center
                    translationX = gap.x * (1 - far)
                    translationY = gap.y * (1 - far)
                }
                .width(minOf(layout.width - 40.dp, 384.dp))
                .glass(desk.glass, CARD_CORNER, ink, blur = 10.dp, round = round)
                .tinted(folder.tint) { round() }
                // ما كان على سطحه يذوب في مكانه وهو يكبر، ويعود إليه حين يصغر.
                .drawBehind {
                    val left = 1 - open.open.value * 3
                    if (left > 0) scale(size.width / from.width, size.height / from.height, Offset.Zero) { folderFace(icons, folder.big, from.size, left) }
                }
                .pointerInput(Unit) { detectTapGestures { focus.clearFocus() } },
        ) {
            Box(Modifier.graphicsLayer {
                alpha = ((open.open.value - .25f) * 2f).coerceIn(0f, 1f)
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }) {
                ink.Provide {
                    AnimatedContent(adding, transitionSpec = { swap() }, label = "folder") { choosing ->
                        if (choosing) AppChoice(vm, folder, ink, desk.glass) { keys ->
                            adding = false
                            val board = vm.board
                            if (keys != folder.keys && board != null) vm.keep(board.edit(folder.copy(keys = keys)).tidy(board))
                        } else Inside(desk, layout, open, folder, ink) { if (vm.unlocked()) adding = true }
                    }
                }
            }
        }
    }
}

@Composable
private fun Inside(desk: Desk, layout: Layout, open: OpenFolder, folder: FolderTile, ink: GlassInk, onAdd: () -> Unit) {
    val vm = desk.vm
    fun change(to: FolderTile) { vm.board?.let { vm.keep(it.edit(to)) } }
    Column(Modifier.padding(vertical = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        FolderName(folder, ink) { change(folder.copy(name = it)) }
        val entries = folder.keys.mapNotNull(vm::entry)
        LazyVerticalGrid(GridCells.Fixed(PER_ROW), Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(max = layout.innerCell * 4.4f)) {
            items(entries, key = { it.key }) { entry ->
                // ما خرج من المجلد لا يبقى له مكان فيه.
                val place = Modifier.onPlaced { open.places[entry.key] = it }
                AppItem(
                    vm, entry, layout.inner, { desk.openMenu(AppTile(entry.key), desk.innerPlate(entry.key) ?: Rect.Zero) },
                    Modifier
                        .animateItem(fadeInSpec = spring(stiffness = 400f), placementSpec = spring(.8f, 400f), fadeOutSpec = spring(stiffness = 400f))
                        .then(place)
                        .graphicsLayer {
                            with(desk.away) { leave(entry) }
                            if (desk.carries(entry.key)) alpha = 0f
                        }
                        .fillMaxWidth()
                        .height(layout.innerCell),
                    nameInk = { ink.color },
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            for ((i, tint) in TINTS.withIndex()) Box(
                Modifier
                    .size(40.dp)
                    .clickable(null, indication = null, role = Role.RadioButton) { change(folder.copy(tint = i)) }
                    .semantics { contentDescription = tint.first; selected = folder.tint == i }
                    .drawBehind {
                        drawCircle(tint.second, 12.dp.toPx())
                        if (i == 0) drawCircle(ink.color, 11.dp.toPx(), alpha = .8f, style = Stroke(1.5.dp.toPx()))
                        if (folder.tint == i) drawCircle(ink.color, 16.dp.toPx(), style = Stroke(2.dp.toPx()))
                    },
            )
        }
        GlassButton(desk.glass, "أضِف تطبيقات", onClick = onAdd)
    }
}

@Composable
private fun FolderName(folder: FolderTile, ink: GlassInk, onName: (String) -> Unit) {
    val focus = LocalFocusManager.current
    var name by remember(folder.id) { mutableStateOf(folder.name) }
    val style = MaterialTheme.typography.bodyLarge.copy(color = ink.color, textAlign = TextAlign.Center)
    BasicTextField(
        name,
        { name = it.replace('\n', ' '); onName(name.trim()) },
        Modifier.fillMaxWidth().padding(horizontal = 24.dp).heightIn(min = 44.dp).semantics { contentDescription = "اسم المجلد" },
        textStyle = style,
        cursorBrush = SolidColor(ink.color),
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions { focus.clearFocus() },
    ) { field ->
        Box(contentAlignment = Alignment.Center) {
            if (name.isEmpty()) Text("مجلد", style = style, color = ink.quiet)
            field()
        }
    }
}

/** كل التطبيقات، وما في المجلد مؤشَّر وأولها. لا يتغير شيء قبل «تم». */
@Composable
private fun AppChoice(vm: LauncherViewModel, folder: FolderTile, ink: GlassInk, glass: GlassSource, onDone: (List<String>) -> Unit) {
    var keys by remember { mutableStateOf(folder.keys) }
    val apps = remember { vm.apps.orEmpty().filter { vm.entry(it.key) != null }.sortedBy { it.key !in folder.keys } }
    BackHandler { onDone(folder.keys) }
    val list = rememberLazyListState()
    // ما في المجلد أولًا، ثم البقية بترتيبها.
    val rest = remember { apps.filter { it.key !in folder.keys }.map { it.section } }
    Column(Modifier.padding(vertical = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        Letters(remember { rest.distinct() }, ink, Modifier.padding(horizontal = 16.dp)) { list.requestScrollToItem(apps.size - rest.size + rest.indexOf(it)) }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), list) {
            items(apps, key = { it.key }) { app ->
                val on = app.key in keys
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(null, indication = null, role = Role.Checkbox) { keys = if (on) keys - app.key else keys + app.key }
                        .semantics { selected = on }
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
                ) {
                    Image(app.icon, contentDescription = null, Modifier.size(42.dp))
                    Text(app.label, Modifier.weight(1f), color = ink.color, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Tick(on, ink)
                }
            }
        }
        GlassButton(glass, "تم") { onDone(keys) }
    }
}

@Composable
private fun Tick(on: Boolean, ink: GlassInk) = Box(Modifier.size(24.dp).drawBehind {
    drawCircle(ink.color, size.minDimension / 2 - 1.dp.toPx(), alpha = if (on) 1f else .6f, style = Stroke(1.5.dp.toPx()))
    if (!on) return@drawBehind
    val line = 2.2.dp.toPx()
    val foot = Offset(size.width * .45f, size.height * .68f)
    drawLine(ink.color, Offset(size.width * .28f, size.height * .52f), foot, line, StrokeCap.Round)
    drawLine(ink.color, foot, Offset(size.width * .72f, size.height * .36f), line, StrokeCap.Round)
})

/** اسم تحت أيقونة أو مجلد. [ink] يُقرأ أثناء الرسم، فتغيّر اللون لا يعيد تركيب الأسماء. */
@Composable
fun IconName(name: String, ink: () -> Color) = FixedHeight {
    BasicText(
        name,
        Modifier.padding(horizontal = 3.dp).height(NAME_DP.dp).wrapContentHeight().clearAndSetSemantics {},
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        color = { ink() },
    )
}

@Composable
fun MenuScope.FolderItems(vm: LauncherViewModel, folder: FolderTile) {
    Item(if (folder.big) "صغّر المجلد" else "كبّر المجلد") {
        val board = vm.board
        if (board != null && vm.unlocked()) vm.keep(board.edit(folder.copy(big = !folder.big)))
    }
    Item("أزِل من الرئيسية") { vm.take(folder) }
}
