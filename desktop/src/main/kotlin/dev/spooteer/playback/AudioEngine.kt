package dev.spooteer.playback

import javafx.application.Platform
import javafx.scene.media.Media
import javafx.scene.media.MediaPlayer
import javafx.util.Duration
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Plays one local audio file at a time with JavaFX Media (AAC / M4A decoded by Windows).
 * Every JavaFX call runs on the JavaFX thread; callbacks are handed back as they come,
 * the caller moves them to its own thread.
 */
class AudioEngine {
    private var player: MediaPlayer? = null
    /** Bumped on every load, so callbacks of an older file are ignored. */
    @Volatile private var generation = 0

    @Volatile var durationMs = 0L
        private set

    @Volatile private var volume = 1.0

    interface Listener {
        fun onReady(durationMs: Long)
        fun onEnded()
        fun onError(message: String)
    }

    /** [fadeInMs] > 0: starts silent and rises to the volume (crossfade with [fadeOutCurrent]). */
    fun load(file: File, startMs: Long, playWhenReady: Boolean, listener: Listener, fadeInMs: Long = 0) {
        val gen = ++generation
        durationMs = 0
        fx {
            player?.dispose()
            player = null
            if (gen != generation) return@fx
            val media = runCatching { Media(file.toURI().toString()) }.getOrElse {
                listener.onError(it.message ?: "media error"); return@fx
            }
            val p = MediaPlayer(media)
            player = p
            p.volume = if (fadeInMs > 0) 0.0 else volume
            p.setOnReady {
                if (gen != generation) return@setOnReady
                durationMs = media.duration.toMillis().takeIf { it.isFinite() }?.toLong() ?: 0
                if (startMs > 0) p.seek(Duration.millis(startMs.toDouble()))
                if (playWhenReady) p.play()
                // Equal-power curve: the two songs together stay about as loud as one.
                if (fadeInMs > 0) fade(p, fadeInMs, keepGoing = { player === p }) { t -> volume * sin(t * PI / 2) }
                listener.onReady(durationMs)
            }
            p.setOnEndOfMedia { if (gen == generation) listener.onEnded() }
            p.setOnError { if (gen == generation) listener.onError(p.error?.message ?: "playback error") }
            media.setOnError { if (gen == generation) listener.onError(media.error?.message ?: "media error") }
        }
    }

    /**
     * Crossfade: the current song keeps playing and fades out over [ms], then is closed; the
     * next [load] (with the same fadeInMs) starts alongside it. Its callbacks are ignored from now.
     */
    fun fadeOutCurrent(ms: Long) {
        generation++
        durationMs = 0
        fx {
            val p = player ?: return@fx
            player = null
            fading += p
            val from = p.volume
            val close = { if (fading.remove(p)) p.dispose() }
            p.setOnEndOfMedia { close() }
            p.setOnError { close() }
            fade(p, ms, keepGoing = { p in fading }, done = close) { t -> from * cos(t * PI / 2) }
        }
    }

    fun play() = fx { player?.play() }
    /** Pausing during a crossfade ends the song that was fading out. */
    fun pause() = fx { player?.pause(); closeFading() }

    fun seekTo(ms: Long) = fx { player?.seek(Duration.millis(ms.coerceAtLeast(0).toDouble())) }

    /** 0..1 */
    fun setVolume(v: Double) {
        volume = v.coerceIn(0.0, 1.0)
        fx { player?.volume = volume }
    }

    fun stop() {
        generation++
        durationMs = 0
        fx { player?.dispose(); player = null; closeFading() }
    }

    /** Songs fading out after a crossfade (JavaFX thread only). */
    private val fading = ArrayList<MediaPlayer>()

    private fun closeFading() {
        fading.forEach { runCatching { it.dispose() } }
        fading.clear()
    }

    /**
     * Sets [p]'s volume to [level] (t = 0..1 over [ms]) every 40 ms on the JavaFX thread; stops
     * early when [keepGoing] turns false, calls [done] once at the end.
     */
    private fun fade(p: MediaPlayer, ms: Long, keepGoing: () -> Boolean, done: () -> Unit = {}, level: (Double) -> Double) {
        val start = System.nanoTime()
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        val task = arrayOfNulls<java.util.concurrent.ScheduledFuture<*>>(1)
        task[0] = ticker.scheduleAtFixedRate({
            val t = ((System.nanoTime() - start) / 1e6 / ms).coerceIn(0.0, 1.0)
            Platform.runLater {
                if (finished.get()) return@runLater
                if (!keepGoing()) { finished.set(true); task[0]?.cancel(false); return@runLater }
                runCatching { p.volume = level(t).coerceIn(0.0, 1.0) }
                if (t >= 1.0) { finished.set(true); task[0]?.cancel(false); done() }            }
        }, 0, 40, TimeUnit.MILLISECONDS)
    }

    /** Read from any thread (JavaFX keeps the current time in a plain field). */
    fun positionMs(): Long = runCatching { player?.currentTime?.toMillis()?.takeIf { it.isFinite() }?.toLong() }.getOrNull() ?: 0L

    private fun fx(block: () -> Unit) {
        if (ready.count == 0L) {
            if (Platform.isFxApplicationThread()) block() else Platform.runLater(block)
        } else {
            // JavaFX is still starting (right after launch): queue in order, run once it's up.
            early.execute { ready.await(10, TimeUnit.SECONDS); runCatching { Platform.runLater(block) } }
        }
    }

    companion object {
        private val ready = CountDownLatch(1)
        /** Drives crossfade volume steps. */
        private val ticker = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "Nocturne-fade").apply { isDaemon = true }
        }
        /** Calls made before JavaFX is up, kept in order. */
        private val early = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "Nocturne-fx-wait").apply { isDaemon = true }
        }

        /**
         * Starts the JavaFX runtime once (no JavaFX window is ever shown), in the background so
         * the main window doesn't wait for it; playback calls made meanwhile are queued.
         */
        fun startRuntime() {
            Thread({
                runCatching { Platform.startup { ready.countDown() } }.onFailure { ready.countDown() }
                runCatching { Platform.setImplicitExit(false) }
            }, "Nocturne-fx-start").apply { isDaemon = true }.start()
        }
    }
}
