package app.harf.launcher

import android.icu.text.SimpleDateFormat
import android.icu.util.ULocale
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** هامش البطاقات هنا كهامشها في اللوحة. */
private val CARDS = 14.dp

/** الصفحة التي قبل الأولى: يومك مما في الجوال نفسه، ثم الأدوات التي تضيفها. */
@Composable
fun SidePage(vm: LauncherViewModel, glass: GlassSource, modifier: Modifier) {
    val view = LocalView.current
    val focus = LocalFocusManager.current
    val widgets = vm.widgets
    val commander = rememberCommander(vm)
    var facing by remember { mutableStateOf(false) }
    var awake by remember { mutableStateOf(false) }
    // الصفحة جاهزة دائمًا خلف جاراتها، والملخص والمتوقع يشغّلان المعالج، فلا يعملان إلا وهي أمامك.
    val seen = facing && awake
    var editing by remember { mutableStateOf<Int?>(null) }
    LifecycleStartEffect(Unit) {
        awake = true
        onStopOrDispose { awake = false }
    }
    LaunchedEffect(seen, vm.apps) { if (seen) vm.apps?.let { Habits.update(view.context, it) } }
    LaunchedEffect(seen) {
        if (seen) return@LaunchedEffect
        commander.close()
        commander.type("")
        editing = null
    }
    BackHandler(editing != null) { editing = null }
    val summary = if (seen) rememberSummary(vm)?.takeIf { it.works } else null

    val list = rememberLazyListState()
    // ما تتسع له الصفحة كله لا يتمرر، فيبقى السحب للوحة والدرج.
    val overflows by remember { derivedStateOf { list.canScrollForward || list.canScrollBackward } }
    val cells = widgets.cells
    LazyColumn(
        modifier
            .onVisibilityChanged(minFractionVisible = .5f) { facing = it }
            .pointerInput(Unit) { detectTapGestures { focus.clearFocus(); editing = null } },
        list,
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        userScrollEnabled = overflows,
    ) {
        val card = Modifier.padding(horizontal = CARDS)
        item(key = "today") { Today(vm, glass, seen, Modifier.padding(horizontal = CARDS + 4.dp)) }
        item(key = "command") { CommandBar(commander, glass, card) }
        if (summary != null) item(key = "summary") {
            SummaryCard(summary, glass, card.animateItem(placementSpec = spring(.75f, 380f))) { key ->
                Notes.all.find { it.key == key }?.let { vm.detours++; view.context.open(it) }
            }
        }
        if (Habits.order.isNotEmpty()) item(key = "next") {
            // ينزل مع لوحة المفاتيح كما في اللوحة، لكن خلف حافة مكانه لا فوق الأدوات.
            Box(Modifier.animateItem(placementSpec = spring(.75f, 380f)).clipToBounds()) { NextApps(vm, glass) { 1f } }
        }
        items(widgets.side.inRows(cells.columns), key = { it.first().id }) { row ->
            Column(Modifier.animateItem(placementSpec = spring(.75f, 380f)).fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth().padding(horizontal = SIDE)) {
                    for (tile in row) Box(Modifier.size((tile.across.coerceAtMost(cells.columns) * cells.width).dp, (tile.down * cells.height).dp)) {
                        WidgetView(vm, tile, Modifier.matchParentSize().onHold {
                            if (vm.options.locked) return@onHold
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            editing = tile.id
                        })
                        if (editing == tile.id) WidgetFrame(vm, Placed(tile, 0, 0), glass, Modifier.matchParentSize()) { next ->
                            widgets.fillSide(widgets.side.map { if (it.id == tile.id) next.tile as WidgetTile else it })
                        }
                    }
                }
                row.find { it.id == editing }?.let { tile ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassButton(glass, "تم") { editing = null }
                        GlassButton(glass, "أزِلها") { editing = null; widgets.remove(tile) }
                    }
                }
            }
        }
        if (!vm.options.locked) item(key = "add") {
            Box(Modifier.animateItem(placementSpec = spring(.75f, 380f)).fillMaxWidth(), contentAlignment = Alignment.Center) { GlassButton(glass, "أضِف أداة") { widgets.choosing = true } }
        }
    }
}

/** قائمة أدوات الصفحة الجانبية، بملء الشاشة فوق كل شيء، فمكانها جذر الرئيسية لا الصفحة نفسها. */
@Composable
fun SidePicker(vm: LauncherViewModel, glass: GlassSource) {
    val widgets = vm.widgets
    if (widgets.choosing) WidgetPicker(vm, glass, onPick = { widgets.fillSide(widgets.side + it) }) { widgets.choosing = false }
}

/** اسم اليوم بكشيدته كما في شاشة القفل، وتحته التاريخان. */
@Composable
private fun Today(vm: LauncherViewModel, glass: GlassSource, seen: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val now by rememberMinute()
    val ink = rememberGlassInk(glass)
    val accent = vm.backdrop?.accent ?: ink.color
    val calendar = Calendar.getInstance().apply { time = now }
    val day = calendar.get(Calendar.DAY_OF_WEEK)
    val passed = (calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)) / 1440f
    val font = remember { context.resources.getFont(R.font.rakkas) }
    val style = MaterialTheme.typography.labelLarge.copy(fontSize = 18.sp, lineHeight = 38.sp)
    BoxWithConstraints(modifier.fillMaxWidth().padding(top = 8.dp).inked(ink)) {
        val density = LocalDensity.current
        val wide = constraints.maxWidth.toFloat()
        val word = remember(day, wide) { with(density) { dayWord(day, font, 72.dp.toPx(), wide) } }
        val written = remember(day) { Animatable(0f) }
        LaunchedEffect(written, seen) { if (seen) written.animateTo(1f, tween(1_300, easing = FastOutSlowInEasing)) }
        Column {
            DayWordCanvas(
                word,
                with(density) { Modifier.size(word.bounds.right.toDp(), word.bounds.bottom.toDp()) }.semantics { contentDescription = now.inArabic("EEEE") },
                { ink.color }, { accent }, passed,
            ) { written.value }
            DateLine(withRuqaaNumber(now.inArabic("d MMMM")), withRuqaaNumber(now.inArabic("d MMMM", "-ca-islamic-umalqura")), style, { ink.color }, { accent })
        }
    }
}

/** بلد الجهاز يحدد أسماء الشهور، والأرقام لاتينية. */
private fun Date.inArabic(pattern: String, calendar: String = "") =
    SimpleDateFormat(pattern, ULocale.forLanguageTag("ar-${Locale.getDefault().country.ifEmpty { "SA" }}-u-nu-latn$calendar")).format(this)

/** ضغطة مطولة، وما بعدها لا يصل إلى الأداة. */
private fun Modifier.onHold(action: () -> Unit) = pointerInput(action) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val left = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            while (true) {
                val finger = awaitPointerEvent(PointerEventPass.Final).changes.find { it.id == down.id }
                if (finger == null || !finger.pressed || (finger.position - down.position).getDistance() > viewConfiguration.touchSlop) break
            }
        }
        if (left != null) return@awaitEachGesture
        action()
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
    }
}
