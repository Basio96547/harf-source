package app.harf.launcher

import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * الخلفية مموّهة سلفًا، مرة لكل درجة. فالزجاج الذي ليس خلفه غيرها يأخذ لونه منها مباشرة،
 * ولا يموّه المعالج ما خلف كل بطاقة ومفتاح من جديد مع كل حركة إصبع.
 */
class Soft(private val image: Bitmap) {
    private val made = mutableStateMapOf<Int, Bitmap>()
    private val asked = mutableSetOf<Int>()

    /** [blur] ببكسلات الصورة. null حتى تجهز، ويُعاد رسم من طلبها حينها. من الخيط الرئيسي وحده. */
    fun at(blur: Float): Bitmap? {
        val step = blur.roundToInt()
        made[step]?.let { return it }
        if (asked.add(step)) work.launch { made[step] = image.softened(step.toFloat()).also(Bitmap::prepareToDraw) }
        return null
    }

    private companion object {
        val work = CoroutineScope(Dispatchers.Default.limitedParallelism(1))
    }
}

/** كتمويه [android.graphics.RenderEffect] بنصف القطر نفسه، في صورة أصغر: ما ضاع من تفاصيلها كان سيضيع بالتمويه. */
internal fun Bitmap.softened(radius: Float): Bitmap {
    val spread = radius * .57735f + .5f
    var small = this
    var times = 1
    while (times * 2 * SHARPEST <= spread && minOf(small.width, small.height) > 8) {
        small = small.scale(small.width / 2, small.height / 2)
        times *= 2
    }
    val sigma = spread / times
    val reach = ceil(sigma * 2.6f).toInt()
    val weights = FloatArray(reach * 2 + 1) { val d = (it - reach) / sigma; exp(-d * d / 2) }
    val sum = weights.sum()
    for (i in weights.indices) weights[i] /= sum

    val (w, h) = small.width to small.height
    var from = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
    var to = IntArray(w * h)
    for (across in listOf(true, false)) {
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0f
            var g = 0f
            var b = 0f
            for (i in weights.indices) {
                val pixel = if (across) from[y * w + (x + i - reach).coerceIn(0, w - 1)] else from[(y + i - reach).coerceIn(0, h - 1) * w + x]
                r += (pixel shr 16 and 255) * weights[i]
                g += (pixel shr 8 and 255) * weights[i]
                b += (pixel and 255) * weights[i]
            }
            to[y * w + x] = 255 shl 24 or (r.roundToInt() shl 16) or (g.roundToInt() shl 8) or b.roundToInt()
        }
        from = to.also { to = from }
    }
    return createBitmap(w, h).also { it.setPixels(from, 0, w, 0, 0, w, h) }
}

/** أقل انتشار للتمويه ببكسلات الصورة الصغيرة، فلا تظهر مربعاتها حين تُكبَّر. */
private const val SHARPEST = 1.7f
