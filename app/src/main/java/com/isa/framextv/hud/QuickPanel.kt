package com.isa.framextv.hud

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import com.isa.framextv.core.ZoomSpec

/**
 * The on-screen quick panel: a small list the viewer steers with the remote's arrows while the
 * video keeps playing behind it.
 *
 * It is an accessibility overlay that never takes focus; the service passes it the remote's buttons
 * through [onKey]. Main thread only.
 *
 * Up and down move between the rows, left and right change the row's value, OK works the Compare
 * and Open rows, and Back closes. Closing means telling the host [PanelAction.Close]; the host then
 * calls [hide]. The panel also closes by itself after fifteen seconds without a button.
 *
 * The window is added in [show] and removed in [hide]; nothing is left on screen, and no timer is
 * left running, while the panel is hidden. Call [hide] before the service goes away.
 */
class QuickPanel(private val service: AccessibilityService, private val host: PanelHost) {

    private val handler = Handler(Looper.getMainLooper())
    private val overlay = CornerOverlay(service, WINDOW_NAME)
    private val words = ResourceWords(service)
    private val session = PanelSession()
    private val gate = KeyGate()
    private val hold = HoldRepeat()
    private val holdStep = Runnable { guarded("panel hold") { repeatHeld() } }
    private val idleClose = Runnable { guarded("panel idle close") { closeUnasked() } }

    /** The card on screen, or null while the panel is hidden. */
    private var card: PanelCard? = null

    /** The zoom in the last state the host gave, to notice when it changes. */
    private var stateZoom: ZoomSpec? = null

    /** True while the panel is on screen. */
    val isShowing: Boolean get() = card != null

    /**
     * Puts the panel on screen with the first row selected. When it is on screen already, it is
     * only drawn again and given another fifteen seconds. Does nothing, apart from a line in the
     * log, when the system will not add the window (the service is not connected).
     */
    fun show() {
        guarded("panel show") {
            if (card != null) {
                restartIdleCountdown()
                redraw()
                return
            }
            val state = host.panelState()
            session.reset(if (state.closeFirst) PanelRow.CLOSE_APP else PanelRow.ZOOM)
            gate.reset()
            // The state is the host's word on the zoom at this moment. It counts also when the
            // service said something else earlier: a zoom can change with nobody telling the panel.
            overlay.screenIsAt(state.screenZoom)
            stateZoom = state.screenZoom
            val fresh = PanelCard(service)
            fresh.draw(PanelWriter.write(state, session.selected, session.comparing, words))
            if (!overlay.put(fresh.view, fresh.width)) return
            card = fresh
            restartIdleCountdown()
        }
    }

    /**
     * Takes the panel off the screen at once and stops its timer. Safe at any time, also when
     * the panel is not showing and from inside [PanelHost.onPanelAction]. If the viewer was
     * comparing, the host is told [PanelAction.Compare] with false so the zoom comes back.
     */
    fun hide() {
        guarded("panel hide") {
            if (card == null) return
            card = null
            handler.removeCallbacks(idleClose)
            stopHold()
            overlay.take()
            stateZoom = null
            // Everything of the panel's own is put away before the host hears of it, so the host
            // may show the panel again from inside this call.
            val farewell = session.stopComparing()
            session.reset()
            send(farewell)
        }
    }

