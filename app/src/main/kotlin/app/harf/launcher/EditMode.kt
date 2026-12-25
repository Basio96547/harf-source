package app.harf.launcher

import android.appwidget.AppWidgetManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** حجم بطاقة الصفحة نسبةً إلى الصفحة. */
private const val SHRINK = .62f
private val ABOVE_CARDS = 36.dp
private val CARD_GAP = 16.dp
private val CORNER = 30.dp

/** ما بين الأيقونات وحافة بطاقتها. */
private val EDGE = 10.dp

/** ما تنكمش إليه الصفحات نفسها مع [Desk.edit]، فتقع كل أيقونة فوق صورتها في البطاقة. */
fun Modifier.shrinksIntoCard(desk: Desk) = graphicsLayer {
    val far = desk.edit.value
    if (far == 0f) return@graphicsLayer
    val layout = desk.layout
    val page = (layout.top + layout.gridHeight / 2).toPx()
    transformOrigin = TransformOrigin(.5f, page / size.height)
    scaleX = lerp(1f, SHRINK, far)
    scaleY = scaleX
    translationY = ((ABOVE_CARDS + EDGE + layout.gridHeight * SHRINK / 2).toPx() - page) * far
    alpha = (1 - far * 2.2f).coerceIn(0f, 1f)
    compositingStrategy = CompositingStrategy.ModulateAlpha
}

/**
 * الصفحات بطاقات متجاورة: تُسحب لتغيير ترتيبها، وتُضاف وتُحذف. وتحتها الخلفية والأدوات والإعدادات.
 * البطاقة رسم واحد للصفحة لا صفحة ثانية، فلا يُركَّب شيء أثناء التقليب بينها.
 */
@Composable
fun EditMode(desk: Desk, layout: Layout, onBackdrop: () -> Unit, onWidgets: (page: Int) -> Unit, onSettings: () -> Unit) {
    val vm = desk.vm
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val pages = vm.board?.pages ?: return
    val list = rememberLazyListState(desk.page.coerceIn(pages.indices))
    val ink = rememberGlassInk(desk.glass)
    val card = Pair(layout.width * SHRINK, layout.gridHeight * SHRINK + EDGE * 2)
    // رقم البطاقة المرفوعة، وكم ابتعدت عن مكانها نحو الصفحات التالية.
    var lifted by remember { mutableStateOf<Int?>(null) }
    var shift by remember { mutableFloatStateOf(0f) }

    fun shown() = list.firstVisibleItemIndex.let { i -> if (list.firstVisibleItemScrollOffset > with(view.resources.displayMetrics) { card.first.value * density } / 2) i + 1 else i }.coerceIn(0, vm.pages.lastIndex)
    fun leave(page: Int) = scope.launch {
        desk.pager.scrollToPage(desk.first + page)
        list.animateScrollToItem(page)
        desk.editing = false
    }

    /** البطاقة التي صارت المرفوعة فوقها تفسح لها. */
    fun follow() {
        val own = list.layoutInfo.visibleItemsInfo.find { it.key == lifted } ?: return
        val center = own.offset + shift + own.size / 2
        val over = list.layoutInfo.visibleItemsInfo.find { it.key != own.key && it.key != ADD && center.toInt() in it.offset..it.offset + it.size } ?: return
        val board = vm.board ?: return
        // القائمة تتبع أول بطاقة ظاهرة أينما ذهبت، فتُثبَّت مكانها.
        if (own.index == list.firstVisibleItemIndex || over.index == list.firstVisibleItemIndex) list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        vm.show(board.movePage(own.index, over.index))
        shift += own.offset - over.offset
    }
    // عند الحافة تمشي القائمة تحت البطاقة ما دامت هناك.
    LaunchedEffect(lifted) {
        snapshotFlow {
            val info = list.layoutInfo
            val own = info.visibleItemsInfo.find { it.key == lifted }
            val center = if (own == null) 0f else own.offset + shift + own.size / 2
            if (own == null) 0 else if (center < info.viewportStartOffset + own.size * .3f) -1 else if (center > info.viewportEndOffset - own.size * .3f) 1 else 0
        }.collectLatest { way ->
            while (way != 0) {
                withFrameNanos {}
                val moved = list.scrollBy(way * card.first.value * .1f)
                if (moved == 0f) break
                shift += moved
                follow()
            }
        }
    }

    BackHandler(desk.editing) { leave(shown()) }
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { leave(shown()) } }) {
        LazyRow(
            Modifier
                .fillMaxWidth()
                .inked(ink)
                .graphicsLayer {
                    val far = desk.edit.value
                    val middle = (ABOVE_CARDS + card.second / 2).toPx()
                    transformOrigin = TransformOrigin(.5f, middle / size.height)
                    scaleX = lerp(1 / SHRINK, 1f, far)
                    scaleY = scaleX
                    translationY = ((layout.top + layout.gridHeight / 2).toPx() - middle) * (1 - far)
                    alpha = (far * 2.2f).coerceIn(0f, 1f)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
            list,
            contentPadding = PaddingValues(start = (layout.width - card.first) / 2, end = (layout.width - card.first) / 2, top = ABOVE_CARDS),
            horizontalArrangement = Arrangement.spacedBy(CARD_GAP),
            flingBehavior = rememberSnapFlingBehavior(list, SnapPosition.Center),
        ) {
            itemsIndexed(pages, key = { _, page -> page.id }) { i, page ->
                val up = lifted == page.id
                Column(
                    Modifier
                        .animateItem(placementSpec = if (up) null else spring(.8f, 400f))
                        .zIndex(if (up) 1f else 0f)
                        .graphicsLayer {
                            if (lifted != page.id) return@graphicsLayer
                            translationX = -shift
                            scaleX = 1.04f
                            scaleY = 1.04f
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    PageCard(
                        vm, page, layout, ink,
                        Modifier
                            .size(card.first, card.second)
                            .semantics { contentDescription = "الصفحة ${i + 1}" }
                            .pointerInput(page.id) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { if (vm.unlocked()) { shift = 0f; lifted = page.id } },
                                    onDragEnd = { lifted = null; vm.saveLayout() },
                                    onDragCancel = { lifted = null; vm.saveLayout() },
                                ) { change, by ->
                                    change.consume()
                                    if (lifted != null) { shift -= by.x; follow() }
                                }
                            }
                            .clickable(null, indication = null, role = Role.Button) { leave(i) },
                    )
                    if (pages.size > 1) Box(Modifier.padding(top = 14.dp)) {
                        GlassButton(desk.glass, "احذف الصفحة") {
                            val board = vm.board
                            val at = board?.pages?.indexOfFirst { it.id == page.id } ?: -1
                            if (board != null && at >= 0 && vm.unlocked()) {
                                val next = board.dropPage(at)
                                if (next.pages.size < board.pages.size) { vm.keep(next); vm.lose("حُذفت الصفحة", back = { vm.keep(board) }) } else view.toast("لا مكان لما فيها في الصفحات الأخرى")
                            }
                        }
                    }
                }
            }
            item(key = ADD) {
                Box(
                    Modifier
                        .animateItem(placementSpec = spring(.8f, 400f))
                        .size(card.first, card.second)
                        .well(ink, CORNER)
                        .semantics { contentDescription = "أضِف صفحة" }
                        .clickable(null, indication = null, role = Role.Button) {
                            if (vm.unlocked()) vm.board?.let { vm.keep(it.addPage()) }
                        }
                        .drawBehind {
                            val arm = 16.dp.toPx()
                            for (way in listOf(Offset(arm, 0f), Offset(0f, arm))) drawLine(ink.color, center - way, center + way, 3.dp.toPx(), StrokeCap.Round)
                        },
                )
            }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(layout.dock).graphicsLayer {
                alpha = desk.edit.value.coerceIn(0f, 1f)
                translationY = (1 - desk.edit.value) * 80.dp.toPx()
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
            Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
        ) {
            GlassButton(desk.glass, "الخلفية", onClick = onBackdrop)
            GlassButton(desk.glass, "الأدوات") { onWidgets(shown()) }
            GlassButton(desk.glass, "الإعدادات", onClick = onSettings)
        }
    }
}

