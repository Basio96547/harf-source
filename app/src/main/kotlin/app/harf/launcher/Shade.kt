package app.harf.launcher

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * لوحة حرف فوق أي تطبيق، يفتحها شريط [Takeover]. التطبيق يبقى تحتها كما هو ويظهر مموّهًا خلفها، ويعود حين تُطوى.
 * شريط الحالة هنا هو شريط النظام، لأن إخفاءه يحرّك ما في التطبيق تحتها.
 */
class ShadeActivity : ComponentActivity() {
    companion object {
        /** مفتاح إشعار يُرد عليه فور الفتح. */
        const val REPLY_TO = "replyTo"
    }

    private val harf get() = application as Harf
    private var replyTo by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (harf.safe) return finish()
        Frames.watch(this) { Move.Shade }
        stillWindow()
        replyTo = intent.getStringExtra(REPLY_TO)
        if (harf.vm.apps == null) harf.vm.load()
        setContent {
            LaunchedEffect(Unit) {
                snapshotFlow { harf.shade.closed }.first { it }
                finish()
            }
            val backdrop = harf.settled(remember { harf.behind }) ?: return@setContent
            LaunchedEffect(backdrop.light) { enableEdgeToEdge(backdrop.light) }
            HarfTheme(backdrop.light, harf.vm.solidGlass) { key(replyTo) { Shade(harf.vm, backdrop, harf.shade, replyTo) } }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        replyTo = intent.getStringExtra(REPLY_TO)
    }

    override fun onResume() {
        super.onResume()
        // أسئلة للنظام لا يحتاجها أول إطار من السحبة.
        lifecycleScope.launch { delay(400); harf.vm.checkNotesAccess() }
    }

    override fun onKeyDown(code: Int, event: KeyEvent) = VolumeKeys.take(this, event) || super.onKeyDown(code, event)
    override fun onKeyUp(code: Int, event: KeyEvent) = VolumeKeys.take(this, event) || super.onKeyUp(code, event)

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        harf.forget()
        if (isFinishing) return
        harf.shade.shut()
        finish()
    }
}

@Composable
fun Shade(vm: LauncherViewModel, backdrop: Backdrop, panel: PanelState, replyTo: String?) {
    // الضوء ثابت كالرئيسية، فلا تُرسم اللوحة من جديد مع كل ميلان لليد.
    val tilt = { Offset.Zero }
    val glass = rememberGlassSource(backdrop, tilt, { 0f }) { panel.open }
    // الشاشة تُجهَّز والإصبع قد نزل، فتلحق به بدل أن تظهر عنده فجأة.
    val arrive = remember { Animatable(0f) }
    LaunchedEffect(Unit) { arrive.animateTo(1f, tween(140)) }
    val curtain = remember { Path() }
    Box(
        Modifier.fillMaxSize().preferredFrameRate(FrameRateCategory.High)
            .graphicsLayer { alpha = arrive.value; compositingStrategy = CompositingStrategy.ModulateAlpha }
            // ستارة تنزل مع الإصبع بما خلفها مموّهًا وبما عليها، وما تحت حافتها هو التطبيق نفسه.
            .drawWithContent {
                val down = panel.open * arrive.value
                if (down >= 1) return@drawWithContent drawContent()
                val round = 44.dp.toPx() * (1 - panel.open).coerceIn(0f, 1f)
                curtain.rewind()
                curtain.addRoundRect(RoundRect(0f, -round, size.width, size.height * down, CornerRadius(round)))
                clipPath(curtain) { this@drawWithContent.drawContent() }
            },
    ) {
        BackdropImage(backdrop, Modifier.glassSource(glass), tilt) { 0f }
        Panel(vm, glass, panel, replyTo)
    }
}
