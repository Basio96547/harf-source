package app.harf.launcher

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Process
import android.view.WindowManager
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** `ActivityOptions.setLaunchWindowingMode` مخفية، لكن النظام يقبل طلبها من أي تطبيق. و5 هي النافذة العائمة. */
private const val WINDOWING_MODE = "android.activity.windowingMode"
private const val FREEFORM = 5

/** الجوال الذي لا يدعمها يفتح التطبيق بملء الشاشة، فلا تُعرض فيه. */
val Context.hasFloating get() = samsung || packageManager.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT)

/** [after] ريثما تظهر الرئيسية تحتها. حجمها ومكانها كما يختار الجوال. */
fun LauncherViewModel.openFloating(entry: AppEntry, context: Context, after: Long = 0) {
    detours++
    viewModelScope.launch {
        delay(after)
        val done = withContext(Dispatchers.IO) {
            try {
                launcherApps.startMainActivity(entry.component, entry.user, null, ActivityOptions.makeBasic().toBundle().apply { putInt(WINDOWING_MODE, FREEFORM) })
                true
            } catch (_: RuntimeException) {
                false
            }
        }
        if (!done) context.toast("تعذّر فتح ${entry.label}")
    }
}

/** تطبيقات الملف الشخصي الآخر لا يفتحها إلا النظام. */
val AppEntry.splits get() = user == Process.myUserHandle()

/** [first] في نصف و[second] في النصف الآخر. وبلا [first] يبقى التطبيق الظاهر الآن في نصفه. */
fun LauncherViewModel.split(context: Context, first: AppEntry?, second: AppEntry) {
    detours++
    context.startActivity(
        Intent(context, SplitActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            .putExtra(SplitActivity.FIRST, first?.component).putExtra(SplitActivity.SECOND, second.component),
    )
}

/** إن لم يخبر النظام بأن الشاشة الأولى استقرت. */
private const val SETTLED_MS = 700L
private const val COVERED_MS = 2_000L

/**
 * شاشة لا تُرى تطلب التقسيم، بلا Shizuku. أندرويد 15 أزال زر التقسيم من إمكانية الوصول،
 * و[Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT] لا يُقبل إلا من شاشة، ولا يُقسم إلا بعد أن يستقر ما قبله.
 * وهي في الملف لا تقبل التقسيم، وإلا أخذت نصفًا بدل التطبيق الأول. الفاصل للنظام.
 */
class SplitActivity : Activity() {
    companion object {
        const val FIRST = "first"
        const val SECOND = "second"
    }

    private var second: Intent? = null
    private var hasFirst = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if ((application as Harf).safe) return finish()
        stillWindow()
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        second = opening(SECOND)
        val first = opening(FIRST)
        hasFirst = first != null
        if (first != null) tryStart(first, "تعذّر فتح التطبيق الأول")
        window.decorView.postDelayed(::beside, if (hasFirst) COVERED_MS else SETTLED_MS)
    }

    private fun opening(name: String) = intent.getParcelableExtra(name, android.content.ComponentName::class.java)?.let {
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    override fun onEnterAnimationComplete() {
        super.onEnterAnimationComplete()
        if (!hasFirst) beside()
    }

    /** غطاها التطبيق الأول. */
    override fun onStop() {
        super.onStop()
        beside()
    }

    private fun beside() {
        val app = second ?: return
        second = null
        tryStart(app.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT), "تعذّر فتح التطبيق الثاني")
        finish()
    }
}
