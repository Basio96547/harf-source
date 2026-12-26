package app.harf.launcher

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaMetadata
import android.media.MediaRecorder
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.scale

/** ما يعمل في الخلفية الآن، يكتبه [LiveWatcher] وتعرضه [Island]. */
object Live {
    var media by mutableStateOf<Playing?>(null)
    var recording by mutableStateOf<Recording?>(null)
    var timer by mutableStateOf<Countdown?>(null)
    /** لحظة عابرة يكتبها [Charge]، تسبق ما عداها ثم تمضي. */
    var power by mutableStateOf<PowerMoment?>(null)

    // التسجيل يسبق الموسيقى لأن نسيانه أسوأ.
    val now: Any? get() = power ?: recording ?: media ?: timer
    /** حيث الأغنية على الرف ([Shelf]) لا في الجزيرة. */
    val besidesSong: Any? get() = power ?: recording ?: timer
}

class Playing(private val controller: MediaController, private val state: PlaybackState, val art: ImageBitmap?) {
    private val about = controller.metadata
    val packageName: String get() = controller.packageName
    val title = about?.description?.title?.toString().orEmpty()
    val artist = about?.description?.subtitle?.toString().orEmpty()
    val isPlaying = state.isActive
    /** 0 للبث المباشر. */
    val duration = about?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0) ?: 0
    val open: PendingIntent? get() = controller.sessionActivity
    /** يُسمع من جهاز آخر، كتلفاز، فصوته ليس صوت الجوال. */
    val away get() = controller.playbackInfo?.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE

    fun can(action: Long) = state.actions and action != 0L
    fun position(): Long {
        val since = if (isPlaying) ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong() else 0
        return (state.position + since).coerceIn(0, duration.coerceAtLeast(1))
    }

    fun toggle() = controller.transportControls.run { if (isPlaying) pause() else play() }
    fun next() = controller.transportControls.skipToNext()
    fun previous() = controller.transportControls.skipToPrevious()
    fun seek(to: Long) = controller.transportControls.seekTo(to)
}

/** [since] بساعة [SystemClock.elapsedRealtime]. [packageName] null حين لا يُعرف التطبيق الذي يستعمل الميكروفون. */
class Recording(val since: Long, val packageName: String?, val open: PendingIntent?, val actions: List<Notification.Action>)

/** مؤقت يعد تنازليًا. [until] بساعة [SystemClock.elapsedRealtime]. */
class Countdown(val until: Long, val packageName: String, val title: String, val open: PendingIntent?, val actions: List<Notification.Action>)

/** يبقى المشغّل ظاهرًا هذه المدة بعد الإيقاف المؤقت. */
private const val PAUSED_STAYS_MS = 3 * 60_000L
private const val ART_PX = 240
private val RECORDERS = Regex("voicenote|recorder|screen_?record", RegexOption.IGNORE_CASE)
private val MICROPHONE = setOf(MediaRecorder.AudioSource.DEFAULT, MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.CAMCORDER, MediaRecorder.AudioSource.UNPROCESSED)

/** إذن الإشعارات يسمح أيضًا بمعرفة ما يُشغَّل والتحكم به. */
class LiveWatcher(private val context: Context) : MediaSessionManager.OnActiveSessionsChangedListener {
    private val listener = ComponentName(context, NotesService::class.java)
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var watched = emptyList<Pair<MediaController, MediaController.Callback>>()
    private var shown: MediaController? = null
    private var recorder: StatusBarNotification? = null
    private var micSince: Long? = null
    private val timers = mutableMapOf<String, Countdown>()
    private val hide = Runnable {
        shown = null
        Live.media = null
    }

