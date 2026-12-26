package com.isa.framextv.helper

import android.os.SystemClock
import java.io.File
import java.lang.reflect.Method
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * The second way to zoom: through the projector's video chip.
 *
 * Some apps, Netflix among them, send a film straight from the decoder to the video chip, past
 * Android's compositor. Whatever is done to the display then enlarges the menus and leaves the
 * film as it is. The maker's own picture settings can tell the chip which part of a film to show,
 * and this asks for the same. Only the film grows: menus and subtitles keep their size.
 */

/** A part of the film, in ten-thousandths of its width and height: the chip's own measure. */
internal data class FilmRegion(val x: Int, val y: Int, val width: Int, val height: Int) {

    /** True when the two are the same but for the rounding to whole pixels that the chip does. */
    fun closeTo(other: FilmRegion): Boolean =
        abs(x - other.x) <= SLACK && abs(y - other.y) <= SLACK &&
            abs(width - other.width) <= SLACK && abs(height - other.height) <= SLACK

    /** The region [part] (0 to 1) of the way from this one to [other]. */
    fun towards(other: FilmRegion, part: Float): FilmRegion {
        fun between(a: Int, b: Int) = (a + (b - a) * part).roundToInt()
        return FilmRegion(between(x, other.x), between(y, other.y), between(width, other.width), between(height, other.height))
    }

    /** True when these can be the numbers of a region at all. */
    val makesSense: Boolean
        get() = x in 0..FULL && y in 0..FULL && width in 1..FULL && height in 1..FULL &&
            x + width <= FULL + SLACK && y + height <= FULL + SLACK

    companion object {
        /** The whole width or height. */
        const val FULL = 10_000

        /** The whole film. */
        val WHOLE = FilmRegion(0, 0, FULL, FULL)

        /**
         * The whole film but for a hair at the left and the right, two thousandths, that nobody sees. For
         * the projector it is a film that is enlarged already, see [VideoZoom.brim]. Nothing goes at the
         * top and the bottom: that moved the lower bar by half a percent (measured), and the search for
         * the bars found them uneven.
         */
        val BRIM = FilmRegion(10, 0, FULL - 20, FULL)

        /**
         * A little more than half a percent. The chip moves an edge by a pixel or two: 5 for a film of 1080
         * lines, 42 for one of 480. The smallest step of the size is one percent, and must be told from none.
         */
        private const val SLACK = 60

        /** The middle of the screen, [size] of its width and height. */
        fun middle(size: Float): FilmRegion {
            val side = (FULL * size).roundToInt().coerceIn(1, FULL)
            return FilmRegion((FULL - side) / 2, (FULL - side) / 2, side, side)
        }

        /** The part of the film that fills the screen under [zoom]. */
        fun of(zoom: Projector.Zoom): FilmRegion {
            if (zoom.isIdentity) return WHOLE
            val width = (FULL / zoom.sx).roundToInt().coerceIn(1, FULL)
            val height = (FULL / zoom.sy).roundToInt().coerceIn(1, FULL)
            return FilmRegion(
                x = (zoom.cx * FULL - width / 2f).roundToInt().coerceIn(0, FULL - width),
                y = (zoom.cy * FULL - height / 2f).roundToInt().coerceIn(0, FULL - height),
                width = width,
                height = height,
            )
        }
    }
}

/** What is seen of a film: the [part] of it that is shown, and the [place] on the screen it is shown at. */
internal data class FilmView(val part: FilmRegion, val place: FilmRegion = FilmRegion.WHOLE) {
    fun closeTo(other: FilmView): Boolean = part.closeTo(other.part) && place.closeTo(other.place)

    /** The view [share] (0 to 1) of the way from this one to [other]. */
    fun towards(other: FilmView, share: Float) =
        FilmView(part.towards(other.part, share), place.towards(other.place, share))

    companion object {
        /** The whole film on the whole screen. */
        val WHOLE = FilmView(FilmRegion.WHOLE)
    }
}

/** A video chip that can be told which part of a film to show. [HisenseChip] is the real one; tests use a stand-in. */
internal interface VideoChip {
    /** The part of the film shown now, or null when no film runs through the chip. Throws when the chip cannot be asked. */
    fun region(): FilmRegion?

