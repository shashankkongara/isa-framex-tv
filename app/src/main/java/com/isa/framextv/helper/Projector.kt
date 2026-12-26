package com.isa.framextv.helper

import android.graphics.Rect
import android.os.IBinder
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.roundToInt

/** What [Projector] needs from the device. [DevicePanel] is the real one; tests use a stand-in. */
internal interface Panel {
    /** The display sizes as they are now, or null when they cannot be read. */
    fun readSizes(): DisplayHack.Sizes?

    /** The token of the built-in display, or null when there is none to be had. */
    fun findToken(): IBinder?

    /** Maps [layer] (logical pixels) onto [display] (panel pixels). Throws when the system will not take it. */
    fun project(token: IBinder, layer: Projector.Box, display: Projector.Box, rotation: Int)

    /** Milliseconds on a clock that never jumps. */
    fun nowMs(): Long
}

/** The display this process runs on. */
internal object DevicePanel : Panel {
    override fun readSizes(): DisplayHack.Sizes? = DisplayHack.readSizes()

    override fun findToken(): IBinder? = DisplayHack.physicalDisplayToken()

    override fun project(token: IBinder, layer: Projector.Box, display: Projector.Box, rotation: Int) =
        DisplayHack.setProjection(
            token,
            Rect(layer.left, layer.top, layer.right, layer.bottom),
            Rect(display.left, display.top, display.right, display.bottom),
            rotation,
        )

    override fun nowMs(): Long = SystemClock.uptimeMillis()
}

/**
 * Applies a zoom to the physical display by changing its projection, and glides between zooms.
 *
 * Two ways to express the same zoom:
 *  - crop: the layer-stack rectangle shrinks to the visible part and is scaled up to the whole panel.
 *    Every layer is clipped to what is visible and given a matching source crop.
 *  - oversize: the layer stack stays whole and the display rectangle grows past the panel edges.
 *    Layers keep their full source and get frames that hang off the panel, which some TV video
 *    planes handle better.
 */
internal class Projector(private val panel: Panel = DevicePanel) {

    /**
     * A zoom: scale on each axis (>= 1) and the point of the picture (0..1) that sits in the middle.
     * [size] (<= 1) is the share of the screen that it is shown on, in the middle. Only the video chip
     * can do that; the display takes no other than 1.
     */
    data class Zoom(val sx: Float, val sy: Float, val cx: Float, val cy: Float, val size: Float = 1f) {
        /** True when this zoom changes nothing worth sending to the display. */
        val isIdentity: Boolean
            get() = abs(sx - 1f) < 0.0005f && abs(sy - 1f) < 0.0005f && abs(size - 1f) < 0.0005f

        companion object {
            /** No zoom. */
            val IDENTITY = Zoom(1f, 1f, 0.5f, 0.5f)
        }
    }

    /** A rectangle in whole pixels. Plain Kotlin so the maths can be unit tested off the device. */
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        /** How wide the rectangle is. */
        val width: Int get() = right - left

