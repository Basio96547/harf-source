package app.harf.launcher

import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

private const val KEY = 1
private const val POWER = 0x74
private const val VOLUME_DOWN = 0x72
private const val VOLUME_UP = 0x73
/** بعدها تصير ضغطة مطولة، ولها عمل آخر في النظام. */
private const val LONG_MS = 500L
/** `struct input_event`: زمن من 16 بايت، ثم النوع والرمز والقيمة. */
private const val EVENT_BYTES = 24

/**
 * يقرأ أزرار الجوال الجانبية وحدها من `/dev/input`، وهذا مسموح لصلاحيات ADB لا للتطبيقات. الشاشة لا تُقرأ.
 * [onPower] عند النزول، ثم عند الرفع إن كانت الضغطة قصيرة ووحدها، لا لقطة شاشة مع زر الصوت.
 */
class PowerKeys(private val onPower: (down: Boolean) -> Unit) {
    private var downAt = 0L
    private var volume = false
    private var alone = false

    /** [listing] ما يقوله `getevent -p`. false إن تعذرت قراءة زر التشغيل، و[onLost] إن انقطعت بعد أن بدأت. */
    fun start(listing: String, onLost: () -> Unit): Boolean {
        val inputs = devicesIn(listing).mapNotNull { (path, hasPower) ->
            try { FileInputStream(path) to hasPower } catch (_: IOException) { null }
        }
        if (inputs.none { it.second }) return false.also { inputs.forEach { it.first.close() } }
        for ((input, hasPower) in inputs) thread(name = "keys") {
            val bytes = ByteArray(EVENT_BYTES)
            val event = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder())
            try {
                input.use { while (it.read(bytes) == EVENT_BYTES) take(event.getShort(16).toInt(), event.getShort(18).toInt(), event.getInt(20), event.getLong(0) * 1_000 + event.getLong(8) / 1_000) }
            } catch (_: IOException) { }
            if (hasPower) onLost()
        }
        return true
    }

    /** زرا الصوت والتشغيل قد يكونان في جهازين مختلفين. و[at] زمن الضغطة نفسها، فلا يطيلها انشغال الجوال. */
    @Synchronized
    fun take(type: Int, code: Int, value: Int, at: Long) {
        if (type != KEY) return
        when (code) {
            VOLUME_DOWN, VOLUME_UP -> { volume = value != 0; if (volume) alone = false }
            POWER -> if (value == 1) { downAt = at; alone = !volume; onPower(true) }
                else if (value == 0 && alone && at - downAt < LONG_MS) onPower(false)
        }
    }
}

/** الأجهزة التي فيها زر التشغيل أو زر الصوت، ومع كل منها هل فيه زر التشغيل. */
fun devicesIn(listing: String) = listing.split("add device").mapNotNull { device ->
    val path = Regex("/dev/input/event\\d+").find(device)?.value ?: return@mapNotNull null
    // المفاتيح بين «KEY (0001)» والنوع الذي يليه.
    val keys = device.substringAfter("KEY (0001):", "").split(Regex("\\n\\s+[A-Z_]+ +\\(")).first().split(Regex("\\s+"))
    if (keys.any { it in setOf("0072", "0073", "0074") }) path to ("0074" in keys) else null
}
