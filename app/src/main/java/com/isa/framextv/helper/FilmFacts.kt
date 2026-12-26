package com.isa.framextv.helper

import com.isa.framextv.core.FilmPicture
import com.isa.framextv.core.Hdr
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/*
 * What kind of picture the film has. Only nice to know, so nothing here may hold up the zoom or
 * make it fail: these questions go their own way, wait only a moment, and end in "not known".
 */

/** Can say what kind of picture the film has. */
internal fun interface FilmSignal {
    /** The film's picture, or null when there is none to speak of. May throw. */
    fun picture(): FilmPicture?
}

/**
 * Asks the maker's service. [ask] makes the call with the given number and reads that many whole
 * numbers from the answer. All of these calls take nothing and change nothing. Their numbers were
 * read from the maker's own library, version 1.0 of the interface.
 */
internal class SignalReader(
    private val isFast: () -> Boolean? = { null },
    private val ask: (call: Int, results: Int) -> IntArray?,
) : FilmSignal {

    override fun picture(): FilmPicture? {
        val format = ask(VIDEO_FORMAT, 5) ?: return null
        // How it went, width, height, frames per second, and a number of unknown meaning.
        if (format[0] != 0 || format[1] !in SIZES || format[2] !in SIZES) return null
        val hdr = hdr()
        val fast = if (hdr == Hdr.DOLBY_VISION) runCatching { isFast() }.getOrNull() else null
        return FilmPicture(
            format[1], format[2], format[3].takeIf { it in FRAME_RATES } ?: 0, hdr, fast,
        )
    }

    private fun hdr(): Hdr {
        val dolby = listOf(isTrue(IS_DOLBY), isTrue(SIGNAL_IS_DOLBY))
        // Named only when both calls agree. If just one says so, it is some kind of HDR.
        if (dolby.all { it == true }) return Hdr.DOLBY_VISION
        val plus = isTrue(IS_HDR10_PLUS)
        if (plus == true && true !in dolby) return Hdr.HDR10_PLUS
        val answers = dolby + plus + isTrue(IS_HDR)
        return when {
            true in answers -> Hdr.HDR
            null in answers -> Hdr.UNKNOWN
            else -> Hdr.SDR
        }
    }

    /** The answer to a yes-or-no question, or null when it was not answered as one. */
    private fun isTrue(call: Int): Boolean? {
        val answer = runCatching { ask(call, 2) }.getOrNull() ?: return null
        if (answer[0] != 0) return null
        return when (answer[1]) {
            0 -> false
            1 -> true
            else -> null
        }
    }

    companion object {
        /** getSignalVideoFormat */
        const val VIDEO_FORMAT = 259

        /** getSignalIsDolby */
        const val SIGNAL_IS_DOLBY = 266
        const val IS_DOLBY = 285
        const val IS_HDR = 289
        const val IS_HDR10_PLUS = 290

        private val SIZES = 16..16_384
        private val FRAME_RATES = 1..240
    }
}

/**
 * Asks [signal] on a thread of its own, apart from the one that zooms, and waits at most
 * [limitMs]. After a question that failed or took longer, none is asked for a while.
 */
internal class PatientSignal(
    private val signal: FilmSignal = SignalReader(ask = HisenseChip::read),
    private val limitMs: Long = LIMIT_MS,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
) : FilmSignal {
    private val lane = Executors.newSingleThreadExecutor { Thread(it, "framex-signal").apply { isDaemon = true } }
    private var last: Future<*>? = null
    private var restUntil: Long? = null

    /** Never throws. */
    @Synchronized
    override fun picture(): FilmPicture? {
        if (last?.isDone == false || restUntil?.let { nowMs() < it } == true) return null
        restUntil = null
        return try {
            val answer = lane.submit(Callable { signal.picture() })
            last = answer
            answer.get(limitMs, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (t: Throwable) {
            restUntil = nowMs() + REST_MS
            null
        }
    }

    companion object {
        /** The answers come in a few milliseconds. The next order to zoom may be waiting behind this one. */
        const val LIMIT_MS = 100L
        /**
         * While a film starts, and whenever its stream gets finer, the service is busy for up to a second, and the app
         * waits for what the film is like now. No question is asked while the one before it is still open.
         */
        const val REST_MS = 1_000L
    }
}

/** The film's picture in the words of the protocol's FILM reply. */
internal object FilmFacts {
    /** " size=3840x2160 fps=24 hdr=dolby", with a space in front, or nothing. What is not known is left out. */
    fun write(picture: FilmPicture?): String {
        if (picture == null) return ""
        val fps = if (picture.fps > 0) " fps=${picture.fps}" else ""
        val hdr = if (picture.hdr != Hdr.UNKNOWN) " hdr=${picture.hdr.key}" else ""
        val fast = picture.fastPath?.let { if (it) " fast=1" else " fast=0" } ?: ""
        return " size=${picture.width}x${picture.height}$fps$hdr$fast"
    }
}
