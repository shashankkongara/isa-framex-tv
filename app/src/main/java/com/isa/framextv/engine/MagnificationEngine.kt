package com.isa.framextv.engine

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.MagnificationController
import android.accessibilityservice.MagnificationConfig
import android.annotation.TargetApi
import android.graphics.Point
import android.os.Build
import android.util.Log
import android.view.WindowManager
import com.isa.framextv.R
import com.isa.framextv.core.ZoomSpec
import kotlin.math.abs
import kotlin.math.max

/** The sums behind the magnifier engine. Plain Kotlin, tested off the device. */
internal object MagnifierMath {

    /** How far the magnifier's scale may be from the one asked for and still count as the same. */
    const val SCALE_SLACK = 0.01f

    /** One setting of the magnifier, on a display of [width] by [height] pixels. */
    data class View(
        /** The one scale, used both ways. */
        val scale: Float,
        /** The point of the un-zoomed screen, in pixels, that ends up in the middle. */
        val centerX: Float,
        val centerY: Float,
        val width: Int,
        val height: Int,
    ) {
        /** How many pixels the centre may be off and still count as the same. */
        val slackPx: Float get() = max(2f, 0.002f * max(width, height))

        /** The same setting as a zoom, for everything else in the app. */
        val zoom: ZoomSpec get() = ZoomSpec(scale, scale, fraction(centerX, width), fraction(centerY, height))

        private fun fraction(pixels: Float, size: Int): Float = if (size > 0) pixels / size else 0.5f
    }

    /**
     * The magnifier setting that shows [zoom] on a screen of [width] by [height] pixels, or null
     * when [zoom] is no zoom. The magnifier cannot stretch, so a zoom with two scales gets the
     * larger one both ways: that still removes the bars. The centre is kept far enough from the
     * edges that no edge of the picture comes inside the screen.
     */
    fun view(zoom: ZoomSpec, width: Int, height: Int): View? {
        val safe = zoom.clamped()
        if (safe.isIdentity) return null
        val scale = max(safe.sx, safe.sy)
        val uniform = ZoomSpec(scale, scale, zoom.cx, zoom.cy).clamped()
        return View(uniform.sx, uniform.cx * width, uniform.cy * height, width, height)
    }

    /** True when a magnifier that reports [scale] and this centre is showing [view], as near as the eye can tell. */
    fun shows(scale: Float, centerX: Float, centerY: Float, view: View): Boolean =
        abs(scale - view.scale) <= SCALE_SLACK &&
            abs(centerX - view.centerX) <= view.slackPx &&
            abs(centerY - view.centerY) <= view.slackPx

    /**
     * What to make of the system saying "nothing changed" when asked for [view]. It says that
     * both when it turns a request down and when there was nothing to change, so the answer lies
     * in what the magnifier reports:
     *
     * - not the scale asked for: the request was turned down, and the result is null;
     * - [view] itself: it is already showing;
     * - the right scale around another centre: the system will not move the centre any nearer
     *   (it keeps the magnified part inside the area it magnifies). That is the zoom as near as
     *   it can be had, so it is taken as it is instead of being asked for again and again.
     */
    fun settled(scale: Float, centerX: Float, centerY: Float, view: View): View? = when {
        // Written so that a scale that is not a number counts as wrong.
        !(abs(scale - view.scale) <= SCALE_SLACK) -> null
        shows(scale, centerX, centerY, view) -> view
        centerX.isNaN() || centerY.isNaN() -> null
        else -> view.copy(centerX = centerX, centerY = centerY)
    }
}

/**
 * Limits how often the magnifier is put back after the system undid it: at most [max] times in
 * any [windowMs]. Without a limit, something that keeps undoing the zoom would make the picture
 * jump in and out for ever. Times are milliseconds on any steady clock.
 */
internal class ReapplyBudget(private val max: Int = 3, private val windowMs: Long = 10_000L) {

    private val taken = ArrayDeque<Long>()

    /** True, and counted, when one more put-back is allowed at [nowMs]. */
    fun take(nowMs: Long): Boolean {
        while (taken.isNotEmpty() && nowMs - taken.first() >= windowMs) taken.removeFirst()
        if (taken.size >= max) return false
        taken.addLast(nowMs)
        return true
    }

    /** Forgets what was counted. */
    fun clear() = taken.clear()
}

/** Android's full-screen magnifier as the engine uses it. [SystemMagnifier] is the real one; tests use a stand-in. */
internal interface Magnifier {

    /** A size in pixels. */
    data class Size(val width: Int, val height: Int)

