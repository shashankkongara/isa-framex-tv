package com.isa.framextv.sense

import android.content.ComponentName
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/** One media session, reduced to the few facts the sensor uses. [state] is a PlaybackState.STATE_ value. */
internal data class SessionFacts(val pkg: String, val state: Int, val title: String?)

/** The rules that turn media sessions and sound into [Playback]. Pure logic, so it can be tested. */
internal object PlaybackRules {

    private val SOUND_ONLY =
        Playback(playing = true, paused = false, pkg = null, title = null, source = Playback.Source.AUDIO)

    /** What one session says. Buffering counts as playing: the film is running, the network is not. */
    fun of(session: SessionFacts): Playback = Playback(
        playing = session.state == PlaybackState.STATE_PLAYING || session.state == PlaybackState.STATE_BUFFERING,
        paused = session.state == PlaybackState.STATE_PAUSED,
        pkg = session.pkg,
        title = session.title,
        source = Playback.Source.SESSION,
    )

    /**
     * The session of app [pkg], or null if it has none. An app can keep an old session next to the
     * one in use, so a playing one is preferred, then a paused one. [sessions] is in the system's
     * order, most recently active first.
     */
    fun sessionFor(sessions: List<SessionFacts>, pkg: String): Playback? {
        val own = sessions.filter { it.pkg == pkg }.map(::of)
        return own.firstOrNull { it.playing } ?: own.firstOrNull { it.paused } ?: own.firstOrNull()
    }

    /** The best current knowledge: a playing session, else "sound is coming out", else nothing. */
    fun now(sessions: List<SessionFacts>, soundOn: Boolean): Playback {
        for (session in sessions) {
            val playback = of(session)
            if (playback.playing) return playback
        }
        return if (soundOn) SOUND_ONLY else Playback.NOTHING
    }

    /** The title to show: the display title if the app gives one, else the plain title. Null when both are empty. */
    fun title(display: CharSequence?, plain: CharSequence?): String? = clean(display) ?: clean(plain)

    /** True for the kinds of sound a film makes. Button clicks, alarms and speech are left out. */
    fun isMediaSound(usage: Int): Boolean =
        usage == AudioAttributes.USAGE_MEDIA || usage == AudioAttributes.USAGE_GAME ||
            usage == AudioAttributes.USAGE_UNKNOWN

    private fun clean(text: CharSequence?): String? = text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
}

/**
 * Tells the app when a video starts, pauses and stops, and which one it is.
 *
 * It knows this from media sessions (the app itself says what it plays) when the viewer has let
 * this app read them, and otherwise only from the fact that sound is coming out.
 *
 * Main thread only.
 */
class PlaybackSensor(private val context: Context) {

    /**
     * Called when [now] or [audioActive] changes, and also when the state or title of any session changes (see
     * [sessionFor]). Always on the main thread. Changes that arrive together, such as a new title
     * and "playing", are reported once, a moment later.
     */
    var onChange: ((Playback) -> Unit)? = null

    /** The best current knowledge. */
    val now: Playback get() = PlaybackRules.now(facts(), soundOn)

    /** True when media sessions can be read (the listener permission has been given). */
    val canReadSessions: Boolean get() = if (started) readable else readSessions() != null

    /** True when sound is being played by any app. */
    val audioActive: Boolean get() = soundOn

    private val main = Handler(Looper.getMainLooper())

    // Nothing is asked of the context before it is needed: the sensor may be made by a service
    // that Android has not finished setting up yet.
    private val listenerComponent by lazy(LazyThreadSafetyMode.NONE) {
        ComponentName(context, MediaListenerService::class.java)
    }
    private val sessionManager: MediaSessionManager? by lazy(LazyThreadSafetyMode.NONE) {
        context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
    }
    private val audioManager: AudioManager? by lazy(LazyThreadSafetyMode.NONE) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    /** The sessions being watched, in the system's order: most recently active first. */
    private val sessions = ArrayList<Watched>()
    private var started = false
    private var readable = false
    private var listening = false
    private var soundWatched = false
    private var soundOn = false
    private var lastSessionCheckMs = 0L

