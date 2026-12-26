package app.harf.launcher

import android.annotation.SuppressLint
import android.content.Intent
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Badge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.hypot
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val HEAD = 80.dp
/** كم من الثانية تكمل فيها سيرها بعد أن تتركها، فتستقر حيث قُذفت لا حيث رُفع الإصبع. */
private const val GLIDE = .12f

/** رسائل المحادثات التي اخترت لها فقاعة، الأحدث أولًا. تختفي حين تُقرأ أو تُحذف كأي إشعار. */
fun talks(notes: List<Note>, bubbles: Set<String>) = notes.filter { it.reply != null && it.key in bubbles }.sortedByDescending { it.time }

/** زر البطاقة الذي يجعل محادثتها فقاعة، أو يعيدها إشعارًا عاديًا. */
@Composable
fun BubbleButton(vm: LauncherViewModel, glass: GlassSource, note: Note) {
    if (!Takeover.on || note.reply == null) return
    val on = note.key in vm.options.bubbles
    GlassButton(glass, if (on) "بلا فقاعة" else "فقاعة", R.drawable.ic_bubble) { vm.options.run { bubbles = if (on) bubbles - note.key else bubbles + note.key } }
}

/** رأس المحادثة فوق التطبيقات، في نافذة [Takeover] صغيرة بقدره. */
class Bubbles(private val harf: Harf, private val windows: WindowManager, private val add: (LayoutParams, @Composable (View, LayoutParams) -> Unit) -> View?) {
    private var head: View? = null
    /** مكانه الأخير، ويبقى له حتى تُعاد الخدمة. */
    private var x = 0
    private var y = 0

    fun show(wanted: Boolean, params: () -> LayoutParams) {
        if (!wanted) return remove()
        if (head != null) return
        val density = harf.resources.displayMetrics.density
        val screen = windows.maximumWindowMetrics.bounds
        val size = (HEAD.value * density).toInt()
        if (y == 0) { x = 0; y = screen.height() / 4 }
        head = add(params().apply {
            width = size
            height = size
            gravity = Gravity.TOP or Gravity.LEFT
            x = this@Bubbles.x.coerceAtMost(screen.width() - size)
            y = this@Bubbles.y.coerceAtMost(screen.height() - size)
        }) { view, at -> Head(view, at) }
    }

