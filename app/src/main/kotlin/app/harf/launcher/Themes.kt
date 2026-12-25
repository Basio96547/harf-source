package app.harf.launcher

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import java.io.IOException
import java.util.SplittableRandom
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** عرض الصورة الذي تُحسب به [Theme.land]، مهما كان مقاسها. */
private const val LAND = 1080f
/** سماكة الطبقة الواحدة. */
private const val STEP = 74f

/**
 * خلفية وشكل أيقونات معها. كلها طبقات متراصة كخلفية حرف الأصلية، تُرسم على الجوال من [land] و[layers].
 * [land] بُعد كل نقطة عن أعلى طبقة، و[layers] ألوانها من الأعلى إلى الأعمق، و[calm] هدوء أعلى الشاشة خلف الساعة.
 */
enum class Theme(val label: String, val icons: IconShape, private val calm: Float, private val layers: IntArray, private val land: (Float, Float) -> Float) {
    /** مرسومة سلفًا في `backdrop.webp`. */
    Letter("الأصلية", IconShape.Squircle, 0f, intArrayOf(), { _, _ -> 0f }),
    Sea(
        "بحر", IconShape.Circle, .35f,
        intArrayOf(0xF4E8CE, 0xC4E2D2, 0x80CCC6, 0x3EAAB2, 0x18809A, 0x0C5C7E, 0x083E60, 0x072A48, 0x061C34),
        { x, y -> 760 - y * .36f + 80 * sin(x / 260 + y / 900) + 46 * sin(x / 150 - y / 420 + 1) + 60 * sin(y / 330) },
    ),
    Dunes(
        "كثبان", IconShape.Rounded, .25f,
        intArrayOf(0xFAE2BA, 0xF0C692, 0xE2A46C, 0xCE8252, 0xB26242, 0x924A3A, 0x703836, 0x522C32, 0x3C222C),
        { x, y -> 740 - y * .3f + 95 * sin(x / 300 + .6f + y / 1400) + 38 * sin(x / 130 + y / 700 + 2) + 30 * sin(y / 260) },
    ),
    Valley(
        "وادي", IconShape.Squircle, .35f,
        intArrayOf(0xE2E8C4, 0xBCCE94, 0x8EB06E, 0x629058, 0x3E704A, 0x265440, 0x183E36, 0x102C2A, 0x0B2021),
        { x, y -> 150 + hypot(x - 880, (y - 1650) * .8f) * .42f + 44 * sin(x / 170 + y / 310) + 30 * sin(y / 190 - x / 400) },
    ),
    Night(
        "ليل", IconShape.Circle, .3f,
        intArrayOf(0x5C6882, 0x46526C, 0x343E56, 0x262F44, 0x1B2335, 0x131A29, 0x0E131F, 0x0A0E17, 0x070A11),
        { x, y -> 60 + hypot(x - 120, (y - 2100) * .75f) * .4f + 50 * sin(x / 240 - y / 330) + 24 * sin(x / 110 + y / 280) },
    ),
    Snow(
        "ثلج", IconShape.Rounded, 0f,
        intArrayOf(0xFFFFFF, 0xF6F9FC, 0xECF2F8, 0xE1EAF3, 0xD4E0EC, 0xC7D5E4, 0xBACADC, 0xAEBFD4),
        { x, y -> 640 - y * .22f + 90 * sin(x / 330 - y / 800) + 40 * sin(x / 170 + y / 500 + 1) + 50 * sin(y / 400) },
    ),
    Rose(
        "ورد", IconShape.Circle, 0f,
        intArrayOf(0xFFECE2, 0xFCD6CC, 0xF4BAB2, 0xE69896, 0xD0747C, 0xB25466, 0x8E3C54, 0x6A2C44, 0x4A2036),
        { x, y -> 120 + hypot((x - 300) * .9f, (y - 700) * .62f) * .42f + 46 * sin(x / 210 + y / 270) + 26 * sin(y / 170 - x / 300) },
    );

    /** أربعة أجزاء معًا، لأن حساب ملايين النقاط واحدًا بعد الآخر يُنتظر. */
    suspend fun paint(width: Int, height: Int): Bitmap = withContext(Dispatchers.Default) {
        val pixels = IntArray(width * height)
        val part = height / 4 + 1
        coroutineScope { for (from in 0 until height step part) launch { paint(pixels, width, height, from until minOf(from + part, height)) } }
        createBitmap(width, height).apply { setPixels(pixels, 0, width, 0, 0, width, height) }
    }

