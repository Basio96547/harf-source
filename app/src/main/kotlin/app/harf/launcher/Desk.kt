package app.harf.launcher

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

const val COLUMNS = 4
val SIDE = 8.dp
/** الفراغ بين أيقونتين متجاورتين. */
private val GAP = 21.dp
val DOTS = 34.dp
val PROMPT = 60.dp

/** أيقونة الشريط السفلي في شاشة بهذا العرض، ومثلها أيقونة [NextApps]. والشريط تطبيقات تقف على خط ([Shelf]) بلا زجاج. */
fun dockIcon(width: Dp) = ((width - SIDE * 2) / COLUMNS - GAP).coerceAtMost(ICON_DP.dp)
/** ما يزيد به ارتفاع الشريط السفلي عن أيقونته، وبُعده عن حافة الشاشة، واستدارة ما هو مثله من زجاج. */
val DOCK_ROOM = 28.dp
val DOCK_BOTTOM = 9.dp
val DOCK_CORNER = 34.dp

/** الوقوف فوق مركز أيقونة أطول من هذا يصنع مجلدًا. */
private const val FOLD_MS = 420L
/** وعند حافتها تفسح المكان بعد أن تقف الإصبع هذه المدة، فلا تهرب ممن يقصد مركزها ولو ببطء. */
private const val ROOM_MS = 280L
/** ما دون هذا اهتزاز يد لا حركة. */
private val STILL = 6.dp
private const val TURN_MS = 450L
/** صفحة جديدة بعد الأخيرة تحتاج وقوفًا أطول من التقليب، فلا تُصنع سهوًا. */
private const val NEW_PAGE_MS = 1_000L

/** ما بين الأداة وحدود خاناتها. */
val WIDGET_EDGE = 6.dp

/** حساب الخانات من أبعاد الشاشة وحدها، يستعمله الرسم والسحب معًا. العد من اليمين، والقياس من أعلى الصفحات. */
class Layout(val width: Dp, val height: Dp, hasPrompt: Boolean, options: Options, private val density: Density) {
    val columns = options.columns.coerceIn(2, 8)
    val names = options.showNames
    private val name = if (names) NAME_DP.dp else 0.dp
    val cellWidth = (width - SIDE * 2) / columns
    val dockCell = (width - SIDE * 2) / COLUMNS
    val dock = dockIcon(width) + DOCK_ROOM
    val top = if (hasPrompt) PROMPT else 0.dp
    val gridHeight = height - DOTS - dock - top
    private val fullIcon = (cellWidth - GAP).coerceAtMost(ICON_DP.dp)

    // صف إضافي أفضل من فراغ بين الصفوف، ما دامت الأيقونة لا تصغر أكثر من ثُمنها.
    // وطلب جعله الرئيسية يقصّر الخانات ولا يغيّر عددها، فلا تتحرك الصفحات حين يختفي.
    val rows = if (options.rows > 0) options.rows.coerceIn(2, 12)
    else ((gridHeight + top) / (fullIcon * .88f + NAME_DP.dp + 6.dp)).toInt().coerceIn(1, maxOf(6, columns + 2))
    val cellHeight = gridHeight / rows
    val icon = (minOf(fullIcon, cellHeight - name - 6.dp) * options.iconScale).coerceAtMost(minOf(cellWidth - 8.dp, cellHeight - name - 4.dp))
    val iconPx = with(density) { icon.toPx() }
    /** أيقونة التطبيق داخل مجلد مفتوح، وارتفاع خانتها. */
    val inner = minOf(icon, 64.dp)
    val innerCell = inner + NAME_DP.dp + 14.dp

    fun area(placed: Placed): Rect = with(density) {
        val right = width - SIDE - cellWidth * placed.column
        val above = top + cellHeight * placed.row
        // على حدود البكسل، وإلا رُسمت الأيقونات بين بكسلين فبهتت.
        fun at(edge: Dp) = edge.roundToPx().toFloat()
        Rect(at(right - cellWidth * placed.tile.across), at(above), at(right), at(above + cellHeight * placed.tile.down))
    }