        /** How tall the rectangle is. */
        val height: Int get() = bottom - top
    }

    private val lock = Any()
    private var displayToken: IBinder? = null

    /** The display sizes last read. The frames on the way of a glide reuse them; everything else reads them afresh. */
    private var sizes: DisplayHack.Sizes? = null
    private var mode = Protocol.MODE_CROP
    private var shown = Zoom.IDENTITY
    private var target = Zoom.IDENTITY

    /** Goes up with every request, so a glide that was overtaken stops touching the display. */
    private var generation = 0
    private var gliding = false

    /** When to write "no zoom" once more (see [confirmReset]), or [NOT_DUE]. */
    private var confirmAt = NOT_DUE

    /** True while a zoom is on screen or on its way there. */
    val isZoomed: Boolean get() = synchronized(lock) { !target.isIdentity || !shown.isIdentity }

    /** The display as this process sees it, in the words of the protocol's INFO reply. */
    fun describe(): String {
        val now = readSizes(fresh = true)
        val hasDisplay = if (token() != null) 1 else 0
        return if (now == null) {
            "logical=0x0 physical=0x0 rotation=0 display=$hasDisplay"
        } else {
            "logical=${now.logical.x}x${now.logical.y} physical=${now.physical.x}x${now.physical.y} " +
                "rotation=${now.rotation} display=$hasDisplay"
        }
    }

    /** Starts moving to [zoom]. Returns null on success or a message saying why it cannot. */
    fun set(newMode: String, zoom: Zoom, durationMs: Long): String? {
        if (newMode != Protocol.MODE_CROP && newMode != Protocol.MODE_OVERSIZE) return "unknown mode $newMode"
        if (!(zoom.sx >= 1f && zoom.sy >= 1f && zoom.sx <= MAX_SCALE && zoom.sy <= MAX_SCALE)) return "scale out of range"
        if (!(zoom.cx in 0f..1f && zoom.cy in 0f..1f)) return "centre out of range"
        if (zoom.size != 1f) return "only a film can be made smaller"
        if (token() == null) return "no display token: ${DisplayHack.lastError}"
        val from: Zoom
        val myGeneration: Int
        synchronized(lock) {
            generation++
            myGeneration = generation
            mode = newMode
            target = zoom
            from = shown
            gliding = durationMs > 0
            confirmAt = if (zoom.isIdentity) panel.nowMs() + durationMs.coerceAtLeast(0) + CONFIRM_AFTER_MS else NOT_DUE
        }
        if (durationMs <= 0) return apply(zoom, myGeneration, fresh = true)
        // One look at the display for the whole glide; its frames reuse what this look found.
        // Looking sixty times a second would cost more than the zoom itself.
        if (readSizes(fresh = true) == null) {
            synchronized(lock) { if (generation == myGeneration) gliding = false }
            return "cannot read display size"
        }
        Thread({ runGlide(from, zoom, durationMs, myGeneration) }, "framex-glide").apply { isDaemon = true }.start()
        return null
    }

    /** Glides back to no zoom over [durationMs]. Returns null on success or a message. */
    fun reset(durationMs: Long): String? = set(synchronized(lock) { mode }, Zoom.IDENTITY, durationMs)

    /** Puts the default projection back at once. Safe to call when nothing was changed. */
    fun resetNow(): String? {
        val myGeneration: Int
        synchronized(lock) {
            generation++
            myGeneration = generation
            target = Zoom.IDENTITY
            gliding = false
            confirmAt = panel.nowMs() + CONFIRM_AFTER_MS
        }
        return apply(Zoom.IDENTITY, myGeneration, fresh = true)
    }

    /**
     * Sends the current zoom again. When an app switches resolution the system writes its own
     * projection and the zoom is gone while the app still believes it is on; this puts it back.
     * The display sizes are read again first, so the zoom follows the new resolution.
     * Returns null when there was nothing to do or it worked, else a message saying why it did not.
     */
    fun reapply(): String? {
        val zoom: Zoom
        val myGeneration: Int
        synchronized(lock) {
            if (gliding) return null
            zoom = target
            myGeneration = generation
        }
        return if (zoom.isIdentity) null else apply(zoom, myGeneration, fresh = true)
    }

    /**
     * Writes "no zoom" once more, a moment after the zoom was taken off. To be called now and
     * then; it does nothing until that is due, and does it once.
     *
     * Leaving a film often makes its app give up its resolution too. If the switch falls between
     * reading the sizes and writing the last frame, that frame is "no zoom" for the old
     * resolution: on the new one it enlarges the picture. The system does not put that right,
     * because on its side nothing has changed since, and this class would think all is well.
     * Returns null when there was nothing to do or it worked, else a message saying why it did not.
     */
    fun confirmReset(): String? {
        val myGeneration: Int
        synchronized(lock) {
            if (confirmAt == NOT_DUE || gliding || panel.nowMs() < confirmAt) return null
            confirmAt = NOT_DUE
            myGeneration = generation
        }
        return apply(Zoom.IDENTITY, myGeneration, fresh = true)
    }

    private fun runGlide(from: Zoom, to: Zoom, durationMs: Long, myGeneration: Int) {
        val start = panel.nowMs()
        var told = false
        try {
            while (true) {
                val t = ((panel.nowMs() - start).toFloat() / durationMs).coerceIn(0f, 1f)
                val e = t * t * (3f - 2f * t) // smoothstep
                val step = if (t >= 1f) to else Zoom(
                    sx = from.sx + (to.sx - from.sx) * e,
                    sy = from.sy + (to.sy - from.sy) * e,
                    cx = from.cx + (to.cx - from.cx) * e,
                    cy = from.cy + (to.cy - from.cy) * e,
                )
                // The last frame stays on screen, so it has to be right for the display as it is
                // by then: the resolution may have changed during the glide.
                val problem = apply(step, myGeneration, fresh = t >= 1f)
                // The frames after a bad one may work again, so the glide goes on; the log hears of it once.
                if (problem != null && !told) {
                    told = true
                    HelperLog.w("a glide frame was not shown: $problem")
                }
                if (t >= 1f || synchronized(lock) { generation != myGeneration }) return
                Thread.sleep(FRAME_MS)
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (t: Throwable) {
            // A glide that breaks must not take the whole helper down; the next heartbeat sends the zoom again.
            HelperLog.w("glide stopped: $t")
        } finally {
            synchronized(lock) { if (generation == myGeneration) gliding = false }
        }
    }

    /**
     * Writes [zoom] to the display unless a newer request has arrived since [forGeneration].
     * [fresh] reads the display sizes again first; the frames on the way of a glide pass false.
     */
    private fun apply(zoom: Zoom, forGeneration: Int, fresh: Boolean): String? {
        val displayToken = token() ?: return "no display token"
        val now = readSizes(fresh) ?: return "cannot read display size"
        val lw = now.logical.x
        val lh = now.logical.y
        if (lw <= 0 || lh <= 0 || now.physical.x <= 0 || now.physical.y <= 0) return "bad display size"
        val (pw, ph) = panelAs(lw, lh, now.physical.x, now.physical.y)
        synchronized(lock) {
            if (generation != forGeneration) return null
            val (layer, display) = rects(mode, zoom, lw, lh, pw, ph)
            return try {
                panel.project(displayToken, layer, display, now.rotation)
                shown = zoom
                null
            } catch (t: Throwable) {
                // The token may have gone stale (the compositor restarted); look it up again next time.
                this.displayToken = null
                val root = generateSequence(t) { it.cause }.last()
                "${root.javaClass.simpleName}: ${root.message}"
            }
        }
    }

    /** The display sizes: read now when [fresh] (or never read before), else the ones last read. */
    private fun readSizes(fresh: Boolean): DisplayHack.Sizes? {
        val known = synchronized(lock) { sizes }
        if (!fresh && known != null) return known
        // If the read fails, the last known sizes are still the best guess: better than leaving a zoom stuck.
        val read = panel.readSizes() ?: return known
        synchronized(lock) { sizes = read }
        return read
    }

    private fun token(): IBinder? {
        synchronized(lock) { displayToken?.let { return it } }
        val found = panel.findToken()
        synchronized(lock) { displayToken = found }
        return found
    }

    companion object {
        /** The largest scale on either axis. */
        const val MAX_SCALE = 4f

        /** The smallest share of the screen a film may be shown on. */
        const val MIN_SIZE = 0.5f
        private const val FRAME_MS = 16L

        /** Long enough for a change of resolution to be over, short enough that a wrong picture is soon put right. */
        const val CONFIRM_AFTER_MS = 1_000L
        private const val NOT_DUE = Long.MAX_VALUE

        /**
         * The panel size turned the same way as the logical display. The system reports the panel
         * in its natural orientation; if the logical display is turned (never on a TV, but be
         * correct), compare like with like.
         */
        fun panelAs(lw: Int, lh: Int, pw: Int, ph: Int): Pair<Int, Int> =
            if ((lw > lh) != (pw > ph)) ph to pw else pw to ph

        /**
         * The default mapping the system uses: the whole logical display, scaled to fit the panel
         * with its shape kept (bars if the shapes differ).
         */
        fun defaultDisplayBox(lw: Int, lh: Int, pw: Int, ph: Int): Box {
            val w: Int
            val h: Int
            if (pw.toLong() * lh < ph.toLong() * lw) {
                w = pw
                h = (lh.toLong() * pw / lw).toInt()
            } else {
                w = (lw.toLong() * ph / lh).toInt()
                h = ph
            }
            val left = (pw - w) / 2
            val top = (ph - h) / 2
            return Box(left, top, left + w, top + h)
        }

        /** Layer-stack box (logical pixels) and display box (panel pixels) for [zoom]. */
        fun rects(mode: String, zoom: Zoom, lw: Int, lh: Int, pw: Int, ph: Int): Pair<Box, Box> {
            val fullLayer = Box(0, 0, lw, lh)
            val base = defaultDisplayBox(lw, lh, pw, ph)
            if (zoom.isIdentity) return fullLayer to base
            return if (mode == Protocol.MODE_OVERSIZE) {
                val w = base.width * zoom.sx
                val h = base.height * zoom.sy
                // The picture point (cx, cy) goes to the middle of the default box, but never so far
                // that an edge of the picture comes inside it.
                val centreX = (base.left + base.right) / 2f
                val centreY = (base.top + base.bottom) / 2f
                val left = (centreX - zoom.cx * w).coerceIn(base.right - w, base.left.toFloat())
                val top = (centreY - zoom.cy * h).coerceIn(base.bottom - h, base.top.toFloat())
                fullLayer to Box(left.roundToInt(), top.roundToInt(), (left + w).roundToInt(), (top + h).roundToInt())
            } else {
                val w = lw / zoom.sx
                val h = lh / zoom.sy
                val left = (zoom.cx * lw - w / 2f).coerceIn(0f, lw - w)
                val top = (zoom.cy * lh - h / 2f).coerceIn(0f, lh - h)
                Box(left.roundToInt(), top.roundToInt(), (left + w).roundToInt(), (top + h).roundToInt()) to base
            }
        }
    }
}
