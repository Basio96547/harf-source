package app.harf.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.util.lerp
import kotlin.math.abs
import kotlin.math.exp

/** ما انتهت إليه سحبة من أسفل الشاشة. [Older] و[Newer]: انزلاق على الحافة بين آخر التطبيقات. */
enum class SwipeEnd { Stay, Home, Recents, Older, Newer }

/** يفهم سحبة واحدة من أسفل الشاشة. القياسات بوحدة dp والزمن بالميلي ثانية، ولا يعرف شيئًا عن النوافذ. */
class SwipeUp(private val tall: Float) {
    private class Spot(val x: Float, val y: Float, val at: Long)

    private val trail = ArrayDeque<Spot>()
    private var from = Spot(0f, 0f, 0)
    var rise = 0f
        private set
    var side = 0f
        private set
    /** تجاوز الإصبع ما قد يكون لمسة عابرة. */
    var moving = false
        private set

    fun down(x: Float, y: Float, at: Long) {
        from = Spot(x, y, at)
        trail.clear()
        trail += from
        rise = 0f
        side = 0f
        moving = false
    }

    fun move(x: Float, y: Float, at: Long) {
        trail += Spot(x, y, at)
        while (trail.size > 2 && at - trail[1].at > STILL_MS) trail.removeFirst()
        rise = from.y - y
        side = x - from.x
        if (rise > START || abs(side) > START * 2) moving = true
    }

    /** أوقف إصبعه بعيدًا عن الحافة. الإصبع الساكن لا يرسل شيئًا، فيُسأل عنه بعد [STILL_MS] من آخر حركة. */
    fun paused(now: Long): Boolean {
        val last = trail.last()
        val before = trail.lastOrNull { now - it.at >= STILL_MS } ?: return false
        return moving && rise > PAUSE_RISE && rise > abs(side) && abs(last.x - before.x) + abs(last.y - before.y) < STILL
    }

    /** موضع الرفع يُحسب: نقرة خاطفة والجوال مشغول قد يصل أولها وآخرها فقط. */
    fun up(x: Float, y: Float, now: Long): SwipeEnd {
        move(x, y, now)
        val last = trail.last()
        val first = trail.firstOrNull { it !== last && now - it.at <= SPEED_MS } ?: trail[trail.lastIndex - 1]
        val time = (now - first.at).coerceAtLeast(1)
        val up = (first.y - last.y) / time
        val across = (last.x - first.x) / time
        return when {
            !moving || up < -FLING / 2 -> SwipeEnd.Stay
            abs(side) > rise * 1.2f && (abs(side) > ACROSS || abs(across) > FLING) -> if (side > 0) SwipeEnd.Older else SwipeEnd.Newer
            up > FLING || rise > tall * FAR_ENOUGH -> SwipeEnd.Home
            else -> SwipeEnd.Stay
        }
    }

    companion object {
        const val STILL_MS = 110L
        private const val SPEED_MS = 60L
        private const val START = 8f
        private const val STILL = 5f
        private const val PAUSE_RISE = 56f
        private const val ACROSS = 72f
        /** dp في الميلي ثانية. */
        private const val FLING = .35f
        private const val FAR_ENOUGH = .16f
    }
}

/** كم يصغر التطبيق مع الإصبع، من عرض الشاشة. */
private const val SMALLEST = .52f
private const val CARD_CORNER_DP = 34

/**
 * التطبيق وهو يصغر تحت الإصبع فوق خلفيتنا، ثم يعود إلى أيقونته أو إلى مكانه. نافذة تُرسم ولا تُلمس.
 * صورة التطبيق تصل بعد لحظة، وقبلها لا يُرسم شيء فيبقى هو نفسه ظاهرًا.
 */
