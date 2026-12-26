package com.isa.framextv.helper

import com.isa.framextv.engine.HelperCommands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EarlyPathTest {
    private var now = 0L
    private var stream: Int? = null

    /** What was asked for, in order: "caught", "hair", "whole", "given back". Repeated hairs count once. */
    private val done = ArrayList<String>()
    private var broken = false

    /** When the path was asked for. */
    private val caughtAt = ArrayList<Long>()

    /** What the app was told about the film opening. */
    private val curtain = ArrayList<Boolean>()
    private var stuck = false
    private var prepared = 0
    private var held = false

    /** How long the projector's service takes for a call, and from when on it takes the path. */
    private var slowness = 0L
    private var layerReady = 0L

    private val early = EarlyPath(
        stream = { if (broken) error("busy") else stream },
        catchStart = {
            done += "caught"
            caughtAt += now
            held = true
            now += slowness
            now >= layerReady
        },
        dropStart = { done += "dropped" },
        isHeld = { held },
        prepare = {
            prepared++
            held = true
        },
        release = {
            if (stuck) error("busy")
            done += "given back"
            held = false
        },
        brim = { on, _ -> (if (on) "hair" else "whole").let { if (done.lastOrNull() != it && !(on && "hair" in done)) done += it }; true },
        opening = { curtain += it },
        nowMs = { now },
    )

    private fun looks(ms: Long) {
        val end = now + ms
        while (now < end) {
            early.look()
            now += EarlyPath.PACE_MS
        }
    }

    /** As the helper does while the start of a film is caught. */
    private fun closeLooks(ms: Long) {
        val end = now + ms
        while (now < end) {
            early.look()
            now += EarlyPath.CATCH_PACE_MS
        }
    }

    /** The log tells of a Dolby Vision film's decoder and layer. */
    private fun opens(ordinary: Boolean = false): Boolean {
        early.note(StreamNote.DOLBY_DECODER)
        if (!ordinary) early.note(StreamNote.DIRECT)
        now += 300
        val look = early.note(StreamNote.LAYER)
        if (ordinary) early.note(StreamNote.ORDINARY)
        return look
    }

    @Test
    fun aFilmThatIsNotKnownToGoStraightToTheChipIsLeftAlone() {
        early.watching = true
        looks(400)
        // The log lost the lines about its size and its kind of layer.
        early.note(StreamNote.DOLBY_DECODER)
        early.note(StreamNote.LAYER)
        closeLooks(3_000)
        early.coverWhenLate()
        assertEquals(emptyList<String>(), done)
        assertEquals(emptyList<Boolean>(), curtain)
    }

    @Test
    fun aFilmThatGoesStraightToTheChipGetsThePathAtItsLayer() {
        early.watching = true
        looks(400)
        assertTrue(opens())
        val layer = now
        layerReady = now
        closeLooks(EarlyPath.LATE_MS)
        early.coverWhenLate()
        early.note(StreamNote.FAST)
        early.note(StreamNote.PICTURE)
        // Netflix: the film's kind is known seconds later.
        closeLooks(5_000)
        stream = 4
        closeLooks(10_000)
        assertEquals(emptyList<Boolean>(), curtain)
        assertEquals("the hair right after, and nothing twice", listOf("caught", "hair"), done.distinct())
        assertEquals("once", 1, caughtAt.size)
        assertTrue("not in the first moments, when the order would go to the film before", caughtAt[0] - layer >= EarlyPath.HOLD_OFF_MS)
        stream = null
        closeLooks(3_000)
        assertEquals("given back", done.last())
    }

    @Test
    fun anOrdinaryLayerIsLeftAloneAndNeverCovered() {
        early.watching = true
        looks(400)
        assertTrue(opens(ordinary = true))
        closeLooks(EarlyPath.LATE_MS)
        early.coverWhenLate()
        early.note(StreamNote.USUAL)
        early.note(StreamNote.PICTURE)
        closeLooks(3_000)
        // Disney+: the film is coarse for its first quarter of a minute, and the fast path would make it flicker.
        stream = 9_600_540
        looks(20_000)
        stream = 38_402_160
        looks(20_000)
        assertEquals("no path, no hair", emptyList<String>(), done)
        assertEquals(emptyList<Boolean>(), curtain)
        assertEquals("only the choice of the path was taken, before the film", 1, prepared)
    }

    @Test
    fun anOrdinaryLayerIsNotCoveredAlsoWhileTheServiceKeepsTheLookWaiting() {
        early.watching = true
        looks(400)
        opens(ordinary = true)
        // No look in between: the helper's thread waits for an answer.
        now += EarlyPath.LATE_MS
        early.coverWhenLate()
        assertEquals(emptyList<Boolean>(), curtain)
    }

    @Test
    fun aFilmAnnouncedCoarseIsLeftAloneWhateverItsLayerSays() {
        early.watching = true
        looks(400)
        // Disney+: the size is told before the layer. The word that the layer is an ordinary one was lost.
        early.note(StreamNote.DOLBY_DECODER)
        now += 100
        early.note(StreamNote.COARSE)
        now += 300
        assertTrue(early.note(StreamNote.LAYER))
        closeLooks(EarlyPath.LATE_MS)
        early.coverWhenLate()
        closeLooks(3_000)
        assertEquals("on the fast path it would flicker", emptyList<String>(), done)
        assertEquals(emptyList<Boolean>(), curtain)
    }

    @Test
    fun whatWasSaidOfAStreamBeforeIsNotAboutThisFilm() {
        early.watching = true
        looks(400)
        // A preview in the menu, coarse, and over. Then the film.
        early.note(StreamNote.COARSE)
        early.note(StreamNote.GONE)
        opens()
        layerReady = now
        closeLooks(200)
        assertEquals(listOf("caught", "hair"), done)
        done.clear()
        // And a preview that was never said to be over.
        early.note(StreamNote.COARSE)
        opens()
        closeLooks(200)
        assertEquals(listOf("caught", "hair"), done)
    }

    @Test
    fun aFilmThatTurnsOutCoarseBeforeItsFirstPictureGetsTheUsualPathBackInTheDark() {
        early.watching = true
        looks(400)
        opens()
        layerReady = now
        closeLooks(200)
        assertEquals(listOf("caught", "hair"), done)
        assertTrue("at once", early.note(StreamNote.COARSE))
        closeLooks(50)
        assertEquals(listOf("caught", "hair", "dropped"), done)
        early.note(StreamNote.USUAL)
        early.note(StreamNote.PICTURE)
        stream = 9_600_540
        looks(20_000)
        assertEquals("and nothing more from here", listOf("caught", "hair", "dropped"), done)
        assertEquals(emptyList<Boolean>(), curtain)
    }

    @Test
    fun aFilmThatTurnsCoarseWhileItIsShownIsLeftToTheApp() {
        early.watching = true
        looks(400)
        opens()
        layerReady = now
        closeLooks(200)
        early.note(StreamNote.FAST)
        early.note(StreamNote.PICTURE)
        stream = 38_402_160
        looks(5_000)
        // A change of the path would now be a dark moment in the film: the app covers it.
        assertEquals(false, early.note(StreamNote.COARSE))
        looks(5_000)
        assertEquals(listOf("caught", "hair"), done)
    }

    @Test
    fun aFilmThatRunsIsNeverSwitchedFromHere() {
        early.watching = true
        stream = 38_402_160
        looks(30_000)
        stream = 9_600_540
        looks(10_000)
        stream = 38_402_160
        looks(30_000)
        assertEquals("the app does that, when it enlarges the film", emptyList<String>(), done)
        assertEquals(emptyList<Boolean>(), curtain)
    }

    @Test
    fun anOrderThatTheFilmDidNotGetIsNotBelieved() {
        early.watching = true
        looks(400)
        opens()
        layerReady = now
        closeLooks(200)
        assertEquals(listOf("caught", "hair"), done)
        // The projector's log: set up on the usual path all the same.
        early.note(StreamNote.USUAL)
        early.note(StreamNote.PICTURE)
        closeLooks(1_000)
        stream = 38_402_160
        looks(20_000)
        assertEquals("nothing more is tried in a film that runs", listOf("caught", "hair"), done)
        assertEquals(emptyList<Boolean>(), curtain)
    }

    @Test
    fun aStartThatIsCaughtLateIsCoveredUntilThePictureStays() {
        early.watching = true
        looks(400)
        opens()
        closeLooks(EarlyPath.HOLD_OFF_MS)
        // The service is busy: the call waits, and the timer closes the curtain meanwhile.
        early.coverWhenLate()
        assertEquals(listOf(true), curtain)
        early.note(StreamNote.PICTURE)
        slowness = 700
        early.look()
        slowness = 0
        early.look()
        assertEquals("the picture will go dark once more", listOf(true), curtain)
        early.note(StreamNote.DARK)
        closeLooks(400)
        assertEquals(listOf(true), curtain)
        early.note(StreamNote.FAST)
        early.note(StreamNote.PICTURE)
        closeLooks(EarlyPath.STEADY_MS + 50)
        assertEquals(listOf(true, false), curtain)
    }

    @Test
    fun theCurtainNeverStaysClosed() {
        early.watching = true
        looks(400)
        opens()
        layerReady = Long.MAX_VALUE
        closeLooks(EarlyPath.HOLD_OFF_MS)
        early.coverWhenLate()
        closeLooks(EarlyPath.CATCH_MS + 200)
        assertEquals(listOf(true, false), curtain)
    }

    @Test
    fun theCurtainOpensWhenTheFilmWasSetUpOnTheUsualPathAllTheSame() {
        early.watching = true
        looks(400)
        opens()
        layerReady = Long.MAX_VALUE
        closeLooks(EarlyPath.HOLD_OFF_MS)
        early.coverWhenLate()
        assertEquals(listOf(true), curtain)
        layerReady = now
        closeLooks(100)
        early.note(StreamNote.USUAL)
        closeLooks(50)
        assertEquals(listOf(true, false), curtain)
    }

    @Test
    fun otherLayersAreLeftAlone() {
        early.watching = true
        looks(400)
        assertEquals("a trailer", false, early.note(StreamNote.LAYER))
        early.watching = false
        assertEquals("not a video app", false, opens())
        early.coverWhenLate()
        assertEquals(emptyList<String>(), done)
        assertEquals(emptyList<Boolean>(), curtain)
    }

    @Test
    fun aPathThatWasCaughtForNothingIsGivenBack() {
        early.watching = true
        looks(400)
        opens()
        closeLooks(EarlyPath.FILM_WITHIN_MS + EarlyPath.END_MS + 1_000)
        assertEquals("given back", done.last())
    }

    @Test
    fun theProjectorsLogIsRead() {
        assertEquals(StreamNote.DOLBY_DECODER, StreamNote.read("find: name=c2.mtk.dvhe.stn.decoder.secure, key=c2"))
        assertEquals(StreamNote.DIRECT, StreamNote.read("Configuring TUNNELED video playback."))
        assertEquals(null, StreamNote.read("find: name=c2.mtk.hevc.decoder.secure, key=c2"))
        assertEquals("too soon: the service still holds the film before", null, StreamNote.read("[createDispLink] str 96, layerId 597 in"))
        assertEquals(StreamNote.LAYER, StreamNote.read("[createDispLink] out"))
        assertEquals(
            StreamNote.ORDINARY,
            StreamNote.read("HWComposerMMVideo::deferConfigDispLink: layer(901) hnd[960 540], FB[960 540] Src[960 540]"),
        )
        assertEquals(StreamNote.DARK, StreamNote.read("[96] [setMute] 0 -> 1"))
        assertEquals(StreamNote.PICTURE, StreamNote.read("[96] [setMute] 1 -> 0"))
        assertEquals(null, StreamNote.read("[96] [setMute] 1 -> 1"))
        assertEquals(StreamNote.USUAL, StreamNote.read("[96] [setType] doConfig - MODE_MEMC"))
        assertEquals(StreamNote.FAST, StreamNote.read("[96] [setType] doConfig - MODE_NONMEMC"))
        assertEquals(null, StreamNote.read("[96] [setType] doConfig - MODE_LEGACY"))
        assertEquals(StreamNote.COARSE, StreamNote.read("[EventCallback:208] received event of timing change: 960*540 @24Hz, interlace: 0."))
        assertEquals(StreamNote.FINE, StreamNote.read("[EventCallback:208] received event of timing change: 1280*720 @24Hz, interlace: 0."))
        assertEquals(StreamNote.FINE, StreamNote.read("[EventCallback:208] received event of timing change: 3840*2160 @24Hz, interlace: 0."))
        assertEquals(StreamNote.GONE, StreamNote.read("[EventCallback:208] received event of timing change: 0*0 @0Hz, interlace: 0."))
        assertEquals(null, StreamNote.read("[EventCallback:208] received event of something else: 960*540"))
    }

    @Test
    fun theLogTellsWhichPathAFilmIsReallyOn() {
        val truth = PathTruth()
        assertEquals(null, truth.fast)
        truth.note(StreamNote.USUAL)
        assertEquals(false, truth.fast)
        truth.note(StreamNote.DARK)
        truth.note(StreamNote.FAST)
        truth.note(StreamNote.PICTURE)
        assertEquals(true, truth.fast)
        truth.note(StreamNote.LAYER)
        assertEquals("a new film: not known yet", null, truth.fast)
        truth.note(StreamNote.FAST)
        truth.forget()
        assertEquals("nobody reads the log any more", null, truth.fast)
    }

    @Test
    fun theEndOfTheFilmGivesEverythingBackOnce() {
        early.watching = true
        looks(400)
        stream = 4
        looks(400)
        stream = null
        stuck = true
        looks(4_000)
        assertEquals("tried until it works", 0, done.count { it == "given back" })
        stuck = false
        looks(1_000)
        assertEquals(listOf("whole", "given back"), done.takeLast(2))
        assertEquals(1, done.count { it == "given back" })
    }

    @Test
    fun aMenuOnTopOfTheFilmChangesNothing() {
        early.watching = true
        looks(400)
        stream = 4
        looks(400)
        val before = done.toList()
        early.watching = false
        looks(10_000)
        early.watching = true
        looks(10_000)
        assertEquals(before, done)
        early.watching = false
        stream = null
        looks(3_000)
        assertEquals("given back", done.last())
    }

    @Test
    fun theChoiceIsTakenWhileAVideoAppIsInFrontAndNoLonger() {
        looks(2_000)
        assertEquals(0, prepared)
        early.watching = true
        looks(5_000)
        assertEquals("once", 1, prepared)
        early.watching = false
        looks(3_000)
        assertEquals(listOf("whole", "given back"), done)
        looks(3_000)
        assertEquals(2, done.size)
    }

    @Test
    fun afterAFilmTheNextOneStartsFresh() {
        early.watching = true
        looks(400)
        stream = 4
        looks(5_000)
        stream = null
        looks(5_000)
        assertEquals("so that an ordinary film gets the usual path", 1, done.count { it == "given back" })
        assertEquals(2, prepared)
    }

    @Test
    fun whatTheAppTurnedOnInAFilmSeenHalfWayIsGivenBackToo() {
        stream = 4
        early.watching = true
        looks(2_000)
        // A new helper in the middle of the film: the app gives the order.
        held = true
        looks(2_000)
        early.watching = false
        stream = null
        looks(3_000)
        assertEquals(false, held)
    }

    @Test
    fun aGapBetweenTwoStreamsIsNotTheEnd() {
        early.watching = true
        looks(400)
        stream = 1
        looks(400)
        stream = null
        looks(1_000)
        stream = 4
        looks(5_000)
        assertEquals("nothing was given back in between", emptyList<String>(), done)
    }

    @Test
    fun aBusyServiceIsAskedAgain() {
        early.watching = true
        looks(400)
        stream = 4
        looks(400)
        stream = null
        broken = true
        looks(5_000)
        assertEquals(0, done.count { it == "given back" })
        broken = false
        looks(2_000)
        assertEquals(1, done.count { it == "given back" })
    }

    @Test
    fun theHelperLooksCloselyOnlyWhileAStartIsCaught() {
        early.watching = true
        assertEquals(EarlyPath.PACE_MS, early.paceMs())
        opens()
        assertEquals(EarlyPath.CATCH_PACE_MS, early.paceMs())
        layerReady = now
        closeLooks(200)
        assertEquals(EarlyPath.PACE_MS, early.paceMs())
    }

    @Test
    fun theWordsOfTheProtocol() {
        assertEquals(Command.PathWatch(true), Command.parse(HelperCommands.watchPath(true)))
        assertEquals(Command.PathWatch(false), Command.parse(HelperCommands.watchPath(false)))
        assertEquals(Command.PathNews(true), Command.parse(HelperCommands.openingNews(true)))
        assertEquals(Command.PathNews(false), Command.parse(HelperCommands.openingNews(false)))
        assertEquals(true, HelperCommands.isOpening("OK opening=1"))
        assertEquals(false, HelperCommands.isOpening("OK opening=0"))
        assertEquals(null, HelperCommands.isOpening("ERR unknown command"))
    }

    @Test
    fun newsIsToldAtOnceAndNotForNothing() {
        val news = Bulletin()
        assertEquals("nothing happens", false, news.await(known = false, limitMs = 30))
        kotlin.concurrent.thread { Thread.sleep(50); news.set(true) }
        assertEquals(true, news.await(known = false, limitMs = 5_000))
        assertEquals("already other than known", true, news.await(known = false, limitMs = 5_000))
    }
}