    /** Shows [region] of the film. Throws when the chip cannot be asked. */
    fun show(region: FilmRegion)

    /** The place on the screen where the film is shown, or null when no film runs. Throws when the chip cannot say. */
    fun place(): FilmRegion? = throw UnsupportedOperationException("a film always fills the screen")

    /** Shows the film at [place] of the screen, with black around it. A new stream fills the screen again by itself. */
    fun putAt(place: FilmRegion): Unit = throw UnsupportedOperationException("a film always fills the screen")
}

/**
 * Asks [chip] on a thread of its own and waits at most [limitMs] for each answer. The maker's
 * service can hang while it lives, and whoever asked it would then wait for ever: the watchdog, the
 * app's commands and the helper's own end. While a question is still unanswered no other is asked.
 */
internal class TimedChip(private val chip: VideoChip, private val limitMs: Long = LIMIT_MS) : VideoChip {
    private val lane = Executors.newSingleThreadExecutor { Thread(it, "framex-chip-lane").apply { isDaemon = true } }

    /** The last question. An order that is carried out late is put right by [VideoZoom.keep] or [VideoZoom.settle]. */
    private var last: Future<*>? = null

    override fun region(): FilmRegion? = ask { chip.region() }

    override fun show(region: FilmRegion) = ask { chip.show(region) }

    override fun place(): FilmRegion? = ask { chip.place() }

    override fun putAt(place: FilmRegion) = ask { chip.putAt(place) }

    @Synchronized
    private fun <T> ask(question: () -> T): T {
        if (last?.isDone == false) throw TimeoutException(SILENT)
        val answer = lane.submit(Callable { question() })
        last = answer
        return try {
            answer.get(limitMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            throw TimeoutException(SILENT)
        }
    }

    private companion object {
        /** Well below the four seconds after which the app gives up on an answer. */
        const val LIMIT_MS = 1_500L
        const val SILENT = "it does not answer"
    }
}

/**
 * Remembers across processes that a film may still be enlarged. A helper that is killed cannot put
 * the film back; the next one sees the mark and does it.
 */
internal interface ZoomMark {
    val isSet: Boolean
    fun set()
    fun clear()
}

/** The mark as an empty file next to the helper's PID file. */
internal class FileMark(path: String) : ZoomMark {
    private val file = File(path)

    override val isSet: Boolean get() = file.exists()

    override fun set() {
        runCatching { file.createNewFile() }.onFailure { HelperLog.w("cannot write ${file.path}: $it") }
    }