    /** What [onChange] was last told about, to tell it only of real changes. */
    private var told = Told.NOTHING
    private var tellQueued = false

    private val teller = Runnable {
        tellQueued = false
        guarded("telling of a change") {
            if (!started) return@guarded
            val next = Told(now, facts().map(PlaybackRules::of), soundOn)
            if (next == told) return@guarded
            told = next
            onChange?.invoke(next.now)
        }
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        guarded("reading the new session list") {
            if (!started || !listening) return@guarded
            adopt(controllers ?: emptyList(), readAgain = false)
            queueTelling()
        }
    }

    private val soundCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            guarded("reading a sound change") {
                if (!started) return@guarded
                soundOn = hasMediaSound(configs)
                // The permission to read sessions may have been given since the last look, and
                // sound starting is the moment it matters. Looking is cheap, but not free.
                if (!readable && SystemClock.uptimeMillis() - lastSessionCheckMs >= SESSION_RECHECK_MS) {
                    watchSessions(readAgain = false)
                }
                queueTelling()
            }
        }
    }

    /**
     * The state of the media session that belongs to app [pkg], or null if that app has none or
     * sessions cannot be read.
     */
    fun sessionFor(pkg: String): Playback? = if (readable) PlaybackRules.sessionFor(facts(), pkg) else null

    /** Starts watching. Does nothing when already started. */
    fun start() {
        if (started) return
        started = true
        told = Told.NOTHING
        guarded("starting to watch sound") { watchSound() }
        guarded("starting to watch sessions") { watchSessions(readAgain = false) }
        // Tells the listener once if something is already playing.
        queueTelling()
    }

    /** Stops watching and lets go of everything. [now] is [Playback.NOTHING] until the next [start]. */
    fun stop() {
        if (!started) return
        started = false
        main.removeCallbacks(teller)
        tellQueued = false
        guarded("letting go of sessions") { unwatchSessions() }
        guarded("letting go of sound") { unwatchSound() }
        told = Told.NOTHING
    }

    /** Check again whether sessions can be read, for example after the permission was given. */
    fun refresh() {
        if (!started) return
        guarded("looking at sessions again") { watchSessions(readAgain = true) }
        guarded("looking at sound again") { watchSound() }
        queueTelling()
    }

    private fun facts(): List<SessionFacts> = sessions.map { it.facts() }

    /** Folds a burst of changes into one call to [onChange], [FOLD_MS] after the first of them. */
    private fun queueTelling() {
        if (tellQueued || !started) return
        tellQueued = true
        main.postDelayed(teller, FOLD_MS)
    }

    /** The active sessions, or null when Android does not let this app read them. */
    private fun readSessions(): List<MediaController>? = try {
        sessionManager?.getActiveSessions(listenerComponent)
    } catch (e: SecurityException) {
        // The usual case until the listener permission has been given.
        null
    } catch (t: Throwable) {
        Log.w(TAG, "Media sessions could not be listed", t)
        null
    }

    /** Looks whether sessions can be read and, if so, watches the list and every session in it. */
    private fun watchSessions(readAgain: Boolean) {
        lastSessionCheckMs = SystemClock.uptimeMillis()
        val manager = sessionManager
        val active = readSessions()
        if (manager == null || active == null) {
            unwatchSessions()
            return
        }
        if (!listening) {
            try {
                manager.addOnActiveSessionsChangedListener(sessionsListener, listenerComponent, main)
                listening = true
            } catch (e: SecurityException) {
                // The permission was taken away between the two calls.
                unwatchSessions()
                return
            }
        }
        readable = true
        adopt(active, readAgain)
    }

    private fun unwatchSessions() {
        if (listening) {
            listening = false
            try {
                sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener)
            } catch (t: Throwable) {
                Log.w(TAG, "The session list could not be let go", t)
            }
        }
        for (session in sessions) session.release()
        sessions.clear()
        readable = false
    }

    /**
     * Makes [sessions] match [active]. Android hands out new controller objects every time, so
     * sessions are recognised by their token and the ones already watched are kept as they are.
     */
    private fun adopt(active: List<MediaController>, readAgain: Boolean) {
        val next = ArrayList<Watched>(active.size)
        for (controller in active) {
            val token = controller.sessionToken
            if (next.any { it.token == token }) continue
            val known = sessions.firstOrNull { it.token == token }
            if (known != null) {
                if (readAgain) known.read()
                next.add(known)
            } else {
                watch(controller)?.let(next::add)
            }
        }
        for (old in sessions) if (old !in next) old.release()
        sessions.clear()
        sessions.addAll(next)
    }

    private fun watch(controller: MediaController): Watched? {
        val pkg: String = controller.packageName ?: return null
        val watched = Watched(controller, pkg)
        return try {
            // Listen first, then read: a change in between is then heard instead of missed.
            controller.registerCallback(watched, main)
            watched.read()
            watched
        } catch (t: Throwable) {
            Log.w(TAG, "The media session of $pkg could not be watched", t)
            watched.release()
            null
        }
    }

    private fun watchSound() {
        val audio = audioManager ?: return
        if (!soundWatched) {
            audio.registerAudioPlaybackCallback(soundCallback, main)
            soundWatched = true
        }
        soundOn = hasMediaSound(audio.activePlaybackConfigurations)
    }

    private fun unwatchSound() {
        if (soundWatched) {
            soundWatched = false
            audioManager?.unregisterAudioPlaybackCallback(soundCallback)
        }
        soundOn = false
    }

    /** Android only lists players that are running to apps like this one, so any media player in the list counts. */
    private fun hasMediaSound(configs: List<AudioPlaybackConfiguration>?): Boolean =
        configs?.any { PlaybackRules.isMediaSound(it.audioAttributes.usage) } ?: false

    private fun titleOf(metadata: MediaMetadata?): String? {
        if (metadata == null) return null
        return try {
            PlaybackRules.title(
                metadata.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
                metadata.getText(MediaMetadata.METADATA_KEY_TITLE),
            )
        } catch (t: Throwable) {
            // An app may put objects of its own in the metadata, which cannot be unpacked here.
            Log.w(TAG, "A media title could not be read", t)
            null
        }
    }

    /** Nothing a callback does may reach the system as an exception. */
    private inline fun guarded(what: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            Log.w(TAG, "Playback sensor: $what failed", t)
        }
    }

    /** One media session and what it last said. The values are kept so that asking costs nothing. */
    private inner class Watched(val controller: MediaController, val pkg: String) : MediaController.Callback() {
        val token: MediaSession.Token = controller.sessionToken
        var state = PlaybackState.STATE_NONE
        var title: String? = null

        fun read() {
            state = controller.playbackState?.state ?: PlaybackState.STATE_NONE
            title = titleOf(controller.metadata)
        }

        fun facts() = SessionFacts(pkg, state, title)

        fun release() {
            try {
                controller.unregisterCallback(this)
            } catch (t: Throwable) {
                Log.w(TAG, "The media session of $pkg could not be let go", t)
            }
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            guarded("reading a playback state") {
                if (this !in sessions) return@guarded
                this.state = state?.state ?: PlaybackState.STATE_NONE
                queueTelling()
            }
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            guarded("reading a new title") {
                if (this !in sessions) return@guarded
                title = titleOf(metadata)
                queueTelling()
            }
        }

        override fun onSessionDestroyed() {
            guarded("dropping an ended session") {
                if (!sessions.remove(this)) return@guarded
                release()
                queueTelling()
            }
        }
    }

    /** What the listener has been told: [now], every session and the sound, so a change in any is noticed. */
    private data class Told(val now: Playback, val sessions: List<Playback>, val sound: Boolean) {
        companion object {
            val NOTHING = Told(Playback.NOTHING, emptyList(), sound = false)
        }
    }

    private companion object {
        const val TAG = "FrameX"

        /** State and title of a new film arrive as separate events a few milliseconds apart. */
        const val FOLD_MS = 150L

        /** How often, at most, the sensor looks by itself whether sessions have become readable. */
        const val SESSION_RECHECK_MS = 10_000L
    }
}
