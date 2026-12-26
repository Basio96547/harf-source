package app.harf.launcher

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor

private val LETTER_ROW = 34.dp
/** أوسع فراغ بين حرفين، فلا تتباعد الحروف القليلة، وأضيقه، وبعده يصغر الخط. */
private val WIDEST_GAP = 26.dp
private val LEAST_GAP = 3.5.dp
/** كم حرفًا حول الإصبع يرتفع معه. */
private val WAVE = 26.dp
private val BUBBLE = 58.dp

/** ألف القاموس تُكتب بهمزتها. */
val Char.shown get() = if (this == 'ا') "أ" else "$this"

/** سطر للحروف العربية وسطر لما بعدها، والسطر الفارغ لا يبقى. */
fun letterRows(sections: Collection<Char>): List<List<Char>> =
    sections.distinct().sortedBy(::sectionRank).partition { it.isArabicSection }.toList().filter { it.isNotEmpty() }

private val Char.isArabicSection get() = this != '#' && this !in 'A'..'Z'

/**
 * أماكن الحروف في سطحها بالبكسل: العربية من اليمين واللاتينية من اليسار، في وسط العرض.
 * [glyphs] عرض كل حرف مكتوبًا. الفراغ بينها متساوٍ لا خاناتها، فلا تتلاصق «س ش ص» وتتباعد «أ ر».
 */
class LetterPlaces(private val rows: List<List<Char>>, private val glyphs: List<List<Float>>, private val width: Float, private val tall: Float, least: Float, widest: Float) {
    /** ما يصغر به الخط حتى يتسع أطول سطر. */
    val shrink = glyphs.minOf { row -> ((width - row.size * least) / row.sum()).coerceAtMost(1f) }

    private val centers = glyphs.map { row ->
        val gap = ((width - row.sum() * shrink) / row.size).coerceAtMost(widest)
        var edge = (width - row.sum() * shrink - gap * row.size) / 2
        row.map { glyph -> (edge + (glyph * shrink + gap) / 2).also { edge += glyph * shrink + gap } }
    }

    fun center(row: Int, i: Int) = Offset(centers[row][i].let { if (rows[row][0].isArabicSection) width - it else it }, tall * (row + .5f))

    /** أقرب حرف إلى الإصبع ولو خرج عن السطح. */
    fun at(finger: Offset): Pair<Int, Int> {
        val row = floor(finger.y / tall).toInt().coerceIn(rows.indices)
        return row to rows[row].indices.minBy { abs(center(row, it).x - finger.x) }
    }
}

/**
 * حروف الأقسام بدل البحث: أول لمسة تختار، والإصبع يمر عليها فترتفع تحته كموجة، ومع كل حرف [onPick] ونقرة خفيفة.
 * [picked] الحرف الباقي بعد رفع الإصبع، و[onAt] وسطه من يسار السطح. و[bubble] زجاج فقاعة تُظهر الحرف فوق الإصبع، ولا يُعطى داخل بطاقة زجاجية.
 */
@Composable
fun Letters(sections: List<Char>, ink: GlassInk, modifier: Modifier = Modifier, picked: () -> Char? = { null }, bubble: GlassSource? = null, onAt: (Float) -> Unit = {}, onPick: (Char) -> Unit) {
    val rows = remember(sections) { letterRows(sections) }
    if (sections.size < 2) return
    val view = LocalView.current
    val pick by rememberUpdatedState(onPick)
    var finger by remember { mutableStateOf(Offset.Zero) }
    var held by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val press = remember { Animatable(0f) }
    LaunchedEffect(held != null) { press.animateTo(if (held != null) 1f else 0f, spring(dampingRatio = .75f, stiffness = 520f)) }
    FixedHeight {
        BoxWithConstraints(modifier.fillMaxWidth().height(LETTER_ROW * rows.size), contentAlignment = AbsoluteAlignment.TopLeft) {
            val density = LocalDensity.current
            val measurer = rememberTextMeasurer()
            val type = MaterialTheme.typography.labelLarge.copy(fontSize = 16.sp, lineHeight = 20.sp)
            val places = remember(rows, maxWidth, density, type) {
                val glyphs = rows.map { row -> row.map { measurer.measure(it.shown, type, density = density).size.width.toFloat() } }
                with(density) { LetterPlaces(rows, glyphs, maxWidth.toPx(), LETTER_ROW.toPx(), LEAST_GAP.toPx(), WIDEST_GAP.toPx()) }
            }
            Box(
                Modifier.fillMaxWidth().height(LETTER_ROW * rows.size).pointerInput(places) {
                    awaitEachGesture {
                        fun touch(at: Offset) {
                            finger = at
                            val now = places.at(at)
                            if (now == held) return
                            held = now
                            onAt(places.center(now.first, now.second).x)
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            pick(rows[now.first][now.second])
                        }
                        val down = awaitFirstDown()
                        down.consume()
                        try {
                            touch(down.position)
                            do {
                                val event = awaitPointerEvent()
                                event.changes.forEach { it.consume() }
                                event.changes.find { it.id == down.id }?.let { touch(it.position) }
                            } while (event.changes.any { it.pressed })
                        } finally {
                            held = null
                        }
                    }
                },
            )
            for ((row, letters) in rows.withIndex()) for ((i, letter) in letters.withIndex()) {
                val center = places.center(row, i)
                Box(
                    Modifier
                        .graphicsLayer {
                            val off = center - finger
                            val near = press.value * exp(-(off.x / WAVE.toPx()).let { it * it } - (off.y / LETTER_ROW.toPx()).let { it * it })
                            translationX = center.x - this.size.width / 2
                            translationY = center.y - this.size.height / 2 - 8.dp.toPx() * near
                            scaleX = 1 + .6f * near
                            scaleY = scaleX
                            alpha = picked().let { if (it == null || it == letter) 1f else .5f + .5f * near.coerceIn(0f, 1f) }
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                        }
                        .size(LETTER_ROW)
                        .semantics { onClick(letter.shown) { onAt(center.x); pick(letter); true } },
                    Alignment.Center,
                ) { Text(letter.shown, color = ink.color, style = type.copy(fontSize = type.fontSize * places.shrink), maxLines = 1, softWrap = false) }
            }
            if (bubble != null) Bubble(held, { press.value }, rows, places, with(density) { maxWidth.toPx() }, bubble)
        }
    }
}

/** الحرف كبيرًا فوق الإصبع الذي يغطيه. */
@Composable
private fun Bubble(held: Pair<Int, Int>?, grown: () -> Float, rows: List<List<Char>>, places: LetterPlaces, width: Float, glass: GlassSource) {
    var last by remember(places) { mutableStateOf(0 to 0) }
    if (held != null) last = held
    val shows by remember { derivedStateOf { grown() > .01f } }
    if (!shows) return
    val ink = rememberGlassInk(glass)
    val slide = animateFloatAsState(places.center(last.first, last.second).x, spring(dampingRatio = .8f, stiffness = 900f), label = "slide")
    Box(
        Modifier
            .graphicsLayer {
                translationX = (slide.value - size.width / 2).coerceIn(0f, width - size.width)
                translationY = -size.height - 18.dp.toPx()
                scaleX = grown()
                scaleY = scaleX
                transformOrigin = TransformOrigin(.5f, 1f)
            }
            .size(BUBBLE)
            .glass(glass, BUBBLE / 2, ink),
        Alignment.Center,
    ) { Text(rows[last.first][last.second].shown, color = ink.color, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 28.sp)) }
}
