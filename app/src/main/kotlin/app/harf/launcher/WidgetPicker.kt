package app.harf.launcher

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.UserHandle
import android.view.MotionEvent
import android.view.View
import android.widget.RemoteViews
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.toBitmap
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val HOME = AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN

/** أداة يعرضها تطبيقها، ومقاسها أول ما توضع. */
private class Offer(val info: AppWidgetProviderInfo, val label: String, val across: Int, val down: Int) {
    val key = "${info.provider.flattenToString()} ${info.profile.hashCode()}"
}

private class Maker(val key: String, val label: String, val icon: ImageBitmap?, val offers: List<Offer>) {
    val sortKey = dictionaryKey(label)
    val spelling = normalize(label)
}

private suspend fun LauncherViewModel.makers(context: Context): List<Maker> = withContext(Dispatchers.IO) {
    val packages = context.packageManager
    val manager = AppWidgetManager.getInstance(context)
    val cells = widgets.cells
    launcherApps.profiles.flatMap(manager::getInstalledProvidersForProfile)
        .filter { it.widgetCategory and HOME != 0 && it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER == 0 }
        .groupBy { it.provider.packageName to it.profile }
        .map { (owner, infos) ->
            val (name, user) = owner
            val app = infos.first().activityInfo.applicationInfo
            Maker(
                "$name ${user.hashCode()}", app.loadLabel(packages).toString(), iconOf(context, name, user, app),
                infos.map { info ->
                    Offer(info, info.loadLabel(packages), widgets.across(info).start(cells.width, cells.columns), widgets.down(info).start(cells.height, cells.rows))
                }.sortedBy { it.across * it.down },
            )
        }
        .sortedWith(compareBy({ sectionRank(sectionOf(it.sortKey)) }, { it.sortKey }))
}

/** أيقونته كما هي في الرئيسية، وما لا أيقونة له هناك تُرسم له. */
private fun LauncherViewModel.iconOf(context: Context, name: String, user: UserHandle, app: ApplicationInfo): ImageBitmap? =
    apps.orEmpty().find { it.component.packageName == name && it.user == user }?.icon
        ?: appIcon(app.loadIcon(context.packageManager), (52 * context.resources.displayMetrics.density).toInt(), options.iconShape).asImageBitmap()

