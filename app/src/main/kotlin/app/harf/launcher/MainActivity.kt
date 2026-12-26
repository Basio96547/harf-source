package app.harf.launcher

import android.app.role.RoleManager
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.runtime.LaunchedEffect
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** أقصر من أن يقرأ أحد السؤال ويرفضه. */
private const val SILENT_MS = 600L
private const val RESTORE_MS = 5_000L

class MainActivity : ComponentActivity() {
    private val vm get() = (application as Harf).vm
    /** معه لا يُلمس [vm] في أي دالة هنا. */
    private val safe get() = (application as Harf).safe
    private val roleManager by lazy { getSystemService(RoleManager::class.java) }
    private var wasHidden = true
    private var askedAt = 0L
    // بعد «لا تسأل ثانية» يغلق أندرويد طلبه فورًا بلا أن يظهر، فيبدو الزر معطلًا. حينها تُفتح صفحة الاختيار نفسها.
    private val roleRequest = registerForActivityResult(StartActivityForResult()) {
        if (!holdsHomeRole && SystemClock.uptimeMillis() - askedAt < SILENT_MS)
            tryStart(Intent(Settings.ACTION_HOME_SETTINGS), "تعذّر فتح الإعدادات")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (safe) return showSafeHome()
        Frames.watch(this) { Frames.home }
        vm.load() // تغيير لغة الجهاز يعيد إنشاء الشاشة، فتُقرأ الأسماء من جديد.
        vm.checkNotesAccess() // قبل أول رسم، فلا تظهر الرئيسية بلا زرها ثم يقفز إليها.
        setContent {
            val backdrop = vm.backdrop ?: return@setContent
            LaunchedEffect(backdrop.light) { enableEdgeToEdge(backdrop.light) }
            HarfTheme(backdrop.light, vm.solidGlass) {
                HomeScreen(vm, backdrop, isDefaultHome = Part.Home !in vm.missing) {
                    // الدور لحرف وزر الرئيسية يسأل: طلب الدور لا يغيّر شيئًا حينها، فيُعرض السؤال نفسه ليُختار «دائمًا».
                    if (holdsHomeRole) tryStart(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), "تعذّر فتح الإعدادات")
                    else {
                        askedAt = SystemClock.uptimeMillis()
                        roleRequest.launch(roleManager.createRequestRoleIntent(RoleManager.ROLE_HOME))
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (safe) return
        hideStatusBar()
        // سحبة سريعة من حافة الشاشة تبقى للوحتنا، ولا يفتح بها النظام لوحته. لكن شريطه يظهر معها لحظات.
        WindowCompat.getInsetsController(window, window.decorView).systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        wasHidden = false
        vm.opened = null
        Shell.look()
        vm.recheckNotesAccess()
        lifecycleScope.launch {
            // بعد تشغيل الجوال يبدأها النظام وحده خلال ثوانٍ.
            delay(RESTORE_MS)
            (application as Harf).run { restoreTakeover(); restoreHome() }
        }
    }

    override fun onKeyDown(code: Int, event: KeyEvent) = !safe && VolumeKeys.take(this, event) || super.onKeyDown(code, event)
    override fun onKeyUp(code: Int, event: KeyEvent) = !safe && VolumeKeys.take(this, event) || super.onKeyUp(code, event)

    override fun onStart() {
        super.onStart()
        if (!safe) vm.widgets.start(this)
    }

    override fun onStop() {
        super.onStop()
        if (safe) return
        vm.widgets.stop(this)
        // أُطفئت والرئيسية ظاهرة: تُجهَّز شاشة القفل قبل أن يصل خبر الشاشة.
        (application as Harf).checkScreen()
        wasHidden = true
        if (!getSystemService(PowerManager::class.java).isInteractive) vm.entrance++
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!safe) vm.widgets.forget()
    }

    // إعداد الأداة يفتحه النظام نيابة عن حرف، ولا يعيد جوابه إلا هنا.
    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (!safe) vm.widgets.onResult(this, requestCode, resultCode == RESULT_OK)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (safe || !intent.hasCategory(Intent.CATEGORY_HOME)) return
        // إيماءة الرئيسية فوق شاشة قفل حرف: يُطلب الفتح مباشرة، فلا يظهر قفل ثانٍ خلفها.
        if (keyguard.isKeyguardLocked) keyguard.requestDismissKeyguard(this, null)
        // الرجوع من تطبيق يبقى على صفحته، كما في الآيفون.
        else if (!wasHidden) vm.homePresses++
    }
}
