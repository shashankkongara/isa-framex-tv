package com.isa.framextv.helper

import com.isa.framextv.core.align.Corners
import com.isa.framextv.core.align.Pt
import com.isa.framextv.core.align.Reach
import kotlin.math.abs

/** What the maker's correction page writes to the log while it is used. */
internal sealed class CornerNote {
    /** The first page has opened. */
    data object Welcome : CornerNote()

    /** The page with the four points is there. */
    data object Ready : CornerNote()

    /** The page with the four points has gone. */
    data object Gone : CornerNote()

    /** The point that is being moved, in the maker's numbers. */
    data class Point(val number: Int) : CornerNote()

    data class X(val value: Int) : CornerNote()

    /** Comes right after [X] and completes the place. */
    data class Y(val value: Int) : CornerNote()

    /** The correction has been saved. */
    data object Stored : CornerNote()

    companion object {
        private val POINT = Regex("getData\\(\\) +mPoint:(\\d) .*")
        private val DATA = Regex("data ([01])= (-?\\d{1,4})")

        /** Reads one line of the log, written as "tag: text". */
        fun read(line: String): CornerNote? {
            val tag = line.substringBefore(": ").trim()
            val text = line.substringAfter(": ", "").trim()
            return when (tag) {
                "BeginFragment" -> if (text.startsWith("onResume()")) Welcome else null
                "ScreenFragment" -> when {
                    text.startsWith("onResume()") -> Ready
                    text.startsWith("onStop()") || text.startsWith("onDestroyView()") -> Gone
                    else -> null
                }
                "SeriesUtils" -> if (text.startsWith("storeCorrectionValue()  result:")) Stored else null
                "ScreenAdjustDialogUSB" -> {
                    DATA.matchEntire(text)?.let {
                        val value = it.groupValues[2].toInt()
                        return if (it.groupValues[1] == "0") X(value) else Y(value)
                    }
                    POINT.matchEntire(text)?.let { Point(it.groupValues[1].toInt()) }
                }
                else -> null
            }
        }
    }
}

/** The maker's correction page as [CornerDriver] sees it. */
internal interface CornerPage {
    /** Asks the system to open the page. */
    fun open(): Boolean

    /** The page has the remote's buttons now. */
    fun inFront(): Boolean

    /** After saving, the maker's settings menu may pop up. Takes it away if it is there. */
    fun clearMenu()

    /** One half of a press; [repeat] is above 0 while a button is held. */
    fun key(code: Int, down: Boolean, repeat: Int, downTime: Long): Boolean

    /** The next thing the page wrote to the log, or null when nothing came in time. */
    fun note(timeoutMs: Long): CornerNote?

    /** Forgets what was written so far. */
    fun forgetNotes()

    fun now(): Long
    fun sleep(ms: Long)
}

/**
 * Moves the corners of the picture by working the maker's own correction page with the remote's
 * buttons. Only the maker's apps may set the corners, so this is the way that is open to us.
 *
 * Every press is checked against what the page writes to the log. When an answer does not fit, the
 * driver stops instead of pressing on. The page itself keeps every corner within its range, so the
 * picture can never be moved off the wall.
 */
internal class CornerDriver(private val page: CornerPage) {

    enum class State { CLOSED, OPENING, READY, MOVING, CLOSING, FAILED }

    class Trouble(message: String) : Exception(message)

    @Volatile
    var state = State.CLOSED
        private set

    /** Where the corners are, as the page said. Null until it has been read. */
    @Volatile
    var at: Corners? = null
        private set

    @Volatile
    var problem: String? = null
        private set

    @Volatile
    private var target: Corners? = null

    @Volatile
    private var closing = false

    /** The corner whose button has the focus, in the order of [Corners.all]. */
    private var focus = 0

    /** The corner that is open for moving, or null. */
    private var held: Int? = null

    private var wanted: () -> Boolean = { true }

    val isBusy get() = state != State.CLOSED && state != State.FAILED

    /** Where the corners should go. Can be changed at any time, also while they move. */
    fun moveTo(corners: Corners) {
        target = Reach.HISENSE.within(corners).whole()
    }

