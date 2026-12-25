package app.harf.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.core.graphics.createBitmap
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** تفاصيل التطبيق خلف زجاج مموّه لا تحتاج دقة الشاشة كلها. */
private const val SHRINK = 2
/** ما يكفي حتى لا يُقرأ نص التطبيق بين نصوصنا، وتبقى ألوانه وأشكاله. */
private const val HAZE_DP = 20
/** أطول انتظار للصورة قبل أن تنزل اللوحة بخلفيتنا. */
const val SIGHT_MS = 300L

/**
 * ما خلف لوحتنا وبطاقاتنا فوق [app]: صورته الآن، فينكسر هو تحت الزجاج لا خلفية الرئيسية. تبقى في الذاكرة ما دامت معروضة ولا تُحفظ.
 * [hazy] لصورة تُرسم هي نفسها خلف اللوحة. وnull في الرئيسية، وبلا Shizuku، ولشاشة محمية كتطبيقات البنوك، فتبقى خلفيتنا.
 */
suspend fun Harf.behind(app: String, hazy: Boolean): Backdrop? {
    if (app.isEmpty() || app == packageName) return null
    return Shell.pictureNow(app)?.let { seen(it.asAndroidBitmap(), hazy) }
}

/** [shot] صورة الشاشة كلها. */
suspend fun Harf.seen(shot: Bitmap, hazy: Boolean): Backdrop? {
    val ours = vm.backdrop ?: return null
    return withContext(Dispatchers.Default) {
        val screen = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        // تطبيق في نصف الشاشة أو في نافذة صغيرة ليس كل ما خلفنا.
        if (abs(shot.width * screen.height() / (shot.height * screen.width()).toFloat() - 1) > .08f) return@withContext null
        val still = shot.copy(Bitmap.Config.ARGB_8888, false) ?: return@withContext null
        val (w, h) = screen.width() / SHRINK to screen.height() / SHRINK
        val seen = createBitmap((w * BACKDROP_SCALE).roundToInt(), (h * BACKDROP_SCALE).roundToInt())
        Canvas(seen).run {
            val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
            val place = RectF(0f, 0f, seen.width.toFloat(), seen.height.toFloat())
            drawBitmap(still, null, place, smooth)
            // [BackdropImage] تكبّر صورتها، فيُزاد هذا الهامش حتى يقع كل شيء في مكانه من الشاشة.
            place.inset((seen.width - w) / 2f, (seen.height - h) / 2f)
            drawBitmap(still, null, place, smooth)
        }
        val soft = seen.softened(HAZE_DP * resources.displayMetrics.density / SHRINK)
        val map = soft.colorMap()
        Backdrop((if (hazy) soft else seen).asImageBitmap(), light = map.take(map.size / 3).map { it.luminance() }.average() > .45, ours.accent, ours.glow, map)
    }
}

/** [seen]، وخلفيتنا إن لم توجد. وإن تأخرت تبدأ خلفيتنا مكانها حتى تصل. null إلى أن يُعرف أيهما. */
@Composable
fun Harf.settled(seen: Deferred<Backdrop?>?): Backdrop? = produceState<Backdrop?>(null, seen) {
    value = withTimeoutOrNull(SIGHT_MS) { seen?.await() } ?: snapshotFlow { vm.backdrop }.filterNotNull().first()
    seen?.await()?.let { value = it }
}.value
