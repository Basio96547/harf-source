package app.harf.launcher

import android.app.Activity
import android.app.ActivityOptions
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.DeadObjectException
import android.os.TransactionTooLargeException
import android.util.SizeF
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.RemoteViews
import android.widget.StackView
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onLayoutRectChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.edit
import androidx.core.os.bundleOf
import androidx.core.view.children
import androidx.core.view.isVisible
import kotlin.math.abs

/** رقم حرف عند النظام. لو تغيّر ضاعت كل أداة وُضعت. */
private const val HOST = 1
private const val ASK = 1
private const val SET_UP = 2
private const val CHANGE = 3
private const val SETTLE_MS = 250L
/** ما زاد عليها في القفل يأخذ مكان الإشعارات. */
private const val LOCK_ROWS = 2

/** أدوات التطبيقات الأخرى في الرئيسية والصفحة الجانبية، بمضيف واحد لا يستمع إلا وهي ظاهرة. */
class Widgets(private val app: Harf) {
    private val manager = AppWidgetManager.getInstance(app)
    private val prefs = app.getSharedPreferences("widgets", Context.MODE_PRIVATE)
    private val host = Host()
    private val views = HashMap<Int, WidgetHostView>()
    private var onLight = false
    private var adding: Adding? = null

    /** يزيد حين يتغير ما في الجوال من أدوات، فيُسأل النظام عنها من جديد. */
    var version by mutableIntStateOf(0)
        private set
    /** تغيّرت التطبيقات منذ آخر استماع: خبر «تغيّرت الأدوات» لا يصل والمضيف متوقف. */
    private var missed = true
    /** تضبطها الرئيسية من تخطيطها، وهذه البداية تقدير. */
    var cells by mutableStateOf(app.resources.configuration.run {
        val columns = app.vm.options.columns
        Cells(columns, 6, (screenWidthDp - SIDE.value * 2) / columns, screenHeightDp * .13f)
    })
    /** ما في الصفحة التي قبل الأولى. */
    var side by mutableStateOf(widgetsOf(prefs.getString("side", null).orEmpty()))
        private set
    /** ما في شاشة القفل. */
    var lock by mutableStateOf(widgetsOf(prefs.getString("lock", null).orEmpty()).firstOrNull())
        private set
    /** قائمة الأدوات مفتوحة، ولمن يذهب ما تختاره. */
    var choosing by mutableStateOf<((WidgetTile) -> Unit)?>(null)
    /** الشاشات الظاهرة التي فيها أدوات. الرئيسية وشاشة القفل تتبادلان، وتبدأ إحداهما قبل أن تقف الأخرى. */
    private val screens = mutableSetOf<Activity>()

    private inner class Host : AppWidgetHost(app, HOST) {
        override fun onCreateView(context: Context, id: Int, info: AppWidgetProviderInfo?) = WidgetHostView(context).also { it.sitOn(onLight) }
        override fun onProvidersChanged() { version++ }
        // ما تغيّر من أدواتك وهو متوقف يسلّمه النظام مع بدء الاستماع.
        override fun onProviderChanged(id: Int, info: AppWidgetProviderInfo?) {
            super.onProviderChanged(id, info)
            version++
        }
        override fun onAppWidgetRemoved(id: Int) {
            views.remove(id)
            version++
        }
        fun forget() = clearViews()
    }

    private class Adding(val tile: WidgetTile, val setsUp: Boolean, val done: (WidgetTile) -> Unit)

    init {
        // مات حرف وسؤال النظام مفتوح: رقم حُجز ولم توضع أداته.
        prefs.getInt("adding", 0).let { if (it > 0) drop(it) }
        settle()
    }

    fun start(screen: Activity) {
        screens += screen
        try {
            host.startListening()
        } catch (e: RuntimeException) {
            // يصل هذا حين تكبر صور الأدوات المتراكمة، والاستماع نفسه قد بدأ.
            if (e.cause !is TransactionTooLargeException && e.cause !is DeadObjectException) throw e
        }
        if (missed) version++
        missed = false
    }

    fun packagesChanged() { missed = true }

    fun stop(screen: Activity) {
        if (!screens.remove(screen) || screens.isNotEmpty()) return
        host.stopListening()
        sweep()
    }

    /** الشاشة التي بُنيت فيها ذهبت. */
    fun forget() {
        views.clear()
        host.forget()
    }