    private val mic = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
            val busy = audio.mode == AudioManager.MODE_NORMAL && configs.any { it.clientAudioSource in MICROPHONE }
            micSince = if (busy) micSince ?: SystemClock.elapsedRealtime() else null
            showRecording()
        }
    }

    fun start() {
        sessions.addOnActiveSessionsChangedListener(this, listener, main)
        onActiveSessionsChanged(sessions.getActiveSessions(listener))
        audio.registerAudioRecordingCallback(mic, main)
        mic.onRecordingConfigChanged(audio.activeRecordingConfigurations)
    }

    fun stop() {
        sessions.removeOnActiveSessionsChangedListener(this)
        audio.unregisterAudioRecordingCallback(mic)
        onActiveSessionsChanged(null)
        recorder = null
        micSince = null
        showRecording()
        timers.clear()
        Live.timer = null
    }

    override fun onActiveSessionsChanged(controllers: List<MediaController>?) {
        for ((controller, callback) in watched) controller.unregisterCallback(callback)
        watched = controllers.orEmpty().map { controller ->
            controller to object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) = showMedia()
                override fun onMetadataChanged(metadata: MediaMetadata?) = showMedia()
            }.also { controller.registerCallback(it, main) }
        }
        showMedia()
    }

    private fun showMedia() {
        val all = watched.map { it.first }
        val active = all.find { it.playbackState?.isActive == true }
        // المتوقف مؤقتًا يبقى قليلًا ليُكمَل من مكانه، ولا يظهر ما لم يُشغَّل أصلًا.
        val now = active ?: all.find { it.sessionToken == shown?.sessionToken && it.playbackState?.state == PlaybackState.STATE_PAUSED }
        main.removeCallbacks(hide)
        val state = now?.playbackState ?: return hide.run()
        if (active == null) main.postDelayed(hide, PAUSED_STAYS_MS)
        shown = now
        val about = now.metadata
        val art = about?.run { getBitmap(MediaMetadata.METADATA_KEY_ART) ?: getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON) }
        Live.media = Playing(now, state, art?.small()?.asImageBitmap())
    }

    private fun Bitmap.small(): Bitmap {
        val ratio = ART_PX / minOf(width, height).toFloat()
        return if (ratio >= 1) this else scale((width * ratio).toInt(), (height * ratio).toInt())
    }

    /** مسجّل الصوت أو الشاشة يعرض إشعارًا دائمًا ما دام يسجّل. */
    fun onPosted(sbn: StatusBarNotification) {
        val timer = sbn.countdown()
        if (timer != null) timers[sbn.key] = timer
        if (timer != null || timers.remove(sbn.key) != null) showTimer()
        if (sbn.isOngoing && RECORDERS.containsMatchIn("${sbn.packageName} ${sbn.notification.channelId}")) recorder = sbn
        else if (sbn.key == recorder?.key) recorder = null
        else return
        showRecording()
    }

    fun onRemoved(key: String) {
        if (timers.remove(key) != null) showTimer()
        if (key != recorder?.key) return
        recorder = null
        showRecording()
    }

    /** المؤقت الذي يعلن في إشعاره وقت انتهائه، ومنه تطبيقات الساعة. المتوقف مؤقتًا لا يعلنه فيختفي. */
    private fun StatusBarNotification.countdown(): Countdown? {
        val about = notification.extras
        if (!isOngoing || !about.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) || !about.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN)) return null
        val left = notification.`when` - System.currentTimeMillis()
        if (left <= 0) return null
        return Countdown(
            SystemClock.elapsedRealtime() + left, packageName, about.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
            notification.contentIntent, notification.actions.orEmpty().filter { it.title != null && it.actionIntent != null }.take(2),
        )
    }

    /** أقربها انتهاءً. */
    private fun showTimer() { Live.timer = timers.values.minByOrNull { it.until } }

    private fun showRecording() {
        val note = recorder
        val seen = Live.recording?.since ?: SystemClock.elapsedRealtime()
        Live.recording = when {
            note != null -> {
                val counts = note.notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
                val since = if (counts) SystemClock.elapsedRealtime() - (System.currentTimeMillis() - note.notification.`when`).coerceAtLeast(0) else seen
                Recording(since, note.packageName, note.notification.contentIntent, note.notification.actions.orEmpty().filter { it.title != null && it.actionIntent != null }.take(2))
            }
            else -> micSince?.let { Recording(it, null, null, emptyList()) }
        }
    }
}