@SuppressLint("ViewConstructor")
class SwipeStage(context: Context, private val backdrop: Bitmap, private val onGone: () -> Unit) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val card = RectF()
    private val fit = Matrix()
    private var picture: Bitmap? = null
    private var shader: BitmapShader? = null

    /** ما يلحق به المرسوم: 1 على الشاشة كلها. */
    private var wanted = Rect.Zero
    private var shown = Rect.Zero
    private var veil = 0f
    private var wantedVeil = 1f
    private var fade = 1f
    private var wantedFade = 1f
    private var speed = FOLLOW
    private var ending = false
    private var last = 0L

    fun show(picture: Bitmap) {
        this.picture = picture
        shader = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        veil = 1f
        postInvalidateOnAnimation()
    }

    /** [rise] و[side] بالبكسل. */
    fun follow(rise: Float, side: Float) {
        if (width == 0) return
        val scale = lerp(1f, SMALLEST, 1 - exp(-1.6f * rise.coerceAtLeast(0f) / height))
        val wide = width * scale
        val tall = height * scale
        val left = (width - wide) / 2 + side * .8f
        // يرتفع أسفله مع الإصبع.
        val bottom = height - rise.coerceAtLeast(0f) * .62f
        wanted = Rect(left, bottom - tall, left + wide, bottom)
        postInvalidateOnAnimation()
    }

    /** يكبر عائدًا إلى الشاشة. */
    fun stay() = end(Rect(0f, 0f, width.toFloat(), height.toFloat()), fades = false)

    /** يصغر إلى [icon]، أو يذوب في مكانه إن لم تكن له أيقونة على الصفحة. */
    fun home(icon: Rect?) = end(icon ?: shown.shrunk(.6f).translate(0f, -height * .06f), fades = true)

    /** يستقر حيث بطاقته في شاشة آخر التطبيقات، ريثما تظهر تحته. */
    fun recents() = end(Rect(0f, 0f, width.toFloat(), height.toFloat()).shrunk(RECENTS_CARD), fades = true)

    /** يخرج من الجانب، [way] 1 يمينًا. */
    fun aside(way: Int) = end(shown.translate(way * width * 1.1f, 0f), fades = true)

    /** ظهر ما تحتها، فتزول. وقبل ذلك يُرى التطبيق القديم خلفها. */
    fun reveal() { if (ending) postDelayed({ revealed = true; postInvalidateOnAnimation() }, DRAWN_MS) }

    private var revealed = false

    private fun end(to: Rect, fades: Boolean) {
        if (ending) return
        ending = true
        wanted = to
        speed = SETTLE
        if (fades) { wantedVeil = 0f; wantedFade = 0f; postDelayed({ revealed = true; postInvalidateOnAnimation() }, PATIENCE_MS) }
        if (picture == null || width == 0) post(onGone) else postInvalidateOnAnimation()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        shown = Rect(0f, 0f, w.toFloat(), h.toFloat())
        if (wanted == Rect.Zero) wanted = shown
    }

    override fun onDraw(canvas: Canvas) {
        val shader = shader ?: return
        val picture = picture ?: return
        val now = drawingTime
        val step = if (last == 0L) 0f else 1 - exp(-(now - last).coerceAtMost(LONGEST_FRAME) / speed)
        last = now
        shown = lerp(shown, wanted, step)
        if (revealed) {
            veil = lerp(veil, wantedVeil, step)
            fade = lerp(fade, wantedFade, step)
        }

        val cover = maxOf(width / backdrop.width.toFloat(), height / backdrop.height.toFloat()) * BACKDROP_SCALE
        fit.setScale(cover, cover)
        fit.postTranslate((width - backdrop.width * cover) / 2, (height - backdrop.height * cover) / 2)
        paint.shader = null
        paint.alpha = (veil * 255).toInt().coerceIn(0, 255)
        canvas.drawBitmap(backdrop, fit, paint)

        card.set(shown.left, shown.top, shown.right, shown.bottom)
        // الصورة بعرض البطاقة من أعلاها، فإن صارت مربعة كالأيقونة قُص أسفلها ولم تُضغط.
        val scale = shown.width / picture.width
        fit.setScale(scale, scale)
        fit.postTranslate(shown.left, shown.top)
        shader.setLocalMatrix(fit)
        paint.shader = shader
        paint.alpha = (fade * 255).toInt().coerceIn(0, 255)
        val small = 1 - shown.width / width
        val round = minOf(CARD_CORNER_DP * density * (small * 6).coerceIn(0f, 1f), shown.minDimension * .29f)
        canvas.drawRoundRect(card, round, round, paint)

        val still = abs(shown.left - wanted.left) + abs(shown.width - wanted.width) + abs(shown.top - wanted.top) < 2f
        if (ending && (wantedFade == 1f && still || fade < .02f)) post(onGone)
        else if (!still || revealed) postInvalidateOnAnimation()
    }

    private fun Rect.shrunk(by: Float) = Rect(center.x - width * by / 2, center.y - height * by / 2, center.x + width * by / 2, center.y + height * by / 2)

    private companion object {
        /** الرسم يتوقف حين تسكن البطاقة، فما مضى أثناءه لا يُحسب قفزة. */
        const val LONGEST_FRAME = 32L
        /** أزمنة اللحاق بالميلي ثانية. */
        const val FOLLOW = 38f
        const val SETTLE = 70f
        const val RECENTS_CARD = .68f
        /** بين إعلان الشاشة الجديدة ورسم أول إطار لها. */
        const val DRAWN_MS = 50L
        /** أطول انتظار إن لم تعلن. */
        const val PATIENCE_MS = 700L
    }
}