    /** ما أُزيل من الرئيسية يُحذف من النظام. أما الغائب تطبيقه، ولو كان يُحدَّث الآن، فينتظره. */
    private fun sweep() {
        // قبل أن يُقرأ ترتيبك تبدو كل أداة كأنها أُزيلت.
        val pages = app.vm.pages.ifEmpty { return }
        // ما أُزيل للتو قد يعود، وله من يحذفه بعد مهلته.
        if (app.vm.removed != null) return
        val used = (pages.flatten().map { it.tile } + side + listOfNotNull(lock, adding?.tile)).mapNotNull { (it as? WidgetTile)?.id }.toSet()
        for (id in host.appWidgetIds) if (id !in used && info(id) != null) drop(id)
    }

    fun drop(id: Int) {
        views.remove(id)
        host.deleteAppWidgetId(id)
    }

    private fun settle() {
        adding = null
        prefs.edit { remove("adding") }
    }

    fun info(id: Int): AppWidgetProviderInfo? = manager.getAppWidgetInfo(id)

    /** تُبنى مرة واحدة، فالتقليب بين الصفحات أو نقلها من خانة إلى أخرى لا يبنيها من جديد. */
    fun view(context: Context, id: Int, info: AppWidgetProviderInfo, light: Boolean): WidgetHostView {
        onLight = light
        val view = views[id]?.takeIf { it.context === context } ?: (host.createView(context, id, info) as WidgetHostView).also { views[id] = it }
        (view.parent as? ViewGroup)?.removeView(view)
        return view
    }

    // حول كل أداة هامش يضيفه النظام، ومقاييس صاحبها لما في داخله.
    private val margin = AppWidgetHostView.getDefaultPaddingForWidget(app, null, null)
    private fun dp(px: Int, around: Int) = if (px > 0) (px + around) / app.resources.displayMetrics.density else 0f

    fun across(info: AppWidgetProviderInfo) = (margin.left + margin.right).let {
        Reach(dp(info.minWidth, it), dp(info.minResizeWidth, it), dp(info.maxResizeWidth, it), info.targetCellWidth, info.resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL != 0)
    }

    fun down(info: AppWidgetProviderInfo) = (margin.top + margin.bottom).let {
        Reach(dp(info.minHeight, it), dp(info.minResizeHeight, it), dp(info.maxResizeHeight, it), info.targetCellHeight, info.resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL != 0)
    }

    private fun sizeOf(tile: WidgetTile): Bundle {
        val density = app.resources.displayMetrics.density
        val wide = tile.across * cells.width - (margin.left + margin.right) / density
        val tall = tile.down * cells.height - (margin.top + margin.bottom) / density
        return bundleOf(
            AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH to wide.toInt(), AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH to wide.toInt(),
            AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT to tall.toInt(), AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT to tall.toInt(),
            AppWidgetManager.OPTION_APPWIDGET_SIZES to arrayListOf(SizeF(wide, tall)),
        )
    }