    /** ما يُرى من البلاطة فوق اسمها: الأيقونة نفسها، وسطح الكبيرة يقف على حدود الأيقونات التي حوله. */
    fun plate(placed: Placed): Rect = with(density) {
        if (placed.tile is WidgetTile) return area(placed).deflate(WIDGET_EDGE.toPx())
        val size = Size((cellWidth * (placed.tile.across - 1) + icon).toPx(), (cellHeight * (placed.tile.down - 1) + icon).toPx())
        val center = area(placed).center
        Rect(Offset(center.x - size.width / 2, center.y - (size.height + name.toPx()) / 2), size)
    }

    fun innerPlate(cell: Rect): Rect = with(density) { Rect(cell.center - Offset(0f, NAME_DP.dp.toPx() / 2), inner.toPx() / 2) }

    /** تحت أيقونات الشريط السفلي، حيث خط الرف. */
    fun onShelf(at: Offset) = with(density) { at.y > (height - DOCK_ROOM / 2).toPx() }

    fun inDock(at: Offset) = with(density) { at.y > (height - dock).toPx() }
    fun inGrid(at: Offset) = with(density) { at.y < (top + gridHeight).toPx() }

    fun dockIndex(x: Float, count: Int) = with(density) { floor((width - x.toDp() - (width - dockCell * count) / 2) / dockCell).toInt() }
    fun dockPlate(index: Int, count: Int): Rect = with(density) {
        Rect(Offset((width - (width - dockCell * count) / 2 - dockCell * (index + .5f)).toPx(), (height - dock / 2).toPx()), iconPx / 2)
    }

    /** أقرب خانة لبلاطة مركزها [at]. */
    fun nearest(tile: Tile, at: Offset): Placed = with(density) {
        Placed(
            tile,
            ((width - at.x.toDp() - SIDE) / cellWidth - tile.across / 2f).roundToInt().coerceIn(0, (columns - tile.across).coerceAtLeast(0)),
            ((at.y.toDp() + (if (tile is WidgetTile) 0.dp else name / 2) - top) / cellHeight - tile.down / 2f).roundToInt().coerceIn(0, (rows - tile.down).coerceAtLeast(0)),
        )
    }

    /** في وسط البلاطة لا عند حافتها. */
    fun isCentral(placed: Placed, at: Offset): Boolean {
        val off = at - plate(placed).center
        val area = area(placed)
        return abs(off.x) < area.width * .3f && abs(off.y) < area.height * .3f
    }
}

/** ما تحمله الإصبع، و[at] مركزه. */
class Carried(val tile: Tile, val entry: AppEntry?, val plate: Size, start: Offset, val before: Board) {
    /** الترتيب الذي تُجرَّب عليه الأماكن، فلا يبقى أثر لمكان مرّت فوقه ولم تُفلت فيه. */
    var base = before
    var at by mutableStateOf(start)
    var held by mutableStateOf(true)
    /** أيقونة تصير مجلدًا أو مجلد يستقبلها، إن أُفلتت الآن. */
    var into by mutableStateOf<Placed?>(null)
    /** حجمها حيث تنزل نسبةً إلى حجمها الآن: تكبر إن خرجت من مجلد وتصغر إن دخلته. */
    var ends by mutableFloatStateOf(1f)
    /** صورة الأداة، فعرضها نفسه لا يُنقل من صفحته بلا أن يُبنى من جديد. */
    var picture by mutableStateOf<ImageBitmap?>(null)
}

private sealed interface Over {
    /** خرجت من المجلد المفتوح. */
    data object Outside : Over
    /** داخله، مكان هذا التطبيق. */
    data class InFolder(val key: String) : Over
    data class InDock(val before: String?) : Over
    /** [onto] ما تقف فوق مركزه، و[taken] في الخانة غيرها. */
    data class InCell(val page: Int, val at: Placed, val onto: Placed?, val taken: Boolean) : Over
}

