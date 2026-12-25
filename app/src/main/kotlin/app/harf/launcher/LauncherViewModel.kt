package app.harf.launcher

import android.app.Application
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.UserHandle
import android.os.UserManager
import android.provider.MediaStore
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.core.content.edit
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.luminance
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

const val DOCK_SIZE = 4
/** أكبر حجم للأيقونة، ومنه تُرسم صورتها. */
const val ICON_DP = 82
/** ارتفاع الاسم تحت الأيقونة. */
const val NAME_DP = 26

class AppEntry(
    val key: String,
    val label: String,
    val component: ComponentName,
    val user: UserHandle,
    val icon: ImageBitmap,
    val removable: Boolean,
    val installed: Long,
    /** يتغير مع كل تحديث للتطبيق، فما لم يتغير لا تُرسم أيقونته من جديد. */
    val source: String = "",
) {
    val sortKey = dictionaryKey(label)
    val section = sectionOf(sortKey)
}

/**
 * [light] تعني أن النص الداكن أوضح فوق هذه الصورة.
 * [accent] لون من الصورة نفسها يُقرأ فوقها، و[glow] اللون ذاته والشاشة خافتة، و[map] ألوان أجزائها.
 */
class Backdrop(val image: ImageBitmap, val light: Boolean, val accent: Color, val glow: Color, val map: List<Color>) {
    val soft = Soft(image.asAndroidBitmap())
}

/** [said] ما يُقال عنه، و[back] تعيده، و[gone] تنهي أمره حين تمر مهلته. */
class Removed(val said: String, val back: () -> Unit, val gone: () -> Unit)

class LauncherViewModel(private val app: Application) : AndroidViewModel(app) {
    val launcherApps: LauncherApps = app.getSystemService(LauncherApps::class.java)
    private val userManager = app.getSystemService(UserManager::class.java)
    private val prefs = app.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    val options = Options(app)
    val drawerOrder = DrawerOrder(app)
    /** صورته هو، وتبقى محفوظة حين يختار ثيمًا. */
    internal val photoFile = File(app.filesDir, "backdrop.webp")
    private var loading: Job? = null
    private var dressing: Job? = null
    private var checking: Job? = null
    private val painting = Mutex()
    /** أيقونات كل شكل جُرّب، فالرجوع إليه فوري. */
    private var drawn = emptyMap<IconShape, List<AppEntry>>()

    /** null أثناء التحميل الأول فقط. */
    var apps by mutableStateOf<List<AppEntry>?>(null)
        private set
    /** ما لم يُخفَ، وبترتيب المعجم. */
    val shownApps by derivedStateOf { apps.orEmpty().filter { it.key !in options.hidden } }
    /** تضعه الرئيسية بعد حساب خاناتها، ليكون مثلها الدرج ومعاينة الإعدادات. */
    var homeIcon by mutableStateOf<Dp?>(null)
    var backdrop by mutableStateOf<Backdrop?>(null)
        private set
    /** null: صورته هو. */
    var theme by mutableStateOf(Theme.entries.find { it.name == prefs.getString("theme", null) } ?: if (photoFile.exists()) null else Theme.Letter)
        private set
    /** يزيد مع كل فتح للقفل فتبدأ حركة الدخول من جديد. */
    var entrance by mutableIntStateOf(0)
    /** يزيد حين يُضغط زر الرئيسية وهي ظاهرة أصلًا. */
    var homePresses by mutableIntStateOf(0)
    /** التطبيق الذي فُتح من هنا ولم تعد الشاشة منه بعد. */
    var opened by mutableStateOf<AppEntry?>(null)
    var openedFrom = Rect.Zero
    /** يزيد حين تُترك الرئيسية إلى غير التطبيق الذي فُتح منها، فلا بطاقة له عند الرجوع. */
    var detours by mutableIntStateOf(0)
    /** ما لم يُشغَّل بعد ليحل حرف محل واجهة الجوال. */
    var missing by mutableStateOf(emptyList<Part>())
        private set
    val hasNotesAccess get() = Part.Notes !in missing
    /** أخفيتَ زر [Setup] من الرئيسية. */
    var setupHidden by mutableStateOf(prefs.getBoolean("setupHidden", false))
        private set
    /** شغّلتَ [Takeover] ولم توقفها. */
    var takesOver = prefs.getBoolean("takesOver", false)
        set(value) { field = value; prefs.edit { putBoolean("takesOver", value) } }
    /** ما لم يعد من [giveBack]: null قبل أن يُطلب، وفارغة إن عاد كل شيء. */
    var notGivenBack by mutableStateOf<List<String>?>(null)
        private set
    var givingBack by mutableStateOf(false)
        private set

