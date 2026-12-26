package com.isa.framextv.service

import com.isa.framextv.core.VideoApps
import com.isa.framextv.sense.Playback

/** Which apps the zoom may act on. */
object VideoAppRule {

    /** True for the screens that must never be zoomed: system screens, the home screen, or no app at all. */
    fun isOffLimits(pkg: String?, homePkg: String?): Boolean =
        pkg == null || VideoApps.isNever(pkg) || pkg == homePkg

    /**
     * True when [pkg] counts as a video app: not off limits, and either known as one, or the viewer
     * has saved a zoom for it ([hasProfile]), or it has a media session ([hasSession]).
     */
    fun isVideoApp(pkg: String?, homePkg: String?, hasProfile: Boolean, hasSession: Boolean): Boolean =
        !isOffLimits(pkg, homePkg) && (VideoApps.isKnown(pkg) || hasProfile || hasSession)
}

/** Tells whose sound is coming out when the app in front does not say what it plays. */
object PlayingRule {

    /**
     * True when the app in front ([pkg]) counts as playing. [session] is what its own media session
     * says, or null when it has none; then sound ([audio]) has to do. [general] is the best
     * knowledge about the whole device: when another app says that it is playing, the sound is that
     * app's (music in the background), and the menu in front is not a film.
     */
    fun isPlaying(pkg: String?, session: Boolean?, audio: Boolean, general: Playback): Boolean {
        if (session != null) return session
        val another = general.source == Playback.Source.SESSION && general.playing && general.pkg != pkg
        return audio && !another
    }
}

/**
 * Follows which app is in front. The system now and then reports no app for a moment while one
 * window replaces another; that must not look like the viewer leaving the app.
 */
class FrontAppTracker(private val graceMs: Long = GRACE_MS) {

    /** The app in front, or null when there has been none for a while. */
    var pkg: String? = null
        private set

    private var missingSince = NOT_MISSING

    /** Takes what the system reports at [nowMs]. Returns true when [pkg] changed. */
    fun offer(seen: String?, nowMs: Long): Boolean {
        if (seen != null) {
            missingSince = NOT_MISSING
            if (seen == pkg) return false
            pkg = seen
            return true
        }
        if (pkg == null) return false
        if (missingSince == NOT_MISSING) {
            missingSince = nowMs
            return false
        }
        if (nowMs - missingSince < graceMs) return false
        pkg = null
        missingSince = NOT_MISSING
        return true
    }

    companion object {
        /** How long "no app in front" is ignored. */
        const val GRACE_MS = 2_500L
        private const val NOT_MISSING = -1L
    }
}

/** Works out whether the viewer is watching a video, and since when. */
class WatchTracker {

    /** A video counts as being watched right now. */
    var watching: Boolean = false
        private set

    /** When [watching] last became true. */
    var sinceMs: Long = 0L
        private set

    /** Something was playing at the last update. */
    var playing: Boolean = false
        private set

    /** When [playing] last became true. */
    var playingSinceMs: Long = 0L
        private set

    /** The video is loaded but not running, as far as can be told. */
    var paused: Boolean = false
        private set

    /**
     * True when playback that started did not follow a pause the app's session told of, so it may be
     * another film. Only means something right after [update] returned true.
     */
    var isNewFilm: Boolean = false
        private set

    private var playedBefore = false
    private var sessionPaused = false

    /**
     * Takes the facts of the moment.
     *
     * [paused] is what the app's media session says, or null when the app has none: silence after
     * sound is then taken for a pause. Returns true when playback started or resumed just now.
     */
    fun update(
        nowMs: Long,
        enabled: Boolean,
        videoApp: Boolean,
        playing: Boolean,
        paused: Boolean?,
        hold: Boolean,
        unzoomWhenPaused: Boolean,
    ): Boolean {
        val running = videoApp && playing
        val started = running && !this.playing
        // A session that says "stopped" ends the film; without a session only leaving the app does.
        if (!running && paused == false) playedBefore = false
        if (started) playingSinceMs = nowMs
        if (started) isNewFilm = !sessionPaused
        // Some apps drop their session while paused, so no session says nothing about the pause.
        if (running) sessionPaused = false else if (paused != null) sessionPaused = paused
        if (running) playedBefore = true
        this.playing = running
        this.paused = videoApp && !running && (paused ?: playedBefore)
        // The zoom stays through a pause only for a film that was seen running.
        val keptThroughPause = !unzoomWhenPaused && this.paused && playedBefore
        val now = enabled && videoApp && (running || hold || keptThroughPause)
        if (now && !watching) sinceMs = nowMs
        watching = now
        return started
    }

    /** Another app came to the front: nothing has played in it yet. */
    fun appChanged() {
        watching = false
        playing = false
        paused = false
        playedBefore = false
        isNewFilm = false
        sessionPaused = false
    }
}