    /** Ends the session: what is on the wall then is saved. */
    fun close() {
        closing = true
    }

    /** Runs the whole session. [wanted] is asked all the time; once it is false, nothing more is pressed. */
    fun run(wanted: () -> Boolean) {
        try {
            this.wanted = wanted
            state = State.OPENING
            enter()
            readAll()
            state = State.READY
            while (true) {
                if (!wanted()) throw Trouble("the app has gone")
                val next = target
                if (next != null && next != at) {
                    state = State.MOVING
                    step()
                } else {
                    letGo()
                    state = State.READY
                    if (closing) break
                    if (page.note(IDLE_MS) == CornerNote.Gone) throw Trouble("the correction page was closed")
                }
            }
            state = State.CLOSING
            leave()
            state = State.CLOSED
        } catch (t: Throwable) {
            problem = t.message ?: t.javaClass.simpleName
            state = State.FAILED
        }
    }

    private fun enter() {
        page.forgetNotes()
        if (!page.open()) throw Trouble("the correction page cannot be opened")
        // The page may open on its welcome text or, when it was left open, right on the points.
        val first = await(OPEN_MS) { it == CornerNote.Welcome || it == CornerNote.Ready } ?: throw Trouble("the correction page did not open")
        if (first == CornerNote.Welcome) {
            page.sleep(SETTLE_MS)
            tap(OK)
            await(OPEN_MS) { it == CornerNote.Ready } ?: throw Trouble("the correction points did not appear")
        }
        // The page gives the focus to the top left corner about half a second after it has opened.
        page.sleep(SETTLE_MS)
        focus = 0
    }

    private fun readAll() {
        val places = arrayOfNulls<Pt>(4)
        for (corner in listOf(0, 1, 3, 2)) places[corner] = grab(corner)
        letGo()
        at = Corners.of(places.map { it!! })
        if (target == null) target = at
    }

    /** One press towards the target: on the corner in hand if it still has a way to go, else on the next one. */
    private fun step() {
        val now = at!!.all
        fun open(i: Int) = target!!.all[i] != now[i]
        val corner = held?.takeIf { open(it) } ?: (0..3).filter { open(it) }.minByOrNull { distance(it) } ?: return
        if (held != corner) grab(corner)
        while (wanted()) {
            val here = at!!.all[corner]
            val there = target!!.all[corner]
            val dx = (there.x - here.x).toInt()
            val dy = (there.y - here.y).toInt()
            val (key, way) = when {
                dx != 0 -> (if (dx > 0) RIGHT else LEFT) to abs(dx)
                dy != 0 -> (if (dy > 0) DOWN else UP) to abs(dy)
                else -> return
            }
            if (way >= LONG_STEP) hold(corner, key, way / LONG_STEP) else single(corner, key)
        }
    }

    private fun distance(corner: Int) = abs(corner % 2 - focus % 2) + abs(corner / 2 - focus / 2)

    /** Opens [corner] for moving and returns where it is. */
    private fun grab(corner: Int): Pt {
        letGo()
        repeat(TRIES) {
            if (focus % 2 != corner % 2) tap(if (corner % 2 == 1) RIGHT else LEFT)
            // Below the lower corners is the Reset button, so "down" is only ever pressed from an upper one.
            if (focus / 2 != corner / 2) tap(if (corner / 2 == 1) DOWN else UP)
            focus = corner
            if (!page.inFront()) throw Trouble("another screen has come up")
            page.forgetNotes()
            tap(OK)
            val number = (await(ANSWER_MS) { it is CornerNote.Point } as? CornerNote.Point)?.number ?: throw Trouble("no corner answered")
            val place = place() ?: throw Trouble("the corner did not say where it is")
            val got = NUMBERS.indexOf(number)
            if (got < 0) throw Trouble("an unknown point answered")
            focus = got
            held = got
            if (got == corner) {
                page.sleep(PRESS_MS)
                return place
            }
            letGo()
        }
        throw Trouble("the corner could not be reached")
    }