/** الشريط الشفاف أسفل الشاشة الذي تبدأ منه السحبة، وعليه مقبض إيماءات النظام الذي اختفى مع منعها. */
@SuppressLint("ViewConstructor")
class SwipeEdge(context: Context, private val act: Act) : View(context) {
    /** ما تفعله السحبة. كلها على الخيط الرئيسي. */
    interface Act {
        /** false إن كان التطبيق يملأ الشاشة ولم يُنبَّه بعد، فتُترك هذه السحبة. */
        fun begins(): Boolean
        fun moves(rise: Float, side: Float)
        fun ends(how: SwipeEnd)
        /** أخذ النظام اللمسة: لم يُمنع. */
        fun taken()
    }

    private val density = resources.displayMetrics.density
    private val swipe = SwipeUp(resources.displayMetrics.heightPixels / density)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    // عند سامسونج يخفيه المستخدم من إعدادات التنقل.
    private val handle = Settings.Global.getInt(context.contentResolver, "navigation_bar_gesture_hint", 1) != 0
    private var done = false
    /** فوق فيديو أو لعبة لا يُرسم المقبض. */
    var bare = false
        set(new) { if (field != new) { field = new; invalidate() } }
    private var lookAt = 0L
    /** إن تأخر الخيط فقد تكون حركات وصلت ولم تُقرأ بعد، فلا يُظن الإصبع ساكنًا. */
    private val look = Runnable { val now = SystemClock.uptimeMillis(); if (now - lookAt > LATE_MS) lookLater() else pause(now) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.rawX / density
        val y = event.rawY / density
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { swipe.down(x, y, event.eventTime); done = !act.begins() }
            MotionEvent.ACTION_MOVE -> if (!done) {
                swipe.move(x, y, event.eventTime)
                if (swipe.moving) {
                    act.moves(swipe.rise * density, swipe.side * density)
                    lookLater()
                    pause(event.eventTime)
                }
            }
            MotionEvent.ACTION_UP -> { removeCallbacks(look); if (!done) finish(swipe.up(x, y, event.eventTime)) }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(look); if (!done) { finish(SwipeEnd.Stay); act.taken() } }
        }
        return true
    }

    private fun lookLater() {
        removeCallbacks(look)
        lookAt = SystemClock.uptimeMillis() + SwipeUp.STILL_MS + 10
        postDelayed(look, SwipeUp.STILL_MS + 10)
    }

    private fun pause(now: Long) {
        if (done || !swipe.paused(now)) return
        performHapticFeedback(HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE)
        finish(SwipeEnd.Recents)
    }

    private fun finish(how: SwipeEnd) {
        done = true
        act.ends(how)
    }

    override fun onDraw(canvas: Canvas) {
        if (!handle || bare || height < 10 * density) return
        val wide = 108 * density
        val tall = 4 * density
        val left = (width - wide) / 2
        val top = (height - tall) / 2
        // لا يعرف حرف ما تحته من التطبيق، فلون يُرى فوق الفاتح والداكن.
        paint.color = 0xB3808080.toInt()
        canvas.drawRoundRect(left, top, left + wide, top + tall, tall / 2, tall / 2, paint)
    }

    private companion object { const val LATE_MS = 32L }
}
