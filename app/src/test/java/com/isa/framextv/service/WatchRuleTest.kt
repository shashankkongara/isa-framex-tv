package com.isa.framextv.service

import com.isa.framextv.sense.Playback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchRuleTest {
    private val home = "com.example.home"

    @Test
    fun knownAppsAreVideoApps() {
        assertTrue(VideoAppRule.isVideoApp("com.netflix.ninja", home, hasProfile = false, hasSession = false))
    }

    @Test
    fun unknownAppsNeedAProfileOrASession() {
        val pkg = "com.example.player"
        assertFalse(VideoAppRule.isVideoApp(pkg, home, hasProfile = false, hasSession = false))
        assertTrue(VideoAppRule.isVideoApp(pkg, home, hasProfile = true, hasSession = false))
        assertTrue(VideoAppRule.isVideoApp(pkg, home, hasProfile = false, hasSession = true))
    }

    @Test
    fun systemScreensAndHomeAreNeverVideoApps() {
        assertFalse(VideoAppRule.isVideoApp("com.android.systemui", home, hasProfile = true, hasSession = true))
        assertFalse(VideoAppRule.isVideoApp(home, home, hasProfile = true, hasSession = true))
        assertFalse(VideoAppRule.isVideoApp(null, home, hasProfile = true, hasSession = true))
        assertTrue(VideoAppRule.isOffLimits(home, home))
        assertFalse(VideoAppRule.isOffLimits("com.example.player", null))
    }

    @Test
    fun soundOfAnotherAppIsNotAFilmInTheAppInFront() {
        val pkg = "com.hulu.livingroomplus"
        val music = Playback(true, false, "com.spotify.tv.android", "Song", Playback.Source.SESSION)
        val soundOnly = Playback(true, false, null, null, Playback.Source.AUDIO)
        assertFalse(PlayingRule.isPlaying(pkg, session = null, audio = true, general = music))
        // Nobody says whose sound it is, so it counts for the app in front.
        assertTrue(PlayingRule.isPlaying(pkg, session = null, audio = true, general = soundOnly))
        assertFalse(PlayingRule.isPlaying(pkg, session = null, audio = false, general = Playback.NOTHING))
        // The app's own session is the best witness, whatever else plays.
        assertTrue(PlayingRule.isPlaying(pkg, session = true, audio = false, general = music))
        assertFalse(PlayingRule.isPlaying(pkg, session = false, audio = true, general = soundOnly))
    }

    @Test
    fun frontAppChangesAtOnceButAGapIsWaitedOut() {
        val t = FrontAppTracker()
        assertTrue(t.offer("a", 0))
        assertFalse(t.offer("a", 100))
        assertFalse(t.offer(null, 200))
        assertEquals("a", t.pkg)
        assertFalse(t.offer(null, 2_000))
        // The app is back before the wait is over: nothing happened.
        assertFalse(t.offer("a", 2_100))
        assertFalse(t.offer(null, 3_000))
        assertTrue(t.offer(null, 3_000 + FrontAppTracker.GRACE_MS))
        assertNull(t.pkg)
        assertFalse(t.offer(null, 9_000))
        assertTrue(t.offer("b", 9_100))
        assertEquals("b", t.pkg)
    }

    private fun WatchTracker.at(
        now: Long,
        playing: Boolean,
        paused: Boolean? = false,
        enabled: Boolean = true,
        videoApp: Boolean = true,
        hold: Boolean = false,
        unzoomWhenPaused: Boolean = true,
    ) = update(now, enabled, videoApp, playing, paused, hold, unzoomWhenPaused)

    @Test
    fun watchingStartsWithPlaybackAndRemembersSinceWhen() {
        val w = WatchTracker()
        assertFalse(w.at(0, playing = false))
        assertFalse(w.watching)
        assertTrue(w.at(1_000, playing = true))
        assertTrue(w.watching)
        assertEquals(1_000, w.sinceMs)
        assertFalse(w.at(5_000, playing = true))
        assertEquals(1_000, w.sinceMs)
    }

    @Test
    fun pauseEndsWatchingAndResumeStartsAfresh() {
        val w = WatchTracker()
        w.at(0, playing = true)
        assertFalse(w.at(4_000, playing = false, paused = true))
        assertFalse(w.watching)
        assertTrue(w.paused)
        assertTrue(w.at(9_000, playing = true))
        assertEquals(9_000, w.sinceMs)
    }

    @Test
    fun onlyAStartAfterAPauseIsSurelyTheSameFilm() {
        val w = WatchTracker()
        w.at(0, playing = true)
        assertTrue(w.isNewFilm)
        w.at(1_000, playing = false, paused = true)
        w.at(2_000, playing = true)
        assertFalse(w.isNewFilm)
        // Some apps drop their session while paused.
        w.at(3_000, playing = false, paused = true)
        w.at(4_000, playing = false, paused = null)
        w.at(5_000, playing = true)
        assertFalse(w.isNewFilm)
        // Stopped in between: the next one may be another film.
        w.at(6_000, playing = false, paused = true)
        w.at(7_000, playing = false, paused = false)
        w.at(8_000, playing = true)
        assertTrue(w.isNewFilm)
        // Without a session nobody told of a pause.
        w.at(9_000, playing = false, paused = null)
        w.at(10_000, playing = true, paused = null)
        assertTrue(w.isNewFilm)
    }

    @Test
    fun theZoomMayStayThroughAPauseWhenTheViewerWantsThat() {
        val w = WatchTracker()
        w.at(0, playing = true, unzoomWhenPaused = false)
        w.at(4_000, playing = false, paused = true, unzoomWhenPaused = false)
        assertTrue(w.watching)
        assertEquals(0, w.sinceMs)
        // A session that says "stopped" is the end of the film.
        w.at(6_000, playing = false, paused = false, unzoomWhenPaused = false)
        assertFalse(w.watching)
        w.at(7_000, playing = false, paused = true, unzoomWhenPaused = false)
        assertFalse(w.watching)
    }

    @Test
    fun aPausedFilmThatWasNeverSeenRunningIsNotWatched() {
        val w = WatchTracker()
        w.at(0, playing = false, paused = true, unzoomWhenPaused = false)
        assertFalse(w.watching)
        assertTrue(w.paused)
    }

    @Test
    fun withoutASessionSilenceAfterSoundCountsAsAPause() {
        val w = WatchTracker()
        w.at(0, playing = true, paused = null, unzoomWhenPaused = false)
        w.at(3_000, playing = false, paused = null, unzoomWhenPaused = false)
        assertTrue(w.paused)
        assertTrue(w.watching)
        w.appChanged()
        w.at(4_000, playing = false, paused = null, unzoomWhenPaused = false)
        assertFalse(w.watching)
        assertFalse(w.paused)
    }

    @Test
    fun holdCountsAsWatchingButOnlyInAVideoAppAndWhenSwitchedOn() {
        val w = WatchTracker()
        w.at(0, playing = false, hold = true)
        assertTrue(w.watching)
        w.at(100, playing = false, hold = true, videoApp = false)
        assertFalse(w.watching)
        w.at(200, playing = true, enabled = false)
        assertFalse(w.watching)
    }

    @Test
    fun soundInAnAppThatIsNotAVideoAppIsNotPlayback() {
        val w = WatchTracker()
        assertFalse(w.at(0, playing = true, videoApp = false))
        assertFalse(w.playing)
        assertFalse(w.watching)
    }
}
