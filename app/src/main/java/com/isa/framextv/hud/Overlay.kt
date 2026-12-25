package com.isa.framextv.hud

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.SystemClock
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.isa.framextv.core.ZoomSpec
import com.isa.framextv.data.Settings

/** The log tag the whole app writes under. */
internal const val HUD_TAG = "FrameX"

/**
 * Runs [block] and gives back its result. Anything it throws is logged and [fallback] is given
 * back instead: this package is called from the system's own callbacks (button events, timers,
 * screen frames), and an exception that got out there would take the whole service down.
 */
internal inline fun <T> guarded(what: String, fallback: T, block: () -> T): T =
    try {
        block()
    } catch (e: Exception) {
        Log.w(HUD_TAG, "$what failed", e)
        fallback
    }

/** [guarded] for work that gives nothing back. */
internal inline fun guarded(what: String, block: () -> Unit) = guarded(what, Unit, block)

/**
 * There is one screen, so one record of its zoom serves the panel and the note alike. It reads
 * the clock the zoom engine times its glides by.
 */
private val screenZoom = ScreenZoom { SystemClock.uptimeMillis() }

/**
 * One thing drawn over the film: a see-through window the size of the screen with one view in it,
 * held in the top right corner of what the viewer sees.
 *
 * The window is of the kind only an accessibility service may add. It can never take focus or
 * touches, so the app underneath carries on as if it were not there. The whole screen is zoomed,
 * this window with it, so the view is drawn smaller and further in by just as much as the zoom
 * will blow it up and push it out; while the zoom glides, it is moved frame by frame to stay still
 * on the wall.
 *
 * The window exists only while there is something in it. A window left up over the film is one
 * more layer for the TV to blend into every frame of video, so it is removed when not needed, not
 * just emptied. Main thread only.
 */
internal class CornerOverlay(private val service: AccessibilityService, private val name: String) {

    private val frames = FrameTicker { settle() }
    private val onZoomNews: () -> Unit = { settle() }
    private val onLayout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }

    private var sheet: FrameLayout? = null
    private var content: View? = null

    /**
     * Puts [view] on screen, [width] pixels wide (or as wide as it needs, for WRAP_CONTENT).
     * Returns false when the system refused, for example because the service is not connected.
     * Whatever was up before is taken off first.
     */
    fun put(view: View, width: Int): Boolean {
        take()
        val fresh = FrameLayout(service)
        fresh.addView(
            view,
            FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.RIGHT),
        )
        // Nothing here can be focused or clicked. Screen readers, and this app's own reading of
        // the screen, should find the app underneath and not this sheet.
        fresh.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        // The view's size is known only once it is laid out, and layout runs before drawing: placed
        // from here, it never shows in the wrong spot, not even in its first frame.
        view.addOnLayoutChangeListener(onLayout)
        fresh.addOnLayoutChangeListener(onLayout)
        try {
            val manager = windowManager() ?: return false
            manager.addView(fresh, windowParams())
        } catch (e: RuntimeException) {
            Log.w(HUD_TAG, "cannot add the $name window", e)
            return false
        }
        sheet = fresh
        content = view
        screenZoom.watch(onZoomNews)
        settle()
        return true
    }

    /** Takes the window off the screen at once. Safe to call when there is none. */
    fun take() {
        val gone = sheet ?: return
        sheet = null
        content = null
        screenZoom.unwatch(onZoomNews)
        frames.cancel()
        try {
            // "Immediate" so that the window is truly gone when this returns and another can be
            // put up in the same breath.
            windowManager()?.removeViewImmediate(gone)
        } catch (e: RuntimeException) {
            Log.w(HUD_TAG, "cannot remove the $name window", e)
        }
    }

    /** The service says the screen starts gliding to [zoom] now, for [overMs] or else for as long as the settings say. */
    fun screenGlidesTo(zoom: ZoomSpec, overMs: Long? = null) = screenZoom.glidesTo(zoom, overMs ?: glideMs())

    /** The host's state says [zoom] is on screen, with no word on since when (see [ScreenZoom.isAt]). */
    fun screenIsAt(zoom: ZoomSpec) = screenZoom.isAt(zoom, glideMs())

    // The service is expected to glide the zoom for as long as the settings say. Read each time,
    // because the viewer can change it while the service runs.
    private fun glideMs(): Long = Settings.get(service).glideMs

    /** Puts the view where it belongs now, and comes back every frame for as long as the zoom glides. */
    private fun settle() {
        // Asked before placing, not after. A glide that ends between the two would otherwise count
        // as over without its last step ever being placed, and the view would stay a hair off.
        val moving = screenZoom.isMoving()
        place()
        if (moving && sheet != null) frames.request()
    }

    private fun place() {
        val view = content ?: return
        val frame = sheet ?: return
        // Before the first layout the sizes are not known yet; the layout listener comes back.
        if (view.width == 0 || view.height == 0 || frame.width == 0 || frame.height == 0) return
        val spot = OverlayPlacement.topRight(screenZoom.now(), frame.width, frame.height, view.width, view.height)
        // Scaling around the top right corner keeps that corner exactly where the move puts it.
        view.pivotX = view.width.toFloat()
        view.pivotY = 0f
        view.scaleX = spot.scaleX
        view.scaleY = spot.scaleY
        view.translationX = spot.right - view.right
        view.translationY = spot.top - view.top
    }

    // Asked for each time: the service's own window manager is the one that carries the token an
    // accessibility overlay needs, and the service hands out the same one every time.
    private fun windowManager(): WindowManager? = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager

    private fun windowParams(): WindowManager.LayoutParams {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        )
        params.gravity = Gravity.TOP or Gravity.LEFT
        params.title = name
        // The placement sums count in pixels of the whole screen, so the window has to cover all
        // of it, also where a cut-out or a system bar would otherwise push it in.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.fitInsetsTypes = 0
        }
        return params
    }
}

/**
 * Calls [onFrame] once for the next screen frame each time it is asked to. Used for changes that
 * must keep step with the screen: following a gliding zoom, fading. Main thread only.
 */
internal class FrameTicker(private val onFrame: () -> Unit) : Choreographer.FrameCallback {

    private var choreographer: Choreographer? = null
    private var waiting = false

    /** Asks for one call at the next frame. Asking again before it comes changes nothing. */
    fun request() {
        if (waiting) return
        val frames = choreographer ?: Choreographer.getInstance().also { choreographer = it }
        frames.postFrameCallback(this)
        waiting = true
    }

    /** Drops a call that was asked for and has not come yet. */
    fun cancel() {
        if (!waiting) return
        waiting = false
        choreographer?.removeFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        waiting = false
        guarded("overlay frame") { onFrame() }
    }
}

/** A line of text for the overlays: one line, cut with an ellipsis when too long, in the given size and colour. */
internal fun hudLine(context: Context, sizeRes: Int, colorRes: Int): TextView =
    TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(sizeRes))
        setTextColor(context.getColor(colorRes))
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        // Lines of known height, so the card's height can be planned to fit the screen.
        includeFontPadding = false
    }
