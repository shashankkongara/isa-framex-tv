package com.isa.framextv.helper

import com.isa.framextv.engine.HelperCommands
import org.junit.Assert.assertEquals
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

    private val early = EarlyPath(
        stream = { if (broken) error("busy") else stream },
        isFast = { fast },
        turnOn = {
            done += "path"
            if (takesBack > 0) takesBack-- else fast = true
        },
        brim = { on -> (if (on) "hair" else "whole").let { if (done.lastOrNull() != it && !(on && "hair" in done)) done += it } },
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
        assertEquals(EarlyPath.MAX_TRIES, asked)
    }

    @Test
    fun theHairComesBackWithTheEndOfTheFilmOrTheWish() {
        early.watching = true
        looks(400)
        begin(4)
        looks(400)
        stream = null
        looks(400)
        assertEquals("whole", done.last())
        done.clear()
        begin(4)
        looks(400)
        early.watching = false
        looks(400)
        assertEquals("whole", done.last())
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
    }
}