/** قائمة أدوات كل التطبيقات، لوحة تصعد من أسفل الشاشة. [onPick] بعد أن يأذن بها النظام وتنتهي إعداداتها. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WidgetPicker(vm: LauncherViewModel, glass: GlassSource, onPick: (WidgetTile) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val focus = LocalFocusManager.current
    val makers by produceState<List<Maker>?>(null, vm.widgets.version, vm.apps) { value = vm.makers(context) }
    var words by remember { mutableStateOf("") }
    var opened by remember { mutableStateOf<String?>(null) }
    val sought = normalize(words)
    val found = makers.orEmpty().filter { sought in it.spelling }

    val scope = rememberCoroutineScope()
    val ink = rememberGlassInk(glass)
    // كم نزلت اللوحة: 0 مفتوحة و1 خارج الشاشة.
    val down = remember { Animatable(1f) }
    var tall by remember { mutableIntStateOf(1) }
    LaunchedEffect(Unit) { down.animateTo(0f, spring(dampingRatio = .8f, stiffness = 320f)) }
    fun close() {
        focus.clearFocus()
        scope.launch {
            down.animateTo(1f, spring(stiffness = 500f))
            onClose()
        }
    }
    BackHandler(onBack = ::close)
    fun pick(offer: Offer) {
        if (activity != null) vm.widgets.add(activity, offer.info, offer.across, offer.down) { onPick(it); close() }
    }

    Box(
        Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { close() } }.windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility).imePadding().padding(10.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxHeight(.82f)
                .onSizeChanged { tall = it.height.coerceAtLeast(1) }
                .graphicsLayer { translationY = down.value.coerceAtLeast(-.02f) * (size.height + 60.dp.toPx()) }
                .fillMaxWidth()
                .glass(glass, 34.dp, ink, blur = 28.dp, calm = .5f)
                .clip(RoundedCornerShape(34.dp))
                .pointerInput(Unit) { detectTapGestures { focus.clearFocus() } },
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .draggable(
                        rememberDraggableState { dy -> scope.follow(down, (down.value + dy / tall).coerceAtLeast(0f)) },
                        Orientation.Vertical,
                        onDragStopped = { speed -> if (speed > tall || down.value > .3f && speed > -tall) close() else down.animateTo(0f, spring(dampingRatio = .8f, stiffness = 400f)) },
                    )
                    .padding(start = 22.dp, end = 22.dp, top = 10.dp, bottom = 12.dp),
                Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(38.dp, 5.dp).background(ink.color.copy(alpha = .55f), CircleShape))
                Text("الأدوات", color = ink.color, style = MaterialTheme.typography.bodyLarge)
                BasicTextField(
                    words,
                    { words = it },
                    Modifier.fillMaxWidth().semantics { contentDescription = "ابحث عن تطبيق" },
                    textStyle = MaterialTheme.typography.labelLarge.copy(color = ink.color),
                    cursorBrush = SolidColor(ink.color),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions { focus.clearFocus() },
                ) { field ->
                    Box(Modifier.heightIn(min = 48.dp).well(ink, 24.dp).padding(horizontal = 18.dp), contentAlignment = Alignment.CenterStart) {
                        if (words.isEmpty()) Text("ابحث باسم التطبيق", color = ink.quiet, style = MaterialTheme.typography.labelLarge)
                        field()
                    }
                }
            }
            if (makers == null) CircularProgressIndicator(Modifier.padding(24.dp).align(Alignment.CenterHorizontally), color = ink.color)
            else if (found.isEmpty()) Text(
                if (words.isEmpty()) "لا أدوات في تطبيقاتك" else "لا تطبيق بهذا الاسم له أدوات",
                Modifier.fillMaxWidth().padding(24.dp), color = ink.color, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge,
            )
            LazyVerticalGrid(
                GridCells.Fixed(2),
                Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for (maker in found) {
                    val open = opened == maker.key || found.size == 1
                    item(maker.key, span = { GridItemSpan(maxLineSpan) }, contentType = "maker") {
                        MakerRow(maker, open, ink, Modifier.animateItem()) { opened = if (opened == maker.key) null else maker.key }
                    }
                    if (open) items(maker.offers, key = { it.key }, span = { GridItemSpan(if (it.across > 2) maxLineSpan else 1) }, contentType = { "offer" }) { offer ->
                        OfferCard(vm, offer, maker.icon, ink, Modifier.animateItem()) { pick(offer) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MakerRow(maker: Maker, open: Boolean, ink: GlassInk, modifier: Modifier, onClick: () -> Unit) {
    val touches = remember { MutableInteractionSource() }
    val turn by animateFloatAsState(if (open) 180f else 0f, spring(dampingRatio = .6f, stiffness = 420f), label = "turn")
    Row(
        modifier.jelly(touches, depth = .04f).clickable(touches, indication = null, role = Role.Button, onClick = onClick).fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 4.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        maker.icon?.let { Image(it, contentDescription = null, Modifier.size(44.dp)) }
        Text(maker.label, Modifier.weight(1f), color = ink.color, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("${maker.offers.size}", color = ink.quiet, style = MaterialTheme.typography.labelLarge)
        Icon(painterResource(R.drawable.ic_expand), contentDescription = null, Modifier.size(22.dp).graphicsLayer { rotationZ = turn }, tint = ink.color)
    }
}

@Composable
private fun OfferCard(vm: LauncherViewModel, offer: Offer, icon: ImageBitmap?, ink: GlassInk, modifier: Modifier, onClick: () -> Unit) {
    val touches = remember { MutableInteractionSource() }
    Column(
        modifier
            .jelly(touches, depth = .05f)
            .well(ink, 24.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(touches, indication = null, role = Role.Button, onClick = onClick)
            .clearAndSetSemantics { contentDescription = "أضف ${offer.label}، ${offer.across} في ${offer.down}" }
            .padding(12.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterHorizontally,
    ) {
        Preview(vm, offer, icon)
        Text(offer.label, color = ink.color, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(ltr("${offer.across}×${offer.down}"), color = ink.quiet, style = MaterialTheme.typography.labelMedium)
    }
}

private sealed interface Look {
    /** null: التخطيط الذي يذكره [AppWidgetProviderInfo.previewLayout]. */
    class Drawn(val views: RemoteViews?) : Look
    class Picture(val image: ImageBitmap) : Look
    data object None : Look
}

