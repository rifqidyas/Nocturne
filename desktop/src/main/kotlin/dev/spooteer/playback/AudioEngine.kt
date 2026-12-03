package dev.spooteer.playback

import javafx.application.Platform
import javafx.scene.media.Media
import javafx.scene.media.MediaPlayer
import javafx.util.Duration
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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

    fun load(file: File, startMs: Long, playWhenReady: Boolean, listener: Listener) {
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
            p.volume = volume
            p.setOnReady {
                if (gen != generation) return@setOnReady
                durationMs = media.duration.toMillis().takeIf { it.isFinite() }?.toLong() ?: 0
                if (startMs > 0) p.seek(Duration.millis(startMs.toDouble()))
                if (playWhenReady) p.play()
                listener.onReady(durationMs)
            }
            p.setOnEndOfMedia { if (gen == generation) listener.onEnded() }
            p.setOnError { if (gen == generation) listener.onError(p.error?.message ?: "playback error") }
            media.setOnError { if (gen == generation) listener.onError(media.error?.message ?: "media error") }
        }
    }

    fun play() = fx { player?.play() }
    fun pause() = fx { player?.pause() }

    fun seekTo(ms: Long) = fx { player?.seek(Duration.millis(ms.coerceAtLeast(0).toDouble())) }

    /** 0..1 */
    fun setVolume(v: Double) {
        volume = v.coerceIn(0.0, 1.0)
        fx { player?.volume = volume }
    }

    fun stop() {
        generation++
        durationMs = 0
        fx { player?.dispose(); player = null }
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
