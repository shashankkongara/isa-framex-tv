package com.isa.framextv.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceHolder
import com.isa.framextv.core.Presets

/**
 * Draws the test film into a video surface from a thread of its own: about thirty frames a second
 * while the film plays, and one frame whenever something changes while it is paused.
 *
 * [attach], [detach], [show] and [release] are for the main thread, which is also where Android
 * calls the surface callbacks.
 */
internal class TestPatternRenderer(frameWord: String) : SurfaceHolder.Callback {

    /** What to draw. A new one is handed over whenever anything in it changes. */
    data class Scene(
        /** Picture width divided by height. */
        val aspect: Float = TestPatternOptions.DEFAULT_ASPECT,
        /** Size of the whole screen area the film is shown on, in pixels. */
        val frameWidth: Int = 0,
        val frameHeight: Int = 0,
        val clock: TestPatternClock = TestPatternClock(),
    )

    private val thread = HandlerThread("FrameX-test-film")
    private val handler: Handler
    private val painter = TestPatternPainter(frameWord)

    /**
     * Held while a frame is being drawn and whenever [surface] or [released] is changed. Giving
     * up a surface therefore waits for the frame in progress (a few milliseconds), and no later
     * frame can reach that surface.
     */
    private val lock = Any()
    private var surface: SurfaceHolder? = null

    /** Set by [release], on the main thread. The drawing thread reads it under [lock]. */
    private var released = false

    /** The holder this renderer listens to. Main thread only. */
    private var attached: SurfaceHolder? = null

    @Volatile
    private var scene = Scene()

    init {
        thread.start()
        handler = Handler(thread.looper) {
            drawAndPlanNext()
            true
        }
    }

    /**
     * Starts listening to [holder] for its surface coming and going. Call it before the holder's
     * view is put on screen, so the first surface is not missed.
     */
    fun attach(holder: SurfaceHolder) {
        if (released) return
        detach()
        attached = holder
        holder.addCallback(this)
    }

    /** Stops listening to the holder and stops drawing into its surface. Safe to call twice. */
    fun detach() {
        attached?.removeCallback(this)
        attached = null
        synchronized(lock) { surface = null }
    }

    /** Draws [next] now and keeps drawing while its clock is playing. */
    fun show(next: Scene) {
        if (released || next == scene) return
        scene = next
        requestFrame()
    }

