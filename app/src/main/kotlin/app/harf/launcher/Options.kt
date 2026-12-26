package app.harf.launcher

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

enum class IconShape(val label: String) { Squircle("سامسونج"), Circle("دائرة"), Rounded("مربع مستدير"), Original("كما صممها التطبيق") }

enum class Gesture(val label: String) { None("لا شيء"), Drawer("درج التطبيقات"), Panel("لوحة الإشعارات"), Dim("خفوت الشاشة"), Edit("تحرير الشاشة") }

enum class DrawerSort(val label: String) { Name("أبجدي"), Custom("ترتيبي") }

/** خيارات الشاشة الرئيسية، وتُحفظ مع كل تغيير. */
class Options(context: Context) {
    private val prefs = context.getSharedPreferences("options", Context.MODE_PRIVATE)
    private val readAgain = mutableListOf<() -> Unit>()

    /** ما غيّرته عن أصله، للنسخة الاحتياطية. */
    fun changed(): Map<String, Any> = buildMap { for ((name, value) in prefs.all) if (value != null) put(name, value) }

    /** وما ليس في [values] يعود إلى أصله. */
    fun restore(values: Map<String, Any>) {
        prefs.edit {
            clear()
            for ((name, value) in values) when (value) {
                is Boolean -> putBoolean(name, value)
                is Int -> putInt(name, value)
                is Float -> putFloat(name, value)
                is String -> putString(name, value)
                is Set<*> -> putStringSet(name, value.filterIsInstance<String>().toSet())
            }
        }
        readAgain.forEach { it() }
    }

    var columns by saved(4, { getInt("columns", it) }) { putInt("columns", it) }
    /** 0 يحسبها من ارتفاع الشاشة. */
    var rows by saved(0, { getInt("rows", it) }) { putInt("rows", it) }
    var iconScale by saved(1f, { getFloat("iconScale", it) }) { putFloat("iconScale", it) }
    var iconShape by saved(IconShape.Squircle, { d -> IconShape.entries.find { it.name == getString("iconShape", null) } ?: d }) { putString("iconShape", it.name) }
    var showNames by saved(true, { getBoolean("showNames", it) }) { putBoolean("showNames", it) }
    /** لا سحب ولا إزالة ولا مجلدات جديدة حتى يُفتح. */
    var locked by saved(false, { getBoolean("locked", it) }) { putBoolean("locked", it) }
    /** مفاتيح تطبيقات لا تظهر في الرئيسية ولا الدرج ولا المقترحة. */
    var hidden by saved(emptySet<String>(), { d -> getStringSet("hidden", d).orEmpty().toSet() }) { putStringSet("hidden", it) }
    var swipeUp by saved(Gesture.Drawer, { d -> gesture("swipeUp", d) }) { putString("swipeUp", it.name) }
    var doubleTap by saved(Gesture.None, { d -> gesture("doubleTap", d) }) { putString("doubleTap", it.name) }
    var sidePage by saved(true, { getBoolean("sidePage", it) }) { putBoolean("sidePage", it) }
    var drawerSort by saved(DrawerSort.Name, { d -> DrawerSort.entries.find { it.name == getString("drawerSort", null) } ?: d }) { putString("drawerSort", it.name) }
    /** أزرار اللوحة الظاهرة بترتيبها: أسماء [Toggle]، ومفاتيح تطبيقات أضفتها، وأزرار تطبيقات من لوحة الجوال ([PhoneTiles]). */
    var toggles by saved(Toggle.FIRST, { d -> getString("toggles", null)?.split(',')?.filter(String::isNotEmpty) ?: d }) { putString("toggles", it.joinToString(",")) }
    /** أُخذ ما في لوحة الجوال من أزرار مرة، فما تخفيه منها بعدها لا يعود. */
    var tookTiles by saved(false, { getBoolean("tookTiles", it) }) { putBoolean("tookTiles", it) }

    /** خط اللوحة نازل: تظهر المفاتيح كلها والسطوع والصوت. ومرفوعًا يبقى صف واحد، والمكان للإشعارات ([Split]). */
    var panelFull by saved(true, { getBoolean("panelFull", it) }) { putBoolean("panelFull", it) }

