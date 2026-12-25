package app.harf.launcher

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.unit.dp

/** بطاقة أسفل الشاشة فوق أي تطبيق، وفوق لوحة المفاتيح إن فُتحت. ما حولها هو التطبيق كما هو، والضغط عليه يطويها. */
abstract class CardActivity : ComponentActivity() {
    protected val harf get() = application as Harf

    @Composable
    abstract fun Card(glass: GlassSource, close: () -> Unit)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (harf.safe) return finish()
        stillWindow()
        if (harf.vm.apps == null) harf.vm.load()
        if (savedInstanceState == null) harf.look(Takeover.front)
        setContent {
            val backdrop = harf.settled(remember { harf.behind }) ?: return@setContent
            LaunchedEffect(backdrop.light) { enableEdgeToEdge(backdrop.light) }
            HarfTheme(backdrop.light, harf.vm.solidGlass) { CardScreen(backdrop, ::finish) { glass, close -> Card(glass, close) } }
        }
    }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        harf.forget()
        finish()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CardScreen(backdrop: Backdrop, onClosed: () -> Unit, card: @Composable (glass: GlassSource, close: () -> Unit) -> Unit) {
    val sheet = rememberSheet(onClosed)
    val away = with(LocalDensity.current) { 90.dp.toPx() }
    sheet.travel = away
    val glass = rememberGlassSource(backdrop, { Offset.Zero }, { 0f }) { sheet.down.value }
    Box(Modifier.fillMaxSize().preferredFrameRate(FrameRateCategory.High).pulls(sheet).pointerInput(Unit) { detectTapGestures { sheet.close() } }) {
        // كنافذة الإشعار: ما خلفها لا يُرسم، بل ينكسر جزؤه الذي تحت الزجاج.
        BackdropImage(backdrop, Modifier.graphicsLayer { alpha = 0f }.glassSource(glass), { Offset.Zero }) { 0f }
        Box(
            Modifier.align(Alignment.BottomCenter).imePadding().windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility).padding(horizontal = 12.dp, vertical = 14.dp).widthIn(max = 480.dp)
                .graphicsLayer {
                    translationY = sheet.down.value * away
                    alpha = ((1 - sheet.down.value) * 1.6f).coerceIn(0f, 1f)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .pointerInput(Unit) { detectTapGestures {} },
        ) { card(glass, sheet::close) }
    }
}
