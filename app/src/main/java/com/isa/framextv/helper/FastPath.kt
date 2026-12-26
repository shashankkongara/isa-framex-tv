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
 * Nothing is stored: the next film, a restart or a change of the picture mode ends it.
 *
 * [ask] makes the call with the given number and arguments and reads that many whole numbers.
 */
internal class FastPath(
    private val limitMs: Long = LIMIT_MS,
    private val ask: (call: Int, arguments: IntArray, results: Int) -> IntArray,
) {
    private val lane = Executors.newSingleThreadExecutor { Thread(it, "framex-path").apply { isDaemon = true } }
    private var last: Future<*>? = null

    /** Turns the path [on] or off. Throws when it cannot be done, or when the service does not answer in time. */
    @Synchronized
    fun turn(on: Boolean) {
        if (last?.isDone == false) throw TimeoutException(SILENT)
        val answer = lane.submit(Callable { change(on) })
        last = answer
        try {
            answer.get(limitMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            throw TimeoutException(SILENT)
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    private fun change(on: Boolean) {
        check(read(SignalReader.IS_DOLBY) == 1 && read(SignalReader.SIGNAL_IS_DOLBY) == 1) { "no Dolby Vision film" }
        val wanted = if (on) 1 else 0
        if (read(IS_FAST) == wanted) return
        // The mode Game needs the path. A viewer who picked it keeps it.
        if (!on && read(READ_MODE) == GAME) return
        ask(SET_ITEM, intArrayOf(ITEM_FAST_PATH, wanted), 1)
        check(read(IS_FAST) == wanted) { "the picture path was not taken" }
    }

    private fun read(call: Int): Int {
        val answer = ask(call, intArrayOf(), 2)
        check(answer[0] == 0) { "call $call failed" }
        return answer[1]
    }

    companion object {
        /** setItemValue, and the item that the mode Game switches too. No other item may be written. */
        const val SET_ITEM = 415
        const val ITEM_FAST_PATH = 2

        /** isGame: 1 while the fast path is on, whatever the picture mode. */
        const val IS_FAST = 465

        /** getPictureMode, and its number for Game in Dolby Vision. */
        const val READ_MODE = 37
        const val GAME = 4

        const val LIMIT_MS = 6_000L
        private const val SILENT = "it does not answer"
    }
}