    fun remove() {
        head?.let(windows::removeViewImmediate)
        head = null
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @SuppressLint("ClickableViewAccessibility")
    @Composable
    private fun Head(view: View, at: LayoutParams) {
        val vm = harf.vm
        val backdrop = vm.backdrop ?: return
        val scope = rememberCoroutineScope()
        val glass = rememberGlassSource(backdrop, { Offset.Zero }, { 0f }) {}
        val ink = rememberGlassInk(glass)
        val all = talks(Notes.all, vm.options.bubbles)
        var last by remember { mutableStateOf<Note?>(null) }
        if (all.isNotEmpty()) last = all.first()
        val note = last ?: return
        val pop = remember { Animatable(0f) }
        LaunchedEffect(note.key, note.time) { pop.animateTo(1f, spring(dampingRatio = .5f, stiffness = 380f), initialVelocity = 6f) }
        val screen = remember { windows.maximumWindowMetrics.bounds }
        val motion = remember { arrayOfNulls<Job>(1) }

        fun move(toX: Int, toY: Int) {
            at.x = toX
            at.y = toY.coerceIn(0, screen.height() - at.height)
            x = at.x
            y = at.y
            if (view.isAttachedToWindow) windows.updateViewLayout(view, at)
        }
        /** يكمل طريقه بسرعة الإصبع، ويلتصق بالحافة التي قُذف نحوها. */
        fun settle(speed: Offset = Offset.Zero) {
            val from = Offset(at.x.toFloat(), at.y.toFloat())
            val aim = from + speed * GLIDE
            val to = Offset(if (aim.x + at.width / 2 < screen.width() / 2) 0f else (screen.width() - at.width).toFloat(), aim.y.coerceIn(0f, (screen.height() - at.height).toFloat()))
            motion[0] = scope.launch { animate(Offset.VectorConverter, from, to, speed, spring(dampingRatio = .68f, stiffness = 320f)) { now, _ -> move(now.x.toInt(), now.y.toInt()) } }
        }
        val pace = remember { VelocityTracker.obtain() }
        DisposableEffect(pace) { onDispose(pace::recycle) }
        val down = remember { FloatArray(4) }
        val slop = remember { android.view.ViewConfiguration.get(view.context).scaledTouchSlop }
        var dragged by remember { mutableStateOf(false) }

        val tall = screen.height() / harf.resources.displayMetrics.density
        val wide = screen.width() / harf.resources.displayMetrics.density
        BackdropImage(backdrop, Modifier.graphicsLayer { alpha = 0f }.requiredWidth(wide.dp).requiredHeight(tall.dp).glassSource(glass), { Offset.Zero }) { 0f }
        Box(
            Modifier.fillMaxSize()
                .semantics { contentDescription = "محادثة ${note.title}"; role = Role.Button; onClick("ردّ") { open(note); true } }
                // مكان الإصبع من الشاشة لا من النافذة، لأن النافذة تتحرك معه.
                .pointerInteropFilter { event ->
                    // النافذة تتحرك مع الإصبع، فتُقاس سرعته من الشاشة.
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) pace.clear()
                    MotionEvent.obtain(event).run { setLocation(event.rawX, event.rawY); pace.addMovement(this); recycle() }
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            motion[0]?.cancel()
                            dragged = false
                            down[0] = event.rawX; down[1] = event.rawY; down[2] = at.x.toFloat(); down[3] = at.y.toFloat()
                        }
                        MotionEvent.ACTION_MOVE -> {
                            if (!dragged && hypot(event.rawX - down[0], event.rawY - down[1]) > slop) dragged = true
                            if (dragged) move((down[2] + event.rawX - down[0]).toInt(), (down[3] + event.rawY - down[1]).toInt())
                        }
                        MotionEvent.ACTION_UP -> if (dragged) { pace.computeCurrentVelocity(1_000); settle(Offset(pace.xVelocity, pace.yVelocity)) } else open(note)
                        MotionEvent.ACTION_CANCEL -> settle()
                    }
                    true
                }
                .graphicsLayer { scaleX = pop.value; scaleY = pop.value; alpha = (pop.value * 2).coerceIn(0f, 1f) },
            Alignment.Center,
        ) {
            Box(Modifier.size(56.dp).glass(glass, 28.dp, ink, blur = 14.dp, calm = .5f), Alignment.Center) {
                Text(note.title.trim().take(1).ifEmpty { "؟" }, color = ink.color, style = MaterialTheme.typography.titleLarge)
            }
            vm.appOf(note)?.let { Image(it.icon, contentDescription = null, Modifier.align(Alignment.BottomStart).padding(start = 9.dp, bottom = 9.dp).size(24.dp)) }
            if (all.size > 1) Badge(Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 9.dp), containerColor = BadgeRed, contentColor = Color.White) {
                Text("${all.size}", style = MaterialTheme.typography.labelSmall)
            }
        }
    }

    private fun open(note: Note) = harf.startActivity(
        Intent(harf, BubbleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION).putExtra(BubbleActivity.KEY, note.key),
    )
}

/** بطاقة الرد: شاشة لا نافذة، فالنافذة التي فوق التطبيقات لا تصلها لوحة المفاتيح. */
class BubbleActivity : CardActivity() {
    companion object { const val KEY = "key" }

    @Composable
    override fun Card(glass: GlassSource, close: () -> Unit) = BubbleCard(harf.vm, glass, intent.getStringExtra(KEY), close)
}

@Composable
fun BubbleCard(vm: LauncherViewModel, glass: GlassSource, first: String?, close: () -> Unit) {
    // ما أوقفتَ فقاعته من هنا يبقى حتى تُطوى البطاقة.
    val keys = remember { vm.options.bubbles }
    val all = talks(Notes.all, keys).sortedByDescending { it.key == first }.take(3)
    var open by remember { mutableStateOf(first ?: all.firstOrNull()?.key) }
    LaunchedEffect(all.isEmpty()) { if (all.isEmpty()) close() }
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        for (note in all) key(note.key) {
            NoteCard(
                vm, glass, note, showText = true, expanded = open == note.key, Modifier, onExpand = { if (open == note.key) close() else open = note.key },
                act = { then -> then(); close() }, blur = 22.dp, calm = .55f, startReplying = note.key == first,
            )
        }
    }
}
