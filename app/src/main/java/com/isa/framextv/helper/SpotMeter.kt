package com.isa.framextv.helper

import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import com.isa.framextv.core.Spot
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Something that can tell how bright a point of the projected picture is. */
internal interface SpotSource {
    /**
     * Names the point to measure from now on, and returns the brightness (0 to 255) of the point
     * named before, as it was in the last frame. Throws when the device cannot do it.
     */
    fun swap(next: Spot): Int
}

/**
 * Measures how bright single points of the projected picture are. This is a light meter, not a
 * camera: a point takes a whole frame, so a picture could never be read out this way. It is enough
 * to find black bars, also in films that show up black in every screenshot.
 */
internal class SpotMeter(
    private val source: SpotSource = HisenseSpots,
    private val probeMs: Long = 1_500L,
    private val limitMs: Long = LIMIT_MS,
    private val nap: (Long) -> Unit = { SystemClock.sleep(it) },
) {
    /**
     * The maker's service can hang while it lives. Whoever asks it waits on this thread alone, so
     * that no connection to the app is ever held up for good.
     */
    private val lane = Executors.newSingleThreadExecutor { Thread(it, "framex-spots").apply { isDaemon = true } }
    private var last: Future<*>? = null

    @Volatile
    private var works = false

    /** True when this device can measure points. A "no" is not kept: the service may still be starting. */
    val isAvailable: Boolean
        get() {
            if (!works) works = runCatching { ask(probeMs) { source.swap(MIDDLE) in 0..255 } }.getOrDefault(false)
            return works
        }

    /** The brightness of each of [spots], in the same order. Takes about a fortieth of a second for each. */
    fun measure(spots: List<Spot>): List<Int> {
        if (spots.isEmpty()) return emptyList()
        return ask(limitMs) { inTime ->
            source.swap(spots.first())
            spots.indices.map { i ->
                check(inTime()) { SILENT }
                // The next point is named in the same call that reads this one, so no time is lost.
                nap(FRAME_MS)
                source.swap(spots.getOrElse(i + 1) { spots[i] })
            }
        }
    }

    /** Asks one question at a time, each for at most [forMs]. While one is still unanswered no other is asked. */
    @Synchronized
    private fun <T> ask(forMs: Long, question: (inTime: () -> Boolean) -> T): T {
        if (last?.isDone == false) throw TimeoutException(SILENT)
        val begun = System.nanoTime()
        val answer = lane.submit(Callable { question { System.nanoTime() - begun < forMs * 1_000_000L } })
        last = answer
        return try {
            answer.get(forMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            throw TimeoutException(SILENT)
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    companion object {
        /** A little more than one frame at 60 pictures a second: the picture has to be drawn once with the point named. */
        const val FRAME_MS = 20L

        /** Far more than the 40 points of the longest line take, and less than the app waits before it asks anew. */
        const val LIMIT_MS = 3_000L
        private const val SILENT = "it does not answer"
        private val MIDDLE = Spot(5_000, 5_000)
    }
}

/**
 * The maker's own service on Hisense projectors and TVs. Among many other things it answers
 * "pixel_report" with the colour of one point of the panel. Reading is all that is done with it.
 */
internal object HisenseSpots : SpotSource {
    private const val INTERFACE = "vendor.vt.hs_av_service.IHisSystemApiAidl"

    /** The first call of the interface: getItem, which only reads. */
    private const val GET_ITEM = IBinder.FIRST_CALL_TRANSACTION

    private val COLOUR = Regex("\"([RGB])\"\\s*:\\s*([0-9]{1,4})")

    @Volatile
    private var service: IBinder? = null

    override fun swap(next: Spot): Int {
        val known = service ?: find().also { service = it }
        val request = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            request.writeInterfaceToken(INTERFACE)
            request.writeString("{\"get_value\":[\"pixel_report\"],\"x\":${next.x},\"y\":${next.y}}")
            check(known.transact(GET_ITEM, request, reply, 0)) { "the call is not known" }
            reply.readException()
            return brightness(reply.readString())
        } catch (t: Throwable) {
            // The maker's service may have been started anew; look it up again next time.
            service = null
            throw t
        } finally {
            request.recycle()
            reply.recycle()
        }
    }

    /** The strongest of the three colours in an answer such as {"B":45,"G":10,"R":205}. */
    fun brightness(answer: String?): Int {
        val colours = COLOUR.findAll(answer ?: "").associate { it.groupValues[1] to it.groupValues[2].toInt() }
        check(colours.size == 3) { "unexpected answer" }
        return colours.values.max().coerceAtMost(255)
    }

    /** Asks once and does not wait for a service that is not there. */
    private fun find(): IBinder =
        Class.forName("android.os.ServiceManager").getMethod("checkService", String::class.java)
            .invoke(null, "$INTERFACE/default") as? IBinder ?: throw NoSuchElementException(INTERFACE)
}