/** حال الرئيسية الذي تتقاسمه الصفحات والشريط والمجلد المفتوح ووضع التحرير: ما تحمله الإصبع وما هو مفتوح. */
class Desk(
    val vm: LauncherViewModel,
    val pager: PagerState,
    val glass: GlassSource,
    val entrance: Entrance,
    val away: Away,
    private val scope: CoroutineScope,
    private val view: View,
) {
    lateinit var layout: Layout
    /** أعلى الصفحات من الشاشة. */
    var origin by mutableStateOf(Offset.Zero)
    var carried by mutableStateOf<Carried?>(null)
    var menu by mutableStateOf<Menu?>(null)
    var folder by mutableStateOf<OpenFolder?>(null)
    /** الأداة التي حولها إطار. */
    var framed by mutableStateOf<String?>(null)
    var editing by mutableStateOf(false)
    /** 0 الصفحات كما هي، و1 مصغّرة في بطاقات. */
    val edit = Animatable(0f)
    val pictures = mutableMapOf<String, GraphicsLayer>()

    /** ترتيب الصفحة الأولى بين صفحات التمرير، فقبلها الجانبية إن وُجدت. */
    val first get() = if (vm.options.sidePage) 1 else 0
    /** -1 على الصفحة الجانبية. */
    val page get() = pager.currentPage - first
    /** كم ظهر من الصفحة الجانبية، وبقدره يخرج الشريط السفلي. */
    val aside get() = (first - pager.currentPage - pager.currentPageOffsetFraction).coerceIn(0f, 1f)

    fun carries(mark: String) = carried?.let { it.tile.mark == mark && (it.tile !is WidgetTile || it.picture != null) } == true

    /** يغلق كل ما فوق الصفحات. */
    fun rest() {
        menu = null
        framed = null
        editing = false
        folder?.close()
    }

    fun openMenu(tile: Tile, plate: Rect) {
        val from = plate.translate(origin)
        menu = when (tile) {
            is AppTile -> vm.entry(tile.key)?.let { entry -> Menu(from) { AppItems(vm, entry) } }
            is FolderTile -> Menu(from) { FolderItems(vm, tile) }
            is WidgetTile -> null
        }
    }

    /** بمفتاحها لا بمكانها، فلا يعاد تركيب الأيقونة حين تُفسح مكانًا لغيرها. */
    fun menuFor(mark: String) { vm.board?.find(mark)?.let { openMenu(it.tile, layout.plate(it)) } }
    fun dockMenu(entry: AppEntry) = openMenu(AppTile(entry.key), layout.dockPlate(vm.dock.indexOf(entry), vm.dock.size))

    /** أيقونة داخل المجلد المفتوح. */
    fun innerPlate(key: String) = folder?.placeOf(key)?.let { layout.innerPlate(it.translate(-origin)) }

    // ---- اللمس

    private class Grab(val tile: Tile, val plate: Rect)

    private fun grabAt(at: Offset): Grab? {
        folder?.takeIf { !it.closing }?.let { open -> return open.keyAt(at + origin)?.let { Grab(AppTile(it), innerPlate(it)!!) } }
        if (layout.inDock(at)) {
            val index = layout.dockIndex(at.x, vm.dock.size)
            return vm.dock.getOrNull(index)?.let { Grab(AppTile(it.key), layout.dockPlate(index, vm.dock.size)) }
        }
        val placed = vm.pages.getOrNull(page)?.find { at in layout.area(it) } ?: return null
        return Grab(placed.tile, layout.plate(placed))
    }

    /** الضغطة المطولة: قائمة ما تحتها، أو إطار الأداة، ثم يُرفع إن تحركت الإصبع. ما بعدها كله لهذه الشاشة، فلا يفتح تطبيقًا ولا يقلب صفحة. */
    suspend fun PointerInputScope.hold(onHomeMenu: (from: Rect) -> Unit) = awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        // الأغنية على الرف لها ضغطتها المطولة.
        if (Live.media != null && folder == null && layout.onShelf(down.position)) return@awaitEachGesture
        if (page < 0 || framed != null || carried != null || !staysStill(down)) return@awaitEachGesture
        val grab = grabAt(down.position)
        if (grab == null && folder?.closing == false) return@awaitEachGesture
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        when (grab?.tile) {
            null -> onHomeMenu(Rect(down.position + origin, 0f))
            is WidgetTile -> if (vm.unlocked()) framed = grab.tile.mark
            else -> openMenu(grab.tile, grab.plate)
        }
        val grip = if (grab == null) Offset.Zero else grab.plate.center - down.position
        var asked = grab?.tile is WidgetTile && vm.options.locked
        var icon: Carried? = null
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
                val finger = event.changes.find { it.id == down.id }
                if (finger == null || !finger.pressed) break
                if (icon == null && grab != null && !asked && (finger.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                    asked = true
                    menu = null
                    framed = null
                    if (vm.unlocked()) icon = lift(grab, finger.position + grip)
                }
                icon?.at = finger.position + grip
            }
        } finally {
            icon?.let { scope.launch { drop(it) } }
        }
    }

    /** false إذا تحرك الإصبع أو ارتفع قبل أن تكتمل الضغطة المطولة. */
    private suspend fun AwaitPointerEventScope.staysStill(down: PointerInputChange) =
        withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            while (true) {
                val finger = awaitPointerEvent(PointerEventPass.Final).changes.find { it.id == down.id }
                if (finger == null || !finger.pressed || (finger.position - down.position).getDistance() > viewConfiguration.touchSlop) break
            }
        } == null

    private fun lift(grab: Grab, at: Offset): Carried? {
        val icon = Carried(grab.tile, (grab.tile as? AppTile)?.let { vm.entry(it.key) }, grab.plate.size, at, vm.board ?: return null)
        if (grab.tile is WidgetTile) scope.launch { icon.picture = pictures[grab.tile.mark]?.toImageBitmap() }
        carried = icon
        return icon
    }

    // ---- السحب

    private fun over(icon: Carried): Over? {
        folder?.takeIf { !it.closing }?.let { open ->
            return if (icon.at + origin !in open.card.inflate(layout.iconPx * .3f)) Over.Outside else open.keyAt(icon.at + origin)?.let(Over::InFolder)
        }
        if (layout.inDock(icon.at)) {
            val rest = vm.dock.filter { it.key != icon.entry?.key }
            if (icon.entry == null || rest.size >= DOCK_SIZE) return null
            return Over.InDock(rest.getOrNull(layout.dockIndex(icon.at.x, vm.dock.size).coerceAtLeast(0))?.key)
        }
        val tiles = vm.pages.getOrNull(page)
        if (tiles == null || !layout.inGrid(icon.at)) return null
        val spot = layout.nearest(icon.tile, icon.at)
        val under = tiles.find { it.tile.mark != icon.tile.mark && it.meets(spot) }
        val onto = under?.takeIf { icon.entry != null && it.tile !is WidgetTile && layout.isCentral(it, icon.at) }
        return Over.InCell(page, spot, onto, under != null)
    }

    private fun lay(icon: Carried, over: Over?) {
        val next = when (over) {
            is Over.InDock -> icon.base.toDock(icon.tile.mark, over.before)
            is Over.InCell -> icon.base.move(icon.tile, over.page, over.at.column, over.at.row)
            else -> null
        }
        if (next != null) vm.show(next)
    }

    /** ما دامت محمولة تُفسح لها البقية أولًا بأول، والوقوف عند الحافة يقلب الصفحة. */
    suspend fun follow(icon: Carried) = coroutineScope {
        launch {
            val still = STILL.value * view.resources.displayMetrics.density
            var stood = icon.at
            snapshotFlow {
                val over = if (icon.held && !pager.isScrollInProgress) over(icon) else null
                // كل حركة تبدأ مهلة إفساح المكان من جديد.
                val moves = over is Over.InCell && over.taken && over.onto == null
                if (moves && (icon.at - stood).getDistance() > still) stood = icon.at
                over to stood.takeIf { moves }
            }.collectLatest { (over) ->
                icon.into = null
                when (over) {
                    is Over.Outside -> folder?.close()
                    is Over.InFolder -> reorder(icon, over.key)
                    is Over.InCell -> if (over.onto != null) {
                        delay(FOLD_MS)
                        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        icon.into = over.onto
                    } else {
                        if (over.taken) delay(ROOM_MS)
                        lay(icon, over)
                    }
                    else -> lay(icon, over)
                }
            }
        }
        val (edge, width) = with(view.resources.displayMetrics) { 30 * density to layout.width.value * density }
        // الصفحة التالية إلى اليسار.
        snapshotFlow { if (!icon.held || folder?.closing == false) 0 else if (icon.at.x < edge) 1 else if (icon.at.x > width - edge) -1 else 0 }.collectLatest { step ->
            while (step != 0) {
                delay(TURN_MS)
                if (step > 0 && page == vm.pages.lastIndex && vm.pages.last().any { it.tile.mark != icon.tile.mark }) {
                    delay(NEW_PAGE_MS - TURN_MS)
                    icon.base = icon.base.addPage()
                    vm.show(icon.base)
                    withFrameNanos {}
                }
                if (pager.currentPage + step !in first until pager.pageCount) break
                pager.animateScrollToPage(pager.currentPage + step)
            }
        }
    }

    private fun reorder(icon: Carried, onto: String) {
        val board = vm.board ?: return
        val tile = folder?.let { board.find(it.id) }?.tile as? FolderTile ?: return
        val at = tile.keys.indexOf(onto)
        if (at < 0 || onto == icon.tile.mark) return
        vm.show(board.edit(tile.copy(keys = (tile.keys - icon.tile.mark).toMutableList().apply { add(at, icon.tile.mark) })))
        icon.base = vm.board ?: return
    }

    private suspend fun drop(icon: Carried) {
        val into = icon.into
        // أُفلتت والصفحة تتقلب: تبقى حيث أُفسح لها آخر مرة.
        var over = if (pager.isScrollInProgress) null else over(icon)
        // قُذفت خارج المجلد وأُفلتت قبل أن يُغلق.
        if (over == Over.Outside) {
            folder?.close()
            over = over(icon)
        }
        icon.held = false
        if (into != null) vm.board?.let { vm.show(it.join(icon.tile.mark, into.tile)) } else lay(icon, over)
        vm.board?.let { vm.keep(it.tidy(icon.before)) }
        try {
            withFrameNanos {} // قد تكون صفحة زالت، فتأخذ الباقية أرقامها الجديدة أولًا.
            val board = vm.board ?: return
            val mark = icon.tile.mark
            val held = board.find(mark) ?: board.holding(mark)
            val inDock = vm.dock.indexOfFirst { it.key == mark }
            val home = when {
                inDock >= 0 -> layout.dockPlate(inDock, vm.dock.size)
                folder?.closing == false -> innerPlate(mark)
                held != null -> layout.plate(held)
                else -> null
            } ?: return
            icon.ends = if (inDock < 0 && held != null && held.tile.mark != mark && folder?.closing != false) .3f else home.width / icon.plate.width
            if (inDock < 0 && held != null && folder?.closing != false) {
                val to = first + board.pageOf(held.tile.mark)
                if (pager.currentPage != to || pager.isScrollInProgress) pager.animateScrollToPage(to)
            }
            animate(Offset.VectorConverter, icon.at, home.center, animationSpec = spring(.8f, 500f)) { at, _ -> icon.at = at }
        } finally {
            if (carried === icon) carried = null
        }
    }
}