    // ---- آخر التطبيقات، وما فوق التطبيقات، وشاشة القفل

    /** زر «أغلق الكل» في [Switcher]. مطفأ: إعادة فتح التطبيقات تتعب المعالج أكثر من إبقائها. */
    var closeAll by saved(false, { getBoolean("closeAll", it) }) { putBoolean("closeAll", it) }
    /** حزم لا تُغلق من [Switcher] ولا تُخزَّن في رام بلس. */
    var kept by saved(emptySet<String>(), { d -> getStringSet("kept", d).orEmpty().toSet() }) { putStringSet("kept", it) }
    /** ما أُغلق ومتى، كما يكتبه [closedNow]. */
    var closed by saved(emptySet<String>(), { d -> getStringSet("closed", d).orEmpty().toSet() }) { putStringSet("closed", it) }
    var edgePanel by saved(true, { getBoolean("edgePanel", it) }) { putBoolean("edgePanel", it) }
    /** مفاتيح ما اخترته للوحة الحافة، بالترتيب. */
    var edgeApps by saved(emptyList<String>(), { d -> getString("edgeApps", null)?.split('\n')?.filter(String::isNotEmpty) ?: d }) { putString("edgeApps", it.joinToString("\n")) }
    /** مركز مقبضها من أعلى الشاشة، من 0 إلى 1. */
    var edgeY by saved(.42f, { getFloat("edgeY", it) }) { putFloat("edgeY", it) }
    /** مفاتيح إشعارات المحادثات التي تطفو فوق التطبيقات. */
    var bubbles by saved(emptySet<String>(), { d -> getStringSet("bubbles", d).orEmpty().toSet() }) { putStringSet("bubbles", it) }
    /** ما في زاويتي القفل: [CORNER_TORCH] أو [CORNER_CAMERA] أو مفتاح تطبيق أو فارغ. */
    var cornerStart by saved(CORNER_TORCH, { getString("cornerStart", it) ?: it }) { putString("cornerStart", it) }
    var cornerEnd by saved(CORNER_CAMERA, { getString("cornerEnd", it) ?: it }) { putString("cornerEnd", it) }

    /** شريطنا العلوي بدل شريط الجوال داخل التطبيقات. */
    var barOverApps by saved(true, { getBoolean("barOverApps", it) }) { putBoolean("barOverApps", it) }
    /** [VolumeOver]، ويحتاج Shizuku. */
    var volumeOverApps by saved(true, { getBoolean("volumeOverApps", it) }) { putBoolean("volumeOverApps", it) }
    /** [FourthFirst]، ويحتاج Shizuku. */
    var fourthFirst by saved(true, { getBoolean("fourthFirst", it) }) { putBoolean("fourthFirst", it) }
    /** كم تنزل الجزيرة والشريط العلوي عن الموضع الذي يعلنه الجوال للكاميرا، بوحدة dp. */
    var islandDrop by saved(0, { getInt("islandDrop", it) }) { putInt("islandDrop", it) }

    private fun android.content.SharedPreferences.gesture(name: String, or: Gesture) = getString(name, null).let { saved ->
        // كان في الدرج حقل بحث، ولمن اختار فتحه مباشرة يبقى الدرج.
        if (saved == "Search") Gesture.Drawer else Gesture.entries.find { it.name == saved } ?: or
    }

    private fun <T> saved(start: T, read: android.content.SharedPreferences.(T) -> T, write: android.content.SharedPreferences.Editor.(T) -> Unit) =
        object : kotlin.properties.ReadWriteProperty<Options, T> {
            private var value by mutableStateOf(prefs.read(start))
            init { readAgain += { value = prefs.read(start) } }
            override fun getValue(thisRef: Options, property: kotlin.reflect.KProperty<*>) = value
            override fun setValue(thisRef: Options, property: kotlin.reflect.KProperty<*>, value: T) {
                if (this.value == value) return
                this.value = value
                prefs.edit { write(value) }
            }
        }
}
