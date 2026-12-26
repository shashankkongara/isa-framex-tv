package com.isa.framextv.helper

import com.isa.framextv.core.FilmPicture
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
 * The path is for fine pictures only. On it a Dolby Vision film of 960 by 540 points flickers: the
 * projector shows its pictures with two brightnesses in turn (measured, also in its own mode Game).
 * So [turn] refuses the path while the film is that coarse.
 *
 * [ask] makes the call with the given number and arguments and reads that many whole numbers.
 * [truth] is the path the film's layer was really set up on, when the projector's log has said so
 * ([PathTruth]): the service itself can tell of the last film, or of an order that went astray.
 */
internal class FastPath(
    private val limitMs: Long = LIMIT_MS,
    private val mark: ZoomMark = FileMark(Protocol.PATH_MARK_FILE),
    private val truth: () -> Boolean? = { null },
    /** Told when the service is believed about the path because the log's word did not come. */
    private val believe: (Boolean) -> Unit = {},
    private val nap: (Long) -> Unit = { Thread.sleep(it) },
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
     * Takes back what [catchStart] asked for, as blindly: for a film that turns out to be too coarse
     * for the path before it has shown a picture. Throws like [turn].
     */
    fun dropStart() = timed { ask(SET_ITEM, intArrayOf(ITEM_FAST_PATH, 0), 1) }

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
     * Whether the path is on: what the projector's log said of this film, and without that what its
     * service says. Asks at once, on the caller's thread; throws when it cannot.
     */
    fun isOn(): Boolean = truth() ?: says()

    /**
     * What the service says. After a new stream each of the two calls can for a while tell of the
     * last one (measured), so both must say yes.
     */
    private fun says(): Boolean = read(IS_FAST) == 1 && read(GET_ITEM, ITEM_FAST_PATH) == 1

    /** Whether the film's picture is too coarse for the path: below 1280 by 720 points. Throws when it cannot be asked. */
    fun isCoarse(): Boolean {
        val format = ask(SignalReader.VIDEO_FORMAT, intArrayOf(), 5)
        check(format[0] == 0 && format[1] > 0 && format[2] > 0) { "the film's size is not known" }
        return isCoarse(format[1], format[2])
    }

    private fun change(on: Boolean) {
        check(hasFilm()) { "no Dolby Vision film" }
        if (on) check(!isCoarse()) { COARSE }
        if (!on) {
            letGo()
            if (!isOn()) return
            // The mode Game needs the path. A viewer who picked it keeps it.
            if (read(READ_MODE) == GAME) return
            // Let go, the projector takes the film back to its usual path by itself (measured). Told only if it has not.
            if (says()) ask(SET_ITEM, intArrayOf(ITEM_FAST_PATH, 0), 1)
            check(becomes(false)) { "the picture path was not taken" }
            return
        }
        hold()
        if (isOn()) return
        // The service may believe that the path is on while this film is on the usual one. It takes no
        // order for what it believes to be so already: first off, which changes nothing in the film.
        if (says()) ask(SET_ITEM, intArrayOf(ITEM_FAST_PATH, 0), 1)
        ask(SET_ITEM, intArrayOf(ITEM_FAST_PATH, 1), 1)
        check(becomes(true)) { "the picture path was not taken" }
    }

    /**
     * Waits for the film to be set up anew, which the log tells a tenth of a second after the order
     * (measured). Should that word be lost, the service is believed after a while: in a film that
     * runs an order goes to that film.
     */
    private fun becomes(on: Boolean): Boolean {
        repeat(CONFIRM_TRIES) { tried ->
            if (isOn() == on) return true
            if (tried >= BELIEVE_AFTER && tried % BELIEVE_EVERY == 0 && says() == on) {
                believe(on)
                return true
            }
            nap(CONFIRM_PACE_MS)
        }
        return isOn() == on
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

        /** How often, and how far apart, the new path is looked for after an order. */
        const val CONFIRM_TRIES = 60
        const val CONFIRM_PACE_MS = 25L

        /** After so many looks without a word of the log the service is asked, every so many looks. */
        const val BELIEVE_AFTER = 20
        const val BELIEVE_EVERY = 4

        /** Said when the path is asked for a film whose picture is too coarse for it. */
        const val COARSE = "the film is too coarse for the fast picture path"
        private const val SILENT = "it does not answer"

        /**
         * On the fast path such a Dolby Vision film flickers: measured at 960 by 540, while 1280 by 720 was steady.
         * A film sent without its bars counts by its width: 1280 by 528 is a fine one.
         */
        fun isCoarse(width: Int, height: Int): Boolean = FilmPicture(width, height).size == FilmPicture.Size.SD
    }
}
