package app.harf.launcher

import android.graphics.Rect
import android.view.CompositionSamplingListener
import android.view.SurfaceControl
import java.util.concurrent.Executor

/** إضاءة جزء من الشاشة كما يقيسها النظام لمقبض الإيماءات: رقم واحد، لا صورة. يعمل في [ShellService] وحدها. */
class LightUnder(private val area: Rect, private val onLight: (Float) -> Unit) : CompositionSamplingListener(Executor(Runnable::run)) {
    private fun method(name: String, vararg takes: Class<*>) = CompositionSamplingListener::class.java.getMethod(name, CompositionSamplingListener::class.java, *takes)

    fun start() { method("register", Int::class.java, SurfaceControl::class.java, Rect::class.java).invoke(null, this, 0, null, area) }
    fun stop() { method("unregister").invoke(null, this) }

    override fun onSampleCollected(medianLuma: Float) = onLight(medianLuma)
}