/** أصدق ما عند صاحبها: معاينة أعدّها الآن، ثم تخطيطها، ثم صورتها. [draws] false إن فشل رسم ما قبل الصورة. */
private suspend fun Context.look(offer: Offer, draws: Boolean): Look = withContext(Dispatchers.IO) {
    val info = offer.info
    val metrics = resources.displayMetrics
    if (draws && info.generatedPreviewCategories and HOME != 0) {
        AppWidgetManager.getInstance(this@look).getWidgetPreview(info.provider, info.profile, HOME)?.let { return@withContext Look.Drawn(it) }
    }
    if (draws && info.previewLayout != 0) return@withContext Look.Drawn(null)
    val picture = info.loadPreviewImage(this@look, metrics.densityDpi)
    if (picture == null || picture.intrinsicWidth <= 0 || picture.intrinsicHeight <= 0) return@withContext Look.None
    // صور بعض التطبيقات أكبر من الشاشة نفسها.
    val scale = (metrics.widthPixels / 2f / maxOf(picture.intrinsicWidth, picture.intrinsicHeight)).coerceAtMost(1f)
    Look.Picture(picture.toBitmap((picture.intrinsicWidth * scale).roundToInt().coerceAtLeast(1), (picture.intrinsicHeight * scale).roundToInt().coerceAtLeast(1)).asImageBitmap())
}

@Composable
private fun Preview(vm: LauncherViewModel, offer: Offer, icon: ImageBitmap?) {
    val context = LocalContext.current
    val cells = vm.widgets.cells
    var draws by remember(offer) { mutableStateOf(true) }
    val look by produceState<Look?>(null, offer, draws) { value = context.look(offer, draws) }
    val wide = (offer.across * cells.width).dp
    val tall = (offer.down * cells.height).dp
    Box(Modifier.fillMaxWidth().heightIn(min = 72.dp), contentAlignment = Alignment.Center) {
        when (val now = look) {
            null -> Unit
            is Look.Picture -> Image(now.image, contentDescription = null, Modifier.heightIn(max = 180.dp))
            is Look.None -> icon?.let { Image(it, contentDescription = null, Modifier.size(52.dp)) }
            // تُبنى بمقاسها الحقيقي ثم تُصغَّر، فلا يتغير ترتيب ما فيها.
            is Look.Drawn -> AndroidView(
                { PreviewView(it, onBroken = { draws = false }).apply { show(offer.info, now.views) } },
                Modifier.layout { measurable, room ->
                    val view = measurable.measure(Constraints.fixed(wide.roundToPx(), tall.roundToPx()))
                    val scale = minOf(room.maxWidth / view.width.toFloat(), 180.dp.toPx() / view.height, 1f)
                    val (w, h) = (view.width * scale).roundToInt() to (view.height * scale).roundToInt()
                    layout(w, h) {
                        view.placeWithLayer((w - view.width) / 2, (h - view.height) / 2) {
                            scaleX = scale
                            scaleY = scale
                        }
                    }
                },
            )
        }
    }
}

private class PreviewView(context: Context, private val onBroken: () -> Unit) : AppWidgetHostView(context) {
    fun show(info: AppWidgetProviderInfo, views: RemoteViews?) {
        // بلا معاينة جاهزة يرسم النظام أول تخطيط للأداة، فيوضع مكانه تخطيط معاينتها.
        setAppWidget(-1, if (views != null) info else info.clone().apply { initialLayout = previewLayout })
        updateAppWidget(views)
    }

    override fun getErrorView(): View {
        post(onBroken)
        return View(context)
    }

    /** اللمسة للبطاقة كلها، لا لزر داخل المعاينة. */
    override fun dispatchTouchEvent(event: MotionEvent) = false
}
