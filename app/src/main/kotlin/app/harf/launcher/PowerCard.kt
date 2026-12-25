package app.harf.launcher

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** تكتمل حركة البطاقة واللوحة، فلا تظهران في الصورة. */
private const val CLEAR_MS = 700L

enum class PowerAction(val label: String, val icon: Int) {
    Lock("قفل", R.drawable.ic_kept),
    Screenshot("لقطة الشاشة", R.drawable.ic_screenshot),
    Restart("إعادة التشغيل", R.drawable.ic_restart),
    Off("إيقاف التشغيل", R.drawable.ic_power),
}

/** قائمة الطاقة، يفتحها زرها في اللوحة. قائمة النظام تبقى كما هي تحت زر التشغيل. */
fun Context.openPowerCard() = startActivity(Intent(this, PowerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))

class PowerActivity : CardActivity() {
    @Composable
    override fun Card(glass: GlassSource, close: () -> Unit) = PowerCard(glass) { close(); harf.power(it) }
}

/** بلا Shizuku يفتح الإيقاف وإعادة التشغيل قائمة النظام، وبلا [Takeover] أيضًا لا يملك حرف شيئًا، فيقول ذلك. */
fun Harf.power(action: PowerAction) {
    fun missing() = toast("يحتاج Shizuku أو «$takeoverName»")
    vm.viewModelScope.launch {
        when (action) {
            PowerAction.Off, PowerAction.Restart ->
                if (Shell.ready) Shell.turnOff(restart = action == PowerAction.Restart)
                else if (!Takeover.press(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)) missing()
            PowerAction.Lock ->
                if (Takeover.press(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)) Unit else if (Shell.ready) powerButton.sleep() else missing()
            PowerAction.Screenshot -> {
                shade.settle(false)
                delay(CLEAR_MS)
                if (Takeover.press(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)) Unit else if (Shell.ready) Shell.screenshot() else missing()
            }
        }
    }
}

/** الإيقاف وإعادة التشغيل لا يتمّان إلا بضغطة ثانية. */
@Composable
fun PowerCard(glass: GlassSource, onPick: (PowerAction) -> Unit) {
    val ink = rememberGlassInk(glass)
    var asked by remember { mutableStateOf<PowerAction?>(null) }
    AnimatedContent(
        asked, Modifier.fillMaxWidth().glass(glass, 34.dp, ink, blur = 26.dp, calm = .7f).padding(horizontal = 12.dp, vertical = 18.dp),
        transitionSpec = { swap() }, contentAlignment = Alignment.Center, label = "power",
    ) { action ->
        ink.Provide {
            if (action == null) Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                for (one in PowerAction.entries) Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                    // قائمة النظام تسأل بنفسها حين يذهب إليها.
                    val sure = one == PowerAction.Lock || one == PowerAction.Screenshot || !Shell.ready
                    RoundButton(glass, one.label, onClick = { if (sure) onPick(one) else asked = one }) { color -> Icon(painterResource(one.icon), { color() }, null, Modifier.size(26.dp)) }
                    Text(one.label, color = ink.color, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            } else Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
                Text(if (action == PowerAction.Off) "يُطفأ الجوال الآن؟" else "يُعاد تشغيل الجوال الآن؟", color = ink.color, style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassButton(glass, "تراجع") { asked = null }
                    GlassButton(glass, if (action == PowerAction.Off) "أطفئه" else "أعد تشغيله", action.icon) { onPick(action) }
                }
            }
        }
    }
}
