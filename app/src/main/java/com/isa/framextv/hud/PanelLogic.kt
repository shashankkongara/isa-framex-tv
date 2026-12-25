package com.isa.framextv.hud

import android.view.KeyEvent
import com.isa.framextv.core.Presets
import com.isa.framextv.core.RememberScope
import com.isa.framextv.core.Shape
import com.isa.framextv.core.ZoomChoice
import com.isa.framextv.core.ZoomPrefs
import com.isa.framextv.service.KeyFlow
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Everything in this file is plain logic: which button does what, and how each row's value steps.
// It uses nothing of Android but key code numbers, so the unit tests can run it as it is.

/** The rows of the quick panel the viewer can stop on, top to bottom. */
internal enum class PanelRow { ZOOM, SIZE, SHAPE, MOVE, SUBTITLES, REMEMBER, COMPARE, OPEN_APP }

/** What a remote button means to the panel. */
internal enum class PanelButton {
    UP,
    DOWN,
    LEFT,
    RIGHT,
    OK,
    BACK;

    companion object {
        /** The meaning of the key [keyCode], or null for keys the panel leaves alone (volume, play, home). */
        fun of(keyCode: Int): PanelButton? = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> UP
            KeyEvent.KEYCODE_DPAD_DOWN -> DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> RIGHT
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A -> OK
            // A game controller's B is its Back: the system only turns it into Back for an app
            // that ignores it, and never for a service that reads buttons the way this app does.
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_BUTTON_B -> BACK
            else -> null
        }
    }
}

/**
 * Decides which button events the panel keeps from the app in front.
 *
 * An app must never see half a press. So once the panel has taken a button going down, it also
 * takes that button's repeats and its release, even when the panel has closed in between (the Back
 * press that closes it is the usual case).
 *
 * A press is known by its key and the moment the button went down, which Android stamps on its
 * events. So a press whose release never arrived here is not mistaken for a later one. The
 * exception is a remote that repeats a held button by itself: Android 12 stamps each of those
 * repeats as a new press, and only the short time since the last one tells (as in [KeyFlow]).
 *
 * Only the first event of a press acts. Android sends no repeats of a button a service keeps, so
 * the panel repeats held arrows by itself ([HoldRepeat]), and repeats that do come are ignored.
 */
internal class KeyGate {

    /** What to do with one event: keep it from the app or not, and the press to act on, if any. */
    data class Verdict(val consumed: Boolean, val press: PanelButton?)

    /** A press being kept from the app: when its button went down, and when its last event came. */
    private class Held(val downTime: Long, val lastMs: Long)

    /** The presses being kept from the app, by key code. */
    private val held = HashMap<Int, Held>()

    /**
     * Judges one event, given as the numbers of an Android KeyEvent: its action, key code, repeat
     * count, down time and event time. [showing] says whether the panel is on screen right now.
     */
    fun judge(
        action: Int,
        keyCode: Int,
        repeatCount: Int,
        downTime: Long,
        eventTime: Long,
        showing: Boolean,
    ): Verdict = when (action) {
        KeyEvent.ACTION_DOWN -> down(keyCode, repeatCount, downTime, eventTime, showing)
        KeyEvent.ACTION_UP -> if (held.remove(keyCode)?.downTime == downTime) TAKEN else PASS
        else -> PASS
    }

    /**
     * Forgets every press. For when the panel opens: the release of the press that closed it last
     * time may never have come here, and the next press of that button must count.
     */
    fun reset() = held.clear()

    private fun down(keyCode: Int, repeatCount: Int, downTime: Long, eventTime: Long, showing: Boolean): Verdict {
        val before = held[keyCode]
        val stillHeld = before != null &&
            (before.downTime == downTime || (repeatCount == 0 && eventTime - before.lastMs < KeyFlow.HELD_GAP_MS))
        if (!showing && !stillHeld) {
            // Not the rest of a press the panel took, so not the panel's.
            held.remove(keyCode)
            return PASS
        }
        val button = PanelButton.of(keyCode) ?: return PASS
        held[keyCode] = Held(downTime, eventTime)
        // Still down from before: kept from the app, with nothing to do. That goes for a button
        // held since before the panel opened too. It was not meant for the panel (a long press is
        // the usual way to open it), so it does nothing until it is let go and pressed again.
        return if (repeatCount > 0 || stillHeld) TAKEN else Verdict(consumed = true, press = button)
    }

    companion object {
        /** Not the panel's: the app gets it. */
        val PASS = Verdict(consumed = false, press = null)

        /** Kept from the app, with nothing more to do. */
        val TAKEN = Verdict(consumed = true, press = null)
    }
}