    override fun clear() {
        runCatching { file.delete() }
    }
}

/** Zooms a film by having the video chip show only a part of it. One film, one chip, one of these per process. */
internal class VideoZoom(
    private val chip: VideoChip = TimedChip(HisenseChip),
    private val mark: ZoomMark = FileMark(Protocol.VIDEO_MARK_FILE),
    private val probeMs: Long = PROBE_MS,
    private val nowMs: () -> Long = SystemClock::uptimeMillis,
    private val nap: (Long) -> Unit = { Thread.sleep(it) },
    private val aside: (() -> Unit) -> Unit = { Thread(it, "framex-film-glide").apply { isDaemon = true }.start() },
) {
    private val lock = Any()

    /** The film is on its way to another size. */
    private var gliding = false

    /** The last step of a glide to [target] has not reached the film. [keep] shows it then, however little is missing. */
    private var unfinished = false

    /** Goes up with every request, so that a glide notices when it has been overtaken. */
    private var round = 0

    /** What the app wants to see, identity when nothing. */
    private var target = Projector.Zoom.IDENTITY

    /** What counts as the film at its normal size: all of it, or all but a hair. */
    private var normal = FilmRegion.WHOLE

    /** The film may be shown smaller than the screen. A helper that was killed may have left it so. Until then its place is never asked for. */
    private var moved = mark.isSet

    /** The film was to be put back and the chip has not confirmed it. */
    private var owed = false

    /** How often that was tried, and when to try again. */
    private var tries = 0
    private var nextTryAt = 0L

    /**
     * How often the zoom was found lost. The system shows the film whole whenever its stream begins
     * anew: with a sharper or coarser picture, or with the next film.
     */
    @Volatile
    var losses = 0
        private set

    /** Since when the film that is to be enlarged is gone, or null while it runs. */
    private var absentSince: Long? = null

    /** Until when an enlarged film is looked after closely. */
    private var closelyUntil = 0L

    @Volatile
    private var found = false

    @Volatile
    private var probing = false

    /** True when the chip can also show a film smaller than the screen. Known once [isAvailable] is true. */
    @Volatile
    var canShrink = false
        private set

    /** True while a zoom is on, meant to be, or still on its way off. */
    val isZoomed: Boolean get() = synchronized(lock) { !target.isIdentity || gliding }

    /**
     * True when this device has such a chip and it answers in the way expected. Asked anew as long
     * as it does not: its service may still be starting. Never waits for longer than a moment.
     */
    val isAvailable: Boolean
        get() {
            if (found) return true
            if (probing) return false
            probing = true
            // On a thread of its own: on a device without such a chip the system can take its time to say so.
            val look = Thread({
                try {
                    chip.region()
                    canShrink = runCatching { chip.place() }.isSuccess
                    found = true
                } catch (t: Throwable) {
                    // Most devices have none.
                } finally {
                    probing = false
                }
            }, "framex-chip").apply { isDaemon = true }
            return try {
                look.start()
                look.join(probeMs)
                found
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            } catch (t: Throwable) {
                probing = false
                false
            }
        }

    /** True when a film runs through the chip now. Throws when the chip cannot say: that does not mean there is none. */
    fun hasFilm(): Boolean = isAvailable && synchronized(lock) { chip.region() != null }

    /**
     * How long to wait before the next [keep]. Streams start small and get sharper over the first
     * minute or two, and with every change of size the system shows the film whole again. So a zoom
     * is watched closely at first, and again after every time it was lost. Most closely of all while
     * the film itself is gone, as under the settings page: when it comes back, its first picture is
     * to be enlarged already.
     */
    fun paceMs(): Long = synchronized(lock) {
        val missing = absentSince
        when {
            target.isIdentity -> PACE_MS
            missing != null && nowMs() - missing < ABSENT_MS -> ABSENT_PACE_MS
            nowMs() < closelyUntil -> CLOSE_PACE_MS
            else -> PACE_MS
        }
    }

    /**
     * Shows the film enlarged by [zoom], getting there over [durationMs]. Returns null on success or
     * a message saying why it cannot. A glide is only begun here; [keep] looks after its end.
     */
    fun set(zoom: Projector.Zoom, durationMs: Long = 0L): String? {
        if (zoom.isIdentity) return reset(durationMs = durationMs)
        synchronized(lock) {
            overtake()
            return try {
                // Asked before anything is written: a chip that does not even answer this in the
                // expected way is left alone.
                val now = look()
                if (now == null) {
                    if (!target.isIdentity || mark.isSet) {
                        // The chip may keep the old region for the next film, and the app may be gone
                        // by then. Not at once: an app that is still there asks again before that, and
                        // the film would jump to its full size and back.
                        owed = true
                        tries = 0
                        nextTryAt = nowMs() + SLOW_TRY_MS
                    }
                    target = Projector.Zoom.IDENTITY
                    return NO_FILM
                }
                val view = viewOf(zoom)
                if (view.place != FilmRegion.WHOLE && !canShrink) return "the video chip cannot show a film smaller"
                mark.set()
                target = zoom
                absentSince = null
                owed = false
                closelyUntil = nowMs() + CLOSELY_MS
                if (durationMs > 0 && !now.closeTo(view)) {
                    glide(now, view, durationMs) {}
                    return null
                }
                show(view)
                if (look()?.closeTo(view) == true) {
                    null
                } else {
                    target = Projector.Zoom.IDENTITY
                    putBack()
                    "the video chip did not take the zoom"
                }
            } catch (t: Throwable) {
                why(t)
            }
        }
    }

    /**
     * Puts the zoom back if the chip has dropped it, as it may when a film changes its resolution
     * or another one starts. Returns null when there was nothing to do or it worked.
     */
    fun keep(): String? = synchronized(lock) {
        if (target.isIdentity || gliding) return null
        try {
            val view = viewOf(target)
            val now = look()
            if (now == null) {
                if (absentSince == null) absentSince = nowMs()
                return null
            }
            absentSince = null
            val lost = !now.closeTo(view)
            if (lost || unfinished) {
                // Again, because a reset by hand from another process takes the mark away.
                mark.set()
                show(view)
                unfinished = false
                if (lost) losses++
                closelyUntil = nowMs() + CLOSELY_MS
            }
            null
        } catch (t: Throwable) {
            why(t)
        }
    }

    /**
     * Shows the whole film again. Does nothing when nobody has enlarged it, unless [force] is set:
     * for a viewer who asks for it by hand. A device without such a chip has nothing to put back.
     * It takes [durationMs] to get there. Returns null on success or a message.
     */
    fun reset(force: Boolean = false, durationMs: Long = 0L): String? = synchronized(lock) {
        val wasOn = isZoomed || owed || mark.isSet
        overtake()
        target = Projector.Zoom.IDENTITY
        tries = 0
        nextTryAt = 0L
        if (!wasOn && !(force && isAvailable)) return null
        if (durationMs > 0) {
            owed = true
            try {
                val now = look()
                if (now != null && !now.closeTo(FilmView.WHOLE)) {
                    glide(now, FilmView(normal), durationMs) { putBack() }
                    return null
                }
            } catch (t: Throwable) {
                // Then at once, which also says what is wrong.
            }
        }
        putBack()
    }

    /**
     * On its fast picture path the projector goes dark for a moment (0.15 s, measured) whenever a film
     * begins to be enlarged or ceases to be. With [on] a film at its normal size is shown without its
     * outermost hair from now on, so that it neither begins nor ceases. Returns false when there was no film
     * to do it to. With [ahead] the film's layer is there but no picture yet: the chip then says that no
     * film runs, but takes the region for the one that comes (measured). Throws when the chip cannot be asked.
     */
    fun brim(on: Boolean, ahead: Boolean = false): Boolean = synchronized(lock) {
        normal = if (on) FilmRegion.BRIM else FilmRegion.WHOLE
        // A film that is only shown smaller is not enlarged either.
        if (target.sx > 1f || target.sy > 1f || gliding) return true
        if (!on) {
            // A film that goes on without its fast path gets its hair back: nothing stays enlarged, however little.
            val now = chip.region()
            if (now != null && now != FilmRegion.WHOLE && now.closeTo(FilmRegion.BRIM)) chip.show(FilmRegion.WHOLE)
            return true
        }
        // The last film ended before it could be put back. This one shows at once that nothing is left to do.
        if (owed && target.isIdentity) putBack()
        if (owed) return false
        val now = chip.region()
        if (now == null && !ahead) return false
        if (now == null || now == FilmRegion.WHOLE) chip.show(normal)
        true
    }

    /** What [zoom] looks like. A film that is shown smaller is not enlarged: it keeps what counts as its normal size. */
    private fun viewOf(zoom: Projector.Zoom): FilmView {
        val enlarged = zoom.copy(size = 1f)
        return FilmView(if (enlarged.isIdentity) normal else FilmRegion.of(enlarged), FilmRegion.middle(zoom.size))
    }

    /** What is seen of the film now, or null when none runs. Throws when the chip cannot say. */
    private fun look(): FilmView? {
        val part = chip.region() ?: return null
        if (!moved) return FilmView(part)
        val place = try {
            chip.place() ?: return null
        } catch (t: Throwable) {
            // A chip that cannot move a film has not moved one.
            if (canShrink) throw t
            FilmRegion.WHOLE
        }
        return FilmView(part, place)
    }

    private fun show(view: FilmView) {
        chip.show(view.part)
        place(view.place)
    }

    private fun place(place: FilmRegion) {
        if (place == FilmRegion.WHOLE && !moved) return
        moved = true
        chip.putAt(place)
    }

    /** Ends a glide that is under way, where it is. Whoever calls this knows what comes next. */
    private fun overtake() {
        round++
        gliding = false
        unfinished = false
    }

    /**
     * Moves the film from [from] to [to] in many small steps, one for each picture of the screen, on
     * a thread of its own. [arrived] is run at the end, under the lock, unless something newer came.
     *
     * Each step would paper over a stream that begins anew on the way, and the app would never hear
     * that the next film may be on. So the chip is asked now and then where the film is. While none
     * is there nothing is written, and when one is back and whole that counts as a loss.
     */
    private fun glide(from: FilmView, to: FilmView, durationMs: Long, arrived: () -> Unit) {
        val mine = round
        gliding = true
        unfinished = !target.isIdentity
        val start = nowMs()
        aside {
            var steps = 0
            var gone = false
            var last = from
            // What stays as it is need not be said again at every step, unless the stream begins anew.
            var turns = from.part != to.part
            var moves = from.place != to.place
            try {
                while (true) {
                    val began = nowMs()
                    val done = ((began - start).toFloat() / durationMs).coerceIn(0f, 1f)
                    synchronized(lock) {
                        if (round != mine) return@aside
                        if (gone || ++steps % LOOK_EVERY == 0) {
                            val seen = runCatching { look() }.getOrNull()
                            gone = seen == null
                            if (seen != null) {
                                if (isLost(seen.part, last.part, to.part) || isLost(seen.place, last.place, to.place)) {
                                    losses++
                                    turns = true
                                    moves = true
                                }
                                last = seen
                            }
                        }
                        if (!gone) {
                            val step = from.towards(to, SoftLanding.at(done))
                            if (turns) chip.show(step.part)
                            if (moves) place(step.place)
                            if (done >= 1f) unfinished = false
                        }
                    }
                    if (done >= 1f) break
                    nap((STEP_MS - (nowMs() - began)).coerceAtLeast(1L))
                }
            } catch (t: Throwable) {
                // The film ended on the way, say. What is still to be done is found out by keep() or settle().
                HelperLog.w("the glide of the film stopped: ${why(t)}")
            } finally {
                synchronized(lock) {
                    if (round == mine) {
                        gliding = false
                        arrived()
                    }
                }
            }
        }
    }

    /** True when what was on its way [to] somewhere else is whole again. */
    private fun isLost(seen: FilmRegion, last: FilmRegion, to: FilmRegion): Boolean =
        seen.closeTo(FilmRegion.WHOLE) && !last.closeTo(FilmRegion.WHOLE) && !to.closeTo(FilmRegion.WHOLE)

    /**
     * Tries again to show the whole film while that is still owed. To be called now and then. A
     * film that ends enlarged leaves nothing to put back, but the next one must not start that way.
     * Nobody can say when that will be, so after a few tries the chip is asked less often.
     */
    fun settle(): String? = synchronized(lock) {
        if (!owed || !target.isIdentity || gliding || nowMs() < nextTryAt) return null
        if (++tries >= QUICK_TRIES) nextTryAt = nowMs() + SLOW_TRY_MS
        putBack()
    }

    private fun putBack(): String? {
        owed = true
        return try {
            val now = look() ?: return null
            if (now != FilmView.WHOLE) {
                if (now.part != FilmRegion.WHOLE) chip.show(normal)
                if (now.place != FilmRegion.WHOLE) chip.putAt(FilmRegion.WHOLE)
                if (look()?.closeTo(FilmView.WHOLE) == false) return "the video chip keeps the zoom"
            }
            moved = false
            owed = false
            mark.clear()
            null
        } catch (t: Throwable) {
            why(t)
        }
    }

    private fun why(t: Throwable): String {
        val root = generateSequence(t) { it.cause }.last()
        return "the video chip cannot be asked: ${root.javaClass.simpleName}: ${root.message}"
    }

    companion object {
        /** Said when a zoom is asked for and nothing runs through the chip. */
        const val NO_FILM = "No film is playing right now"

        /** How long looking for the chip may take. */
        private const val PROBE_MS = 1_500L

        /** One picture of the screen at 60 a second. The chip takes a new size for each without the film stalling. */
        const val STEP_MS = 16L

        /** On every so many steps of a glide the chip is asked whether the film is still there. */
        private const val LOOK_EVERY = 4

        /** Between two looks at an enlarged film: closely, and usually. */
        const val CLOSE_PACE_MS = 200L

        /** Between two looks for a film that is gone, and for how long it is waited for like that. */
        const val ABSENT_PACE_MS = 50L
        const val ABSENT_MS = 600_000L
        const val PACE_MS = 1_000L

        /** How long a film is watched closely after its zoom went on or was put back. */
        const val CLOSELY_MS = 120_000L

        /** This many tries at the caller's pace, and then one every [SLOW_TRY_MS]. */
        const val QUICK_TRIES = 10
        const val SLOW_TRY_MS = 10_000L
    }
}

/**
 * The video chip of Hisense's projectors and TVs with a MediaTek processor, asked through the
 * maker's own service. Android's classes for this kind of call (HIDL) are not part of the public
 * SDK, so they are used by name.
 *
 * The calls are the ones the maker's factory menu uses to read and set the "source region", the
 * part of the film that is shown, and the "output region", its place on the screen.
 * Their numbers are fixed by the order of the calls in version 1.0 of the interface.
 */
internal object HisenseChip : VideoChip {
    private const val INTERFACE = "vendor.vt.hs_av_service@1.0::IHisVideoApi"
    private const val SHOW_REGION = 329
    private const val READ_REGION = 330
    private const val SHOW_PLACE = 331
    private const val READ_PLACE = 332

