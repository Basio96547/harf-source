package app.harf.launcher

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon as Picture
import android.os.Bundle
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val MAX_CARDS = 4
private val CARD = 72.dp
private val ICON = 46.dp
private val GAP = 10.dp
private val CORNER = 26.dp
private val ROOM_ABOVE = 160.dp

/**
 * أحدث الإشعارات تحت الساعة، بعدد ما يتسع له المكان.
 * [act] يفتح القفل أولًا ثم ينفّذ ما يُعطى له. [wake] من 0 والشاشة خافتة إلى 1.
 */
@Composable
fun NoteCards(vm: LauncherViewModel, glass: GlassSource, privacy: Privacy, wake: () -> Float, act: (then: () -> Unit) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf<String?>(null) }
    BoxWithConstraints(modifier, contentAlignment = Alignment.BottomCenter) {
        val room = ((maxHeight + GAP) / (CARD + GAP)).toInt().coerceIn(0, MAX_CARDS)
        val hint = vm.showNotesHint && room > 0
        val all = Notes.cards.filter { it.isListed(privacy) }
        // البطاقة المفتوحة تأخذ مكان بطاقتين.
        val opened = all.find { it.key == expanded }
        val space = room - (if (hint) 1 else 0) - (if (opened != null) 2 else 0)
        val notes = all.take(space.coerceAtLeast(0)).let { if (opened == null || opened in it) it else listOf(opened) + it.drop(1) }

        // تخرج كل بطاقة من أيقونتها الصغيرة تحت الساعة حين تضيء الشاشة.
        fun rise(order: Int) = Modifier.graphicsLayer {
            val here = (wake() * 1.5f - order * .12f).coerceIn(0f, 1f)
            translationY = (here - 1) * (70 + order * 40).dp.toPx()
            scaleX = .3f + .7f * here
            scaleY = .6f + .4f * here
            alpha = here
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
        Row(
            Modifier.align(Alignment.TopCenter).graphicsLayer {
                val asleep = (1 - wake() * 2.5f).coerceIn(0f, 1f)
                alpha = asleep
                scaleX = 1 + (1 - asleep) * .6f
                scaleY = scaleX
            },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (icon in notes.mapNotNull { vm.appOf(it)?.icon }.distinct()) Image(icon, contentDescription = null, Modifier.size(20.dp))
        }
        // قائمة لا تُمرَّر: وظيفتها أن تنزلق البطاقات إلى أماكنها حين يصل إشعار أو يُحذف.
        LazyColumn(
            // القائمة أطول من مكانها بهامش علوي، وإلا قُصت البطاقات وهي نازلة من تحت الساعة.
            Modifier.layout { measurable, constraints ->
                val extra = ROOM_ABOVE.roundToPx()
                val list = measurable.measure(constraints.copy(maxHeight = constraints.maxHeight + extra))
                layout(list.width, list.height - extra) { list.place(0, -extra) }
            },
            contentPadding = PaddingValues(top = ROOM_ABOVE),
            verticalArrangement = Arrangement.spacedBy(GAP),
            userScrollEnabled = false,
        ) {
            if (hint) item(key = "hint") {
                NotesHint(glass, Modifier.animateItem().then(rise(0)), onOpen = { act(context::openNotesAccess) }, onDismiss = vm::dismissNotesHint)
            }
            itemsIndexed(notes, key = { _, it -> it.key }) { i, note ->
                NoteCard(
                    vm, glass, note, note.showsText(privacy), expanded == note.key,
                    Modifier.animateItem(placementSpec = spring(dampingRatio = .7f, stiffness = 380f)).then(rise(i)),
                    onExpand = { expanded = if (expanded == note.key) null else note.key },
                    act = act,
                    // الكتابة فوق القفل تكشف المحادثة، فيُفتح القفل أولًا ويكمل الرد في الرئيسية.
                    onReply = {
                        act {
                            Notes.arrival = Arrival(note, reply = true)
                            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    },
                )
            }
        }
    }
}

fun LauncherViewModel.appOf(note: Note) = apps?.find { it.component.packageName == note.packageName && it.user == note.user }

@Composable
fun NotesHint(glass: GlassSource, modifier: Modifier, onOpen: () -> Unit, onDismiss: (() -> Unit)? = null) = Card(
    glass, modifier, "إشعاراتك هنا وعلى الأيقونات",
    if (onDismiss == null) "اضغط للتفعيل" else "اضغط للتفعيل، أو اسحب جانبًا للإخفاء",
    onOpen = onOpen, onDismiss = onDismiss,
)

/**
 * [group] إشعارات تطبيق واحد مكدسة تحت أحدثها: الضغط يفتحها عبر [onUnfold]، والسحب يشملها كلها.
 * [onReply] فارغة تعني أن الرد يُكتب داخل البطاقة نفسها.
 */
@Composable
fun NoteCard(
    vm: LauncherViewModel,
    glass: GlassSource,
    note: Note,
    showText: Boolean,
    expanded: Boolean,
    modifier: Modifier,
    onExpand: () -> Unit,
    act: (then: () -> Unit) -> Unit,
    blur: Dp = READ,
    calm: Float = 0f,
    startReplying: Boolean = false,
    group: List<Note> = listOf(note),
    onUnfold: (() -> Unit)? = null,
    onReply: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = vm.appOf(note)
    var replying by remember(expanded) { mutableStateOf(startReplying && expanded) }
    val face = rememberPicture(note.face.takeIf { showText }, ICON)
    val picture = rememberPicture(note.picture.takeIf { showText }, 200.dp)
    val chat = note.talk.isNotEmpty()
    fun snooze() {
        for (each in group) Notes.snooze(each.key)
        context.toast("سيعود بعد $SNOOZE_MINUTES دقيقة")
    }
    Card(
        glass, modifier,
        if (showText) note.title.ifEmpty { note.text } else app?.label ?: "إشعار",
        if (!showText) "افتح القفل لتراه" else if (note.title.isEmpty()) "" else if (expanded) note.full else note.text,
        onOpen = onUnfold ?: { act { vm.detours++; context.open(note) } },
        onDismiss = if (note.fixed) null else ({ for (each in group) Notes.cancel(each.key) }),
        onSnooze = if (note.fixed) null else ::snooze,
        blur = blur,
        calm = calm,
        expanded = expanded || note.urgent,
        onExpand = if (note.urgent) null else onUnfold ?: onExpand,
        small = note.quiet && !expanded,
        under = group.size - 1,
        talk = if (showText) note.talk else emptyList(),
        progress = note.progress,
        picture = picture,
        icon = { size ->
            if (chat && face != null) Box(Modifier.size(size)) {
                Image(face, contentDescription = null, Modifier.fillMaxSize().clip(CircleShape), contentScale = ContentScale.Crop)
                if (app != null) Image(app.icon, app.label, Modifier.align(Alignment.BottomEnd).offset(x = 4.dp, y = 3.dp).size(size * .44f))
            } else if (app != null) Image(app.icon, app.label, Modifier.size(size))
        },
        mark = { ink ->
            if (group.size > 1) Text(
                ltr("+${group.size - 1}"),
                Modifier.drawBehind { drawRoundRect(ink.color, alpha = .18f, cornerRadius = CornerRadius(size.height / 2)) }.padding(horizontal = 7.dp),
                color = ink.color, style = MaterialTheme.typography.labelSmall,
            )
            val part = note.progress?.part
            if (note.clock != null) Ticker(note.clock, ink)
            else if (part != null) Text(ltr("${(part * 100).roundToInt()}%"), color = ink.color, style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
            else if (!note.urgent) Ago(note.time, ink)
        },
        thumb = if (chat || expanded) null else picture ?: face,
    ) {
        AnimatedContent(replying && note.reply != null, transitionSpec = { swap() }, label = "reply") { writing -> if (writing && note.reply != null) ReplyField(glass) { words ->
            if (context.reply(note.reply, words)) context.toast("أُرسل الرد") else context.toast("انتهت صلاحية هذا الإشعار")
            onExpand()
        } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (note.reply != null) GlassButton(glass, "رد", R.drawable.ic_reply) { onReply?.invoke() ?: run { replying = true } }
            if (!note.fixed) GlassButton(glass, "إخفاء $SNOOZE_MINUTES دقيقة", R.drawable.ic_snooze, ::snooze)
            if (showText) BubbleButton(vm, glass, note)
            if (showText) for (action in note.actions) GlassButton(glass, action.title.toString()) {
                act { context.send(action.actionIntent) }
            }
        } }
    }
}

/** تُفك خارج خيط الرسم، وتبقى السابقة حتى تجهز التالية فلا تومض مع كل رسالة. */
@Composable
private fun rememberPicture(icon: Picture?, side: Dp): ImageBitmap? {
    val context = LocalContext.current
    val least = with(LocalDensity.current) { side.toPx() }
    val picture by produceState<ImageBitmap?>(null, icon) {
        value = if (icon == null) null else withContext(Dispatchers.IO) {
            try {
                icon.loadDrawable(context)?.takeIf { it.intrinsicWidth > 0 && it.intrinsicHeight > 0 }?.run {
                    val scale = (least / minOf(intrinsicWidth, intrinsicHeight)).coerceAtMost(1f)
                    toBitmap((intrinsicWidth * scale).toInt().coerceAtLeast(1), (intrinsicHeight * scale).toInt().coerceAtLeast(1)).asImageBitmap()
                }
            } catch (_: RuntimeException) { // صورة سُحب إذن قراءتها، أو أكبر من أن تُفك.
                null
            }
        }
    }
    return picture
}

@Composable
private fun Ago(time: Long, ink: GlassInk) {
    val now by rememberMinute()
    Text(agoText((now.time - time).coerceAtLeast(0)), color = ink.quiet, style = MaterialTheme.typography.labelSmall, maxLines = 1)
}

/** مدة المكالمة أو ما بقي من المؤقت، تمشي وحدها. */
@Composable
private fun Ticker(clock: Ticking, ink: GlassInk) {
    fun left() = (System.currentTimeMillis() - clock.base).let { if (clock.down) -it else it }.coerceAtLeast(0)
    var shown by remember(clock.base, clock.down) { mutableLongStateOf(left()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(clock.base, clock.down) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                shown = left()
                delay(if (clock.down) shown % 1000 + 1 else 1000 - shown % 1000)
            }
        }
    }
    Text(ltr(clockText(shown)), color = ink.color, style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"), maxLines = 1)
}

/** تُقرأ الحركة أثناء الرسم فقط. وما لا يُعرف متى ينتهي تمر فيه قطعة من أوله إلى آخره. */
@Composable
private fun Bar(progress: Loading, ink: GlassInk) {
    val done = animateFloatAsState(progress.part ?: 0f, spring(stiffness = 120f), label = "done")
    val pass = if (progress.part == null) rememberInfiniteTransition(label = "pass").animateFloat(0f, 1f, infiniteRepeatable(tween(1_600, easing = LinearEasing)), label = "pass") else null
    Spacer(Modifier.padding(top = 7.dp, bottom = 2.dp).fillMaxWidth().height(5.dp).drawBehind {
        val round = CornerRadius(size.height / 2)
        drawRoundRect(ink.color, alpha = .22f, cornerRadius = round)
        // يمتلئ من اليمين مع اتجاه القراءة.
        val (from, to) = if (pass == null) 0f to done.value else (pass.value * 1.4f - .4f).coerceAtLeast(0f) to (pass.value * 1.4f).coerceAtMost(1f)
        val wide = size.width * (to - from).coerceAtLeast(0f)
        if (wide > 0f) drawRoundRect(ink.color, Offset(size.width * (1 - to), 0f), Size(wide, size.height), round)
    })
}

/** ما ينكشف تحت البطاقة وهي تُسحب: يقول ما سيحدث قبل أن تترك إصبعك. */
@Composable
private fun Fate(glass: GlassSource, state: SwipeToDismissBoxState) {
    val way = state.dismissDirection
    if (way == SwipeToDismissBoxValue.Settled) return
    val snoozes = way == SwipeToDismissBoxValue.StartToEnd
    val ink = rememberGlassInk(glass)
    Row(
        Modifier.fillMaxSize().padding(horizontal = 14.dp).graphicsLayer { alpha = (abs(state.requireOffset()) / 80.dp.toPx() - .3f).coerceIn(0f, 1f) },
        if (snoozes) Arrangement.Start else Arrangement.End,
        Alignment.CenterVertically,
    ) {
        Column(Modifier.inked(ink), Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) {
            Icon(painterResource(if (snoozes) R.drawable.ic_snooze else R.drawable.ic_clear), contentDescription = null, Modifier.size(24.dp), tint = ink.color)
            Text(if (snoozes) "$SNOOZE_MINUTES دقيقة" else "حذف", color = ink.color, style = MaterialTheme.typography.labelSmall)
        }
    }
}

private val EDGE = 6.dp

/** حواف البطاقات التي تحت الأولى، خطوط لا زجاج. */
private fun Modifier.stacked(under: Int, ink: GlassInk): Modifier {
    val edges = under.coerceAtMost(2)
    if (edges == 0) return this
    return drawBehind {
        val corner = CornerRadius(CORNER.toPx())
        for (i in edges downTo 1) {
            val inset = 14.dp.toPx() * i
            val at = Offset(inset, size.height / 2)
            val card = Size(size.width - inset * 2, size.height / 2 - EDGE.toPx() * (edges - i))
            // يُرسم أسفلها وحده، فلا يظهر تحت زجاج الأولى وهي تُسحب.
            clipRect(top = size.height - EDGE.toPx() * edges) {
                drawRoundRect(ink.color, at, card, corner, alpha = .16f / i)
                drawRoundRect(ink.color, at, card, corner, alpha = .6f / i, style = Stroke(1.dp.toPx()))
            }
        }
    }.padding(bottom = EDGE * edges)
}

/**
 * السحب يمينًا يحذف، ويسارًا يؤجل عبر [onSnooze] إن وُجدت. وبلا [onDismiss] لا تُسحب.
 * [small] سطر واحد لما لا يرن، و[under] كم إشعارًا تحتها.
 */
@Composable
private fun Card(
    glass: GlassSource,
    modifier: Modifier,
    title: String,
    text: String,
    onOpen: () -> Unit,
    onDismiss: (() -> Unit)?,
    onSnooze: (() -> Unit)? = null,
    blur: Dp = READ,
    calm: Float = 0f,
    expanded: Boolean = false,
    onExpand: (() -> Unit)? = null,
    small: Boolean = false,
    under: Int = 0,
    talk: List<Said> = emptyList(),
    progress: Loading? = null,
    picture: ImageBitmap? = null,
    icon: (@Composable (Dp) -> Unit)? = null,
    mark: @Composable (GlassInk) -> Unit = {},
    thumb: ImageBitmap? = null,
    buttons: @Composable () -> Unit = {},
) {
    val touches = remember { MutableInteractionSource() }
    val ink = rememberGlassInk(glass)
    val type = MaterialTheme.typography
    val tall = if (small) 50.dp else CARD
    // لا تُحفظ مع القائمة، وإلا حُذفت الرسالة التالية من المحادثة نفسها قبل أن تراها.
    // وتُقطع مسافة تكفي لقراءة ما سيحدث.
    val state = remember { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled) { it * .28f } }
    SwipeToDismissBox(
        state, backgroundContent = { if (onSnooze != null) Fate(glass, state) }, modifier,
        gesturesEnabled = onDismiss != null,
        onDismiss = { way -> if (way == SwipeToDismissBoxValue.StartToEnd && onSnooze != null) onSnooze() else onDismiss?.invoke() },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .stacked(under, ink)
                .glass(glass, CORNER, ink, blur, calm, rememberGlassTouch(touches))
                .clip(RoundedCornerShape(CORNER))
                .combinedClickable(touches, indication = null, onLongClick = onExpand, onClick = onOpen),
        ) {
            Row(
                Modifier.padding(start = 12.dp, end = if (onExpand == null) 14.dp else 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (icon != null) (if (small) 28.dp else ICON).let { Box(Modifier.padding(top = (tall - it) / 2)) { icon(it) } }
                Column(Modifier.weight(1f).heightIn(min = tall).padding(vertical = if (small) 0.dp else 10.dp), Arrangement.Center) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (small) buildAnnotatedString { append(title); withStyle(SpanStyle(fontWeight = FontWeight.Normal)) { append("  ${text.replace('\n', ' ')}") } } else AnnotatedString(title),
                            Modifier.weight(1f),
                            color = ink.color,
                            style = if (small) type.labelMedium else type.labelLarge.copy(lineHeight = type.labelMedium.lineHeight),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        mark(ink)
                    }
                    if (!small) AnimatedContent(text to expanded, transitionSpec = { swap() }, label = "words") { (words, open) ->
                        if (open && talk.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(top = 2.dp), Arrangement.spacedBy(3.dp)) {
                            for (said in talk) Text(
                                buildAnnotatedString {
                                    if (said.by != null) append("${said.by}: ")
                                    withStyle(SpanStyle(fontWeight = FontWeight.Normal)) { append(said.words) }
                                },
                                color = ink.color, style = type.labelMedium, maxLines = 3, overflow = TextOverflow.Ellipsis,
                            )
                        } else if (words.isNotEmpty()) Text(
                            words,
                            Modifier.fillMaxWidth(),
                            color = ink.color,
                            style = type.labelMedium,
                            maxLines = if (open) 4 else 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (progress != null) Bar(progress, ink)
                }
                if (thumb != null) Image(thumb, contentDescription = null, Modifier.padding(top = (tall - 40.dp) / 2).size(40.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
                if (onExpand != null) {
                    val turn by animateFloatAsState(if (expanded) 180f else 0f, spring(dampingRatio = .6f, stiffness = 400f), label = "turn")
                    val taps = remember { MutableInteractionSource() }
                    Box(
                        Modifier.padding(top = (tall - 48.dp) / 2).jelly(taps, depth = .14f).size(48.dp).clickable(taps, indication = null, onClick = onExpand)
                            .semantics { contentDescription = if (under > 0) "افتح المجموعة" else if (expanded) "أغلق الخيارات" else "خيارات الإشعار" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(R.drawable.ic_expand), contentDescription = null, Modifier.size(22.dp).graphicsLayer { rotationZ = turn }, tint = ink.color)
                    }
                }
            }
            AnimatedVisibility(
                expanded,
                enter = expandVertically(spring(dampingRatio = .72f, stiffness = 420f)) + fadeIn() + scaleIn(spring(dampingRatio = .6f, stiffness = 420f), .8f),
                exit = shrinkVertically(spring(stiffness = 700f)) + fadeOut(),
            ) {
                Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp), Arrangement.spacedBy(10.dp)) {
                    if (picture != null) Image(picture, contentDescription = null, Modifier.fillMaxWidth().heightIn(max = 190.dp).clip(RoundedCornerShape(16.dp)), contentScale = ContentScale.Crop)
                    ink.Provide(buttons)
                }
            }
        }
    }
}

