package app.harf.launcher

import android.content.Context
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

val CAMERA_IN_USE = Color(0xFF3DDC84)
val MIC_IN_USE = Color(0xFFFF9F1C)

/**
 * الكاميرا أو الميكروفون يعمل الآن. اسم التطبيق الذي يستعمله لا يعطيه أندرويد لتطبيق عادي.
 * يعمل ما دام [PhoneStatus] يعمل.
 */
class InUse(context: Context) {
    var camera by mutableStateOf(false)
        private set
    var mic by mutableStateOf(false)
        private set

    private val cameras = context.getSystemService(CameraManager::class.java)
    private val audio = context.audio
    private val main = Handler(Looper.getMainLooper())
    private val busy = mutableSetOf<String>()

    private val lens = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(id: String) { busy -= id; camera = busy.isNotEmpty() }
        override fun onCameraUnavailable(id: String) { busy += id; camera = true }
    }
    private val recordings = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(now: List<AudioRecordingConfiguration>) {
            // تسجيل صوت الجوال نفسه ليس ميكروفونًا، ومن أسكته النظام لا يسمع.
            mic = now.any { !it.isClientSilenced && it.clientAudioSource != MediaRecorder.AudioSource.REMOTE_SUBMIX }
        }
    }

    fun start() {
        cameras.registerAvailabilityCallback(lens, main)
        audio.registerAudioRecordingCallback(recordings, main)
        val now = audio.activeRecordingConfigurations
        main.post { recordings.onRecordingConfigChanged(now) }
    }

    fun stop() {
        cameras.unregisterAvailabilityCallback(lens)
        audio.unregisterAudioRecordingCallback(recordings)
    }
}