    /** يستأذن النظام، ثم يفتح إعداد الأداة إن كان لها إعداد، ثم [done]. والتراجع في أي خطوة يلغيها. */
    fun add(activity: Activity, info: AppWidgetProviderInfo, across: Int, down: Int, done: (WidgetTile) -> Unit) {
        adding?.let { drop(it.tile.id) }
        val tile = WidgetTile(host.allocateAppWidgetId(), across, down)
        adding = Adding(tile, info.configure != null, done)
        prefs.edit { putInt("adding", tile.id) }
        if (manager.bindAppWidgetIdIfAllowed(tile.id, info.profile, info.provider, sizeOf(tile))) return setUp(activity)
        val ask = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, tile.id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, sizeOf(tile))
        open(activity) { activity.startActivityForResult(ask, ASK) }
    }

    private fun setUp(activity: Activity) {
        val now = adding ?: return
        if (now.setsUp) open(activity) { configure(activity, now.tile.id, SET_UP) } else finish(now)
    }

    private fun configure(activity: Activity, id: Int, request: Int) = host.startAppWidgetConfigureActivityForResult(
        activity, id, 0, request,
        ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle(),
    )

    /** إعداد التطبيق قد يكون مقفلًا على غيره، أو يُحذف قبل أن يُفتح. */
    private fun open(activity: Activity, step: () -> Unit) = try {
        step()
    } catch (e: RuntimeException) {
        if (e !is ActivityNotFoundException && e !is SecurityException && e !is IllegalArgumentException) throw e
        giveUp()
        activity.toast("تعذّر فتح إعداد الأداة")
    }

    /** من [MainActivity.onActivityResult]. */
    fun onResult(activity: Activity, request: Int, ok: Boolean) {
        val now = adding ?: return
        if (request != ASK && request != SET_UP) return
        if (!ok) giveUp() else if (request == ASK) setUp(activity) else finish(now)
    }

    private fun finish(now: Adding) {
        settle()
        now.done(now.tile)
    }

    private fun giveUp() {
        adding?.let { drop(it.tile.id) }
        settle()
    }

    /** هل يُفتح إعدادها بعد أن وُضعت؟ */
    fun canChange(info: AppWidgetProviderInfo) = info.configure != null && info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0
    fun change(activity: Activity, id: Int) = open(activity) { configure(activity, id, CHANGE) }

    fun fillSide(tiles: List<WidgetTile>) {
        side = tiles
        prefs.edit { putString("side", widgetText(tiles)) }
    }

    fun fillLock(tile: WidgetTile?) {
        lock?.let { drop(it.id) }
        lock = tile?.run { copy(down = down.coerceAtMost(LOCK_ROWS)) }
        prefs.edit { putString("lock", widgetText(listOfNotNull(lock))) }
    }

    /** من الرئيسية أو الصفحة الجانبية، ومن النظام بعد أن تمر مهلة التراجع. */
    fun remove(tile: WidgetTile) {
        val at = side.indexOfFirst { it.id == tile.id }
        if (at < 0) return app.vm.take(tile)
        fillSide(side - side[at])
        app.vm.lose("أُزيلت الأداة", back = { fillSide(side.take(at) + tile + side.drop(at)) }) { drop(tile.id) }
    }
}

val LauncherViewModel.widgets get() = getApplication<Harf>().widgets

class WidgetHostView(context: Context) : AppWidgetHostView(context) {
    private var last: RemoteViews? = null
    private var light = false
    // أثناء السحب يتغير المقاس مرات، فلا يُخبر صاحبها إلا حين يستقر.
    private val tell = Runnable {
        val density = resources.displayMetrics.density
        updateAppWidgetSize(Bundle(), listOf(SizeF(width / density, height / density)))
    }

    override fun updateAppWidget(views: RemoteViews?) {
        last = views
        super.updateAppWidget(views)
    }

    /** لبعض الأدوات نص داكن لما فتح من الخلفيات. */
    fun sitOn(light: Boolean) {
        if (this.light == light) return
        this.light = light
        setOnLightBackground(light)
        last?.let(::updateAppWidget)
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        super.onSizeChanged(w, h, oldW, oldH)
        removeCallbacks(tell)
        if (w > 0 && h > 0) postDelayed(tell, SETTLE_MS)
    }

    private var down = Offset.Zero
    private var finger = Offset.Zero

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        finger = Offset(event.x, event.y)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) down = finger
        return super.dispatchTouchEvent(event)
    }

    // تصل اللمسة إلى القائمة قبل الرئيسية، وتطلبها لنفسها ولو لم يبق فيها ما يُمرَّر.
    override fun requestDisallowInterceptTouchEvent(disallow: Boolean) {
        if (!disallow || takes(down, finger - down)) super.requestDisallowInterceptTouchEvent(disallow)
    }

    fun takes(from: Offset, moved: Offset) = abs(moved.y) > abs(moved.x) && scrolls(from.x, from.y, up = moved.y < 0)
}

/** هل تحت هذه النقطة ما يتمرر في هذا الاتجاه؟ [up] الإصبع يصعد. */
private fun View.scrolls(x: Float, y: Float, up: Boolean): Boolean = when {
    // بطاقاتها تدور، فيكفيها اتجاه واحد ويبقى السحب إلى الأسفل للوحة.
    this is StackView -> up
    canScrollVertically(if (up) 1 else -1) -> true
    this !is ViewGroup -> false
    else -> children.any { it.isVisible && x >= it.left && x < it.right && y >= it.top && y < it.bottom && it.scrolls(x - it.left, y - it.top, up) }
}