private const val ADD = "add"

/** الصفحة مصغّرة: كل ما فيها رسم واحد. */
@Composable
private fun PageCard(vm: LauncherViewModel, page: Page, layout: Layout, ink: GlassInk, modifier: Modifier) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val top = with(density) { layout.top.toPx() }
    val pictures = page.tiles.map { placed ->
        when (val tile = placed.tile) {
            is AppTile -> listOfNotNull(vm.entry(tile.key)?.icon)
            is FolderTile -> vm.iconsOf(tile)
            is WidgetTile -> remember(tile.id, vm.apps) {
                val owner = AppWidgetManager.getInstance(context).getAppWidgetInfo(tile.id)?.provider?.packageName
                listOfNotNull(vm.apps.orEmpty().find { it.component.packageName == owner }?.icon)
            }
        }
    }
    Box(modifier.well(ink, CORNER).graphicsLayer().drawBehind {
        translate(top = EDGE.toPx()) { scale(SHRINK, SHRINK, Offset.Zero) {
            for ((i, placed) in page.tiles.withIndex()) {
                val plate = layout.plate(placed).translate(0f, -top)
                val icons = pictures[i]
                if (placed.tile !is AppTile) drawRoundRect(ink.color, plate.topLeft, plate.size, CornerRadius(layout.folderCorner(placed.tile.down > 1).toPx()), alpha = .18f)
                if (placed.tile is FolderTile) translate(plate.left, plate.top) { folderFace(icons, placed.tile.big, plate.size) }
                else icons.firstOrNull()?.let { icon ->
                    val at = Rect(plate.center, layout.iconPx / 2)
                    drawImage(icon, dstOffset = IntOffset(at.left.roundToInt(), at.top.roundToInt()), dstSize = IntSize(at.width.roundToInt(), at.height.roundToInt()))
                }
            }
        } }
    })
}
