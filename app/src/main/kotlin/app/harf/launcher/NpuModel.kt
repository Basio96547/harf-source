package app.harf.launcher

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import android.content.Context
import androidx.core.content.edit
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** لماذا لا يعمل النموذج، بكلام يُعرض كما هو. و[detail] ما قالته المكتبة، بالإنجليزية ولمن يسأل عنه. */
class NpuMissing(reason: String, cause: Throwable? = null, val detail: String? = null) : Exception(reason, cause)

/** جلسة على معالج الذكاء (Hexagon v68) بلا بديل: لو احتاج أي جزء إلى المعالج العادي لفشل إنشاؤها. */
fun npuSession(model: ByteArray): OrtSession = onNpu { createSession(model, it) }

fun <T> onNpu(speed: String = "default", work: OrtEnvironment.(OrtSession.SessionOptions) -> T): T = OrtSession.SessionOptions().use { options ->
    options.addConfigEntry("session.disable_cpu_ep_fallback", "1")
    options.addQnn(mapOf("backend_path" to "libQnnHtp.so", "htp_performance_mode" to speed))
    OrtEnvironment.getEnvironment().apply { setTelemetry(false) }.work(options)
}

/** عطل داخل مكتبات المعالج يغلق اللانشر نفسه، فبعد مرتين لا تُعاد أول محاولة مع [file] حتى التحديث التالي. */
fun <T> Context.firstTry(file: String, work: () -> T): T {
    val crashes = getSharedPreferences("npu", Context.MODE_PRIVATE)
    val key = "${packageManager.getPackageInfo(packageName, 0).longVersionCode} $file"
    val before = crashes.getInt(key, 0)
    if (before >= 2) throw NpuMissing("معالج الذكاء NPU أغلق حرفًا مرتين، فتوقفت المحاولة حتى التحديث التالي")
    crashes.edit(commit = true) { putInt(key, before + 1) }
    return try { work() } finally { crashes.edit { remove(key) } }
}

/** أخطاء المكتبة بكلام يُعرض. */
inline fun <T> npuWords(work: () -> T): T = try {
    work()
} catch (e: OrtException) {
    throw NpuMissing(NPU_FAILED, e, (loggedReason() ?: e.message.orEmpty()).trim())
} catch (e: LinkageError) {
    throw NpuMissing(NPU_FAILED, e, (e.cause ?: e).message.orEmpty())
}

const val NPU_FAILED = "لم يعمل معالج الذكاء NPU"

fun Context.asset(file: String) = assets.open(file).use { it.readBytes() }

/** نموذج من assets مدخلاته ومخرجاته بايتات، يعمل على معالج الذكاء وحده. إن تعذّر فالخطأ [NpuMissing] ولا يُحسب على غيره. */
class NpuModel(private val file: String) {
    private val turn = Mutex()
    private var session: OrtSession? = null
    /** مكتبة لم تُحمَّل لن تُحمَّل قبل إعادة تشغيل حرف. */
    private var broken: NpuMissing? = null

    /** [work] تستدعي النموذج مرة أو أكثر، والمعالج لها وحدها حتى تنتهي. */
    suspend fun <T> use(context: Context, work: (run: (input: ByteBuffer, shape: LongArray) -> Map<String, ByteArray>) -> T): T = withContext(Dispatchers.Default) {
        turn.withLock {
            broken?.let { throw it }
            val running = session
            if (running != null) return@withLock tried { work { input, shape -> running.answer(input, shape) } }
            val model = try { context.asset(file) } catch (_: FileNotFoundException) { throw NpuMissing("ملف النموذج $file ليس في هذه النسخة بعد") }
            context.firstTry(file) {
                tried {
                    val started = npuSession(model).also { session = it }
                    work { input, shape -> started.answer(input, shape) }
                }
            }
        }
    }

    private inline fun <T> tried(work: () -> T): T = try {
        npuWords(work)
    } catch (e: NpuMissing) {
        if (e.cause is LinkageError) broken = e
        try { session?.close() } catch (_: OrtException) { }
        session = null
        throw e
    }

    private fun OrtSession.answer(input: ByteBuffer, shape: LongArray): Map<String, ByteArray> =
        OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), input, shape, OnnxJavaType.UINT8).use { tensor ->
            run(mapOf(inputNames.first() to tensor)).use { result ->
                result.associate { (name, value) -> name to (value as OnnxTensor).byteBuffer.let { bytes -> ByteArray(bytes.remaining()).also { bytes.get(it) } } }
            }
        }
}
