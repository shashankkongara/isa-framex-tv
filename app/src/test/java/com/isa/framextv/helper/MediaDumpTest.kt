package com.isa.framextv.helper

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaDumpTest {

    /** The start of every dump: the phone system's own session, which is never active. Copied from an Android 17 device. */
    private val systemSession = """
        MEDIA SESSION SERVICE (dumpsys media_session)

        7 sessions listeners.
        Global priority session is com.android.server.telecom/HeadsetMediaButton/1 (userId=0)
          HeadsetMediaButton com.android.server.telecom/HeadsetMediaButton/1 (userId=0)
            ownerPid=613, ownerUid=1000, userId=0
            package=com.android.server.telecom
            launchIntent=null
            mediaButtonReceiver=null
            active=false
            flags=65537
            rating type=0
            controllers: 0
            state=null
            audioAttrs=AudioAttributes: usage=USAGE_VOICE_COMMUNICATION content=CONTENT_TYPE_SPEECH flags=0x800(FLAG_MUTE_HAPTIC)  tags= bundle=null
            volumeType=LOCAL, controlType=ABSOLUTE, max=0, current=0, volumeControlId=null
            metadata: null
            queueTitle=null, size=0
        User Records:
        Record for full_user=0
          Volume key long-press listener: null
          Media key listener: null
          Last MediaButtonReceiver: null
          Media button session is null
    """.trimIndent()

    private val noSessions = "\n  Sessions Stack - have 0 sessions:\nAudio playback (lastly played comes first)\n"

    /** One app's session the way the system prints it. [state] and [metadata] are the text after "state=" and "metadata: ". */
    private fun session(pkg: String, active: Boolean, state: String, metadata: String) = """
            $pkg media session $pkg/$pkg media session/2 (userId=0)
              ownerPid=5678, ownerUid=10123, userId=0
              package=$pkg
              launchIntent=null
              mediaButtonReceiver=null
              active=$active
              flags=3
              rating type=0
              controllers: 2
              state=$state
              audioAttrs=AudioAttributes: usage=USAGE_MEDIA content=CONTENT_TYPE_UNKNOWN flags=0x800 tags= bundle=null
              volumeType=LOCAL, controlType=ABSOLUTE, max=0, current=0, volumeControlId=null
              metadata: $metadata
              queueTitle=null, size=0
    """.trimEnd()

    private fun dump(vararg sessions: String) =
        systemSession + "\n  Sessions Stack - have ${sessions.size} sessions:" + sessions.joinToString("") +
            "\nAudio playback (lastly played comes first)\n"

    /** PlaybackState as Android 13 and newer print it (taken from an Android 17 device). */
    private fun newState(name: String, number: Int) =
        "PlaybackState {state=$name($number), position=28500, buffered position=0, speed=1.0, updated=6315546, " +
            "actions=895, custom actions=[], active item id=-1, error=null}"

    /** PlaybackState as Android 12 and older print it. */
    private fun oldState(number: Int) =
        "PlaybackState {state=$number, position=28500, buffered position=0, speed=1.0, updated=6315546, " +
            "actions=895, custom actions=[], active item id=-1, error=null}"

    private val film = "size=3, description=Crouching Tiger, Hidden Dragon, Netflix, null"

    @Test
    fun nothingPlaying() {
        assertEquals("none", MediaDump.summary(systemSession + noSessions))
        assertEquals("none", MediaDump.summary(""))
        assertEquals("none", MediaDump.summary("Can't find service: media_session"))
    }

    @Test
    fun playingOnAndroid12() {
        val dump = dump(session("com.netflix.ninja", true, oldState(3), film))
        assertEquals("pkg=com.netflix.ninja state=3 title=Crouching Tiger, Hidden Dragon - Netflix", MediaDump.summary(dump))
    }

    @Test
    fun playingOnAndroid13AndNewer() {
        val dump = dump(session("com.netflix.ninja", true, newState("PLAYING", 3), film))
        assertEquals("pkg=com.netflix.ninja state=3 title=Crouching Tiger, Hidden Dragon - Netflix", MediaDump.summary(dump))
    }

    @Test
    fun pausedIsReportedAsPaused() {
        assertEquals(
            "pkg=com.netflix.ninja state=2 title=Crouching Tiger, Hidden Dragon - Netflix",
            MediaDump.summary(dump(session("com.netflix.ninja", true, newState("PAUSED", 2), film))),
        )
        assertEquals(
            "pkg=com.netflix.ninja state=2 title=Crouching Tiger, Hidden Dragon - Netflix",
            MediaDump.summary(dump(session("com.netflix.ninja", true, oldState(2), film))),
        )
    }

    @Test
    fun statesWithLongNames() {
        val dump = dump(session("com.app", true, newState("SKIPPING_TO_QUEUE_ITEM", 11), "size=1, description=Film, null, null"))
        assertEquals("pkg=com.app state=11 title=Film", MediaDump.summary(dump))
    }

    @Test
    fun thePlayingSessionWinsOverAnEarlierPausedOne() {
        val dump = dump(
            session("com.google.android.youtube.tv", true, newState("PAUSED", 2), "size=2, description=A video, A channel, null"),
            session("com.netflix.ninja", true, newState("PLAYING", 3), film),
        )
        assertEquals("pkg=com.netflix.ninja state=3 title=Crouching Tiger, Hidden Dragon - Netflix", MediaDump.summary(dump))
    }

    @Test
    fun withNothingPlayingTheFirstActiveSessionIsTaken() {
        val dump = dump(
            session("com.one", false, newState("PLAYING", 3), "size=1, description=Hidden, null, null"),
            session("com.two", true, newState("PAUSED", 2), "size=1, description=Second, null, null"),
            session("com.three", true, newState("STOPPED", 1), "size=1, description=Third, null, null"),
        )
        assertEquals("pkg=com.two state=2 title=Second", MediaDump.summary(dump))
    }

    @Test
    fun aSessionThatIsNotActiveDoesNotCount() {
        val dump = dump(session("com.one", false, newState("PLAYING", 3), film))
        assertEquals("none", MediaDump.summary(dump))
    }

    @Test
    fun sessionWithoutStateOrMetadata() {
        val dump = dump(session("com.amazon.amazonvideo.livingroom", true, "null", "null"))
        assertEquals("pkg=com.amazon.amazonvideo.livingroom state=0 title=", MediaDump.summary(dump))
    }

    @Test
    fun titles() {
        fun titleOf(description: String) =
            MediaDump.summary(dump(session("p", true, oldState(3), "size=3, description=$description"))).substringAfter("title=")

        assertEquals("Dune", titleOf("Dune, null, null"))
        assertEquals("Dune - Part Two", titleOf("Dune, Part Two, null"))
        assertEquals("Dune - Part Two", titleOf("Dune, Part Two, A long description"))
        assertEquals("", titleOf("null, null, null"))
        // A comma inside the title survives when the description is empty.
        assertEquals("Crouching Tiger, Hidden Dragon", titleOf("Crouching Tiger, Hidden Dragon, null, null"))
        assertEquals("The Good, the Bad and the Ugly - Sergio Leone", titleOf("The Good, the Bad and the Ugly, Sergio Leone, null"))
    }

    @Test
    fun linesBeforeTheFirstSessionAreIgnored() {
        val dump = "active=true\nstate=${oldState(3)}\nmetadata: $film\n"
        assertEquals("none", MediaDump.summary(dump))
    }

    @Test
    fun windowsLineEndings() {
        val dump = dump(session("com.netflix.ninja", true, newState("PLAYING", 3), film)).replace("\n", "\r\n")
        assertEquals("pkg=com.netflix.ninja state=3 title=Crouching Tiger, Hidden Dragon - Netflix", MediaDump.summary(dump))
    }
}
