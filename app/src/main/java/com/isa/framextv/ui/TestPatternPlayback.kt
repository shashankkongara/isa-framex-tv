package com.isa.framextv.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.util.Log
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.max

/**
 * Tells the system what the test film is doing, the way a real player does: a media session with
 * the film's title that says "playing" or "paused" and lets others ask for either.
 *
 * Main thread only. Making one can fail (Android limits how many an app may have); the caller
 * deals with that.
 *
 * [onPlayRequest] is called on [handler]'s thread with true when something outside asks the film
 * to play and with false when it asks it to pause.
 */
internal class TestPatternSession(
    context: Context,
    handler: Handler,
    private val onPlayRequest: (Boolean) -> Unit,
) {
    private val session = MediaSession(context, "FrameX test film")
    private var title: String? = null
    private var playing: Boolean? = null

    init {
        try {
            session.setCallback(
                object : MediaSession.Callback() {
                    override fun onPlay() = request(true)
                    override fun onPause() = request(false)
                },
                handler,
            )
        } catch (e: RuntimeException) {
            session.release()
            throw e
        }
    }

    /**
     * Publishes the film's [title] and whether it is [playing], [positionMs] into the film.
     * Tells the system only what changed, so listeners are not woken for nothing.
     */
    fun show(title: String, playing: Boolean, positionMs: Long) {
        if (title != this.title) {
            session.setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                    .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
                    .build(),
            )
            this.title = title
        }
        if (playing != this.playing) {
            session.setPlaybackState(
                PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)
                    .setState(
                        if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                        positionMs,
                        if (playing) 1f else 0f,
                    )
                    .build(),
            )
            this.playing = playing
        }
        // Only now, so nobody ever sees a session that has no title or state yet.
        if (!session.isActive) session.isActive = true
    }

    /** Takes the session away from the system, which tells whoever was listening. It cannot be used again. */
    fun release() {
        session.release()
    }

    private fun request(play: Boolean) {
        try {
            onPlayRequest(play)
        } catch (e: Exception) {
            Log.e(TEST_PATTERN_TAG, "Test film: could not follow a request to " + (if (play) "play" else "pause"), e)
        }
    }
}

/**
 * Plays silence while the film plays, so the system sees this app as one that is making sound, as
 * it does for a real player.
 *
 * A thread of its own owns the audio track and feeds it, so nothing here can hold up the caller.
 * If the track fails, the sound stays off until the film is next started.
 */
internal class TestPatternSound {

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()

    // These three are guarded by the lock.
    private var wanted = false
    private var closed = false
    private var thread: Thread? = null

    /** A tenth of a second of silence: 48 kHz, two channels, 16 bits. */
    private val silence = ByteArray(SAMPLE_RATE / 10 * BYTES_PER_FRAME)

    /** Starts the silence ([playing] = true) or stops it. Returns at once; the thread follows. */
    fun setPlaying(playing: Boolean) {
        lock.withLock {
            if (closed || wanted == playing) return
            wanted = playing
            if (playing && thread == null) {
                thread = Thread({ feed() }, "FrameX-test-sound").also { it.start() }
            }
            changed.signalAll()
        }
    }

    /** Stops the sound for good and frees the audio track. */
    fun release() {
        val feeder = lock.withLock {
            closed = true
            wanted = false
            changed.signalAll()
            thread.also { thread = null }
        } ?: return
        try {
            // The thread is woken by the signal above and only has to let go of its track.
            feeder.join(JOIN_MS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        if (feeder.isAlive) Log.w(TEST_PATTERN_TAG, "Test film: the sound thread is slow to stop")
    }

    /** The feeding thread: plays while wanted, pauses while not, ends when released. */
    private fun feed() {
        var track: AudioTrack? = null
        try {
            while (waitUntil(playing = true)) {
                try {
                    val current = track ?: open().also { track = it }
                    current.play()
                    while (stillWanted()) {
                        // Never waits inside Android: the track takes what it has room for, at once.
                        val written = current.write(silence, 0, silence.size, AudioTrack.WRITE_NON_BLOCKING)
                        if (written < 0) throw IllegalStateException("AudioTrack.write returned $written")
                        // Topped up several times within the length of its buffer, so it never runs dry.
                        rest()
                    }
                    current.pause()
                    current.flush()
                } catch (e: Exception) {
                    Log.w(TEST_PATTERN_TAG, "Test film: no sound until the film is next started", e)
                    free(track)
                    track = null
                    // Trying again at once would most likely fail the same way, over and over.
                    if (!waitUntil(playing = false)) break
                }
            }
        } catch (e: Exception) {
            Log.w(TEST_PATTERN_TAG, "Test film: the sound thread ended early", e)
        } finally {
            free(track)
            lock.withLock {
                if (thread === Thread.currentThread()) thread = null
            }
        }
    }

    private fun open(): AudioTrack {
        val smallest = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(max(smallest, silence.size * BUFFER_CHUNKS))
            .build()
    }

    private fun free(track: AudioTrack?) {
        try {
            track?.release()
        } catch (e: Exception) {
            Log.w(TEST_PATTERN_TAG, "Test film: could not free the audio track", e)
        }
    }

    /** Sleeps until sound is wanted ([playing] = true) or no longer wanted. False once released. */
    private fun waitUntil(playing: Boolean): Boolean = lock.withLock {
        while (!closed && wanted != playing) changed.await()
        !closed
    }

    private fun stillWanted(): Boolean = lock.withLock { wanted && !closed }

    /** A short sleep between two top-ups, cut short when the sound is stopped. */
    private fun rest() {
        lock.withLock {
            if (wanted && !closed) changed.await(REST_MS, TimeUnit.MILLISECONDS)
        }
    }

    private companion object {
        const val SAMPLE_RATE = 48_000
        const val BYTES_PER_FRAME = 4

        /** The track holds at least this many tenths of a second. */
        const val BUFFER_CHUNKS = 3
        const val REST_MS = 40L
        const val JOIN_MS = 500L
    }
}
