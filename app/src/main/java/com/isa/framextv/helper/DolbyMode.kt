package com.isa.framextv.helper

import com.isa.framextv.core.EvenDolby
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Changes the projector's picture mode for Dolby Vision through the maker's service, with the same
 * calls as the maker's own settings page. Why, and when: see [EvenDolby].
 *
 * The projector keeps a mode for each kind of film, and these calls mean the kind that runs now. So
 * nothing is changed unless both of the maker's calls say that it is Dolby Vision.
 *
 * [ask] makes the call with the given number and arguments and reads that many whole numbers.
 */
internal class DolbyMode(
    private val limitMs: Long = LIMIT_MS,
    private val ask: (call: Int, arguments: IntArray, results: Int) -> IntArray,
) {
    private val lane = Executors.newSingleThreadExecutor { Thread(it, "framex-dolby").apply { isDaemon = true } }
    private var last: Future<*>? = null

    /**
     * Turns to [mode]: Game, or back from Game to another one. A viewer's own choice is not
     * undone: going back does nothing unless Game is on. Returns the mode that was on before.
     * Throws when it cannot be done, or when the service does not answer in time.
     */
    @Synchronized
    fun turnTo(mode: Int): Int {
        if (last?.isDone == false) throw TimeoutException(SILENT)
        val answer = lane.submit(Callable { change(mode) })
        last = answer
        return try {
            answer.get(limitMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            throw TimeoutException(SILENT)
        } catch (e: java.util.concurrent.ExecutionException) {
            throw e.cause ?: e
        }
    }

    private fun change(mode: Int): Int {
        check(isDolby()) { "no Dolby Vision film" }
        val before = read(READ_MODE)
        // Game that is on already is the viewer's own, or set before: its light is left as it is.
        if (before == mode || (mode != EvenDolby.GAME && before != EvenDolby.GAME)) return before
        // Each mode has its own light, and the maker lets Game run with less than the others.
        val light = read(READ_LIGHT)
        ask(SET_MODE, intArrayOf(mode), 1)
        check(read(READ_MODE) == mode) { "the picture mode was not taken" }
        if (mode == EvenDolby.GAME && light in LIGHTS && read(READ_LIGHT) != light) {
            check(isDolby()) { "the film has changed" }
            ask(SET_LIGHT, intArrayOf(light), 1)
            check(read(READ_LIGHT) == light) { "the light was not taken" }
        }
        return before
    }

    private fun isDolby(): Boolean = read(SignalReader.IS_DOLBY) == 1 && read(SignalReader.SIGNAL_IS_DOLBY) == 1

    private fun read(call: Int): Int {
        val answer = ask(call, intArrayOf(), 2)
        check(answer[0] == 0) { "call $call failed" }
        return answer[1]
    }

    companion object {
        /** setPictureMode, getPictureMode. */
        const val SET_MODE = 36
        const val READ_MODE = 37

        /** setBacklightPercent, getBacklightPercent: the light of the laser, 0 to 10 here. */
        const val SET_LIGHT = 10
        const val READ_LIGHT = 11
        private val LIGHTS = 1..10

        /** A change of the mode took 0.7 s on the projector. */
        const val LIMIT_MS = 6_000L
        private const val SILENT = "it does not answer"
    }
}