    fun giveBack() {
        if (givingBack) return
        givingBack = true
        notGivenBack = null
        viewModelScope.launch {
            try { notGivenBack = getApplication<Harf>().giveBack() } finally { givingBack = false }
        }
    }

    private var hintDismissed by mutableStateOf(prefs.getBoolean("notesHintDismissed", false))
    val showNotesHint get() = !hasNotesAccess && !hintDismissed
    /** مركز علامة البصمة من أعلى الشاشة. */
    var sensorY by mutableFloatStateOf(prefs.getFloat("sensorY", SENSOR_Y))
    /** null: حسب ما سُجّل في الجوال. */
    var lockKind by mutableStateOf(LockKind.entries.find { it.name == prefs.getString("lockKind", null) })
        private set
    val hasCustomBackdrop get() = theme != Theme.Letter
    var lockScreen by mutableStateOf(prefs.getBoolean("lockScreen", true))
        private set
    var solidGlass by mutableStateOf(prefs.getBoolean("solidGlass", false))
        private set
    /** تخفت الشاشة حين تُطفأ بدل أن تسودّ. */
    var staysDim by mutableStateOf(prefs.getBoolean("staysDim", true))
        private set

    /**
     * آخر ترتيب وضعته أنت، بالشبكة التي وضعته فيها: شبكة تجرّبها من الإعدادات ثم ترجع عنها لا تبعثره.
     * null حتى تُعرف أبعاد الشاشة في أول تشغيل لهذه النسخة.
     */
    private var arranged by mutableStateOf(prefs.getString("board", null)?.let(::boardOf))
    /** أعمدة الشاشة وصفوفها الآن. */
    private var grid by mutableStateOf<Pair<Int, Int>?>(null)
    /** الترتيب كما يظهر. */
    val board by derivedStateOf { arranged?.let { set -> grid?.let { (columns, rows) -> set.fit(columns, rows) } ?: set } }
    val pages: List<List<Placed>> by derivedStateOf { board?.pages.orEmpty().map { it.tiles } }
    val dock by derivedStateOf { board?.dock.orEmpty().mapNotNull(::entry).take(DOCK_SIZE) }

    /** ما يجوز أن يظهر في الرئيسية. المخفي يعامَل كالغائب، فيعود إلى مكانه حين تظهره. */
    private val byKey by derivedStateOf { apps.orEmpty().filter { it.key !in options.hidden }.associateBy { it.key } }
    fun entry(key: String) = byKey[key]
    /** حُذفت من الجوال ولم يُقرأ ما فيه بعد: أول المفتاح وآخره. */
    private val deleted = mutableListOf<Pair<String, String>>()

    private fun keys(name: String) = prefs.getString(name, null).orEmpty().split('\n').filter(String::isNotEmpty)