    /** False when the service cannot magnify at all. */
    val isThere: Boolean

    /** The scale the magnifier shows now (1 when it is off). */
    val scale: Float

    /** The point of the un-zoomed screen, in pixels, that is in the middle now. */
    val centerX: Float
    val centerY: Float

    /** Asks for [view], gliding to it if [animate]. True when the system says the picture changed. */
    fun show(view: MagnifierMath.View, animate: Boolean): Boolean

    /** Switches the magnifier off, gliding out if [animate]. True when it is off afterwards. */
    fun switchOff(animate: Boolean): Boolean

    /** Starts telling [onChange], on the main thread, about every change of the magnifier, whoever made it. */
    fun watch(onChange: (scale: Float, centerX: Float, centerY: Float) -> Unit)

    /** Stops telling. */
    fun unwatch()

    /** The whole display, in the pixels the magnifier's centre is counted in. */
    fun displaySize(): Size
}

/**
 * Zooms with Android's own full-screen magnifier, through the accessibility service. It needs no
 * helper, but it has one scale for both ways, and Android may draw an orange frame around the
 * screen while it is on.
 *
 * Android undoes a service's magnification by itself when the app in front changes, when the
 * display changes and when the screen goes off. This engine listens for that and puts the zoom
 * back a moment later, for as long as a zoom is wanted.
 *
 * Main thread only. [apply] answers before it returns.
 */
