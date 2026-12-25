package app.harf.launcher

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner

/** متى تبقى اللوحة المخفية مبنية، ومتى تحل محلها نسخة جديدة. */
class PanelCopy {
    var ready by mutableStateOf(false)
        private set
    /** تغيّره يبني اللوحة من جديد. */
    var copy by mutableIntStateOf(0)
        private set
    private var old = false

    /** تُركت الرئيسية. ما كانت مفتوحة حينها تبقى نفسها ولو طُويت، وإلا هُدمت في أول إطارات الرجوع. */
    fun left(shown: Boolean) {
        if (shown) ready = true
        old = ready
    }

    /** فوق الرئيسية شيء آخر. ومن يسحب اللوحة قبل أن تُجدَّد يأخذها جديدة. */
    fun busy(shown: Boolean) {
        if (shown) renew()
        old = false
        ready = false
    }

    /** سكنت الرئيسية. */
    fun rested() {
        renew()
        ready = true
    }

    private fun renew() {
        if (old) copy++
        old = false
    }
}

/**
 * دورة حياة اللوحة الباقية: لا يصلها التوقف المؤقت، وتقف عند أول توقف. وإلا عادت أسئلتها للنظام
 * (المفاتيح والمقابض) مع أول إطارات الرجوع، وهي نسخة ستُستبدل قبل أن تُرى.
 */
@Composable
fun UntilStopped(content: @Composable () -> Unit) {
    val parent = LocalLifecycleOwner.current
    val held = remember { Held() }
    DisposableEffect(parent) {
        val follow = LifecycleEventObserver { _, event -> held.follow(event) }
        parent.lifecycle.addObserver(follow)
        onDispose { parent.lifecycle.removeObserver(follow) }
    }
    CompositionLocalProvider(LocalLifecycleOwner provides held, content = content)
}

private class Held : LifecycleOwner {
    override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.CREATED }
    private var stopped = false

    fun follow(event: Lifecycle.Event) {
        if (stopped || event == Lifecycle.Event.ON_PAUSE) return
        lifecycle.handleLifecycleEvent(event)
        stopped = event == Lifecycle.Event.ON_STOP
    }
}
