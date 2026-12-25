package com.isa.framextv.sense

import android.media.AudioAttributes
import android.media.session.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRulesTest {

    private fun session(pkg: String, state: Int, title: String? = null) = SessionFacts(pkg, state, title)

    @Test
    fun aPlayingSessionIsPlaying() {
        val playback = PlaybackRules.of(session("com.app", PlaybackState.STATE_PLAYING, "A film"))
        assertEquals(Playback(true, false, "com.app", "A film", Playback.Source.SESSION), playback)
    }

    @Test
    fun bufferingCountsAsPlaying() {
        val playback = PlaybackRules.of(session("com.app", PlaybackState.STATE_BUFFERING))
        assertTrue(playback.playing)
        assertFalse(playback.paused)
    }

    @Test
    fun aPausedSessionIsPaused() {
        val playback = PlaybackRules.of(session("com.app", PlaybackState.STATE_PAUSED, "A film"))
        assertEquals(Playback(false, true, "com.app", "A film", Playback.Source.SESSION), playback)
    }

    @Test
    fun otherStatesAreNeither() {
        val states = listOf(
            PlaybackState.STATE_NONE,
            PlaybackState.STATE_STOPPED,
            PlaybackState.STATE_ERROR,
            PlaybackState.STATE_CONNECTING,
            PlaybackState.STATE_FAST_FORWARDING,
            PlaybackState.STATE_REWINDING,
            PlaybackState.STATE_SKIPPING_TO_NEXT,
        )
        for (state in states) {
            val playback = PlaybackRules.of(session("com.app", state))
            assertFalse("state $state", playback.playing)
            assertFalse("state $state", playback.paused)
            assertEquals(Playback.Source.SESSION, playback.source)
        }
    }

    @Test
    fun findsTheSessionOfAnApp() {
        val sessions = listOf(
            session("com.music", PlaybackState.STATE_PAUSED, "A song"),
            session("com.films", PlaybackState.STATE_PLAYING, "A film"),
        )
        assertEquals("A film", PlaybackRules.sessionFor(sessions, "com.films")?.title)
        assertEquals(true, PlaybackRules.sessionFor(sessions, "com.music")?.paused)
        assertNull(PlaybackRules.sessionFor(sessions, "com.other"))
        assertNull(PlaybackRules.sessionFor(emptyList(), "com.films"))
    }

    @Test
    fun prefersThePlayingSessionOfAnAppThenThePausedOne() {
        val stopped = session("com.films", PlaybackState.STATE_STOPPED, "Old")
        val paused = session("com.films", PlaybackState.STATE_PAUSED, "Paused")
        val playing = session("com.films", PlaybackState.STATE_PLAYING, "Playing")
        assertEquals("Playing", PlaybackRules.sessionFor(listOf(stopped, paused, playing), "com.films")?.title)
        assertEquals("Paused", PlaybackRules.sessionFor(listOf(stopped, paused), "com.films")?.title)
        assertEquals("Old", PlaybackRules.sessionFor(listOf(stopped), "com.films")?.title)
    }

    @Test
    fun nowIsTheFirstPlayingSessionInTheSystemsOrder() {
        val sessions = listOf(
            session("com.music", PlaybackState.STATE_PAUSED, "A song"),
            session("com.films", PlaybackState.STATE_PLAYING, "A film"),
            session("com.other", PlaybackState.STATE_PLAYING, "Another"),
        )
        val now = PlaybackRules.now(sessions, soundOn = true)
        assertEquals(Playback(true, false, "com.films", "A film", Playback.Source.SESSION), now)
    }

    @Test
    fun nowFallsBackToSoundWhenNoSessionPlays() {
        val paused = listOf(session("com.films", PlaybackState.STATE_PAUSED, "A film"))
        val sound = Playback(playing = true, paused = false, pkg = null, title = null, source = Playback.Source.AUDIO)
        assertEquals(sound, PlaybackRules.now(paused, soundOn = true))
        assertEquals(sound, PlaybackRules.now(emptyList(), soundOn = true))
    }

    @Test
    fun nowIsNothingWithoutPlayingSessionOrSound() {
        val paused = listOf(session("com.films", PlaybackState.STATE_PAUSED, "A film"))
        assertEquals(Playback.NOTHING, PlaybackRules.now(paused, soundOn = false))
        assertEquals(Playback.NOTHING, PlaybackRules.now(emptyList(), soundOn = false))
    }

    @Test
    fun takesTheDisplayTitleFirst() {
        assertEquals("Shown title", PlaybackRules.title("Shown title", "Plain title"))
        assertEquals("Plain title", PlaybackRules.title(null, "Plain title"))
        assertEquals("Plain title", PlaybackRules.title("   ", "Plain title"))
    }

    @Test
    fun tidiesTheTitle() {
        assertEquals("A film", PlaybackRules.title("  A film \n", null))
        assertEquals("A film", PlaybackRules.title(StringBuilder(" A film"), null))
        assertNull(PlaybackRules.title(null, null))
        assertNull(PlaybackRules.title("", "  "))
    }

    @Test
    fun countsOnlyTheSoundAFilmMakes() {
        assertTrue(PlaybackRules.isMediaSound(AudioAttributes.USAGE_MEDIA))
        assertTrue(PlaybackRules.isMediaSound(AudioAttributes.USAGE_GAME))
        assertTrue(PlaybackRules.isMediaSound(AudioAttributes.USAGE_UNKNOWN))
        assertFalse(PlaybackRules.isMediaSound(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION))
        assertFalse(PlaybackRules.isMediaSound(AudioAttributes.USAGE_NOTIFICATION))
        assertFalse(PlaybackRules.isMediaSound(AudioAttributes.USAGE_ALARM))
        assertFalse(PlaybackRules.isMediaSound(AudioAttributes.USAGE_VOICE_COMMUNICATION))
        assertFalse(PlaybackRules.isMediaSound(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY))
        assertFalse(PlaybackRules.isMediaSound(AudioAttributes.USAGE_ASSISTANT))
    }
}
