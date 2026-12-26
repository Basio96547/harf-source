package app.harf.launcher

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** لماذا لا يعمل نموذج حرف للكلام في هذا التشغيل، فلا يُنتظر كل مرة. */
private var ownMissing: String? = null

/**
 * يسمع بنموذج حرف نفسه على معالج الذكاء. وإن تعذّر فبمتعرّف الجوال الذي يعمل بلا إنترنت وحده: المعتاد قد يرسل صوتك إلى خادم، فلا يُستعمل بديلًا عنه.
 * [heard] تصلها الكلمات وهي تُقال، ثم مرة أخيرة. و[told] يصلها ما يُقال لك، ومعه ما يصلحه إن أمكن.
 */
class Ear(
    private val context: Context,
    private val scope: CoroutineScope,
    private val expected: suspend () -> Pair<List<String>, List<String>>,
    private val heard: (words: String, last: Boolean) -> Unit,
    private val told: (reason: String, fix: (() -> Unit)?) -> Unit,
) {
    var listening by mutableStateOf(false)
        private set
    /** علو الصوت من 0 إلى 1. */
    var level by mutableFloatStateOf(0f)
        private set
    private var recognizer: SpeechRecognizer? = null
    private var own: Job? = null

    fun start() {
        if (ownMissing != null) return startPhone()
        stop()
        listening = true
        own = scope.launch {
            try {
                val said = context.listen(expected, { level = it }) { heard(it, false) }
                stop()
                if (said.isEmpty()) told("لم أسمع كلامًا واضحًا", null) else heard(said, true)
            } catch (e: NpuMissing) {
                ownMissing = e.message
                context.noteEar("لا يعمل. ${e.message}")
                startPhone()
            } catch (_: MicBusy) {
                fail("الميكروفون مشغول الآن")
            }
        }
    }

    private fun startPhone() {
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return fail("${ownMissing.orEmpty()}. ولا متعرّف في جوالك يعمل بلا إنترنت، ولا أستعمل غيره حتى لا يخرج صوتك. اكتب الأمر.")
        told("${ownMissing.orEmpty()}. أسمعك بمتعرّف الجوال.", null)
        val recognizer = open()
        listening = true
        recognizer.checkRecognitionSupport(request(mine), context.mainExecutor, object : RecognitionSupportCallback {
            override fun onSupportResult(support: RecognitionSupport) {
                if (this@Ear.recognizer !== recognizer) return
                val ready = support.installedOnDeviceLanguages.arabic()
                val offered = support.supportedOnDeviceLanguages.arabic()
                when {
                    ready != null -> recognizer.startListening(request(ready))
                    support.pendingOnDeviceLanguages.arabic() != null -> fail("يُنزّل الجوال اللغة العربية الآن، فجرّب بعد قليل")
                    offered != null -> fail("العربية غير منزّلة في متعرّف الجوال. ينزّلها الجوال نفسه مرة واحدة، ثم يسمعك بلا إنترنت.") { open().triggerModelDownload(request(offered)) }
                    else -> fail("متعرّف الجوال لا يفهم العربية بلا إنترنت، فاكتب الأمر")
                }
            }

            // متعرّف لا يجيب عن لغاته: يُجرَّب، وخطؤه يقول السبب.
            override fun onError(error: Int) {
                if (this@Ear.recognizer === recognizer) recognizer.startListening(request(mine))
            }
        })
    }

    /** يترك الميكروفون فورًا. */
    fun stop() {
        own?.cancel()
        own = null
        recognizer?.destroy()
        recognizer = null
        listening = false
        level = 0f
    }

    private fun open(): SpeechRecognizer {
        stop()
        return SpeechRecognizer.createOnDeviceSpeechRecognizer(context).also {
            it.setRecognitionListener(listener)
            recognizer = it
        }
    }

    private fun fail(reason: String, fix: (() -> Unit)? = null) {
        stop()
        told(reason, fix)
    }

    private val listener = object : RecognitionListener {
        override fun onRmsChanged(rmsdB: Float) { level = ((rmsdB + 2) / 12).coerceIn(0f, 1f) }
        override fun onPartialResults(partialResults: Bundle) { partialResults.words()?.let { heard(it, false) } }
        override fun onResults(results: Bundle) {
            stop()
            results.words()?.let { heard(it, true) } ?: told("لم أسمع كلامًا واضحًا", null)
        }

        override fun onError(error: Int) = fail(
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "لم أسمع كلامًا واضحًا"
                SpeechRecognizer.ERROR_AUDIO, SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "الميكروفون مشغول الآن"
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "متعرّف الجوال نفسه لا يملك إذن الميكروفون"
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "متعرّف الجوال لا يفهم العربية بلا إنترنت، فاكتب الأمر"
                else -> "تعذّر الاستماع (الخطأ $error)"
            },
        )

        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() { level = 0f }
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun Bundle.words() = getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }

    private fun request(language: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)

    /** لهجة بلدك إن وُجدت، وإلا فأي عربية. */
    private val mine get() = Locale.getDefault().let { if (it.language == "ar" && it.country.isNotEmpty()) "ar-${it.country}" else "ar-SA" }
    private fun List<String>.arabic() = find { it.replace('_', '-') == mine } ?: find { it.startsWith("ar") }
}
