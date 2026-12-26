package app.harf.launcher

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withTimeoutOrNull

/** أطول مدة تبقى فيها الشاشة خافتة بلا شاحن وبلا أن تلمسها، حفظًا للبطارية. */
private const val DIM_LIMIT_MS = 20 * 60_000L
/** تغطية أقصر من هذا قد تكون يدًا مرّت فوق الجوال. */
private const val COVERED_MS = 3_000L
/** كم درجة يرتفع رأس الجوال حتى يُعدّ مرفوعًا، وكم يسكن قبلها، وفي كم يكتمل الرفع. */
private const val LIFT_ANGLE = 18f
private const val STILL_MS = 700L
private const val LIFT_MS = 1_500L

/** ما بقي من [DIM_LIMIT_MS] منذ آخر مرة استعملتَه فيها. */
fun dimLeft(usedAt: Long, now: Long) = (usedAt + DIM_LIMIT_MS - now).coerceIn(0, DIM_LIMIT_MS)

/**
 * الخفوت بدل الإطفاء: حين تنطفئ الشاشة يوقظها حرف خافتة على شاشة القفل.
 * لا يستطيع تطبيق أن يستعمل شاشة AOD نفسها، فالشاشة هنا تعمل بأقل سطوع.
 */
class Dimmer(private val context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    enum class State { Bright, Dim, Rest }
    enum class Next { Off, Dim, Bright }

    var state by mutableStateOf(State.Bright)
    /** يزيد مع كل إيقاظ من هنا، فتبدأ الحركة من جديد. */
    var starts by mutableIntStateOf(0)
        private set
    /** يزيد حين ينوّرها رفع الجوال أو زر الصوت، فلا سواد كما مع زر التشغيل. */
    var stirs by mutableIntStateOf(0)
        private set
    private var startDim = false
    /** توفير الطاقة يوقف الخفوت، ولو بدأ والشاشة خافتة. */
    var saving by mutableStateOf(power.isPowerSaveMode)
        private set
    /** في الجيب أو على وجهها، فلا ينوّرها إشعار. */
    var covered = false
        private set
    /** الجوال مفتوح فعلًا وشاشة القفل ظاهرة، كأن تعرّف النظام على الوجه ولم تُسحب. */
    var open = false
    private var opens = 0
    /** آخر مرة استعملتَ فيها الجوال بيدك. إشعار ينوّرها لا يغيّره، وإلا لم تنطفئ أبدًا والإشعارات تتوالى. */
    private var usedAt = 0L

    /**
     * ما يلي انطفاء الشاشة. زر التشغيل وهي خافتة ينوّرها، كما في AOD.
     * وإن انفتح الجوال وهي ظاهرة عادت خافتة بعد أن يُقفل، فإن انفتح ثانية بقيت مطفأة.
     */
    fun afterScreenOff(): Next {
        opens = if (open) opens + 1 else 0
        return when {
            power.isPowerSaveMode || state == State.Rest || opens > 1 -> Next.Off
            state == State.Dim && !open -> Next.Bright
            else -> Next.Dim
        }
    }

    /** الحال تُضبط قبل الإيقاظ، حتى تضيء الشاشة من أول لحظة بالسطوع الصحيح. */
    fun start(next: Next) {
        covered = false
        startDim = next == Next.Dim
        state = if (startDim) State.Dim else State.Bright
        starts++
        used()
    }

    fun used() { usedAt = SystemClock.elapsedRealtime() }

    fun stir() { if (!covered) stirs++ }

    /** زر التشغيل وصل إلى حرف والشاشة مضيئة: يبدّل بين الخفوت والإضاءة بلا سواد. يعيد ما صار إليه. */
    fun press(): Next {
        if (state == State.Bright) return Next.Dim.also(::start)
        covered = false
        stirs++
        used()
        return Next.Bright
    }

    /** ينوّرها رفع الجوال بعد سكونه. وضعه على الطاولة ميل معاكس فلا ينوّرها، ولا هزة السيارة. */
    suspend fun watchLift() {
        var tilt = Float.NaN
        var last = 0f
        var movedAt = 0L
        var rest = 0f
        var restAt = 0L
        gravity().collect { (now, angle) ->
            tilt = if (tilt.isNaN()) angle else tilt + (angle - tilt) * .3f
            if (abs(tilt - last) > 2f) { last = tilt; movedAt = now }
            if (now - movedAt >= STILL_MS) { rest = tilt; restAt = now }
            else if (restAt > 0 && now - restAt < LIFT_MS && tilt - rest > LIFT_ANGLE) { restAt = 0; used(); stir() }
        }
    }

    /** زمن القراءة وميل الشاشة عن الاستلقاء بالدرجات. */
    private fun gravity() = callbackFlow {
        val sensors = context.getSystemService(SensorManager::class.java)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val (x, y, z) = event.values
                trySend(event.timestamp / 1_000_000 to Math.toDegrees(atan2(hypot(x, y), z).toDouble()).toFloat())
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }
        sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sensors.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI) }
        awaitClose { sensors.unregisterListener(listener) }
    }

    fun checkSaving() { saving = power.isPowerSaveMode }

    fun takeStartDim() = startDim.also { startDim = false }

    /** تنطفئ تمامًا في الجيب أو على وجهها، أو بعد مدة إن لم تكن على الشاحن. */
    suspend fun rests(show: suspend (resting: Boolean) -> Unit) {
        while (true) {
            var hidden: Boolean?
            do {
                hidden = withTimeoutOrNull(dimLeft(usedAt, SystemClock.elapsedRealtime())) { hidden().first { it } }
                val stays = hidden == null && plugged()
                if (stays) used()
            } while (stays)
            covered = hidden != null
            state = State.Rest
            show(true)
            if (hidden == null) awaitCancellation()
            hidden().first { !it }
            covered = false
            state = State.Dim
            show(false)
        }
    }

    /** موصول ولو توقف الشحن عند حد حماية البطارية. */
    private fun plugged() = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun hidden() = callbackFlow {
        val sensors = context.getSystemService(SensorManager::class.java)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                trySend(event.values[0] < event.sensor.maximumRange.coerceAtMost(5f))
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }
        sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let { sensors.registerListener(listener, it, SensorManager.SENSOR_DELAY_NORMAL) }
        awaitClose { sensors.unregisterListener(listener) }
    }.mapLatest { if (it) delay(COVERED_MS); it }
}
