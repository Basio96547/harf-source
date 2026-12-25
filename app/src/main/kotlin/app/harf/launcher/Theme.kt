package app.harf.launcher

import android.view.accessibility.AccessibilityManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp

/** خط الرقعة: لأرقام الساعة واليوم والتاريخ على شاشة القفل. */
val Ruqaa = FontFamily(Font(R.font.rakkas))
private val Plex = FontFamily(
    Font(R.font.plex_arabic_regular, FontWeight.Normal),
    Font(R.font.plex_arabic_medium, FontWeight.Medium),
)

private fun plex(size: Int, weight: FontWeight) =
    TextStyle(fontFamily = Plex, fontWeight = weight, fontSize = size.sp, lineHeight = (size * 1.6f).sp)

private val AppTypography = Typography(
    bodyLarge = plex(18, FontWeight.Medium),
    bodyMedium = plex(16, FontWeight.Normal),
    labelLarge = plex(16, FontWeight.Medium),
    labelMedium = plex(13, FontWeight.Medium),
    labelSmall = plex(11, FontWeight.Medium),
)

/** الحبر الداكن. */
val NIGHT = Color(0xFF0A1420)

val BadgeRed = Color(0xFFD03420)

// بلا لون مميز: اللون كله يأتي من الخلفية عبر الزجاج.
private val DarkGlass = darkColorScheme(
    primary = Color.White, onPrimary = NIGHT,
    surface = Color(0xFF080D17), onSurface = Color.White, onSurfaceVariant = Color(0xF5FFFFFF),
    surfaceContainer = Color(0xFF161D2A), error = Color(0xFFFFB4A8),
)
private val LightGlass = lightColorScheme(
    primary = NIGHT, onPrimary = Color.White,
    surface = Color.White, onSurface = NIGHT, onSurfaceVariant = Color(0xD90A1420),
    surfaceContainer = Color(0xFFF4F6FA), error = Color(0xFFB3261E),
)

@Composable
fun HarfTheme(light: Boolean, solid: Boolean, content: @Composable () -> Unit) {
    CalmSemantics()
    MaterialTheme(if (light) LightGlass else DarkGlass, typography = AppTypography) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, LocalSolidGlass provides solid, content = content)
    }
}

/**
 * خدمة [Takeover] تجعل Compose يقارن كل ما على الشاشة عشر مرات في الثانية لقارئ شاشة غير موجود، فتتقطع الحركة.
 * ومع قارئ الشاشة يبقى على سرعته.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun CalmSemantics() {
    val view = LocalView.current
    DisposableEffect(view) {
        val manager = view.context.getSystemService(AccessibilityManager::class.java)
        val pace = AccessibilityManager.TouchExplorationStateChangeListener { reads ->
            (view as? RootForTest)?.setAccessibilityEventBatchIntervalMillis(if (reads) 100 else 2_000)
        }
        pace.onTouchExplorationStateChanged(manager.isTouchExplorationEnabled)
        manager.addTouchExplorationStateChangeListener(pace)
        onDispose { manager.removeTouchExplorationStateChangeListener(pace) }
    }
}

private const val MAX_FONT_SCALE = 1.5f

/**
 * لما ارتفاعه ثابت، كالشريط العلوي وأسماء الأيقونات. أندرويد يكبّر الخط حتى الضعف، وما فوق مرة ونصف يُقص هنا.
 * وما يتسع لنصه، كالقوائم والإشعارات، يبقى على مقاسك كاملًا.
 */
@Composable
fun FixedHeight(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val kept = if (density.fontScale > MAX_FONT_SCALE) Density(density.density, MAX_FONT_SCALE) else density
    CompositionLocalProvider(LocalDensity provides kept, content = content)
}