    /**
     * Gives the panel one button event. Returns true when the panel used it (the service then
     * keeps it from the app).
     *
     * The arrows, OK (also Enter, and A on a game controller) and Back (also Escape, and B on a
     * game controller) are the panel's while it is showing; every other button is left alone.
     * A button acts when it goes down. A held arrow acts again and again where that helps (see
     * [PanelSession.repeats]), timed here because Android sends a service no repeats. A
     * button that was already down when the panel opened is kept from the app but does nothing
     * until it is pressed again.
     *
     * The release of a button the panel took is taken too, also when the panel has closed in the
     * meantime. So it is safe, and best, to pass every button event here, showing or not: while
     * hidden the answer is false at once, except for what is left of a press the panel took.
     * That keeps the app from seeing the release of the Back press that closed the panel.
     */
    fun onKey(event: KeyEvent): Boolean {
        val showing = card != null
        val verdict = guarded("panel key", KeyGate.PASS) {
            gate.judge(event.action, event.keyCode, event.repeatCount, event.downTime, event.eventTime, showing)
        }
        // Whatever goes wrong while acting on the press, the answer about who gets the event
        // stands: an app must not be handed a button the panel has already acted on.
        guarded("panel key press") {
            if (showing) restartIdleCountdown()
            hold.onEvent(event.keyCode, isUp = event.action == KeyEvent.ACTION_UP)
            if (hold.button == null || verdict.press != null) stopHold()
            verdict.press?.let {
                press(it)
                if (card != null && session.repeats(it)) {
                    hold.start(event.keyCode, it, SystemClock.uptimeMillis())
                    handler.postAtTime(holdStep, hold.nextMs)
                }
            }
        }
        return verdict.consumed
    }

    /** The host's state changed; draw it again. The selected row stays where it is. */
    fun refresh() {
        guarded("panel refresh") { redraw() }
    }

    /**
     * The zoom now on screen. The panel is zoomed along with everything else, so it uses this to
     * stay inside the visible part and to look its normal size and shape.
     *
     * Call it when a zoom is applied, with the zoom being glided to, whether the panel is showing
     * or not. The glide lasts [overMs], or the glide time in the app's settings when that is not
     * said. The panel keeps still on the wall while the picture zooms under it. The status note learns the
     * zoom from these calls too.
     */
    fun setScreenZoom(zoom: ZoomSpec, overMs: Long? = null) {
        guarded("panel zoom") { overlay.screenGlidesTo(zoom, overMs) }
    }

    private fun press(button: PanelButton) {
        val open = card ?: return
        val outcome = session.press(button, host.panelState())
        send(outcome.actions)
        if (!outcome.closes) {
            redraw()
        } else if (card === open) {
            // The host hides the panel when told to close. Should it not, the panel goes anyway:
            // left up, it would keep taking the remote's buttons from the app with nobody using it.
            hide()
        }
    }

    /** One more step for the arrow being held. */
    private fun repeatHeld() {
        val button = hold.step(SystemClock.uptimeMillis()) ?: return
        // Booked first. Should the press close the panel, hide() takes it back.
        handler.postAtTime(holdStep, hold.nextMs)
        restartIdleCountdown()
        press(button)
    }

    private fun stopHold() {
        hold.stop()
        handler.removeCallbacks(holdStep)
    }

    private fun closeUnasked() {
        val open = card ?: return
        send(session.stopComparing() + PanelAction.Close)
        if (card === open) hide()
    }

    /** Tells the host each of [actions]. One that the host fails on does not stop the rest. */
    private fun send(actions: List<PanelAction>) {
        for (action in actions) {
            guarded("panel action ${action.javaClass.simpleName}") { host.onPanelAction(action) }
        }
    }

    private fun redraw() {
        val open = card ?: return
        val state = host.panelState()
        // A state with a new zoom is news about the screen too. It keeps the card in place for a
        // host that refreshes the panel without calling setScreenZoom.
        if (stateZoom?.closeTo(state.screenZoom) != true) {
            stateZoom = state.screenZoom
            overlay.screenIsAt(state.screenZoom)
        }
        open.draw(PanelWriter.write(state, session.selected, session.comparing, words))
    }

    private fun restartIdleCountdown() {
        handler.removeCallbacks(idleClose)
        handler.postDelayed(idleClose, IDLE_CLOSE_MS)
    }

    private companion object {
        /** How long the panel stays up with no button pressed. */
        const val IDLE_CLOSE_MS = 15_000L

        /** The window's name in system window lists. The viewer never sees it. */
        const val WINDOW_NAME = "FrameX panel"
    }
}

/** Reads the panel's words from the app's string resources, in the language the device is set to. */
internal class ResourceWords(private val context: Context) : Words {
    override fun say(word: Word, vararg args: Any): String = context.getString(word.resId, *args)
}