    /** Android's classes and methods for the call, looked up once. */
    private class Hidl {
        private val parcel: Class<*> = Class.forName("android.os.HwParcel")
        private val newParcel = parcel.getConstructor()
        private val writeToken: Method = parcel.getMethod("writeInterfaceToken", String::class.java)
        private val writeInt: Method = parcel.getMethod("writeInt32", Int::class.javaPrimitiveType)
        private val readInt: Method = parcel.getMethod("readInt32")
        private val verify: Method = parcel.getMethod("verifySuccess")
        private val freeRequest: Method = parcel.getMethod("releaseTemporaryStorage")
        private val freeReply: Method = parcel.getMethod("release")
        private val transact: Method = Class.forName("android.os.IHwBinder")
            .getMethod("transact", Int::class.javaPrimitiveType, parcel, parcel, Int::class.javaPrimitiveType)
        private val getService: Method =
            Class.forName("android.os.HwBinder").getMethod("getService", String::class.java, String::class.java)

        fun find(name: String): Any = getService.invoke(null, name, "default") ?: throw NoSuchElementException(name)

        /** Makes call [code] with [arguments] and reads [results] whole numbers from the answer. */
        fun call(service: Any, code: Int, arguments: IntArray, results: Int): IntArray {
            val request = newParcel.newInstance()
            val reply = newParcel.newInstance()
            try {
                writeToken.invoke(request, INTERFACE)
                for (argument in arguments) writeInt.invoke(request, argument)
                transact.invoke(service, code, request, reply, 0)
                verify.invoke(reply)
                freeRequest.invoke(request)
                return IntArray(results) { readInt.invoke(reply) as Int }
            } finally {
                freeReply.invoke(reply)
            }
        }
    }

