package com.isa.framextv.hud

import android.view.KeyEvent
import com.isa.framextv.core.PictureKind
import com.isa.framextv.core.PictureSetting
import com.isa.framextv.core.Presets
import com.isa.framextv.core.RememberScope
import com.isa.framextv.core.Shape
import com.isa.framextv.core.SizeRange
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
internal enum class PanelRow(
    /** The projector's setting that this row changes. */
    val setting: PictureSetting? = null,
    /** True for the rows of the second page, which the row [PICTURE] opens. */
    val isPicture: Boolean = setting != null,
    /** True for the rows that close apps, a small page above the first one. */
    val isClose: Boolean = false,
) {
    CLOSE_ALL(isClose = true),
    CLOSE_APP(isClose = true),
    ZOOM, SIZE, SHAPE, MOVE, SUBTITLES, REMEMBER, PICTURE, COMPARE, RESET, OPEN_APP,

    KIND(isPicture = true),
    DOLBY(isPicture = true),
    COLOUR(PictureSetting.COLOUR),
    CONTRAST(PictureSetting.CONTRAST),
    SHARPNESS(PictureSetting.SHARPNESS),
    LASER(PictureSetting.LASER),
    PICTURE_RESET(isPicture = true);

    /** The rows of the same page, top to bottom. */
    val page: List<PanelRow> get() = entries.filter { it.isPicture == isPicture && it.isClose == isClose }
}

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

        /** The end of the repeating should the release get lost. Enough for nearly half of the Size row. */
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
 * The Size row: one scale from 50 % to 200 % in steps of one percent, with a full screen at 100 %.
 * It has one more stop, where the picture is as big as it can be with nothing cut off
 * ([SizeRange.whole], 74 % for a 2.39:1 film). It takes the place of the step next to it.
 */
internal object SizeSteps {
    private const val STEPS = 100
    private const val EDGE = 0.0005f
    private const val NEAR = 0.005f

    /** One step smaller. At the bottom nothing changes. */
    fun less(prefs: ZoomPrefs, range: SizeRange): ZoomPrefs {
        val now = sizeOf(prefs, range)
        val first = floor(now * STEPS).toInt() + 1
        val next = (first downTo first - 3).map { stop(it, range) }.first { it < now - EDGE }
        return if (canLess(prefs, range)) at(prefs, max(next, range.least)) else prefs
    }

    /** One step bigger. At the top nothing changes. */
    fun more(prefs: ZoomPrefs, range: SizeRange): ZoomPrefs {
        val now = sizeOf(prefs, range)
        val first = ceil(now * STEPS).toInt() - 1
        val next = (first..first + 3).map { stop(it, range) }.first { it > now + EDGE }
        return if (canMore(prefs, range)) at(prefs, min(next, ZoomPrefs.MAX_EXTRA)) else prefs
    }

    /** True when [less] would make it smaller. */
    fun canLess(prefs: ZoomPrefs, range: SizeRange): Boolean = sizeOf(prefs, range) > range.least + EDGE

    /** True when [more] would make it bigger. */
    fun canMore(prefs: ZoomPrefs, range: SizeRange): Boolean = sizeOf(prefs, range) < ZoomPrefs.MAX_EXTRA - EDGE

    /** The size as a percentage of a full screen. */
    fun percent(prefs: ZoomPrefs, range: SizeRange): Int = (sizeOf(prefs, range) * STEPS).roundToInt()

    /** True when the picture is as big as it can be with nothing cut off, although it does not fill the screen. */
    fun isWhole(prefs: ZoomPrefs, range: SizeRange): Boolean =
        range.whole < 1f - NEAR && abs(sizeOf(prefs, range) - range.whole) < EDGE

    /** The size on screen: no smaller than the zoom method in use can show, whatever is stored. */
    private fun sizeOf(prefs: ZoomPrefs, range: SizeRange): Float {
        val p = prefs.normalized()
        return ((range.whole + (1f - range.whole) * p.fill) * p.extra).coerceIn(range.least, ZoomPrefs.MAX_EXTRA)
    }

    // Made from a whole number each time, so a hundred steps up and down land on clean values
    // instead of collecting rounding errors.
    private fun stop(step: Int, range: SizeRange): Float {
        val even = step / STEPS.toFloat()
        return if (abs(even - range.whole) <= NEAR) range.whole else even
    }