    private fun letGo() {
        if (held == null) return
        page.sleep(PRESS_MS)
        tap(BACK)
        held = null
        page.sleep(PRESS_MS)
    }

    private fun single(corner: Int, key: Int) {
        page.forgetNotes()
        tap(key, 0)
        moved(corner, key, 1)
    }

    /** Holds [key] down for up to [count] long steps, for as long as that is still the way to go. */
    private fun hold(corner: Int, key: Int, count: Int) {
        val since = page.now()
        page.forgetNotes()
        press(key, true, 0, since)
        try {
            for (i in 1..count) {
                page.forgetNotes()
                // The page moves a corner by a long step at every fourth repeat of a held button.
                press(key, true, i * 4, since)
                moved(corner, key, LONG_STEP)
                val here = at!!.all[corner]
                val there = target!!.all[corner]
                val left = when (key) {
                    RIGHT -> there.x - here.x
                    LEFT -> here.x - there.x
                    DOWN -> there.y - here.y
                    else -> here.y - there.y
                }
                if (left < LONG_STEP || !wanted()) return
            }
        } finally {
            press(key, false, 0, since)
        }
    }

    /** Waits until the page says where [corner] is after a press on [key], and checks that it went that way. */
    private fun moved(corner: Int, key: Int, by: Int) {
        val old = at!!.all[corner]
        val want = when (key) {
            RIGHT -> Pt(old.x + by, old.y)
            LEFT -> Pt(old.x - by, old.y)
            DOWN -> Pt(old.x, old.y + by)
            else -> Pt(old.x, old.y - by)
        }
        // The page tells the place twice: before the move and after it.
        place() ?: throw Trouble("the corner did not answer")
        val new = place() ?: throw Trouble("the corner did not move")
        at = at!!.edit { i, p -> if (i == corner) new else p }
        if (new != want) throw Trouble("a corner went to ${new.x.toInt()},${new.y.toInt()} instead of ${want.x.toInt()},${want.y.toInt()}")
    }

    private fun place(): Pt? {
        val x = await(ANSWER_MS) { it is CornerNote.X } as? CornerNote.X ?: return null
        val y = await(ANSWER_MS) { it is CornerNote.Y } as? CornerNote.Y ?: return null
        return Pt(x.value.toDouble(), y.value.toDouble())
    }

    private fun leave() {
        if (!page.inFront()) throw Trouble("another screen has come up")
        page.forgetNotes()
        // Back on the page with the points saves them.
        tap(BACK)
        // The page is gone by then, so its going is no trouble here.
        val end = page.now() + OPEN_MS
        while (page.now() < end) if (page.note(end - page.now()) == CornerNote.Stored) {
            page.clearMenu()
            return
        }
        throw Trouble("the page did not say that it saved the corners")
    }

    private fun await(timeoutMs: Long, match: (CornerNote) -> Boolean): CornerNote? {
        val end = page.now() + timeoutMs
        while (true) {
            val left = end - page.now()
            if (left <= 0) return null
            val note = page.note(left) ?: return null
            if (match(note)) return note
            if (note == CornerNote.Gone) throw Trouble("the correction page was closed")
        }
    }

    private fun tap(key: Int, after: Long = PRESS_MS) {
        val since = page.now()
        press(key, true, 0, since)
        press(key, false, 0, since)
        if (after > 0) page.sleep(after)
    }

    private fun press(key: Int, down: Boolean, repeat: Int, since: Long) {
        if (!page.key(key, down, repeat, since)) throw Trouble("a button could not be pressed")
    }

    companion object {
        const val BACK = 4
        const val UP = 19
        const val DOWN = 20
        const val LEFT = 21
        const val RIGHT = 22
        const val OK = 23
        const val LONG_STEP = 5

        /** The maker's numbers for the corners, in the order of [Corners.all]. */
        val NUMBERS = listOf(0, 2, 6, 8)

        private const val TRIES = 3
        private const val OPEN_MS = 8_000L
        private const val ANSWER_MS = 2_500L
        private const val SETTLE_MS = 900L
        private const val PRESS_MS = 200L
        private const val IDLE_MS = 100L
    }
}