/** قائمة في الأداة تأخذ السحب ما دام فيها ما يُمرَّر، وما عداه للرئيسية: اللوحة والدرج والصفحات. */
private fun Modifier.scrollsInside(view: () -> WidgetHostView?) = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        while (true) {
            val finger = awaitPointerEvent().changes.find { it.id == down.id } ?: break
            if (!finger.pressed || finger.isConsumed) break
            val moved = finger.position - down.position
            if (abs(moved.x) > viewConfiguration.touchSlop && abs(moved.x) >= abs(moved.y)) break
            if (abs(moved.y) < viewConfiguration.touchSlop) continue
            val widget = view()
            if (widget != null && widget.takes(down.position, moved)) {
                // بعد هذا تصل اللمسة إلى الأداة قبل ما حولها.
                widget.parent?.requestDisallowInterceptTouchEvent(true)
                finger.consume()
            }
            break
        }
    }
}

/** أداة تطبيق آخر داخل خاناتها. لا تُعرض الأداة نفسها في مكانين معًا. */
@Composable
fun WidgetView(vm: LauncherViewModel, tile: WidgetTile, modifier: Modifier) {
    val widgets = vm.widgets
    val info = remember(tile.id, widgets.version) { widgets.info(tile.id) }
    val window = LocalWindowInfo.current.containerSize
    var place by remember { mutableStateOf<Rect?>(null) }
    val backdrop = vm.backdrop
    val light = backdrop != null && (place?.let { backdrop.tone(it).luminance() > DARK_INK_OVER } ?: backdrop.light)
    val spot = modifier.onLayoutRectChanged(debounceMillis = SETTLE_MS) {
        val at = it.boundsInRoot
        // صفحة لم تصل بعد: مكانها حين تصل، فالصفحات بعرض الشاشة.
        val left = at.left.mod(window.width.coerceAtLeast(1)).toFloat()
        place = Rect(left / window.width, at.top / window.height.toFloat(), (left + at.width) / window.width, at.bottom / window.height.toFloat())
    }
    if (info == null) return Absent(vm, tile, if (light) NIGHT else Color.White, spot)
    key(tile.id) {
        val shown = remember { arrayOfNulls<WidgetHostView>(1) }
        AndroidView(
            { context -> widgets.view(context, tile.id, info, light).also { shown[0] = it } },
            spot.scrollsInside { shown[0] },
        ) { it.sitOn(light) }
    }
}

/** أداة شاشة القفل، تُرى ولا تُستعمل قبل فتحه: لمستها تفتحه ثم تفتح تطبيقها. */
@Composable
fun LockWidget(vm: LauncherViewModel, act: (then: () -> Unit) -> Unit, modifier: Modifier) {
    val widgets = vm.widgets
    val tile = widgets.lock ?: return
    // غاب تطبيقها، فمكانها للإشعارات.
    val info = remember(tile.id, widgets.version) { widgets.info(tile.id) } ?: return
    val view = LocalView.current
    var bounds by remember { mutableStateOf(Rect.Zero) }
    Box(modifier.fillMaxWidth((tile.across / widgets.cells.columns.toFloat()).coerceAtMost(1f)).height((tile.down * widgets.cells.height).dp).onGloballyPositioned { bounds = it.boundsInWindow() }) {
        // شاشة القفل تُهدم مع كل فتح، والأداة تبقى بعدها، فلا تُبنى بها.
        CompositionLocalProvider(LocalContext provides view.context.applicationContext) { WidgetView(vm, tile, Modifier.matchParentSize()) }
        Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "افتح تطبيقها") {
            act { vm.apps?.find { it.component.packageName == info.provider.packageName && it.user == info.profile }?.let { vm.launch(it, view, bounds) } }
        })
    }
}

/** حُذف تطبيقها أو يُحدَّث الآن. */
@Composable
private fun Absent(vm: LauncherViewModel, tile: WidgetTile, ink: Color, modifier: Modifier) {
    Box(
        modifier.padding(8.dp).drawBehind {
            val line = 1.dp.toPx()
            drawRoundRect(ink.copy(alpha = .4f), Offset(line / 2, line / 2), size.copy(size.width - line, size.height - line), CornerRadius(24.dp.toPx()), Stroke(line))
        },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("تطبيقها غائب", Modifier.padding(horizontal = 6.dp), color = ink, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
            if (!vm.options.locked) Box(
                Modifier.clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button) { vm.widgets.remove(tile) }.heightIn(min = 48.dp).padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) { Text("أزِلها", color = ink, style = MaterialTheme.typography.labelLarge) }
        }
    }
}
