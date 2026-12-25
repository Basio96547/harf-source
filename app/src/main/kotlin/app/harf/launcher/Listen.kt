package app.harf.launcher

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder.AudioSource
import android.os.SystemClock
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel.MapMode
import kotlin.math.log10
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class MicBusy : Exception()

/** أطول ما يُسجَّل في مرة، وكله في الذاكرة وحدها. */
private const val LONGEST = HERTZ * 40
/** بين قراءة وأخرى، فلا يعمل المعالج بلا توقف. */
private const val BETWEEN = HERTZ * 2 / 5
private const val CHUNK = HERTZ / 20

/** ملف النموذج 115 ميغابايت، فلا يُفتح مرتين معًا. */
private val one = Mutex()

/**
 * يسمع بنموذج حرف نفسه (Lemura) على معالج الذكاء وحده، ويعيد ما قيل حين تسكت. يُفتح النموذج مع التسجيل لا قبله، ويُغلق بعده.
 * [expected] أسماء تطبيقاتك ومن تعرفهم. و[level] علو الصوت من 0 إلى 1، و[heard] ما فُهم حتى الآن.
 */
suspend fun Context.listen(expected: suspend () -> Pair<List<String>, List<String>>, level: (Float) -> Unit, heard: (String) -> Unit): String = coroutineScope {
    val sound = Sound()
    val names = async(Dispatchers.IO) { expected() }
    val recording = launch(Dispatchers.IO) { record(sound, level) }
    withContext(Dispatchers.Default) {
        one.withLock {
            val start = SystemClock.uptimeMillis()
            npuWords { SpeechNet(this@listen) }.use { net ->
                val opened = SystemClock.uptimeMillis()
                val (words, people) = names.await()
                val dictation = Dictation(sound.samples, net.speller, words, people, net::scores)
                var read = 0
                while (true) {
                    val size = sound.size
                    if (size - read < BETWEEN && size < LONGEST) { delay(40); continue }
                    val asked = SystemClock.uptimeMillis()
                    val told = npuWords { dictation.read(size) }
                    if (read == 0) noteEar("يعمل على NPU. فُتح في ${opened - start} م.ث، وقرأ أول مرة في ${SystemClock.uptimeMillis() - asked} م.ث")
                    ensureActive() // أوقفتَه وهو يقرأ.
                    if (told.done) { recording.cancel(); return@use told.text }
                    if (told.text.isNotEmpty()) heard(told.text)
                    read = size
                }
                @Suppress("UNREACHABLE_CODE") ""
            }
        }
    }
}

private class Sound {
    val samples = FloatArray(LONGEST)
    /** ما قبله مكتوب كله: يكتبه خيط التسجيل بعد العينات، ويقرؤه خيط النموذج قبلها. */
    @Volatile var size = 0
}

/** الإذن يُطلب قبل هذا في Commander. */
@SuppressLint("MissingPermission")
private suspend fun Context.record(sound: Sound, level: (Float) -> Unit) = coroutineScope {
    val manager = getSystemService(AudioManager::class.java)
    // ما يُشغَّل على الجوال يسكت حتى تنتهي، وإلا سمعه النموذج معك.
    val quiet = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build()
    val least = AudioRecord.getMinBufferSize(HERTZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    if (least <= 0) throw MicBusy()
    val mic = AudioRecord(AudioSource.VOICE_RECOGNITION, HERTZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(least, HERTZ * 2))
    try {
        if (mic.state != AudioRecord.STATE_INITIALIZED) throw MicBusy()
        manager.requestAudioFocus(quiet)
        mic.startRecording()
        if (mic.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw MicBusy()
        val chunk = ShortArray(CHUNK)
        while (isActive && sound.size < LONGEST) {
            val got = mic.read(chunk, 0, minOf(CHUNK, LONGEST - sound.size))
            if (got <= 0) throw MicBusy()
            var power = 0f
            for (i in 0 until got) {
                val sample = chunk[i] / 32768f
                sound.samples[sound.size + i] = sample
                power += sample * sample
            }
            sound.size += got
            level((log10(sqrt(power / got) + 1e-6f) * 20 / 45 + 1.2f).coerceIn(0f, 1f))
        }
    } finally {
        mic.release()
        manager.abandonAudioFocusRequest(quiet)
    }
}

/** الملف نفسه يحمل رموزه ومقاييسه، فلا يفترقان. */
private class SpeechNet(context: Context) : AutoCloseable {
    private val session: OrtSession
    private val inputs: Map<String, OnnxTensor>
    private val features = ByteBuffer.allocateDirect(FEATURES)
    private val away = ByteBuffer.allocateDirect(STEPS)
    private val keep = ByteBuffer.allocateDirect(STEPS)
    private val scale: Scale
    val speller: Speller

    init {
        val model = try {
            context.assets.openFd("ear.onnx").use { file -> file.createInputStream().channel.use { it.map(MapMode.READ_ONLY, file.startOffset, file.length) } }
        } catch (_: FileNotFoundException) {
            throw NpuMissing("نموذج الكلام ليس في هذه النسخة")
        }
        fun tensor(bytes: ByteBuffer, vararg shape: Long) = OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), bytes, shape, OnnxJavaType.UINT8)
        inputs = mapOf("features" to tensor(features, 1, 1, STEPS * 8L, FEATURES / (STEPS * 8L)), "away" to tensor(away, 1, 1, 1, STEPS.toLong()), "keep" to tensor(keep, 1, 1, STEPS.toLong(), 1))
        session = context.firstTry("ear") {
            onNpu("burst") { createSession(model, it) }.also {
                try { it.run(inputs).close() } catch (e: OrtException) { it.close(); throw e }
            }
        }
        val about = session.metadata.customMetadata
        scale = about.getValue("features").split(',').let { (scale, zero) -> Scale(scale.toFloat(), zero.toInt()) }
        speller = Speller(about.getValue("pieces").split('\n'), about.getValue("logits").toFloat())
    }

    fun scores(count: Int, sound: Features): ShortArray {
        sound.fill(count, scale, features)
        // ما بعد آخر الصوت لا يلتفت إليه النموذج: الصفر في القناعين «لا تنظر».
        for (step in 0 until STEPS) (if (step < (count + 7) / 8) -1 else 0).toByte().let { away.put(step, it); keep.put(step, it) }
        return session.run(inputs).use { result -> (result[0] as OnnxTensor).shortBuffer.let { all -> ShortArray(all.remaining()).also(all::get) } }
    }

    override fun close() {
        inputs.values.forEach(OnnxTensor::close)
        session.close()
    }
}