    /** Ends the drawing thread. Nothing is drawn after this returns; the renderer cannot be used again. */
    fun release() {
        if (released) return
        // From here on the drawing thread plans no further frame.
        synchronized(lock) { released = true }
        detach()
        handler.removeCallbacksAndMessages(null)
        thread.quit()
        try {
            // A frame takes a few milliseconds, so this is short. The limit is only there so a
            // stuck graphics driver cannot hang the app's main thread for good.
            thread.join(JOIN_MS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        if (thread.isAlive) Log.w(TEST_PATTERN_TAG, "Test film: the drawing thread is slow to stop")
    }

    /** Android made the surface; drawing can start. */
    override fun surfaceCreated(holder: SurfaceHolder) = surfaceReady(holder)

    /** The surface has a (new) size; draw it afresh. Always follows [surfaceCreated]. */
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = surfaceReady(holder)

    /**
     * Android is about to take the surface away. Waits for the frame being drawn, because the
     * surface must not be touched once this returns.
     */
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        synchronized(lock) {
            if (surface === holder) surface = null
        }
    }

    private fun surfaceReady(holder: SurfaceHolder) {
        // A view that was already replaced may still report in; its surface is not ours any more.
        if (holder !== attached) return
        synchronized(lock) { surface = holder }
        requestFrame()
    }

    /** Main thread only. */
    private fun requestFrame() {
        if (!released) handler.sendEmptyMessage(MSG_FRAME)
    }

    /** Runs on the drawing thread for every [MSG_FRAME]. */
    private fun drawAndPlanNext() {
        // This run reads the newest scene below, so it answers every request made up to now.
        // Dropping them here also keeps a single chain of frames going, never two.
        handler.removeMessages(MSG_FRAME)
        val current = scene
        val next = try {
            val now = SystemClock.uptimeMillis()
            val frame = current.clock.frameAt(now)
            when (draw(current, frame)) {
                Drawn.YES -> if (current.clock.playing) current.clock.timeOf(frame + 1) else NEVER
                // The frame is still owed, also while the film is paused.
                Drawn.NOT_READY -> now + NOT_READY_MS
                // The chain of frames ends here; the next surface starts a new one.
                Drawn.NO_SURFACE -> NEVER
            }
        } catch (e: Exception) {
            Log.e(TEST_PATTERN_TAG, "Test film: could not draw a frame", e)
            SystemClock.uptimeMillis() + RETRY_MS
        }
        if (next != NEVER) {
            // Under the lock, so that nothing is sent to the thread once release() has ended it.
            synchronized(lock) {
                if (!released) handler.sendEmptyMessageAtTime(MSG_FRAME, next)
            }
        }
    }

    private fun draw(scene: Scene, frame: Long): Drawn {
        synchronized(lock) {
            val holder = surface ?: return Drawn.NO_SURFACE
            // Null when Android cannot hand out the surface this moment.
            val canvas = holder.lockCanvas() ?: return Drawn.NOT_READY
            try {
                painter.draw(canvas, scene.aspect, scene.frameWidth, scene.frameHeight, frame)
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
            return Drawn.YES
        }
    }

    /** How an attempt to draw a frame went. */
    private enum class Drawn { YES, NOT_READY, NO_SURFACE }

    private companion object {
        const val MSG_FRAME = 1
        const val NEVER = -1L

        /** After a frame that failed, wait this long so a lasting fault cannot flood the log. */
        const val RETRY_MS = 1_000L

        /** How soon to ask again for a surface that could not be drawn on just now. */
        const val NOT_READY_MS = 100L
        const val JOIN_MS = 500L
    }
}

/**
 * Paints one frame of the test film: black bars, and inside the picture a grid, a moving ball, a
 * coloured square in each corner, a circle, a centre cross, the shape as text, a frame counter and
 * a one-pixel white edge.
 *
 * It only uses plain [Canvas] calls and takes every size from the canvas it is given, so it works
 * on any surface. One thread at a time.
 */
internal class TestPatternPainter(private val frameWord: String) {

    /** For rectangles that must land on exact pixels. */
    private val solid = Paint()

    /** For round shapes and text. */
    private val smooth = Paint(Paint.ANTI_ALIAS_FLAG)

    private val counter = StringBuilder(32)
    private var marks = TestPatternMarks(TestPatternBox(0, 0, 0, 0))

    /**
     * The colours behind the marks run from dark to light across the picture, as a real scene does.
     * One flat colour would not do: the bar detector takes that for a panel, not a film.
     */
    private var backdrop: Shader? = null
    private var label = ""
    private var labelAspect = Float.NaN

    /**
     * Draws film frame [frame] over the whole of [canvas].
     *
     * When the canvas is as big as the screen area ([frameWidth] x [frameHeight]) the bars are
     * drawn into it and the picture of shape [aspect] sits between them. A canvas of any other
     * size belongs to a video view that has the picture's own shape, so the picture fills it.
     * Going by the size, not by a setting, keeps what is drawn in step with the surface while a
     * change of layout is still on its way.
     */
    fun draw(canvas: Canvas, aspect: Float, frameWidth: Int, frameHeight: Int, frame: Long) {
        val width = canvas.width
        val height = canvas.height
        val picture =
            if (width == frameWidth && height == frameHeight) TestPatternGeometry.picture(width, height, aspect)
            else TestPatternBox(0, 0, width, height)
        if (picture != marks.picture || backdrop == null) {
            marks = TestPatternMarks(picture)
            backdrop = LinearGradient(
                picture.left.toFloat(), picture.top.toFloat(), picture.right.toFloat(), picture.bottom.toFloat(),
                SCENE, null, Shader.TileMode.CLAMP,
            )
        }
        if (aspect != labelAspect) {
            label = Presets.label(aspect)
            labelAspect = aspect
        }

        canvas.drawColor(BARS)
        if (picture.isEmpty) return
        // Nothing of the picture may leak into the bars, not even the soft edge of a letter.
        val saved = canvas.save()
        try {
            canvas.clipRect(picture.left, picture.top, picture.right, picture.bottom)
            drawPicture(canvas, marks, frame)
        } finally {
            canvas.restoreToCount(saved)
        }
    }

    private fun drawPicture(canvas: Canvas, m: TestPatternMarks, frame: Long) {
        val p = m.picture
        smooth.style = Paint.Style.FILL
        smooth.color = MARK
        smooth.shader = backdrop
        canvas.drawRect(p.left.toFloat(), p.top.toFloat(), p.right.toFloat(), p.bottom.toFloat(), smooth)
        smooth.shader = null

        // A line every tenth of the way, so the eye can measure how much a zoom cuts off.
        for (i in 1..9) {
            val x = p.left + p.width * i / 10
            val y = p.top + p.height * i / 10
            fill(canvas, x, p.top, x + m.hairline, p.bottom, GRID)
            fill(canvas, p.left, y, p.right, y + m.hairline, GRID)
        }

        // The ball goes under the marks so that they can always be read.
        smooth.style = Paint.Style.FILL
        smooth.color = BALL
        canvas.drawCircle(m.ballX(frame).toFloat(), m.ballY(frame).toFloat(), m.ballRadius.toFloat(), smooth)

        // A different colour in each corner tells which part of the picture is on screen.
        fill(canvas, p.left, p.top, p.left + m.corner, p.top + m.corner, CORNER_TOP_LEFT)
        fill(canvas, p.right - m.corner, p.top, p.right, p.top + m.corner, CORNER_TOP_RIGHT)
        fill(canvas, p.left, p.bottom - m.corner, p.left + m.corner, p.bottom, CORNER_BOTTOM_LEFT)
        fill(canvas, p.right - m.corner, p.bottom - m.corner, p.right, p.bottom, CORNER_BOTTOM_RIGHT)

        // A circle shows stretching at a glance: it turns into an egg.
        smooth.style = Paint.Style.STROKE
        smooth.strokeWidth = m.stroke.toFloat()
        smooth.color = MARK
        canvas.drawCircle(m.centerX.toFloat(), m.centerY.toFloat(), m.circleRadius, smooth)

        val half = m.stroke / 2
        fill(canvas, m.centerX - m.crossArm, m.centerY - half, m.centerX + m.crossArm, m.centerY - half + m.stroke, MARK)
        fill(canvas, m.centerX - half, m.centerY - m.crossArm, m.centerX - half + m.stroke, m.centerY + m.crossArm, MARK)

        smooth.style = Paint.Style.FILL
        smooth.textAlign = Paint.Align.CENTER
        smooth.typeface = Typeface.DEFAULT_BOLD
        smooth.textSize = m.labelSize
        canvas.drawText(label, m.centerX.toFloat(), m.labelBaseline, smooth)

        // Digits of equal width, so the counter does not jitter as it runs.
        counter.setLength(0)
        counter.append(frameWord).append(' ').append(frame)
        smooth.typeface = Typeface.MONOSPACE
        smooth.textSize = m.counterSize
        canvas.drawText(counter, 0, counter.length, m.centerX.toFloat(), m.counterBaseline, smooth)

        // Last, so nothing covers it: the outermost row of pixels on each side of the picture.
        fill(canvas, p.left, p.top, p.right, p.top + 1, EDGE)
        fill(canvas, p.left, p.bottom - 1, p.right, p.bottom, EDGE)
        fill(canvas, p.left, p.top, p.left + 1, p.bottom, EDGE)
        fill(canvas, p.right - 1, p.top, p.right, p.bottom, EDGE)
    }

    private fun fill(canvas: Canvas, left: Int, top: Int, right: Int, bottom: Int, color: Int) {
        solid.color = color
        canvas.drawRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), solid)
    }

    private companion object {
        const val BARS = Color.BLACK
        const val EDGE = Color.WHITE
        const val MARK = Color.WHITE
        const val GRID = 0x40FFFFFF
        const val BALL = 0xFFFF9800.toInt()
        const val CORNER_TOP_LEFT = 0xFFE53935.toInt()
        const val CORNER_TOP_RIGHT = 0xFF43A047.toInt()
        const val CORNER_BOTTOM_LEFT = 0xFF00ACC1.toInt()
        const val CORNER_BOTTOM_RIGHT = 0xFFFDD835.toInt()

        /** Dusk to daylight, from the top left corner to the bottom right one. */
        val SCENE = intArrayOf(0xFF1B3550.toInt(), 0xFF27679A.toInt(), 0xFF5C8F8A.toInt(), 0xFFC98F3A.toInt())
    }
}