class MagnificationEngine internal constructor(
    private val magnifier: Magnifier,
    private val clock: Scheduler,
    private val refusedText: () -> String,
) : ZoomEngine {

    /** @param service the accessibility service whose magnifier is used. It must be allowed to control magnification. */
    constructor(service: AccessibilityService) : this(
        SystemMagnifier(service),
        MainScheduler,
        { service.getString(R.string.engine_magnifier_refused) },
    )

    private val budget = ReapplyBudget()

    /** The last request was turned down by the system. */
    private var refused = false

    /** What should be on screen; null when no zoom is wanted. */
    private var goal: MagnifierMath.View? = null

    /** This engine switched the magnifier on and has not switched it off since. */
    private var engaged = false

    private var watching = false
    private var putBackPending = false
    private var waitLogged = false

    private val putBackTask = Runnable {
        putBackPending = false
        safely("putting the zoom back", Unit) { putBack() }
    }

    /**
     * Called on the main thread when [isReady] changes. This can happen inside [apply], so the
     * listener should only take note and act later.
     */
    internal var onReadyChanged: (() -> Unit)? = null

    /** Always [EngineId.MAGNIFY]. */
    override val id: EngineId get() = EngineId.MAGNIFY

    /** True when the service has a magnifier and the last request was not turned down. A later request that works makes it true again. */
    override val isReady: Boolean get() = !refused && safely("looking for the magnifier", false) { magnifier.isThere }

    /** The magnifier has one scale for both ways. */
    override val canStretch: Boolean get() = false

    /** A screenshot taken while the magnifier is on shows the magnified picture. */
    override val screenshotsStayWhole: Boolean get() = false

    /** The zoom last asked for, as the magnifier shows it: one scale both ways (identity when none). */
    override var current: ZoomSpec = ZoomSpec.IDENTITY
        private set

    /**
     * Moves the magnifier to [zoom], with Android's own half-second animation when [durationMs]
     * is 150 or more and at once otherwise. [onDone] is called before this returns.
     */
    override fun apply(zoom: ZoomSpec, durationMs: Long, onDone: ((String?) -> Unit)?) {
        cancelPutBack()
        val animate = durationMs >= ANIMATE_FROM_MS
        val ok = safely("a request", false) {
            val view = if (zoom.clamped().isIdentity) {
                null
            } else {
                magnifier.displaySize().let { MagnifierMath.view(zoom, it.width, it.height) }
            }
            if (view == null) switchOff(animate) else switchOn(view, animate)
        }
        noteOutcome(ok)
        if (onDone != null) safely("the caller's answer", Unit) { onDone(if (ok) null else refusedText()) }
    }

    /** Looks whether the zoom is still in place and, if the system quietly took it off, puts it back. */
    override fun keepAlive() {
        val view = goal ?: return
        if (putBackPending) return
        safely("looking at the zoom", Unit) { if (!shows(view)) schedulePutBack() }
    }

    /** Switches the magnifier off at once if this engine switched it on, and stops listening to it. */
    override fun release() {
        cancelPutBack()
        budget.clear()
        goal = null
        current = ZoomSpec.IDENTITY
        if (engaged) safely("switching off", false) { magnifier.switchOff(false) }
        if (watching) safely("letting go", Unit) { magnifier.unwatch() }
        engaged = false
        watching = false
    }

    private fun switchOn(view: MagnifierMath.View, animate: Boolean): Boolean {
        if (!magnifier.isThere) return false
        if (!watching) {
            // Without it keepAlive() still notices a zoom that was undone, only later.
            watching = safely("listening", false) {
                magnifier.watch(::onMagnifierChanged)
                true
            }
        }
        goal = view
        current = view.zoom
        // Noted before asking, so a request that goes wrong half-way is still cleaned up by release().
        engaged = true
        return place(view, animate)
    }

    private fun switchOff(animate: Boolean): Boolean {
        goal = null
        current = ZoomSpec.IDENTITY
        // Nothing of ours is on. A magnification somebody else switched on is not ours to take off.
        if (!engaged) return true
        val off = magnifier.switchOff(animate)
        if (off) engaged = false
        return off
    }

    /** Asks the system for [view]. True when the magnifier ends up showing it, or the nearest to it the system allows. */
    private fun place(view: MagnifierMath.View, animate: Boolean): Boolean {
        if (magnifier.show(view, animate)) return true
        val shown = MagnifierMath.settled(magnifier.scale, magnifier.centerX, magnifier.centerY, view) ?: return false
        goal = shown
        current = shown.zoom
        return true
    }

    private fun shows(view: MagnifierMath.View): Boolean =
        MagnifierMath.shows(magnifier.scale, magnifier.centerX, magnifier.centerY, view)

    /** Called for every change of the magnifier, this engine's own and the system's. */
    private fun onMagnifierChanged(scale: Float, centerX: Float, centerY: Float) {
        // No zoom wanted: whatever changed is not ours to put back.
        val view = goal ?: return
        // Our own request coming back, or only the magnified area changed.
        if (MagnifierMath.shows(scale, centerX, centerY, view)) return
        schedulePutBack()
    }

    /** Puts the zoom back a moment after the last change. At once does not work: the system undoes it again. */
    private fun schedulePutBack() {
        clock.cancel(putBackTask)
        putBackPending = true
        clock.post(putBackTask, REAPPLY_AFTER_MS)
    }

    private fun cancelPutBack() {
        clock.cancel(putBackTask)
        putBackPending = false
    }

    private fun putBack() {
        val wanted = goal ?: return
        if (shows(wanted)) return
        if (!budget.take(clock.nowMs())) {
            // keepAlive() looks again in a moment and tries once the limit allows.
            if (!waitLogged) Log.i(TAG, "the magnifier keeps being undone, waiting before putting it back again")
            waitLogged = true
            return
        }
        waitLogged = false
        // The display may have changed size, one of the reasons Android undoes a zoom: work the
        // centre out afresh.
        val size = magnifier.displaySize()
        val view = MagnifierMath.view(wanted.zoom, size.width, size.height) ?: return
        goal = view
        current = view.zoom
        noteOutcome(place(view, animate = true))
    }

    /** Remembers whether the last request worked and tells the manager when that changes [isReady]. */
    private fun noteOutcome(ok: Boolean) {
        if (!ok) {
            cancelPutBack()
            goal = null
            current = ZoomSpec.IDENTITY
        }
        if (refused == !ok) return
        refused = !ok
        Log.i(TAG, if (ok) "the magnifier works again" else "the magnifier turned a request down")
        safely("telling the manager", Unit) { onReadyChanged?.invoke() }
    }

    /** Nothing thrown by the system or by a listener may leave this engine: it would take the accessibility service down. */
    private inline fun <T> safely(what: String, otherwise: T, block: () -> T): T =
        try {
            block()
        } catch (t: Throwable) {
            Log.w(TAG, "the magnifier: $what failed", t)
            otherwise
        }

    internal companion object {
        private const val TAG = "FrameX"

        /** Shorter glides than this are shown as a jump: the system's animation always takes half a second. */
        const val ANIMATE_FROM_MS = 150L

        /** How long after the system's last change the zoom is put back. */
        const val REAPPLY_AFTER_MS = 400L
    }
}

/** The real magnifier: the one Android gives an accessibility service. */
internal class SystemMagnifier(private val service: AccessibilityService) : Magnifier {

    private var controller: MagnificationController? = null
    private var missingLogged = false
    private var onChange: ((Float, Float, Float) -> Unit)? = null

