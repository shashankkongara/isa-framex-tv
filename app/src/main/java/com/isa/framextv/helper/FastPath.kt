package com.isa.framextv.helper

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Switches the projector's fast picture path on and off, for Dolby Vision films.
 *
 * On its usual path the projector darkens the place where the black bars of a Dolby Vision film
 * were, also after the film has been enlarged. On the fast path it does not. The path normally comes
 * with the picture mode Game, but the maker's service can switch it alone: the viewer's mode, its
 * colours and its light stay. Motion smoothing and noise reduction rest meanwhile.
 *
 * By itself the projector leaves the path at every change of the picture mode and whenever a stream
 * begins anew, and each change of the path makes the screen dark for a third of a second. There is
 * one state in which it leaves the path alone: the one meant for AirPlay. So that state is [hold]
 * while a video app is in front, and given back at the end of each such film and when the app is
 * left. It must not outlast a film, or the next one would stay on the fast path too. Nothing of this is stored by the projector; [mark] remembers it
 * for the next helper, should this one be killed.
 *
 * [ask] makes the call with the given number and arguments and reads that many whole numbers.
 */
internal class FastPath(
    private val limitMs: Long = LIMIT_MS,
    private val mark: ZoomMark = FileMark(Protocol.PATH_MARK_FILE),
    private val ask: (call: Int, arguments: IntArray, results: Int) -> IntArray,
) {
    private val lane = Executors.newSingleThreadExecutor { Thread(it, "framex-path").apply { isDaemon = true } }
    private var last: Future<*>? = null

    /** Turns the path [on] or off. Throws when it cannot be done, or when the service does not answer in time. */
    fun turn(on: Boolean) = timed { change(on) }

    /** Whether the choice of the path was taken from the projector, by this helper or the one before it. */
    val isHeld: Boolean get() = mark.isSet

    /**
     * Takes the choice of the path from the projector before a film begins. It then does not set its
     * own first, and the film's own path can follow 0.4 s sooner (measured). Other films stay on the
     * usual path. Throws like [turn].
     */
    fun prepare() = timed(::hold)

    /**
     * Asks for the path without looking first, for the first moments of a film, when the service does not
     * know its kind yet. Returns whether the projector took it: it cannot before the film's layer is there,
     * and [isOn] then still tells of the last film. May take a second, while the service is busy with the
     * film's start. Throws like [turn].
     */
    fun catchStart(): Boolean {
        var taken = false
        timed {
            hold()
            taken = ask(SET_ITEM, intArrayOf(ITEM_FAST_PATH, 1), 1)[0] == 0
        }
        return taken
    }

    /**
     * Gives the projector its own way back, if it was taken from here: it then chooses the path by the
     * picture mode. For the end of a film. Throws like [turn].
     */
    fun release() {
        if (mark.isSet) timed(::letGo)
    }

    @Synchronized
    private fun timed(action: () -> Unit) {
        if (last?.isDone == false) throw TimeoutException(SILENT)
        val answer = lane.submit(Callable { action() })
        last = answer
        try {
            answer.get(limitMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            throw TimeoutException(SILENT)
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    /** Whether a Dolby Vision film runs now. Asks at once, on the caller's thread; throws when it cannot. */
    fun hasFilm(): Boolean = read(SignalReader.IS_DOLBY) == 1 && read(SignalReader.SIGNAL_IS_DOLBY) == 1

    /** The size of the Dolby Vision film that runs now, as one number, or null when none does. Asks at once; throws when it cannot. */
    fun stream(): Int? {
        if (!hasFilm()) return null
        val format = ask(SignalReader.VIDEO_FORMAT, intArrayOf(), 5)
        return if (format[0] == 0 && format[1] > 0) format[1] * 10_000 + format[2] else null
    }

    /**
     * Whether the path is on. Asks at once, on the caller's thread; throws when it cannot. After a new
     * stream each of the two calls can for a while tell of the last one (measured), so both must say yes.
     */
    fun isOn(): Boolean = read(IS_FAST) == 1 && read(GET_ITEM, ITEM_FAST_PATH) == 1

    private fun change(on: Boolean) {
        check(hasFilm()) { "no Dolby Vision film" }
        if (!on) letGo()
        if (on) hold()
        if (isOn() == on) return
        // The mode Game needs the path. A viewer who picked it keeps it.
        if (!on && read(READ_MODE) == GAME) return
        ask(SET_ITEM, intArrayOf(ITEM_FAST_PATH, if (on) 1 else 0), 1)
        check(isOn() == on) { "the picture path was not taken" }
    }

    private fun hold() {
        if (read(GET_ITEM, ITEM_HOLD) == 1) return
        mark.set()
        ask(SET_ITEM, intArrayOf(ITEM_HOLD, 1), 1)
    }

    /** AirPlay's own use of the state is left alone: only what was marked from here is taken back. */
    private fun letGo() {
        if (!mark.isSet) return
        ask(SET_ITEM, intArrayOf(ITEM_HOLD, 0), 1)
        check(read(GET_ITEM, ITEM_HOLD) == 0) { "the projector keeps holding the picture path" }
        mark.clear()
    }

    private fun read(call: Int, vararg arguments: Int): Int {
        val answer = ask(call, arguments, 2)
        check(answer[0] == 0) { "call $call failed" }
        return answer[1]
    }

    companion object {
        /** setItemValue, and its items: the path that the mode Game switches too, and AirPlay. No other item may be written. */
        const val SET_ITEM = 415
        const val ITEM_FAST_PATH = 2
        const val ITEM_HOLD = 72

        /** getItemValue. */
        const val GET_ITEM = 416

        /** isGame: 1 while the fast path is on, whatever the picture mode. */
        const val IS_FAST = 465

        /** getPictureMode, and its number for Game in Dolby Vision. */
        const val READ_MODE = 37
        const val GAME = 4

        const val LIMIT_MS = 6_000L
        private const val SILENT = "it does not answer"
    }
}