/**
 * Says when a held arrow acts again. Android repeats a held button only for apps, never for a
 * service that keeps the button, so the panel has to count the time itself. Pure logic: the
 * caller passes the time in and calls [step] when the clock reaches [nextMs].
 */
internal class HoldRepeat {

    /** The button that is repeating, or null. */
    var button: PanelButton? = null
        private set

    /** When [step] must be called; has no meaning while [button] is null. */
    var nextMs = 0L
        private set

    private var keyCode = 0
    private var endMs = 0L

    /** The key [keyCode], which means [button], went down at [nowMs] and is to repeat while held. */
    fun start(keyCode: Int, button: PanelButton, nowMs: Long) {
        this.keyCode = keyCode
        this.button = button
        nextMs = nowMs + FIRST_AFTER_MS
        endMs = nowMs + LONGEST_MS
    }

    /** An event of [keyCode] came: its release, or another key going down, ends the repeating. */
    fun onEvent(keyCode: Int, isUp: Boolean) {
        if (isUp == (keyCode == this.keyCode)) stop()
    }

    /** The button to act on at [nowMs], or null when it is too early or the repeating is over. */
    fun step(nowMs: Long): PanelButton? {
        val held = button ?: return null
        if (nowMs < nextMs) return null
        if (nowMs >= endMs) {
            stop()
            return null
        }
        nextMs = nowMs + EVERY_MS
        return held
    }

    /** Ends the repeating. */
    fun stop() {
        button = null
    }

    companion object {
        /** How long an arrow is held before it acts again. Longer than the long press that may close the panel. */
        const val FIRST_AFTER_MS = 500L

        /** The time between two steps after that. */
        const val EVERY_MS = 100L

        /** The end of the repeating should the release get lost. Enough for the whole Size row. */
        const val LONGEST_MS = 7_000L
    }
}

/** Steps along a row of evenly spaced values, treating a value a hair off a step as on it. */
private object Steps {
    private const val NEAR = 0.001

    /** The first whole step above [units]. */
    fun above(units: Double): Int = floor(units + NEAR).toInt() + 1

    /** The first whole step below [units]. */
    fun below(units: Double): Int = ceil(units - NEAR).toInt() - 1

    /** The neighbour of [current] in [all], going round at the ends. */
    fun <T> around(all: List<T>, current: T, forward: Boolean): T =
        all[Math.floorMod(all.indexOf(current) + if (forward) 1 else -1, all.size)]
}

/**
 * The choices of the Zoom row, in the order left and right step through them: Off, Auto, then the
 * presets. The shape of most cinema films is next to Auto, and so one press away where the app
 * cannot find the bars by itself; the shapes of series and other films follow, the rare ones last.
 */
internal object ZoomChoices {

    /** Every shape of [Presets.ASPECTS], the ones needed most often first. */
    private val SHAPES: List<Float> =
        listOf(Presets.CINEMA, 2.0f, 1.85f, 2.2f, 2.35f, 2.76f, Presets.FOUR_THREE, Presets.SIXTEEN_NINE)

    val ALL: List<ZoomChoice> =
        listOf<ZoomChoice>(ZoomChoice.Off, ZoomChoice.Auto) + SHAPES.map { ZoomChoice.Aspect(it) }

    /** Two shapes closer than this are the same preset (a stored shape may have lost a digit). */
    private const val SAME = 0.005f

    /** The choice after [current]; after the last one it starts again at Off. */
    fun next(current: ZoomChoice): ZoomChoice {
        val at = indexOf(current)
        if (at >= 0) return ALL[(at + 1) % ALL.size]
        // A shape that is none of the presets (set some other way) has no place in the row. Its
        // neighbours are the presets closest in width: right goes to the next wider one.
        val aspect = (current as? ZoomChoice.Aspect)?.aspect ?: return ALL.first()
        return Presets.ASPECTS.firstOrNull { it > aspect }?.let { ZoomChoice.Aspect(it) } ?: ALL.first()
    }

    /** The choice before [current]; before Off comes the last preset. */
    fun previous(current: ZoomChoice): ZoomChoice {
        val at = indexOf(current)
        if (at >= 0) return ALL[(at - 1 + ALL.size) % ALL.size]
        val aspect = (current as? ZoomChoice.Aspect)?.aspect ?: return ALL.last()
        return Presets.ASPECTS.lastOrNull { it < aspect }?.let { ZoomChoice.Aspect(it) } ?: ZoomChoice.Auto
    }