    private fun at(prefs: ZoomPrefs, size: Float): ZoomPrefs = prefs.normalized().copy(fill = 1f, extra = size)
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

/** What OK on the picture type row changes [now] to: there are two to choose from, Dolby Vision and HDR10. */
internal fun otherKind(now: PictureKind): PictureKind =
    if (now == PictureKind.DOLBY_VISION) PictureKind.HDR10 else PictureKind.DOLBY_VISION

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
    fun reset(start: PanelRow = PanelRow.ZOOM) {
        selected = start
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
        PanelButton.OK -> confirm(state)
        PanelButton.BACK -> if (selected.isPicture) {
            // Back to the first page, where the viewer came from.
            selected = PanelRow.PICTURE
            Outcome(emptyList())
        } else {
            Outcome(stopComparing() + PanelAction.Close, closes = true)
        }
    }

    /**
     * True when [button] acts again while held on the row the viewer is on. Left and right do so
     * only on the two rows that are scales: the others go round a few values, and running through
     * those would change the picture several times a second and stop at a matter of luck.
     */
    fun repeats(button: PanelButton): Boolean = when (button) {
        PanelButton.UP, PanelButton.DOWN -> true
        PanelButton.LEFT, PanelButton.RIGHT -> selected == PanelRow.SIZE || selected == PanelRow.MOVE || selected.setting != null
        PanelButton.OK, PanelButton.BACK -> false
    }

    private fun moveBy(rows: Int): List<PanelAction> {
        val all = selected.page
        // Up from the first row leads to the rows that close apps, and down from their last one leads back.
        val next = when {
            selected == PanelRow.ZOOM && rows < 0 -> PanelRow.CLOSE_APP
            selected == PanelRow.CLOSE_APP && rows > 0 -> PanelRow.ZOOM
            else -> all[(all.indexOf(selected) + rows).coerceIn(0, all.lastIndex)]
        }
        if (next == selected) return emptyList()
        selected = next
        // Comparing belongs to its row: moving on puts the zoom back.
        return stopComparing()
    }

    private fun change(state: PanelState, forward: Boolean): PanelAction? = when (selected) {
        PanelRow.CLOSE_APP -> if (state.openCount > 1) PanelAction.PickApp(forward) else null
        PanelRow.ZOOM ->
            PanelAction.Choose(if (forward) ZoomChoices.next(state.choice) else ZoomChoices.previous(state.choice))
        PanelRow.SIZE -> prefsChange(state, if (forward) SizeSteps.more(state.prefs, state.sizes) else SizeSteps.less(state.prefs, state.sizes))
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
        PanelRow.COLOUR, PanelRow.CONTRAST, PanelRow.SHARPNESS, PanelRow.LASER -> selected.setting?.let { setting ->
            val now = state.picture[setting]?.now
            val next = now?.let { (it + if (forward) 1 else -1).coerceIn(0, setting.max) }
            if (next == null || next == now) null else PanelAction.Tune(setting, next)
        }
        PanelRow.DOLBY -> state.dolbySmooth?.let { PanelAction.PreferSmoothDolby(!it) }
        PanelRow.PICTURE, PanelRow.PICTURE_RESET, PanelRow.KIND, PanelRow.COMPARE, PanelRow.RESET, PanelRow.OPEN_APP, PanelRow.CLOSE_ALL -> null
    }

    /** Nothing is sent when a step changed nothing (the end of a scale was reached). */
    private fun prefsChange(state: PanelState, next: ZoomPrefs): PanelAction? =
        if (next == state.prefs) null else PanelAction.ChangePrefs(next)

    private fun confirm(state: PanelState): Outcome = when (selected) {
        PanelRow.CLOSE_APP -> Outcome(if (state.openCount == 0) emptyList() else listOf(PanelAction.CloseApp))
        PanelRow.CLOSE_ALL ->
            if (state.openCount == 0) Outcome(emptyList())
            else Outcome(stopComparing() + PanelAction.CloseAllApps + PanelAction.Close, closes = true)
        PanelRow.COMPARE -> {
            comparing = !comparing
            Outcome(listOf(PanelAction.Compare(comparing)))
        }
        PanelRow.PICTURE -> {
            selected = PanelRow.KIND.page.first()
            Outcome(emptyList())
        }
        // One press does it all: the choice is made, and the app on screen starts again with it.
        PanelRow.KIND -> state.kind?.let { Outcome(listOf(PanelAction.SwitchKind(otherKind(it)), PanelAction.Close), closes = true) }
            ?: Outcome(emptyList())
        PanelRow.RESET -> Outcome(if (state.isDefault) emptyList() else listOf(PanelAction.Reset))
        PanelRow.PICTURE_RESET -> Outcome(if (state.isPictureDefault) emptyList() else listOf(PanelAction.ResetPicture))
        // Opening the app ends the panel's job, so the host is told both.
        PanelRow.OPEN_APP -> Outcome(listOf(PanelAction.OpenApp, PanelAction.Close), closes = true)
        // On the rows with a value, left and right change it and OK does nothing: a viewer who
        // presses OK to "confirm" must not change what they just set.
        else -> Outcome(emptyList())
    }
}
