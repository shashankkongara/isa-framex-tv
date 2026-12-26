package com.isa.framextv.helper

import com.isa.framextv.engine.HelperCommands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EarlyPathTest {
    private var now = 0L
    private var stream: Int? = null
    private var fast = false

    /** What was asked for, in order: "hair", "path", "whole". Repeated hairs count once. */
    private val done = ArrayList<String>()

    /** How often the projector takes the path away again at the start. */
    private var takesBack = 0
    private var broken = false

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
        isFast = { fast },
        turnOn = {
            done += "path"
            held = true
            if (takesBack > 0) takesBack-- else fast = true
        },
        catchStart = {
            done += "caught"
            held = true
            now += slowness
            (now >= layerReady).also { if (it) fast = true }
        },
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
    private val asked get() = done.count { it == "path" }

    private fun looks(ms: Long) {
        val end = now + ms
        while (now < end) {
            early.look()
            now += EarlyPath.PACE_MS
        }
    }

    private fun begin(size: Int) {
        stream = size
        fast = false
    }

    @Test
    fun aFilmGetsTheHairAndThenThePathAtOnce() {
        early.watching = true
        looks(5_000)
        assertEquals(emptyList<String>(), done)
        begin(4)
        looks(200)
        assertEquals(listOf("hair", "path"), done)
        assertEquals(true, fast)
    }

    private fun closeLooks(ms: Long) {
        val end = now + ms
        while (now < end) {
            early.look()
            now += early.paceMs()
        }
    }

    /** The log speaks of a Dolby Vision film: its decoder, and its layer [later]. */
    private fun opens(later: Long = 100): Boolean {
        early.note(StreamNote.DOLBY_DECODER)
        closeLooks(later)
        early.note(StreamNote.DARK)
        return early.note(StreamNote.LAYER)
    }

    @Test
    fun aStartThatIsCaughtInTimeNeedsNoCurtain() {
        early.watching = true
        looks(400)
        assertTrue(opens())
        layerReady = now + 20
        closeLooks(EarlyPath.LATE_MS)
        early.coverWhenLate()
        early.note(StreamNote.PICTURE)
        // Netflix: the film's kind is known seconds later.
        closeLooks(5_000)
        stream = 4
        fast = false
        closeLooks(10_000)
        assertEquals(emptyList<Boolean>(), curtain)
        assertEquals("the hair right after, and nothing twice", listOf("caught", "hair"), done.distinct())
        stream = null
        closeLooks(3_000)
        assertEquals("given back", done.last())
    }

    @Test
    fun aStartThatIsCaughtLateIsCoveredUntilThePictureStays() {
        early.watching = true
        looks(400)
        opens()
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
        early.coverWhenLate()
        closeLooks(EarlyPath.CATCH_MS + 200)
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
        assertEquals(null, StreamNote.read("find: name=c2.mtk.hevc.decoder.secure, key=c2"))
        assertEquals(StreamNote.LAYER, StreamNote.read("[createDispLink] str 96, layerId 597 in"))
        assertEquals(null, StreamNote.read("[createDispLink] out"))
        assertEquals(StreamNote.DARK, StreamNote.read("[96] [setMute] 0 -> 1"))
        assertEquals(StreamNote.PICTURE, StreamNote.read("[96] [setMute] 1 -> 0"))
        assertEquals(null, StreamNote.read("[96] [setMute] 1 -> 1"))
    }

    @Test
    fun aProjectorThatTakesItBackIsAskedAgain() {
        early.watching = true
        looks(400)
        begin(4)
        takesBack = 2
        looks(1_000)
        assertEquals(true, fast)
        assertEquals(3, asked)
    }

    @Test
    fun everySharperStreamIsANewStart() {
        early.watching = true
        looks(400)
        for (size in listOf(1, 2, 4)) {
            begin(size)
            looks(9_000)
            assertEquals(true, fast)
        }
        assertEquals(3, asked)
    }

    @Test
    fun aFilmIsLookedOutForCloselyOnlyInVideoApps() {
        assertEquals(EarlyPath.PACE_MS, early.paceMs())
        early.watching = true
        assertEquals(EarlyPath.OPENING_PACE_MS, early.paceMs())
        looks(400)
        begin(1)
        looks(EarlyPath.OPENING_MS + 1_000)
        assertEquals("it runs", EarlyPath.PACE_MS, early.paceMs())
    }

    @Test
    fun theCurtainCoversTheSwitchAndNoMore() {
        early.watching = true
        looks(400)
        begin(1)
        looks(200)
        assertEquals("from the first look", listOf(true), curtain)
        looks(EarlyPath.DARK_MS + 400)
        assertEquals(listOf(true, false), curtain)
        // A sharper picture of a film that keeps the path needs none.
        stream = 4
        looks(5_000)
        assertEquals(2, curtain.size)
    }

    @Test
    fun theCurtainOpensAlsoWhenThePathIsNotToBeHadOrTheFilmEnds() {
        early.watching = true
        looks(400)
        begin(4)
        takesBack = 1_000
        looks(EarlyPath.VEIL_MS + 400)
        assertEquals(listOf(true, false), curtain)
        stream = null
        looks(3_000)
        takesBack = 1_000
        begin(4)
        looks(200)
        stream = null
        looks(400)
        assertEquals(listOf(true, false, true, false), curtain)
    }

    @Test
    fun laterLossesAreLeftToTheApp() {
        early.watching = true
        looks(400)
        begin(4)
        looks(EarlyPath.OPENING_MS + 1_000)
        fast = false
        looks(20_000)
        assertEquals("the film may be paused now", 1, asked)
    }

    @Test
    fun aFilmThatRunsAlreadyIsLeftAlone() {
        begin(4)
        early.watching = true
        looks(10_000)
        assertEquals("it may be paused", emptyList<String>(), done)
    }

    @Test
    fun aProjectorThatDoesNotTakeItIsNotAskedForEver() {
        early.watching = true
        looks(400)
        begin(4)
        takesBack = 1_000
        looks(60_000)
        assertTrue(asked <= EarlyPath.MAX_TRIES)
    }

    @Test
    fun theEndOfTheFilmGivesEverythingBackOnce() {
        early.watching = true
        looks(400)
        begin(4)
        looks(400)
        stuck = true
        stream = null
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
        begin(4)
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
        begin(4)
        looks(5_000)
        stream = null
        looks(5_000)
        assertEquals("so that an ordinary film gets the usual path", 1, done.count { it == "given back" })
        assertEquals(2, prepared)
    }

    @Test
    fun whatTheAppTurnedOnInAFilmSeenHalfWayIsGivenBackToo() {
        begin(4)
        early.watching = true
        looks(2_000)
        // A new helper in the middle of the film: the app gives the order.
        held = true
        fast = true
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
        begin(1)
        looks(400)
        stream = null
        looks(1_000)
        stream = 4
        looks(5_000)
        assertEquals(listOf("hair", "path"), done)
    }

    @Test
    fun aBusyServiceIsAskedAgain() {
        early.watching = true
        looks(400)
        begin(4)
        broken = true
        looks(5_000)
        assertEquals(0, asked)
        broken = false
        looks(400)
        assertEquals(1, asked)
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