    internal fun paint(pixels: IntArray, width: Int, height: Int, rows: IntRange) {
        val unit = LAND / width
        val tall = height * unit
        val colors = Array(layers.size) { i -> FloatArray(3) { c -> ((layers[i] shr (16 - 8 * c) and 0xFF) / 255f).pow(2.2f) } }
        fun row(y: Int) = FloatArray(width + 1) { x -> land(x * unit, y * unit) }
        var here = row(rows.first)
        val color = FloatArray(3)
        val under = FloatArray(3)
        for (y in rows) {
            val next = row(y + 1)
            val grain = SplittableRandom(y.toLong())
            val quiet = 1 - calm * ((.34f - y * unit / tall) / .34f).coerceIn(0f, 1f).pow(1.2f)
            for (x in 0 until width) {
                val slopeX = (here[x + 1] - here[x]) / unit
                val slopeY = (next[x] - here[x]) / unit
                val steep = hypot(slopeX, slopeY)
                // الضوء من أعلى اليمين كضوء الزجاج، ويهدأ حيث تنبسط الطبقة.
                val lit = -(slopeX * .5f + slopeY * .86f) / (steep + .06f)
                val depth = here[x] / STEP
                val layer = floor(depth).toInt()
                shade(colors, layer, depth - layer, lit, color)
                // عرض الحافة بكسل واحد مهما كان المقاس، فلا تتسنن.
                val soft = (depth - layer) * STEP / (steep * unit + 1e-4f)
                if (soft < 1f) {
                    shade(colors, layer - 1, 1f, lit, under)
                    for (c in 0..2) color[c] = under[c] + (color[c] - under[c]) * soft
                }
                // حبيبات خفيفة تمنع تدرّج الألوان أن يظهر خطوطًا.
                val noise = grain.nextInt(5) + grain.nextInt(5) - 4
                var argb = 0xFF
                for (c in 0..2) argb = argb shl 8 or ((color[c] * quiet).coerceIn(0f, 1f).pow(1 / 2.2f) * 255 + noise).toInt().coerceIn(0, 255)
                pixels[y * width + x] = argb
            }
            here = next
        }
    }

    /** [within] من 0 تحت حافة الطبقة التي فوقها، إلى 1 عند حافتها هي. */
    private fun shade(colors: Array<FloatArray>, layer: Int, within: Float, lit: Float, into: FloatArray) {
        val last = colors.lastIndex
        // ما فوق أعلى طبقة وما تحت أعمقها سطح منبسط بلا حافة.
        val at = when {
            layer < -1 -> .4f
            layer < 0 -> within.coerceAtLeast(.4f)
            layer > last -> .6f
            layer == last -> within.coerceAtMost(.6f)
            else -> within
        }
        val own = colors[layer.coerceIn(0, last)]
        val deeper = colors[(layer + 1).coerceIn(0, last)]
        val shadow = 1 - .62f * exp(-at * STEP / 16)
        val rim = .38f * exp((at - 1) * STEP / 4) * (lit * .5f + .5f).coerceIn(0f, 1f)
        for (c in 0..2) {
            val body = (own[c] * (1 - .35f * at) + deeper[c] * .35f * at) * shadow
            into[c] = (body + rim * (.25f + body)) * (1 + .22f * lit)
        }
    }
}

private const val PREVIEW = 270

/** صورة صغيرة للثيم، أو لصورته هو إن كان null. */
suspend fun LauncherViewModel.preview(theme: Theme?): ImageBitmap? = withContext(Dispatchers.IO) {
    if (theme != null && theme != Theme.Letter) return@withContext theme.paint(PREVIEW, PREVIEW * 13 / 6).asImageBitmap()
    val resources = getApplication<Harf>().resources
    try {
        ImageDecoder.decodeBitmap(if (theme == null) ImageDecoder.createSource(photoFile) else ImageDecoder.createSource(resources, R.drawable.backdrop)) { decoder, info, _ ->
            decoder.setTargetSize(PREVIEW, (info.size.height * PREVIEW / info.size.width).coerceAtLeast(1))
        }.asImageBitmap()
    } catch (_: IOException) {
        null
    }
}
