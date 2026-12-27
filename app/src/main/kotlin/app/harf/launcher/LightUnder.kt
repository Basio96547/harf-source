package app.harf.launcher

import android.graphics.Rect
import android.view.CompositionSamplingListener
import android.view.SurfaceControl
import java.util.concurrent.Executor

/** ما بين الحدين يُبقي [was] كما هو، فلا يتقلب اللون فوق صورة متوسطة. */
fun isLight(level: Float, was: Boolean?) = if (level > .55f) true else if (level < .45f) false else was ?: (level > .5f)

/**
 * هل جزء الشاشة فاتح، كما يقيسه النظام لمقبض الإيماءات: رقم واحد، لا صورة. يعمل في [ShellService] وحدها.
 * يصل القياس حتى عشر مرات في الثانية ما دام شيء يتحرك على الشاشة، فلا يُخبر حرف إلا حين يتغيّر الجواب.
 */
class LightUnder(private val area: Rect, private val onLight: (Boolean) -> Unit) : CompositionSamplingListener(Executor(Runnable::run)) {
    private var light: Boolean? = null

    private fun method(name: String, vararg takes: Class<*>) = CompositionSamplingListener::class.java.getMethod(name, CompositionSamplingListener::class.java, *takes)

    fun start() { method("register", Int::class.java, SurfaceControl::class.java, Rect::class.java).invoke(null, this, 0, null, area) }
    fun stop() { method("unregister").invoke(null, this) }

    override fun onSampleCollected(medianLuma: Float) {
        val now = isLight(medianLuma, light)
        if (now == light) return
        light = now
        onLight(now)
    }
}