    private fun indexOf(choice: ZoomChoice): Int = when (choice) {
        ZoomChoice.Off -> 0
        ZoomChoice.Auto -> 1
        is ZoomChoice.Aspect -> ALL.indexOfFirst { it is ZoomChoice.Aspect && abs(it.aspect - choice.aspect) < SAME }
    }
}

/**
 * The Size row. To the viewer it is one scale from 0 % to 200 % with "full fill" at 100 %. Below
 * 100 % it is [ZoomPrefs.fill] in tenths (how far from "nothing lost" to "screen full"); above
 * 100 % it is [ZoomPrefs.extra] in steps of 0.02 (zoom on top of a full screen).
 */
internal object SizeSteps {
    private const val FILL_STEPS = 10
    private const val EXTRA_STEPS = 50
    private const val EDGE = 0.0005f
    private val MOST_EXTRA_STEPS = ((ZoomPrefs.MAX_EXTRA - 1f) * EXTRA_STEPS).roundToInt()

    /** One step smaller: extra comes off first, then fill. At the bottom nothing changes. */
    fun less(prefs: ZoomPrefs): ZoomPrefs {
        val p = prefs.normalized()
        return when {
            p.extra > 1f + EDGE -> p.copy(extra = extraAt(max(0, Steps.below((p.extra - 1.0) * EXTRA_STEPS))))
            p.fill > EDGE -> p.copy(extra = 1f, fill = fillAt(max(0, Steps.below(p.fill.toDouble() * FILL_STEPS))))
            else -> p.copy(extra = 1f, fill = 0f)
        }
    }

    /** One step bigger: fill goes up to full first, then extra. At the top nothing changes. */
    fun more(prefs: ZoomPrefs): ZoomPrefs {
        val p = prefs.normalized()
        return when {
            p.fill < 1f - EDGE -> p.copy(fill = fillAt(min(FILL_STEPS, Steps.above(p.fill.toDouble() * FILL_STEPS))))
            p.extra < ZoomPrefs.MAX_EXTRA - EDGE ->
                p.copy(fill = 1f, extra = extraAt(min(MOST_EXTRA_STEPS, Steps.above((p.extra - 1.0) * EXTRA_STEPS))))
            else -> p.copy(fill = 1f, extra = ZoomPrefs.MAX_EXTRA)
        }
    }

    /** True when [less] would make it smaller. */
    fun canLess(prefs: ZoomPrefs): Boolean = prefs.normalized().let { it.extra > 1f + EDGE || it.fill > EDGE }

    /** True when [more] would make it bigger. */
    fun canMore(prefs: ZoomPrefs): Boolean =
        prefs.normalized().let { it.fill < 1f - EDGE || it.extra < ZoomPrefs.MAX_EXTRA - EDGE }

    /** The size as a percentage of full fill: 50 for half fill, 100 for full, 110 for full and a tenth extra. */
    fun percent(prefs: ZoomPrefs): Int = prefs.normalized().let { (it.fill * it.extra * 100f).roundToInt() }

    // Made from whole numbers each time, so a hundred steps up and down land on clean values
    // instead of collecting rounding errors.
    private fun fillAt(step: Int): Float = step / FILL_STEPS.toFloat()

    private fun extraAt(step: Int): Float = (EXTRA_STEPS + step) / EXTRA_STEPS.toFloat()
}

/**
 * The Move picture row: [ZoomPrefs.shiftY] in tenths, from -1 to 1.
 *
 * Mind the direction. A shift above 0 moves the view down the frame, which shows more of what is
 * below the picture, so on the wall the picture moves up. The row is named for what the viewer
 * sees: "up" here always means the picture goes up.
 */
internal object MoveSteps {
    private const val STEPS = 10
    private const val EDGE = 0.0005f

    /** The picture one step higher on the wall. At the top nothing changes. */
    fun up(prefs: ZoomPrefs): ZoomPrefs {
        val p = prefs.normalized()
        return p.copy(shiftY = min(STEPS, Steps.above(p.shiftY.toDouble() * STEPS)) / STEPS.toFloat())
    }

    /** The picture one step lower on the wall. At the bottom nothing changes. */
    fun down(prefs: ZoomPrefs): ZoomPrefs {
        val p = prefs.normalized()
        return p.copy(shiftY = max(-STEPS, Steps.below(p.shiftY.toDouble() * STEPS)) / STEPS.toFloat())
    }

    /** True when [up] would move it. */
    fun canUp(prefs: ZoomPrefs): Boolean = prefs.normalized().shiftY < 1f - EDGE

    /** True when [down] would move it. */
    fun canDown(prefs: ZoomPrefs): Boolean = prefs.normalized().shiftY > -1f + EDGE