    private val hidl by lazy { Hidl() }

    @Volatile
    private var service: Any? = null

    override fun region(): FilmRegion? = read(READ_REGION)

    override fun place(): FilmRegion? = read(READ_PLACE)

    private fun read(code: Int): FilmRegion? {
        val answer = call(code, intArrayOf(), results = 5)
        // The first number says how it went; anything but 0 means there is no film to speak of.
        if (answer[0] != 0) return null
        val region = FilmRegion(answer[1], answer[2], answer[3], answer[4])
        check(region.makesSense) { "unexpected answer ${answer.joinToString(" ")}" }
        return region
    }

    override fun show(region: FilmRegion) {
        call(SHOW_REGION, intArrayOf(region.x, region.y, region.width, region.height), results = 0)
    }

    override fun putAt(place: FilmRegion) {
        call(SHOW_PLACE, intArrayOf(place.x, place.y, place.width, place.height), results = 0)
    }

    /**
     * Makes call [code], one that takes nothing and only reads, for facts that are nice to have. Null
     * while the service has not been found yet. That it fails says nothing about the zoom.
     */
    fun read(code: Int, results: Int): IntArray? = service?.let { hidl.call(it, code, intArrayOf(), results) }

    /** Makes call [code] with [arguments]. For [FastPath]; throws when it cannot be made. */
    fun ask(code: Int, arguments: IntArray, results: Int): IntArray = call(code, arguments, results)