    /** قد تكون معها أداة تغيّرت وحرف لا يستمع. */
    private fun changed() {
        widgets.packagesChanged()
        load()
    }

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageAdded(packageName: String, user: UserHandle) = changed()
        override fun onPackageRemoved(packageName: String, user: UserHandle) {
            deleted += "$packageName/" to "#${userManager.getSerialNumberForUser(user)}"
            changed()
        }
        override fun onPackageChanged(packageName: String, user: UserHandle) = changed()
        override fun onPackagesAvailable(names: Array<out String>, user: UserHandle, replacing: Boolean) = changed()
        override fun onPackagesUnavailable(names: Array<out String>, user: UserHandle, replacing: Boolean) = changed()
    }

    init {
        launcherApps.registerCallback(callback)
        viewModelScope.launch { loadBackdrop() }
        viewModelScope.launch { snapshotFlow { options.hidden }.drop(1).collect { settle() } }
        viewModelScope.launch {
            snapshotFlow { options.iconShape }.drop(1).collect { shape ->
                drawn[shape]?.let { apps = it }
                load()
            }
        }
    }

    private suspend fun loadBackdrop() {
        val loaded = withContext(Dispatchers.IO) {
            readyGlass()
            val custom = try {
                when (val theme = theme) {
                    null -> decode(photoFile)
                    Theme.Letter -> null
                    else -> decode(painted(theme))
                }
            } catch (_: IOException) {
                null
            }
            val bitmap = custom ?: decode(ImageDecoder.createSource(app.resources, R.drawable.backdrop))
            val light = clockAreaLuminance(bitmap) > .45f
            val hue = bitmap.vividColor()
            Backdrop(
                bitmap.asImageBitmap(), light,
                accent = hue.readableOver(bitmap.clockArea(light), light),
                glow = hue.readableOver(bitmap.dimArea(), light = false),
                map = bitmap.colorMap(),
            )
        }
        // تمويه اللوحة يجهز قبل أول سحبة لها.
        val screen = app.resources.displayMetrics
        val cover = maxOf(screen.widthPixels / loaded.image.width.toFloat(), screen.heightPixels / loaded.image.height.toFloat())
        for (blur in listOf(2, 14)) loaded.soft.at(blur * screen.density / (cover * BACKDROP_SCALE))
        backdrop = loaded
    }

    /**
     * سطوع الثلث العلوي حيث الساعة، فبقية النصوص يحميها الزجاج نفسه.
     * تصنيف WallpaperColors لا يكفي: يعدّ كثيرًا من الصور الفاتحة داكنة.
     */
    private fun clockAreaLuminance(bitmap: Bitmap): Float {
        val n = 32
        var sum = 0f
        for (y in 0 until n) for (x in 0 until n) {
            sum += bitmap.getPixel(x * bitmap.width / n, y * bitmap.height / (n * 3)).luminance
        }
        return sum / (n * n)
    }

    private fun decode(file: File) = decode(ImageDecoder.createSource(ByteBuffer.wrap(file.readBytes())))

    /** يُرسم الثيم مرة واحدة بمقاس الشاشة ثم يُقرأ من ملفه. */
    private suspend fun painted(theme: Theme): File = painting.withLock {
        val file = File(app.cacheDir, "${theme.name}.webp")
        if (!file.exists()) {
            val screen = app.resources.displayMetrics
            val bitmap = theme.paint((screen.widthPixels * BACKDROP_SCALE).toInt(), (screen.heightPixels * BACKDROP_SCALE).toInt())
            // باسم مؤقت أولًا، فلا يبقى نصف صورة إن أُغلق حرف أثناء الحفظ.
            val half = File(app.cacheDir, "${theme.name}.half")
            half.outputStream().use { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 92, it) }
            half.renameTo(file)
        }
        file
    }

    /** يصغّر الصورة إلى ما يغطي الشاشة فقط، فصورة 200 ميجابكسل لا تتسع لها الذاكرة. */
    private fun decode(source: ImageDecoder.Source): Bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val screen = app.resources.displayMetrics
        val (w, h) = info.size.width to info.size.height
        // الخلفية تُعرض مكبّرة قليلًا، فتُحفظ أكبر من الشاشة بالقدر نفسه لتبقى حادّة.
        // الجوال القابل للطي يُفتح على شاشة أعرض بلا أن تُقرأ الصورة ثانية، وعرضها نحو أربعة أخماس طول المطوية.
        val folds = app.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)
        val wide = if (folds) maxOf(screen.widthPixels, screen.heightPixels * 4 / 5) else screen.widthPixels
        val scale = (maxOf(wide / w.toFloat(), screen.heightPixels / h.toFloat()) * 1.08f).coerceAtMost(1f)
        decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE // حساب ألوان الصورة يحتاج قراءة بكسلاتها.
    }

    /** صفحة الرمز ملك النظام ولا يغيّر شكلها تطبيق، لكن خلفيتها هي خلفية قفل الجوال. */
    fun dressSystemLock(done: (Boolean) -> Unit) {
        val image = backdrop?.image ?: return
        viewModelScope.launch {
            done(withContext(Dispatchers.IO) {
                try {
                    WallpaperManager.getInstance(app).setBitmap(image.asAndroidBitmap(), null, true, WallpaperManager.FLAG_LOCK) != 0
                } catch (_: IOException) {
                    false
                }
            }.also { if (it) prefs.edit { putBoolean("dressedLock", true) } })
        }
    }

    /** null تعيد الخلفية الأصلية. */
    fun setBackdrop(uri: Uri?, onFailure: () -> Unit) {
        if (uri == null) return wear(Theme.Letter)
        dressing?.cancel()
        dressing = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val bitmap = decode(ImageDecoder.createSource(app.contentResolver, uri))
                    photoFile.outputStream().use { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 92, it) }
                }
                show(null)
            } catch (_: IOException) {
                onFailure()
            }
        }
    }

    /** خلفية الثيم وشكل أيقوناته معًا. وnull ترجع إلى صورته المحفوظة بالشكل الذي هي عليه الأيقونات. */
    fun wear(theme: Theme?) {
        if (theme != null) options.iconShape = theme.icons
        dressing?.cancel()
        dressing = viewModelScope.launch { show(theme) }
    }

    private suspend fun show(theme: Theme?) {
        this.theme = theme
        prefs.edit { putString("theme", theme?.name) }
        loadBackdrop()
        // صفحة الرمز تتبع الخلفية ما دامت قد أُعطيتها مرة.
        if (prefs.getBoolean("dressedLock", false)) dressSystemLock {}
    }

    override fun onCleared() = launcherApps.unregisterCallback(callback)

    fun load() {
        loading?.cancel()
        loading = viewModelScope.launch {
            val shape = options.iconShape
            val known = drawn[shape].orEmpty().associateBy { it.key }
            val loaded = withContext(Dispatchers.IO) {
                val metrics = app.resources.displayMetrics
                val iconSize = (ICON_DP * metrics.density * options.iconScale.coerceAtLeast(1f)).toInt()
                launcherApps.profiles
                    .flatMap { user -> launcherApps.getActivityList(null, user).orEmpty() }
                    .filter { it.componentName.packageName != app.packageName }
                    .map { info ->
                        ensureActive()
                        val key = "${info.componentName.flattenToString()}#${userManager.getSerialNumberForUser(info.user)}"
                        val label = info.label.toString()
                        val source = "${info.applicationInfo.sourceDir} $iconSize"
                        known[key]?.takeIf { it.source == source && it.label == label } ?: AppEntry(
                            key = key,
                            label = label,
                            component = info.componentName,
                            user = info.user,
                            icon = app.packageManager.getUserBadgedIcon(
                                appIcon(info.getIcon(metrics.densityDpi), iconSize, shape).toDrawable(app.resources),
                                info.user,
                            ).toBitmap(iconSize, iconSize).asImageBitmap(),
                            removable = info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0,
                            installed = info.firstInstallTime,
                            source = source,
                        )
                    }
                    .sortedWith(compareBy({ sectionRank(it.section) }, { it.sortKey }))
            }
            apps = loaded
            drawn = drawn + (shape to loaded)
            settle()
        }
    }

    /** أيقونات الأشكال التي لم تُختر تأخذ ذاكرة، فلا تبقى بعد إغلاق الإعدادات. */
    fun forgetShapes() { drawn = drawn.filterKeys { it == options.iconShape } }

    fun hideSetup() {
        setupHidden = true
        prefs.edit { putBoolean("setupHidden", true) }
    }

    fun dismissNotesHint() {
        hintDismissed = true
        prefs.edit { putBoolean("notesHintDismissed", true) }
    }

    fun toggleSolidGlass() {
        solidGlass = !solidGlass
        prefs.edit { putBoolean("solidGlass", solidGlass) }
    }

    fun toggleStaysDim() {
        staysDim = !staysDim
        prefs.edit { putBoolean("staysDim", staysDim) }
        getApplication<Harf>().powerButton.refresh()
    }

    fun toggleLockScreen() {
        lockScreen = !lockScreen
        prefs.edit { putBoolean("lockScreen", lockScreen) }
        getApplication<Harf>().powerButton.refresh()
    }

    fun nextLockKind() {
        lockKind = LockKind.entries.getOrNull((lockKind?.ordinal ?: -1) + 1)
        prefs.edit { putString("lockKind", lockKind?.name) }
    }

    fun checkNotesAccess() {
        checking?.cancel()
        missing = Part.entries.filterNot(app::has)
    }

    /** للرجوع إلى الرئيسية: أسئلتها كلها للنظام، فلا تقع على خيط الرسم أثناء حركته. ويبقى ما عُرف حتى يصل الجديد. */
    fun recheckNotesAccess() {
        checking?.cancel()
        checking = viewModelScope.launch { missing = withContext(Dispatchers.IO) { Part.entries.filterNot(app::has) } }
    }

    fun saveSensor() = prefs.edit { putFloat("sensorY", sensorY) }

    // ---- ترتيب الرئيسية

    /** الشبكة التي تسعها الشاشة. */
    fun fit(columns: Int, rows: Int) {
        if (grid == columns to rows) return
        grid = columns to rows
        if (arranged == null) settle()
    }

    /** يطابق الترتيب مع ما في الجوال الآن. */
    private fun settle() {
        if (apps == null) return
        val was = arranged ?: grid?.let { (columns, rows) -> firstBoard(columns, rows) } ?: return
        val installed = apps.orEmpty().map { it.key }.toSet()
        val gone = deleted.flatMap { (start, end) -> was.keys.filter { it.startsWith(start) && it.endsWith(end) && it !in installed } }
        deleted.clear()
        val now = gone.fold(was) { board, key -> board.forget(key) }.settle(byKey.keys)
        if (now === arranged) return
        arranged = now
        saveLayout()
    }

    /** ترتيب النسخ السابقة كما هو. وأول تشغيل يبدأ من المفضلة، وإلا فالهاتف والرسائل والمتصفح والكاميرا. */
    private fun firstBoard(columns: Int, rows: Int): Board {
        var dock = keys("dock")
        var order = keys("order")
        if (order.isEmpty() && dock.isEmpty()) {
            val favorites = keys("favorites").ifEmpty { essentials(apps.orEmpty()) }
            dock = favorites.take(DOCK_SIZE)
            order = favorites.drop(DOCK_SIZE)
        }
        return oldBoard(columns, rows, order, dock, byKey.keys)
    }

    /** ترتيب يُجرَّب أثناء السحب: يظهر ولا يُحفظ قبل [saveLayout]. */
    fun show(board: Board) {
        // تغيير بعد الإزالة ينهي مهلة التراجع، وإلا أعاد الترتيب القديم ومحا التغيير.
        letGo()
        arranged = board.settle(byKey.keys)
    }

    fun saveLayout() = prefs.edit { putString("board", layoutText()) }

    fun keep(board: Board) {
        show(board)
        saveLayout()
    }

    /** false إن قفلتَ الترتيب، ويقولها لك. */
    fun unlocked(): Boolean {
        if (options.locked) app.toast("ترتيب الشاشة مقفل")
        return !options.locked
    }

    /** في أول مكان يسعه من هذه الصفحة فما بعدها، وإلا فصفحة جديدة. وما هو في الرئيسية أصلًا يبقى مكانه إن لم تُذكر صفحة. */
    fun place(tile: Tile, page: Int? = null): Boolean {
        val board = board ?: return false
        if (page != null || tile.mark !in board) keep(board.place(tile, page ?: 0))
        return true
    }

    /** من الرئيسية وحدها: التطبيق يبقى في الدرج. */
    fun take(tile: Tile) {
        val before = board
        if (before == null || !unlocked()) return
        keep(before.take(tile))
        lose(
            when (tile) {
                is AppTile -> "أُزيل «${entry(tile.key)?.label.orEmpty()}»"
                is FolderTile -> "أُزيل مجلد «${tile.title}»"
                is WidgetTile -> "أُزيلت الأداة"
            },
            back = { keep(before) },
            gone = { if (tile is WidgetTile) widgets.drop(tile.id) },
        )
    }

    /** ما أُزيل للتو، ويبقى لحظات حتى تعيده [undo]. ولا يُحذف من النظام قبل أن تمر. */
    var removed by mutableStateOf<Removed?>(null)
        private set

    fun lose(said: String, back: () -> Unit, gone: () -> Unit = {}) {
        letGo()
        removed = Removed(said, back, gone)
    }

    fun letGo() {
        val was = removed ?: return
        removed = null
        was.gone()
    }

    fun undo() {
        val was = removed ?: return
        removed = null
        was.back()
    }

    /** إلى الشريط السفلي أو منه إلى أول الصفحات. false إذا كان الشريط ممتلئًا. */
    fun toggleDock(entry: AppEntry): Boolean {
        val board = board ?: return false
        val tile = AppTile(entry.key)
        if (entry in dock) keep(board.move(tile, 0, 0, 0) ?: board.place(tile))
        else if (dock.size < DOCK_SIZE) keep(board.toDock(entry.key, null).tidy(board))
        else return false
        return true
    }

    fun layoutText() = arranged?.text().orEmpty()

    /** false إن لم يكن النص ترتيبًا سليمًا، ولا يتغير شيء حينها. */
    fun useLayout(text: String): Boolean {
        val board = boardOf(text) ?: return false
        letGo()
        arranged = board
        settle()
        saveLayout()
        return true
    }

    private fun essentials(apps: List<AppEntry>) = listOf(
        Intent(Intent.ACTION_DIAL),
        Intent(Intent.ACTION_SENDTO, "smsto:".toUri()),
        Intent(Intent.ACTION_VIEW, "https://example.com".toUri()),
        Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
    ).mapNotNull { intent ->
        val name = app.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        apps.find { it.component.packageName == name }?.key
    }.distinct()
}
