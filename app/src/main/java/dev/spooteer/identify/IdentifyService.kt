package dev.spooteer.identify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spooteer.MainActivity
import dev.spooteer.R
import dev.spooteer.container
import dev.spooteer.data.log.AppLog
import dev.spooteer.data.log.LogArea
import dev.spooteer.data.recognize.HearElsewhere
import dev.spooteer.data.recognize.IdentifyState
import dev.spooteer.data.recognize.MicSource
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.components.IdentifyBubble
import dev.spooteer.ui.components.text
import dev.spooteer.ui.screens.playSong
import dev.spooteer.ui.theme.SpooteerTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Kenali musik" for songs in other apps: keeps running while you are in them, shown by a small
 * Nocturne icon on top. It listens right after it is switched on and each time the icon is tapped,
 * and to nothing in between. Sound stays in memory only (see [HearElsewhere]).
 */
class IdentifyService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val c by lazy { container }
    private var projection: MediaProjection? = null
    private var bubble: BubbleWindow? = null
    private var player: PlayerController? = null
    private var hearing: Job? = null
    private var quietDown: Job? = null
    private var talking by mutableStateOf(true)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> start(intent)
            HEAR -> if (c.identify.value != IdentifyState.Off) tap() else stopSelf()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun start(intent: Intent) {
        val answer = IntentCompat.getParcelableExtra(intent, EXTRA_ANSWER, Intent::class.java)
        val phoneSound = answer != null && Build.VERSION.SDK_INT >= 29
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, tr("Kenali musik", "Identify music"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        val type = (if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0) or
            (if (phoneSound) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)
        val started = runCatching { ServiceCompat.startForeground(this, NOTIFICATION, notification(IdentifyState.Waiting), type) }
            // Without the other apps' sound there is still the microphone.
            .recoverCatching { ServiceCompat.startForeground(this, NOTIFICATION, notification(IdentifyState.Waiting), if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0) }
        if (started.isFailure) {
            AppLog.error(LogArea.RECOGNIZE, tr("Kenali musik tidak bisa berjalan di latar belakang", "Recognizing couldn't run in the background"), started.exceptionOrNull())
            stopSelf()
            return
        }
        endProjection()
        if (phoneSound) projection = runCatching { getSystemService(MediaProjectionManager::class.java).getMediaProjection(android.app.Activity.RESULT_OK, answer!!) }.getOrNull()?.also {
            // Android ends it when the screen is locked or from its own notification: then the microphone goes on.
            it.registerCallback(ended, Handler(Looper.getMainLooper()))
        }
        if (bubble == null) {
            bubble = BubbleWindow(this, onDropped = ::stopSelf) { onRight ->
                val app by c.store.state.collectAsStateWithLifecycle()
                val state by c.identify.collectAsStateWithLifecycle()
                SpooteerTheme(app.settings) {
                    IdentifyBubble(state, onRight, talking, calm = c.isLiteMode(app.settings), onTap = ::tap, onPlay = ::play, onOpen = ::open)
                }
            }.also { if (!it.show()) AppLog.warn(LogArea.RECOGNIZE, tr("Ikon Kenali musik tidak bisa ditampilkan", "The Identify music icon couldn't be shown")) }
        }
        hear()
    }

    private val ended = object : MediaProjection.Callback() {
        override fun onStop() { projection = null }
    }

    /** The icon: starts listening, or stops it. */
    private fun tap() {
        if (hearing?.isActive == true) { hearing?.cancel(); say(IdentifyState.Ready) } else hear()
    }

    private fun hear() {
        hearing?.cancel()
        hearing = scope.launch {
            val audio = getSystemService(AudioManager::class.java)
            val result = HearElsewhere(
                phone = { projection?.let { if (Build.VERSION.SDK_INT >= 29) PhoneSound.open(it) else null } },
                mic = { MicSource.open() },
                playing = { audio.isMusicActive },
                ask = c.recognizer::recognize,
            ).listen { withContext(Dispatchers.Main) { say(it) } }
            if (result is IdentifyState.Found) {
                AppLog.info(LogArea.RECOGNIZE, tr("Lagu dikenali: ", "Song recognized: ") + result.song.title)
                c.store.addRecognized(result.song)
            } else AppLog.warn(LogArea.RECOGNIZE, tr("Lagu di aplikasi lain tidak dikenali", "Song in another app not recognized") + " (${(result as? IdentifyState.Problem)?.kind})")
            say(result)
        }
    }

    /** Shows [state]; its text goes away again by itself, and after a long quiet time so does the icon. */
    private fun say(state: IdentifyState) {
        val changed = state::class != c.identify.value::class
        c.identify.value = state
        if (changed || state !is IdentifyState.Listening) getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(state))
        if (!changed && state is IdentifyState.Listening) return
        talking = true
        quietDown?.cancel()
        quietDown = scope.launch {
            when (state) {
                is IdentifyState.Found -> delay(15_000)
                IdentifyState.Waiting -> { delay(6_000); talking = false; return@launch }
                is IdentifyState.Listening -> return@launch
                else -> delay(9_000)
            }
            talking = false
            c.identify.value = IdentifyState.Ready
            delay(IDLE_MS)
            stopSelf()
        }
    }

    private fun play(song: dev.spooteer.data.recognize.RecognizedSong) {
        val p = player ?: PlayerController(applicationContext).also { it.connect(); player = it }
        playSong(this, p, song)
        talking = false
    }

    private fun open() { runCatching { startActivity(openIntent(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }

    private fun notification(state: IdentifyState): Notification {
        fun service(action: String) = PendingIntent.getService(this, action.hashCode(), Intent(this, IdentifyService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)
        val found = (state as? IdentifyState.Found)?.song
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_wave_mark)
            .setContentTitle(found?.title ?: tr("Kenali musik menyala", "Identify music is on"))
            .setContentText(found?.artist ?: if (state is IdentifyState.Listening) tr("Mendengarkan…", "Listening…") else state.text())
            .setContentIntent(PendingIntent.getActivity(this, 1, openIntent(this), PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, tr("Kenali lagu", "Identify song"), service(HEAR))
            .addAction(0, tr("Matikan", "Switch off"), service(STOP))
            .build()
    }

    private fun endProjection() {
        projection?.let { it.unregisterCallback(ended); runCatching { it.stop() } }
        projection = null
    }

    override fun onDestroy() {
        scope.cancel()
        bubble?.close()
        endProjection()
        player?.release()
        c.identify.value = IdentifyState.Off
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "identify"
        private const val NOTIFICATION = 7301
        private const val START = "start"
        private const val HEAR = "hear"
        private const val STOP = "stop"
        private const val EXTRA_ANSWER = "answer"
        /** Not used for this long: it switches itself off. */
        private const val IDLE_MS = 10 * 60_000L
        const val EXTRA_OPEN = "nocturne.open"

        fun openIntent(context: Context): Intent = Intent(context, MainActivity::class.java).putExtra(EXTRA_OPEN, "recognize")

        fun canShowIcon(context: Context) = Settings.canDrawOverlays(context)

        /** [answer]: what Android's question about the screen returned (null: declined, or an older Android). */
        fun start(context: Context, answer: Intent?) {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            ContextCompat.startForegroundService(context, Intent(context, IdentifyService::class.java).setAction(START).putExtra(EXTRA_ANSWER, answer))
        }

        fun stop(context: Context) { context.stopService(Intent(context, IdentifyService::class.java)) }
    }
}