    // On Android 13 and newer the system calls a newer form of this, which passes full-screen
    // changes on to the form used here, the only one older versions have.
    private val listener = MagnificationController.OnMagnificationChangedListener { _, _, scale, centerX, centerY ->
        try {
            onChange?.invoke(scale, centerX, centerY)
        } catch (t: Throwable) {
            Log.w(TAG, "a magnifier change was not handled", t)
        }
    }

    override val isThere: Boolean get() = controller() != null

    @Suppress("DEPRECATION") // These three read the full-screen magnifier on every Android version, which is the one used here.
    override val scale: Float get() = controller()?.scale ?: 1f

    @Suppress("DEPRECATION")
    override val centerX: Float get() = controller()?.centerX ?: 0f

    @Suppress("DEPRECATION")
    override val centerY: Float get() = controller()?.centerY ?: 0f

    override fun show(view: MagnifierMath.View, animate: Boolean): Boolean {
        val c = controller() ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Api33.show(c, view, animate) else showLegacy(c, view, animate)
    }

    @Suppress("DEPRECATION") // Before Android 13 these two calls are the only way.
    private fun showLegacy(c: MagnificationController, view: MagnifierMath.View, animate: Boolean): Boolean {
        val scaled = c.setScale(view.scale, animate)
        val moved = c.setCenter(view.centerX, view.centerY, animate)
        return scaled || moved
    }

    @Suppress("DEPRECATION") // Reads the full-screen magnifier's scale, as above.
    override fun switchOff(animate: Boolean): Boolean {
        val c = controller() ?: return false
        // Always "reset", never "scale 1": from Android 14 the orange frame stays for as long as
        // magnification is switched on, whatever its scale. Older versions answer "false" when
        // there was nothing to reset, so the scale has the last word.
        return c.reset(animate) || c.scale <= 1f + ZoomSpec.EPSILON
    }

    override fun watch(onChange: (scale: Float, centerX: Float, centerY: Float) -> Unit) {
        val c = controller() ?: throw IllegalStateException("this service has no magnifier")
        this.onChange = onChange
        c.addListener(listener)
    }

    override fun unwatch() {
        onChange = null
        controller?.removeListener(listener)
    }

    /**
     * The whole display. The magnifier counts from the display's real corner, so the size apps
     * are given, which leaves out system bars, would put the centre in the wrong place.
     */
    override fun displaySize(): Magnifier.Size {
        try {
            val windows = service.getSystemService(WindowManager::class.java)
            if (windows != null) {
                val size = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Api30.displaySize(windows) else legacyDisplaySize(windows)
                if (size.width > 0 && size.height > 0) return size
            }
        } catch (t: Throwable) {
            Log.w(TAG, "cannot read the display size", t)
        }
        // Better a centre that may be a few pixels off than no zoom at all.
        val metrics = service.resources.displayMetrics
        return Magnifier.Size(metrics.widthPixels, metrics.heightPixels)
    }

    @Suppress("DEPRECATION") // Before Android 11 this is how the real size is read.
    private fun legacyDisplaySize(windows: WindowManager): Magnifier.Size {
        val real = Point()
        windows.defaultDisplay.getRealSize(real)
        return Magnifier.Size(real.x, real.y)
    }

    private fun controller(): MagnificationController? {
        controller?.let { return it }
        return try {
            service.magnificationController.also { controller = it }
        } catch (t: Throwable) {
            if (!missingLogged) {
                missingLogged = true
                Log.w(TAG, "this service has no magnifier", t)
            }
            null
        }
    }

    /** Android 11 calls, kept in a class of their own so older versions never load them. */
    @TargetApi(Build.VERSION_CODES.R)
    private object Api30 {
        fun displaySize(windows: WindowManager): Magnifier.Size {
            val bounds = windows.currentWindowMetrics.bounds
            return Magnifier.Size(bounds.width(), bounds.height())
        }
    }

    /** Android 13 calls, kept in a class of their own so older versions never load them. */
    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    private object Api33 {
        /** Scale and centre in one request, so the picture never shows one without the other. */
        fun show(c: MagnificationController, view: MagnifierMath.View, animate: Boolean): Boolean {
            val config = MagnificationConfig.Builder()
                .setMode(MagnificationConfig.MAGNIFICATION_MODE_FULLSCREEN)
                .setScale(view.scale)
                .setCenterX(view.centerX)
                .setCenterY(view.centerY)
                .build()
            return c.setMagnificationConfig(config, animate)
        }
    }

    private companion object {
        const val TAG = "FrameX"
    }
}
