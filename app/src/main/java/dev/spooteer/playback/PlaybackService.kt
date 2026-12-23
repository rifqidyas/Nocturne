package dev.spooteer.playback

import dev.spooteer.i18n.tr
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.media3.exoplayer.source.ShuffleOrder
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.spooteer.AppContainer
import dev.spooteer.MainActivity
import dev.spooteer.data.account.DayCount
import dev.spooteer.data.account.SyncDays
import dev.spooteer.data.local.HeardTimer
import androidx.media3.datasource.HttpDataSource
import dev.spooteer.data.source.Trouble
import dev.spooteer.data.log.AppLog
import dev.spooteer.data.log.LogArea
import dev.spooteer.data.log.logName
import dev.spooteer.R
import dev.spooteer.container
import dev.spooteer.data.model.Track
import dev.spooteer.playback.QueueItems.asVideo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Background playback with media notification, lock screen and headset controls. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private lateinit var c: AppContainer
    private val recovery = PlaybackRecovery()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** The player the session controls; a crossfade swaps in a new one. */
    private lateinit var player: ExoPlayer
    private lateinit var autoQueue: AutoQueue
    private lateinit var crossfader: Crossfader
    private val mainListener: Player.Listener by lazy { listener() }
    private val heard by lazy {
        HeardTimer(scope, listened = { c.sync.count(DayCount(ms = it)) }) {
            c.store.markHeard(it)
            c.sync.count(SyncDays.heardAt(System.currentTimeMillis()))
        }
    }

    private val audioAttributes = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()

    /** [focus]: handles audio focus and "headphones unplugged" (only the player you hear in the end). */
    private fun buildPlayer(focus: Boolean): ExoPlayer = ExoPlayer.Builder(this)
        .setMediaSourceFactory(SpooteerMediaSourceFactory(c.playerDataSourceFactory).setLoadErrorHandlingPolicy(LoadRetries))
        // Start playing after 1 s of audio instead of 2.5 s: songs begin sooner.
        .setLoadControl(
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(15_000, 40_000, 1_000, 2_000)
                .build(),
        )
        .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ focus)
        .setHandleAudioBecomingNoisy(focus) // pause when headphones are unplugged
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .build()

    override fun onCreate() {
        super.onCreate()
        c = container
        player = buildPlayer(focus = true)
        autoQueue = AutoQueue(c, player, scope, ::playable)
        player.addListener(mainListener)
        player.addListener(autoQueue)

        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setCallback(Callback())
            .build()
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply {
            setSmallIcon(R.drawable.ic_wave_mark)
        })
        crossfader = Crossfader(
            scope,
            // Not while listening along: this phone would be in the next song before the others.
            fadeMs = { if (c.together.following) 0 else c.store.state.value.settings.crossfadeSec.coerceIn(0, 10) * 1000L },
            current = { player },
            build = { buildPlayer(focus = false) },
            attributes = audioAttributes,
            swap = ::swapPlayer,
        )
        crossfader.start()
        // Music started without the app's screen (headset, notification): it still counts and syncs.
        c.sync.start()
    }

    /** Crossfade: [new] (already playing the next song) takes over the session from [old]. */
    private fun swapPlayer(old: ExoPlayer, new: ExoPlayer) {
        old.removeListener(mainListener)
        old.removeListener(autoQueue)
        player = new
        autoQueue.player = new
        new.addListener(mainListener)
        new.addListener(autoQueue)
        session?.player = new
        // The new player started on the next song without a transition the listeners saw.
        val item = new.currentMediaItem
        mainListener.onMediaItemTransition(item, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        autoQueue.onMediaItemTransition(item, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
    }

    /** Track item -> playable item (resolvable URI + cache key). Same rules for UI and Autoplay. */
    private fun playable(item: MediaItem): MediaItem {
        val id = item.mediaId
        // Downloaded: play exactly the downloaded audio (its key), also offline.
        val downloadedKey = c.downloads.keyFor(id)
        val hq = downloadedKey != null || c.store.state.value.settings.highQuality
        // Spotify songs: the confirmed YouTube video goes into both the URI and the cache key,
        // so audio cached for an old (wrong) match can never play for this song again.
        val videoId = when {
            downloadedKey != null -> AppContainer.videoOfKey(downloadedKey)
            id.startsWith(Track.YT) -> null
            else -> c.store.verifiedMatch(id)
        }
        return item.buildUpon()
            .setUri(StreamResolver.uriFor(id, hq, item.asVideo, videoId))
            .setCustomCacheKey(downloadedKey ?: AppContainer.cacheKey(id, hq, videoId))
            .build()
    }

    private fun listener() = object : Player.Listener {
        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            c.playbackMessage = null
            item?.mediaId?.let { id ->
                c.findTrack(id)?.let { t ->
                    c.store.addRecent(t)
                    c.store.addHistory(t) // "Riwayat pemutaran", kept 2 days
                    heard.song(t.id)
                }
            }
            prefetchNext(player)
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) prefetchNext(player)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            heard.playing(isPlaying)
            if (isPlaying) { recovery.onPlaying(); stopWaiting(); c.audio.pause.over(); c.playbackMessage = null; prefetchNext(player) }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // Paused by the user (or the car / headset) while waiting for signal: don't resume on our own.
            if (!playWhenReady) { recovery.cancelWait(); stopWaiting() }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (player.mediaItemCount == 0) return
            // The song that failed: usually the current one, but it can be the next one being preloaded.
            val index = failedIndex(player, error)
            val item = player.getMediaItemAt(index)
            val online = PlaybackRecovery.isOnline(this@PlaybackService)
            val trouble = PlaybackRecovery.trouble(error.errorCode, error.cause, online, httpCode(error))
            val next = player.currentTimeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
            // The stream URL may have expired. (Not when only the connection broke: looking it up
            // again costs more than the piece of the song that is missing.)
            if (trouble != Trouble.CONNECTION) c.resolver.invalidate(item.mediaId)
            val notOnYouTube = trouble == Trouble.MISSING
            val action = recovery.onError(item.mediaId, trouble.passes, hasNext = next != C.INDEX_UNSET, notOnYouTube = notOnYouTube, denied = trouble == Trouble.DENIED, refused = trouble.askLess)
            // (A refused lookup is already counted, by the lookup itself.)
            if (action == PlaybackRecovery.Action.WAIT_FOR_NETWORK && trouble.askLess && httpCode(error) != null) c.audio.pause.refused()
            when {
                action == PlaybackRecovery.Action.WAIT_FOR_NETWORK && trouble.askLess && recovery.refusedTries == 1 -> c.sync.count(DayCount(r = 1))
                action == PlaybackRecovery.Action.SKIP || action == PlaybackRecovery.Action.STOP -> c.sync.count(DayCount(s = 1))
            }
            waitingFor = trouble
            val name = c.findTrack(item.mediaId)?.logName ?: item.mediaId
            when (action) {
                PlaybackRecovery.Action.RETRY -> AppLog.warn(LogArea.PLAYBACK, tr("Lagu dicoba lagi: ", "Trying the song again: ") + name, error)
                PlaybackRecovery.Action.WAIT_FOR_NETWORK -> AppLog.warn(LogArea.PLAYBACK, when {
                    trouble.askLess -> tr("YouTube menolak jaringan ini, menunggu untuk ", "YouTube turns this network away, waiting to play ")
                    trouble == Trouble.BUSY -> tr("YouTube sibuk, menunggu untuk ", "YouTube is busy, waiting to play ")
                    else -> tr("Menunggu internet untuk ", "Waiting for internet to play ")
                } + name, error)
                PlaybackRecovery.Action.SKIP -> AppLog.error(LogArea.PLAYBACK, tr("Lagu dilewati: ", "Song skipped: ") + name, error)
                PlaybackRecovery.Action.STOP -> AppLog.error(LogArea.PLAYBACK, tr("Lagu gagal diputar: ", "Song couldn't play: ") + name, error)
            }
            when (action) {
                PlaybackRecovery.Action.RETRY -> {
                    if (index != player.currentMediaItemIndex) player.seekTo(index, 0)
                    retryJob?.cancel()
                    retryJob = scope.launch {
                        delay(recovery.retryInMs)
                        // Not if another song was chosen meanwhile (that one starts by itself).
                        if (player.currentMediaItem?.mediaId == item.mediaId && player.playbackState == Player.STATE_IDLE) player.prepare()
                    }
                }
                PlaybackRecovery.Action.WAIT_FOR_NETWORK -> {
                    if (index != player.currentMediaItemIndex) player.seekTo(index, 0)
                    waitForNetwork(player)
                }
                PlaybackRecovery.Action.SKIP -> {
                    // Broken video: look again next time. "Not on YouTube Music" stays marked (no wrong song).
                    // A refused song isn't broken: its match stays.
                    if (trouble == Trouble.SONG) c.store.forgetMatch(item.mediaId)
                    stopWaiting()
                    player.seekTo(next, 0)
                    player.prepare()
                }
                PlaybackRecovery.Action.STOP -> player.pause() // keeps the error visible; no racing through the list
            }
            // (After the change above: another song coming up clears it.)
            c.playbackMessage = when (action) {
                PlaybackRecovery.Action.RETRY -> trouble.waitingText(online)
                PlaybackRecovery.Action.WAIT_FOR_NETWORK -> trouble.waitingText(online, attempt = recovery.refusedTries)
                PlaybackRecovery.Action.SKIP -> null
                PlaybackRecovery.Action.STOP -> when {
                    notOnYouTube -> tr("Lagu ini tidak ada di YouTube Music", "This song isn't on YouTube Music")
                    trouble.askLess -> trouble.gaveUpText()
                    else -> tr("Lagu ini tidak bisa diputar", "This song can't be played")
                }
            }
        }
    }

    private fun httpCode(e: PlaybackException): Int? =
        generateSequence(e.cause) { it.cause }.take(12).filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode

    private fun failedIndex(player: ExoPlayer, error: PlaybackException): Int {
        val uid = (error as? ExoPlaybackException)?.mediaPeriodId?.periodUid ?: return player.currentMediaItemIndex
        val timeline = player.currentTimeline
        val period = timeline.getIndexOfPeriod(uid)
        return if (period == C.INDEX_UNSET) player.currentMediaItemIndex
        else timeline.getPeriod(period, Timeline.Period()).windowIndex
    }

    // ---- Waiting for signal (driving, tunnels) ----------------------------------------

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var waitJob: Job? = null
    private var retryJob: Job? = null
    private var waitingFor = Trouble.CONNECTION

    /**
     * Keep the song and its position, and try again: soon at first, then every 30 s (see
     * [Trouble.waitMs]; every 10 s, 10 times, while YouTube refuses), and at once when the internet comes
     * back or the phone moves to another network. Gives up after 15 minutes (stays paused).
     */
    private fun waitForNetwork(player: ExoPlayer) {
        if (waitJob?.isActive == true) return
        val cm = getSystemService(ConnectivityManager::class.java)
        if (networkCallback == null && cm != null) {
            val cb = object : ConnectivityManager.NetworkCallback() {
                // Called for every change of the signal too: only "it works again" counts.
                private var worked: Boolean? = null
                private var last: Network? = null
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val works = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    val moved = last != null && last != network
                    if (works && (worked == false || moved)) scope.launch {
                        // Another network has another address, which YouTube may well accept.
                        if (moved) { c.audio.pause.over(); recovery.newNetwork() }
                        resumeIfWaiting(player)
                    }
                    if (works) last = network
                    worked = works
                }
                override fun onLost(network: Network) { worked = false }
            }
            runCatching { cm.registerDefaultNetworkCallback(cb) }.onSuccess { networkCallback = cb }
        }
        waitJob = scope.launch {
            val until = System.currentTimeMillis() + 15 * 60_000L
            var attempt = 0
            while (System.currentTimeMillis() < until) {
                delay(if (waitingFor.askLess) c.audio.pause.leftMs.coerceAtLeast(1000) else Trouble.waitMs(attempt++))
                resumeIfWaiting(player)
            }
            c.playbackMessage = waitingFor.gaveUpText()
            player.pause() // also stops waiting
        }
    }

    /** Called on the main thread (scope uses Dispatchers.Main). */
    private fun resumeIfWaiting(player: ExoPlayer) {
        if (!recovery.waitingForNetwork || !player.playWhenReady) return
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
    }

    private fun stopWaiting() {
        retryJob?.cancel()
        waitJob?.cancel()
        waitJob = null
        networkCallback?.let { cb -> runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) } }
        networkCallback = null
    }

    private var prefetchJob: Job? = null

    /**
     * Finding a song's YouTube stream takes 1-3 s. Do it for the next 2 songs
     * while the current one plays, so "next" starts almost instantly. Not right away: songs you
     * only skip past aren't looked up. Only while music plays: if this song is still waiting for
     * YouTube, asking for others too would keep it refusing for longer.
     */
    private fun prefetchNext(player: ExoPlayer) {
        val hq = c.store.state.value.settings.highQuality
        // The songs that really play next (also with shuffle on). Lite mode: only the next one,
        // so stream lookups compete less with the UI on slower phones.
        val next = player.upcomingIndices(limit = if (c.isLiteMode()) 1 else 2)
            .map { player.getMediaItemAt(it) }
            .filterNot { c.downloads.isDownloaded(it.mediaId) } // offline songs need nothing
        if (next.isEmpty()) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            delay(2_000)
            next.forEach { item ->
                for (attempt in 1..3) {
                    delay(c.audio.pause.leftMs)
                    if (!player.isPlaying) return@launch // goes on when it plays again
                    val e = withContext(Dispatchers.IO) { runCatching { c.resolver.resolve(item.mediaId, hq) }.exceptionOrNull() }
                    if (Trouble.of(e) != Trouble.REFUSED) break
                }
                if (item.asVideo) withContext(Dispatchers.IO) { runCatching { c.resolver.resolve(item.mediaId, hq, video = true) } }
            }
        }
    }

    /** MediaController strips URIs; rebuild playable items from the track id. */
    private inner class Callback : MediaSession.Callback {
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(mediaItems.map(::playable).toMutableList())

        /** Notification, lock screen, headset, car: in "Dengar bersama" these buttons count for everybody too. */
        @OptIn(UnstableApi::class)
        @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION") // no other callback says which controller pressed what
        override fun onPlayerCommandRequest(session: MediaSession, controller: MediaSession.ControllerInfo, playerCommand: Int): Int {
            if (controller.packageName != packageName || session.isMediaNotificationController(controller)) when (playerCommand) {
                Player.COMMAND_PLAY_PAUSE -> c.together.touched(moved = false)
                Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_MEDIA_ITEM -> c.together.touched(moved = true)
            }
            return super.onPlayerCommandRequest(session, controller, playerCommand)
        }

        /** Nocturne's own screens may also put the queue in order (dragging songs). */
        @OptIn(UnstableApi::class)
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            if (controller.packageName != packageName) return super.onConnect(session, controller)
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(QueueOrder.MOVE, Bundle.EMPTY))
                .add(SessionCommand(QueueOrder.KEEP, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(commands).build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == QueueOrder.KEEP) {
                val p = player
                p.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(IntArray(p.mediaItemCount) { it }, System.nanoTime()))
                p.shuffleModeEnabled = true
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            if (customCommand.customAction != QueueOrder.MOVE) return super.onCustomCommand(session, controller, customCommand, args)
            val order = args.getIntArray(QueueOrder.KEY_ORDER)?.toList()
            val ok = order != null && reorderUpcoming(order)
            return Futures.immediateFuture(SessionResult(if (ok) SessionResult.RESULT_SUCCESS else SessionError.ERROR_BAD_VALUE))
        }
    }

    /** The songs after the current one in [order] (queue places), as dragged in the queue. */
    @OptIn(UnstableApi::class)
    private fun reorderUpcoming(order: List<Int>): Boolean {
        val p = player
        val upcoming = p.upcomingIndices()
        if (!QueueOrder.fits(upcoming, order)) return false // the queue changed meanwhile
        if (order == upcoming) return true
        if (p.shuffleModeEnabled) {
            val all = crossfader.playOrder(p).toList()
            p.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(QueueOrder.shuffled(all, p.currentMediaItemIndex, order), System.nanoTime()))
        } else {
            QueueOrder.moves(p.mediaItemCount, p.currentMediaItemIndex, order).forEach { (from, to) -> p.moveMediaItem(from, to) }
        }
        return true
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        stopWaiting()
        heard.playing(false)
        crossfader.release()
        scope.cancel()
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }
}
