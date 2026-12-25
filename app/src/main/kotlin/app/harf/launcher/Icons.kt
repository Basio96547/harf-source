package app.harf.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

private fun IconShape.path(size: Float) = when (this) {
    IconShape.Circle -> Path().apply { addOval(0f, 0f, size, size, Path.Direction.CW) }
    IconShape.Rounded -> Path().apply { addRoundRect(0f, 0f, size, size, size * .2f, size * .2f, Path.Direction.CW) }
    else -> squircle(size)
}

/** حافة سامسونج المستمرة الانحناء، وليست مربعًا بزوايا دائرية. */
private fun squircle(size: Float) = Path().apply {
    val r = size / 2
    fun axis(v: Double) = (r + r * sign(v) * abs(v).pow(2 / 4.6)).toFloat()
    for (i in 0 until 180) {
        val a = 2 * PI * i / 180
        if (i == 0) moveTo(axis(cos(a)), axis(sin(a))) else lineTo(axis(cos(a)), axis(sin(a)))
    }
    close()
}

/** الأيقونة كما صممها تطبيقها، بلا أي تأثير. يوحّد الشكل وحده. */
fun appIcon(icon: Drawable, size: Int, shape: IconShape): Bitmap {
    // المتكيّفة يقصّها النظام بشكل الجوال، وغيرها يبقى بحدوده.
    if (shape == IconShape.Original) return icon.toBitmap(size, size)
    val out = createBitmap(size, size)
    val canvas = Canvas(out)
    val s = size.toFloat()

    if (icon is AdaptiveIconDrawable) {
        // طبقات الأيقونة أكبر من إطارها المرئي بمقدار الربع من كل جهة.
        val extra = (size * AdaptiveIconDrawable.getExtraInsetFraction()).toInt()
        for (layer in listOfNotNull(icon.background, icon.foreground)) {
            layer.setBounds(-extra, -extra, size + extra, size + extra)
            layer.draw(canvas)
        }
    } else {
        val raw = icon.toBitmap(size, size)
        val near = (size * .06f).toInt()
        val mid = size / 2
        val fillsFrame = listOf(near to mid, size - 1 - near to mid, mid to near, mid to size - 1 - near)
            .all { (x, y) -> Color.alpha(raw.getPixel(x, y)) > 200 }
        if (fillsFrame) canvas.drawBitmap(raw, 0f, 0f, null)
        else {
            canvas.drawColor(0xFFF3F5F9.toInt())
            canvas.drawBitmap(icon.toBitmap((size * .84f).toInt(), (size * .84f).toInt()), s * .08f, s * .08f, null)
        }
    }

    val edge = shape.path(s)
    // قص بحافة ناعمة: clipPath على canvas برمجي يترك حافة مسننة.
    edge.fillType = Path.FillType.INVERSE_WINDING
    canvas.drawPath(edge, Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
    return out
}