    /** How far the picture is moved, in percent: above 0 it sits higher, below 0 lower, 0 is the centre. */
    fun percent(prefs: ZoomPrefs): Int = (prefs.normalized().shiftY * 100f).roundToInt()
}

/**
 * What the viewer is doing in the panel: the row they are on and whether they are comparing. It
 * turns button presses into the actions the host is told.
 */
internal class PanelSession {

    /** What one press leads to: [actions] for the host, in order, and whether the panel then closes. */
    data class Outcome(val actions: List<PanelAction>, val closes: Boolean = false)

    /** The row the viewer is on. */
    var selected: PanelRow = PanelRow.ZOOM
        private set

    /** True while the picture is shown as it came, because the viewer asked to compare. */
    var comparing: Boolean = false
        private set

    /** Back to how a newly opened panel starts. Tells the host nothing. */
    fun reset() {
        selected = PanelRow.ZOOM
        comparing = false
    }

    /** Ends a comparison, if one is on. Returns what the host must be told about it. */
    fun stopComparing(): List<PanelAction> {
        if (!comparing) return emptyList()
        comparing = false
        return listOf(PanelAction.Compare(false))
    }

    /** One press of [button] while the host's state is [state]. */
    fun press(button: PanelButton, state: PanelState): Outcome = when (button) {
        PanelButton.UP -> Outcome(moveBy(-1))
        PanelButton.DOWN -> Outcome(moveBy(1))
        PanelButton.LEFT -> Outcome(listOfNotNull(change(state, forward = false)))
        PanelButton.RIGHT -> Outcome(listOfNotNull(change(state, forward = true)))
        PanelButton.OK -> confirm()
        PanelButton.BACK -> Outcome(stopComparing() + PanelAction.Close, closes = true)
    }

    /**
     * True when [button] acts again while held on the row the viewer is on. Left and right do so
     * only on the two rows that are scales: the others go round a few values, and running through
     * those would change the picture several times a second and stop at a matter of luck.
     */
    fun repeats(button: PanelButton): Boolean = when (button) {
        PanelButton.UP, PanelButton.DOWN -> true
        PanelButton.LEFT, PanelButton.RIGHT -> selected == PanelRow.SIZE || selected == PanelRow.MOVE
        PanelButton.OK, PanelButton.BACK -> false
    }

    private fun moveBy(rows: Int): List<PanelAction> {
        val all = PanelRow.entries
        val next = all[(selected.ordinal + rows).coerceIn(0, all.lastIndex)]
        if (next == selected) return emptyList()
        selected = next
        // Comparing belongs to its row: moving on puts the zoom back.
        return stopComparing()
    }

    private fun change(state: PanelState, forward: Boolean): PanelAction? = when (selected) {
        PanelRow.ZOOM ->
            PanelAction.Choose(if (forward) ZoomChoices.next(state.choice) else ZoomChoices.previous(state.choice))
        PanelRow.SIZE -> prefsChange(state, if (forward) SizeSteps.more(state.prefs) else SizeSteps.less(state.prefs))
        PanelRow.SHAPE ->
            if (state.canStretch) {
                prefsChange(state, state.prefs.copy(shape = Steps.around(Shape.entries, state.prefs.shape, forward)))
            } else {
                null
            }
        PanelRow.MOVE -> prefsChange(state, if (forward) MoveSteps.up(state.prefs) else MoveSteps.down(state.prefs))
        PanelRow.SUBTITLES -> prefsChange(state, state.prefs.copy(keepSubtitles = !state.prefs.keepSubtitles))
        PanelRow.REMEMBER ->
            PanelAction.Remember(Steps.around(RememberScope.entries, state.remember, forward))
        PanelRow.COMPARE, PanelRow.OPEN_APP -> null
    }

    /** Nothing is sent when a step changed nothing (the end of a scale was reached). */
    private fun prefsChange(state: PanelState, next: ZoomPrefs): PanelAction? =
        if (next == state.prefs) null else PanelAction.ChangePrefs(next)

    private fun confirm(): Outcome = when (selected) {
        PanelRow.COMPARE -> {
            comparing = !comparing
            Outcome(listOf(PanelAction.Compare(comparing)))
        }
        // Opening the app ends the panel's job, so the host is told both.
        PanelRow.OPEN_APP -> Outcome(listOf(PanelAction.OpenApp, PanelAction.Close), closes = true)
        // On the rows with a value, left and right change it and OK does nothing: a viewer who
        // presses OK to "confirm" must not change what they just set.
        else -> Outcome(emptyList())
    }
}