    private fun call(code: Int, arguments: IntArray, results: Int): IntArray {
        val known = service ?: hidl.find(INTERFACE).also { service = it }
        return try {
            hidl.call(known, code, arguments, results)
        } catch (t: Throwable) {
            // The maker's service may have been started anew; look it up again next time.
            service = null
            throw t
        }
    }
}

/** Both ways of zooming behind one door, so that they never add up: the whole display, or the film alone. */
internal class Zoomer(
    private val display: Projector = Projector(),
    private val film: VideoZoom = VideoZoom(),
) {
    /** True while a zoom of either kind is on screen or on its way there. */
    val isZoomed: Boolean get() = display.isZoomed || film.isZoomed

    /** The display and the video chip as this process sees them, in the words of the protocol's INFO reply. */
    fun describe(): String = "${display.describe()} video=${if (film.isAvailable) 1 else 0} smaller=${if (film.canShrink) 1 else 0}"

    /** Moves to [zoom] in the way [mode] names. Returns null on success or a message saying why it cannot. */
    fun set(mode: String, zoom: Projector.Zoom, durationMs: Long): String? {
        if (mode == Protocol.MODE_VIDEO) {
            if (display.isZoomed) display.resetNow()?.let { return it }
            return film.set(zoom, durationMs)
        }
        if (film.isZoomed) film.reset()?.let { return it }
        return display.set(mode, zoom, durationMs)
    }

    /** Goes back to no zoom, the display and the film over [durationMs]. */
    fun reset(durationMs: Long): String? {
        val filmAlone = film.isZoomed && !display.isZoomed
        val filmProblem = film.reset(durationMs = durationMs)
        val displayProblem = if (filmAlone) null else display.reset(durationMs)
        return displayProblem ?: filmProblem
    }

    /** Takes both zooms off at once. With [force] the film is put back even if nobody is known to have enlarged it. */
    fun resetNow(force: Boolean = false): String? {
        val displayProblem = display.resetNow()
        return displayProblem ?: film.reset(force)
    }

    /** Sends the current zoom again, in case the system or the chip has dropped it. */
    fun reapply(): String? = display.reapply() ?: film.keep()

    /** True when a film runs through the video chip now. */
    fun filmRuns(): Boolean = film.hasFilm()

    /** How often the zoom of a film was found lost since this process started. */
    val filmLosses: Int get() = film.losses

    /** Puts the zoom of a film back if it was lost. To be called every [filmPaceMs]; costs nothing while no film is enlarged. */
    fun mindFilm() {
        film.keep()
    }

    /** How long to wait before the next [mindFilm]. */
    fun filmPaceMs(): Long = film.paceMs()

    /** Keeps the film from ever beginning to be enlarged, for the fast picture path. See [VideoZoom.brim]. */
    fun brimFilm(on: Boolean, ahead: Boolean) = film.brim(on, ahead)

    /** Makes sure, now and then, that a zoom that was taken off is really off. */
    fun confirmReset(): String? = display.confirmReset() ?: film.settle()

    companion object {
        /**
         * Takes every zoom off from a process that holds none of its own, waiting at most [waitMs].
         * Used as a last resort by a supervisor that is giving up.
         */
        fun resetWithin(waitMs: Long) {
            try {
                val reset = Thread({ Zoomer().resetNow() }, "framex-reset").apply { isDaemon = true }
                reset.start()
                reset.join(waitMs)
            } catch (t: Throwable) {
                HelperLog.w("cannot take the zoom off: $t")
            }
        }
    }
}