@Composable
fun GlassButton(glass: GlassSource, text: String, icon: Int? = null, onClick: () -> Unit) {
    val touches = remember { MutableInteractionSource() }
    val ink = rememberGlassInk(glass)
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .glassOrWell(glass, 24.dp, ink, touches, READ)
            .clip(CircleShape)
            .clickable(touches, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(painterResource(icon), contentDescription = null, Modifier.size(20.dp), tint = ink.color)
        Text(text, color = ink.color, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
private fun ReplyField(glass: GlassSource, onSend: (String) -> Unit) {
    var words by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val ink = rememberGlassInk(glass)
    val touches = remember { MutableInteractionSource() }
    val ready by animateFloatAsState(if (words.isBlank()) 0f else 1f, spring(dampingRatio = .55f, stiffness = 500f), label = "ready")
    fun send() { if (words.isNotBlank()) onSend(words.trim()) }
    LaunchedEffect(focus) { focus.requestFocus() }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
        BasicTextField(
            words,
            { words = it },
            Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "نص الرد" },
            textStyle = MaterialTheme.typography.labelLarge.copy(color = ink.color),
            cursorBrush = SolidColor(ink.color),
            maxLines = 4,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions { send() },
        ) { field ->
            Box(
                Modifier.heightIn(min = 48.dp).well(ink, 24.dp).animateContentSize(spring(dampingRatio = .8f, stiffness = 400f)).padding(horizontal = 16.dp, vertical = 11.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (words.isEmpty()) Text("اكتب ردًا", color = ink.quiet, style = MaterialTheme.typography.labelLarge)
                field()
            }
        }
        Box(
            Modifier
                .jelly(touches, depth = .14f)
                .graphicsLayer { scaleX = .8f + .2f * ready; scaleY = scaleX; alpha = .55f + .45f * ready }
                .size(48.dp)
                .well(ink, 24.dp)
                .clip(CircleShape)
                .clickable(touches, indication = null, enabled = words.isNotBlank(), onClick = ::send),
            contentAlignment = Alignment.Center,
        ) { Icon(painterResource(R.drawable.ic_send), "أرسل", Modifier.size(24.dp), tint = ink.color) }
    }
}

fun Context.open(note: Note) {
    if (note.open == null) return
    if (!send(note.open) || note.autoCancel) Notes.cancel(note.key)
}

/** false إذا سحب التطبيق طلبه. */
fun Context.send(request: PendingIntent) = try {
    // منذ أندرويد 14 لا يفتح الإشعار شيئًا إن لم يأذن مُرسِل الطلب صراحة.
    request.send(
        ActivityOptions.makeBasic()
            .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            .toBundle()
    )
    true
} catch (_: PendingIntent.CanceledException) {
    toast("انتهت صلاحية هذا الإشعار")
    false
}

fun Context.reply(action: Notification.Action, words: String): Boolean {
    val answers = Bundle().apply { for (input in action.remoteInputs) putCharSequence(input.resultKey, words) }
    val intent = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
    RemoteInput.addResultsToIntent(action.remoteInputs, intent, answers)
    RemoteInput.setResultsSource(intent, RemoteInput.SOURCE_FREE_FORM_INPUT)
    return try {
        action.actionIntent.send(this, 0, intent)
        true
    } catch (_: PendingIntent.CanceledException) {
        false
    }
}

fun Context.openNotesAccess() {
    val details = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
        Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
        ComponentName(this, NotesService::class.java).flattenToString(),
    )
    try {
        startActivity(details)
    } catch (_: ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }
}
