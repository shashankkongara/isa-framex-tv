package com.isa.framextv.hud

import com.isa.framextv.R
import com.isa.framextv.core.PictureKind
import com.isa.framextv.core.PictureRect
import com.isa.framextv.core.Presets
import com.isa.framextv.core.RememberScope
import com.isa.framextv.core.Shape
import com.isa.framextv.core.ZoomChoice
import com.isa.framextv.core.ZoomMath
import com.isa.framextv.core.ZoomPrefs

/** Every phrase the panel can show, with the string resource that holds its words. */
internal enum class Word(val resId: Int) {
    APP_NAME(R.string.app_name),

    ROW_CLOSE_ALL(R.string.hud_row_close_all),
    ROW_CLOSE_APP(R.string.hud_row_close_app),
    HINT_CLOSE_ALL(R.string.hud_hint_close_all),
    HINT_CLOSE_APP(R.string.hud_hint_close_app),
    HINT_CLOSE_NONE(R.string.hud_hint_close_none),
    ROW_ZOOM(R.string.hud_row_zoom),
    ROW_SIZE(R.string.hud_row_size),
    ROW_SHAPE(R.string.hud_row_shape),
    ROW_MOVE(R.string.hud_row_move),
    ROW_SUBTITLES(R.string.hud_row_subtitles),
    ROW_REMEMBER(R.string.hud_row_remember),
    ROW_COMPARE(R.string.hud_row_compare),
    ROW_KIND(R.string.hud_row_kind),
    ROW_DOLBY(R.string.hud_row_dolby),
    DOLBY_SMOOTH(R.string.hud_dolby_smooth),
    DOLBY_EVEN(R.string.hud_dolby_even),
    HINT_DOLBY_SMOOTH(R.string.hud_hint_dolby_smooth),
    HINT_DOLBY_EVEN(R.string.hud_hint_dolby_even),
    HINT_DOLBY_NONE(R.string.hud_hint_dolby_none),
    ROW_PICTURE(R.string.hud_row_picture),
    ROW_COLOUR(R.string.hud_row_colour),
    ROW_CONTRAST(R.string.hud_row_contrast),
    ROW_SHARPNESS(R.string.hud_row_sharpness),
    ROW_LASER(R.string.hud_row_laser),
    HINT_PICTURE_RESET(R.string.hud_hint_picture_reset),
    HINT_PICTURE(R.string.hud_hint_picture),
    HINT_TUNE(R.string.hud_hint_tune),
    ROW_RESET(R.string.hud_row_reset),
    ROW_OPEN_APP(R.string.hud_row_open_app),

    ZOOM_OFF(R.string.hud_zoom_off),
    ZOOM_AUTO(R.string.hud_zoom_auto),
    PERCENT(R.string.hud_percent),
    SHAPE_CROP(R.string.hud_shape_crop),
    SHAPE_BALANCED(R.string.hud_shape_balanced),
    SHAPE_STRETCH(R.string.hud_shape_stretch),
    MOVE_CENTRE(R.string.hud_move_centre),
    MOVE_UP(R.string.hud_move_up),
    MOVE_DOWN(R.string.hud_move_down),
    SWITCH_ON(R.string.hud_switch_on),
    SWITCH_OFF(R.string.hud_switch_off),
    REMEMBER_TITLE(R.string.hud_remember_title),
    REMEMBER_APP(R.string.hud_remember_app),
    REMEMBER_NONE(R.string.hud_remember_none),
    COMPARE_ORIGINAL(R.string.hud_compare_original),

    NO_ZOOM(R.string.hud_no_zoom),
    ZOOM_OF_SHAPE(R.string.hud_zoom_of_shape),
    BARS_FOUND(R.string.hud_bars_found),
    NO_BARS(R.string.hud_no_bars),

    HINT_CHANGE(R.string.hud_hint_change),
    HINT_ZOOM(R.string.hud_hint_zoom),
    HINT_SIZE_WHOLE(R.string.hud_hint_size_whole),
    HINT_COMPARE(R.string.hud_hint_compare),
    HINT_COMPARE_END(R.string.hud_hint_compare_end),
    KIND_DOLBY(R.string.kind_dolby),
    KIND_HDR10(R.string.kind_hdr10),
    KIND_SDR(R.string.kind_sdr),
    KIND_UNKNOWN(R.string.hud_kind_unknown),
    HINT_KIND(R.string.hud_hint_kind),
    HINT_KIND_RESTARTS(R.string.hud_hint_kind_restarts),
    HINT_KIND_NONE(R.string.hud_hint_kind_none),
    HINT_RESET(R.string.hud_hint_reset),
    HINT_RESET_DONE(R.string.hud_hint_reset_done),
    HINT_OPEN_APP(R.string.hud_hint_open_app),
    HINT_CROP_ONLY(R.string.hud_hint_crop_only),
    HINT_CROP_ONLY_NAMED(R.string.hud_hint_crop_only_named),

    QUALITY_4K(R.string.hud_quality_4k),
    QUALITY_QHD(R.string.hud_quality_qhd),
    QUALITY_FULL_HD(R.string.hud_quality_full_hd),
    QUALITY_HD(R.string.hud_quality_hd),
    QUALITY_SD(R.string.hud_quality_sd),
    QUALITY_DOLBY_VISION(R.string.hud_quality_dolby_vision),
    QUALITY_HDR10_PLUS(R.string.hud_quality_hdr10_plus),
    QUALITY_HDR(R.string.hud_quality_hdr),
    QUALITY_FPS(R.string.hud_quality_fps),
    QUALITY_MBITS(R.string.hud_quality_mbits),
    QUALITY_STEADY(R.string.hud_quality_steady),
    QUALITY_UNEVEN(R.string.hud_quality_uneven),
    QUALITY_NOTE(R.string.hud_quality_note),
}

/** Gives the words for a [Word]. On the device they come from string resources; tests bring their own. */
internal interface Words {
    /** The phrase for [word], with [args] put in where it has gaps. */
    fun say(word: Word, vararg args: Any): String
}

/** What is drawn beside a row's value, so that it can be told at a glance and not only read. */
internal sealed class Gauge {
    /** A scale. [at] is where the value stands and [home] where it stands untouched, both from 0 to 1. */
    data class Scale(val at: Float, val home: Float) : Gauge()

    /** Something that is on or off. */
    data class Switch(val on: Boolean) : Gauge()
}

/** One row of the panel as text, ready to draw. */
internal data class RowText(
    val row: PanelRow,
    val label: String,
    /** The row's value, or null for a row that has none to show. */
    val value: String?,
    /** True for the row the viewer is on. */
    val selected: Boolean,
    /** False for a row that cannot be used right now. It is drawn faded. */
    val available: Boolean,
    /** True when the left button would change the value (an arrow is drawn while selected). */
    val canGoLeft: Boolean,
    /** True when the right button would change the value. */
    val canGoRight: Boolean,
    val gauge: Gauge? = null,
    /** True when OK does something here. An "OK" key is drawn while selected. */
    val takesOk: Boolean = false,
)

/** The whole panel as text, ready to draw. A line that is null is left out. */
internal data class PanelText(
    val appName: String?,
    val title: String?,
    /** The zoom on screen: "2.39:1 · 134%" or "No zoom". */
    val zoom: String,
    /** What detection sees: "Bars found: 2.39:1", "No bars found", or null when it sees nothing or a zoom is on. */
    val detection: String?,
    val rows: List<RowText>,
    val footer: String,
    /** True when [footer] is the host's notice, false when it is the panel's own key hint. */
    val footerIsNotice: Boolean,
    /** How good the picture is that the app sends, and one line more about that. */
    val quality: String? = null,
    val qualityNote: String? = null,
    /**
     * Where the film lies on the screen, with the screen as 0 to 1 both ways: beyond that it is cut
     * off, and inside of it there are bars. Null when nobody knows.
     */
    val film: PictureRect? = null,
)

private val WHITESPACE = Regex("\\s+")

/** [text] on one line with tidy spaces, or null when there is nothing to show. */
internal fun oneLine(text: String?): String? = text?.replace(WHITESPACE, " ")?.trim()?.takeIf { it.isNotEmpty() }

/** The quality line in two parts: what the picture is ("4K Dolby Vision"), and the numbers after it, if any. */
internal fun qualityParts(line: String): Pair<String, String?> =
    line.substringBefore(QUALITY_GAP) to line.substringAfter(QUALITY_GAP, "").takeIf { it.isNotEmpty() }

/** What [QualityWriter] puts between the parts of its line. */
internal const val QUALITY_GAP = " · "

/** Puts a [PanelState] into words. Plain logic, so the labels can be unit tested. */
internal object PanelWriter {

    private val OK_ROWS = setOf(PanelRow.CLOSE_ALL, PanelRow.CLOSE_APP, PanelRow.PICTURE, PanelRow.COMPARE, PanelRow.RESET, PanelRow.OPEN_APP)

    /** The panel for [state], with the viewer on row [selected] and comparing or not. */
    fun write(state: PanelState, selected: PanelRow, comparing: Boolean, words: Words): PanelText {
        // On the rows that want OK the hint says what it does, so there it stays. So it does at the one
        // size where nothing is cut off: in an app that tells no title a notice is up all the time.
        val atWhole = selected == PanelRow.SIZE && SizeSteps.isWhole(state.prefs, state.sizes)
        val notice = oneLine(state.notice).takeUnless { selected in OK_ROWS || selected.isPicture || atWhole }
        return PanelText(
            appName = oneLine(state.appName),
            title = oneLine(state.title),
            zoom = zoomLine(state, words),
            detection = detectionLine(state, words),
            rows = selected.page.map { row(it, state, it == selected, comparing, words) },
            footer = notice ?: hint(state, selected, comparing, words),
            footerIsNotice = notice != null,
            quality = oneLine(state.quality),
            qualityNote = oneLine(state.qualityNote),
            film = filmOnScreen(state),
        )
    }

    /** See [PanelText.film]. Worked out from the zoom that is on, so it shows what is there and not what was asked for. */
    private fun filmOnScreen(state: PanelState): PictureRect? {
        val film = when (val choice = state.choice) {
            is ZoomChoice.Aspect -> PictureRect.forAspect(choice.aspect, frameOf(state))
            else -> state.detected?.takeIf { it.isValid() }
        } ?: return null
        val shown = state.zoom.visible()
        val size = state.zoom.clamped().size
        fun x(at: Float) = 0.5f + ((at - shown.left) / shown.width - 0.5f) * size
        fun y(at: Float) = 0.5f + ((at - shown.top) / shown.height - 0.5f) * size
        return PictureRect(x(film.left), y(film.top), x(film.right), y(film.bottom))
    }

    /** "2.39:1 · 134%": the picture's shape, when known, and how far the screen is zoomed. */
    private fun zoomLine(state: PanelState, words: Words): String {
        if (state.zoom.isIdentity) return words.say(Word.NO_ZOOM)
        val percent = ZoomMath.percentLabel(state.zoom)
        val shape = when (val choice = state.choice) {
            ZoomChoice.Off -> null
            ZoomChoice.Auto -> barred(state)?.let { shapeOf(it, state) }
            is ZoomChoice.Aspect -> Presets.label(choice.aspect)
        }
        return if (shape == null) percent else words.say(Word.ZOOM_OF_SHAPE, shape, percent)
    }

    private fun detectionLine(state: PanelState, words: Words): String? {
        // While something is zoomed the zoom line has the shape, and there are no bars to be seen.
        if (!state.zoom.isIdentity) return null
        val seen = state.detected?.takeIf { it.isValid() } ?: return null
        if (seen.isFull()) return words.say(Word.NO_BARS)
        return words.say(Word.BARS_FOUND, shapeOf(seen, state))
    }

    /** The detected picture when it leaves bars, else null. */
    private fun barred(state: PanelState): PictureRect? = state.detected?.takeIf { it.isValid() && !it.isFull() }

    /**
     * The shape of [picture] as a label. A measured shape is never exact, so one that is close to
     * a preset is called by the preset's name ("2.39:1" rather than "2.38:1").
     */
    private fun shapeOf(picture: PictureRect, state: PanelState): String {
        val aspect = picture.aspect(frameOf(state))
        return Presets.label(Presets.nearest(aspect) ?: aspect)
    }

    private fun frameOf(state: PanelState): Float =
        state.frameAspect.takeIf { it.isFinite() && it > 0f } ?: Presets.SIXTEEN_NINE

    private fun row(row: PanelRow, state: PanelState, selected: Boolean, comparing: Boolean, words: Words): RowText {
        val prefs = state.prefs
        return when (row) {
            PanelRow.CLOSE_ALL -> RowText(
                row, words.say(Word.ROW_CLOSE_ALL), state.openCount.takeIf { it > 0 }?.toString(), selected,
                state.openCount > 0, false, false, takesOk = state.openCount > 0,
            )
            // Left and right pick, OK closes, so this row shows the arrows and not the OK key.
            PanelRow.CLOSE_APP -> RowText(
                row, words.say(Word.ROW_CLOSE_APP), oneLine(state.closeName), selected, state.openCount > 0,
                canGoLeft = state.openCount > 1, canGoRight = state.openCount > 1,
            )
            PanelRow.ZOOM -> RowText(row, words.say(Word.ROW_ZOOM), choiceLabel(state.choice, words), selected, true, true, true)
            PanelRow.SIZE -> RowText(
                row, words.say(Word.ROW_SIZE),
                words.say(Word.PERCENT, SizeSteps.percent(prefs, state.sizes)), selected, true,
                canGoLeft = SizeSteps.canLess(prefs, state.sizes), canGoRight = SizeSteps.canMore(prefs, state.sizes),
                gauge = Gauge.Scale(sizeAt(SizeSteps.percent(prefs, state.sizes)), sizeAt(100)),
            )
            // A zoom method that cannot stretch always crops, whatever shape is stored.
            PanelRow.SHAPE ->
                if (state.canStretch) {
                    RowText(row, words.say(Word.ROW_SHAPE), shapeLabel(prefs.shape, words), selected, true, true, true)
                } else {
                    RowText(row, words.say(Word.ROW_SHAPE), shapeLabel(Shape.CROP, words), selected, false, false, false)
                }
            PanelRow.MOVE -> RowText(
                row, words.say(Word.ROW_MOVE), moveLabel(prefs, words), selected, true,
                canGoLeft = MoveSteps.canDown(prefs), canGoRight = MoveSteps.canUp(prefs),
                gauge = Gauge.Scale((MoveSteps.percent(prefs) + 100) / 200f, 0.5f),
            )
            PanelRow.SUBTITLES -> RowText(
                row, words.say(Word.ROW_SUBTITLES),
                words.say(if (prefs.keepSubtitles) Word.SWITCH_ON else Word.SWITCH_OFF), selected, true, true, true,
                gauge = Gauge.Switch(prefs.keepSubtitles),
            )
            PanelRow.REMEMBER ->
                RowText(row, words.say(Word.ROW_REMEMBER), rememberLabel(state.remember, words), selected, true, true, true)
            PanelRow.COMPARE -> RowText(
                row, words.say(Word.ROW_COMPARE), if (comparing) words.say(Word.COMPARE_ORIGINAL) else null,
                selected, true, false, false, takesOk = true,
            )
            PanelRow.PICTURE -> RowText(row, words.say(Word.ROW_PICTURE), null, selected, true, false, false, takesOk = true)
            PanelRow.COLOUR -> settingRow(row, Word.ROW_COLOUR, state, selected, words)
            PanelRow.CONTRAST -> settingRow(row, Word.ROW_CONTRAST, state, selected, words)
            PanelRow.SHARPNESS -> settingRow(row, Word.ROW_SHARPNESS, state, selected, words)
            PanelRow.LASER -> settingRow(row, Word.ROW_LASER, state, selected, words)
            PanelRow.PICTURE_RESET -> RowText(
                row, words.say(Word.ROW_RESET), null, selected, !state.isPictureDefault,
                false, false, takesOk = !state.isPictureDefault,
            )
            PanelRow.KIND -> RowText(
                row, words.say(Word.ROW_KIND), state.kind?.let { kindLabel(it, words) } ?: words.say(Word.KIND_UNKNOWN),
                selected, state.kind != null, false, false, takesOk = state.kind != null,
            )
            PanelRow.DOLBY -> RowText(
                row, words.say(Word.ROW_DOLBY),
                state.dolbySmooth?.let { words.say(if (it) Word.DOLBY_SMOOTH else Word.DOLBY_EVEN) },
                selected, state.dolbySmooth != null, state.dolbySmooth != null, state.dolbySmooth != null,
            )
            PanelRow.RESET -> RowText(
                row, words.say(Word.ROW_RESET), null, selected, !state.isDefault, false, false, takesOk = !state.isDefault,
            )
            PanelRow.OPEN_APP ->
                RowText(row, words.say(Word.ROW_OPEN_APP, words.say(Word.APP_NAME)), null, selected, true, false, false, takesOk = true)
        }
    }

    /** Where a size of [percent] stands on the Size row's scale, from 0 to 1. */
    private fun sizeAt(percent: Int): Float =
        ((percent / 100f - ZoomPrefs.MIN_EXTRA) / (ZoomPrefs.MAX_EXTRA - ZoomPrefs.MIN_EXTRA)).coerceIn(0f, 1f)

    private fun choiceLabel(choice: ZoomChoice, words: Words): String = when (choice) {
        ZoomChoice.Off -> words.say(Word.ZOOM_OFF)
        ZoomChoice.Auto -> words.say(Word.ZOOM_AUTO)
        is ZoomChoice.Aspect -> Presets.label(choice.aspect)
    }

    private fun shapeLabel(shape: Shape, words: Words): String = when (shape) {
        Shape.CROP -> words.say(Word.SHAPE_CROP)
        Shape.BALANCED -> words.say(Word.SHAPE_BALANCED)
        Shape.STRETCH -> words.say(Word.SHAPE_STRETCH)
    }

    /** "Centre", "Up 20%" or "Down 30%": where the picture sits on the wall. */
    private fun moveLabel(prefs: ZoomPrefs, words: Words): String {
        val percent = MoveSteps.percent(prefs)
        return when {
            percent > 0 -> words.say(Word.MOVE_UP, percent)
            percent < 0 -> words.say(Word.MOVE_DOWN, -percent)
            else -> words.say(Word.MOVE_CENTRE)
        }
    }

    private fun rememberLabel(scope: RememberScope, words: Words): String = when (scope) {
        RememberScope.TITLE -> words.say(Word.REMEMBER_TITLE)
        RememberScope.APP -> words.say(Word.REMEMBER_APP)
        RememberScope.NONE -> words.say(Word.REMEMBER_NONE)
    }

    /** The key hint for the row the viewer is on, shown when the host has nothing to say. */
    private fun hint(state: PanelState, selected: PanelRow, comparing: Boolean, words: Words): String = when (selected) {
        PanelRow.CLOSE_ALL -> words.say(if (state.openCount > 0) Word.HINT_CLOSE_ALL else Word.HINT_CLOSE_NONE)
        PanelRow.CLOSE_APP -> words.say(if (state.openCount > 0) Word.HINT_CLOSE_APP else Word.HINT_CLOSE_NONE)
        PanelRow.SHAPE -> if (state.canStretch) words.say(Word.HINT_CHANGE) else cropOnlyHint(state, words)
        PanelRow.COMPARE -> words.say(if (comparing) Word.HINT_COMPARE_END else Word.HINT_COMPARE)
        PanelRow.KIND -> kindHint(state, words)
        PanelRow.DOLBY -> words.say(
            when (state.dolbySmooth) {
                true -> Word.HINT_DOLBY_SMOOTH
                false -> Word.HINT_DOLBY_EVEN
                null -> Word.HINT_DOLBY_NONE
            },
        )
        PanelRow.PICTURE -> words.say(Word.HINT_PICTURE)
        PanelRow.COLOUR, PanelRow.CONTRAST, PanelRow.SHARPNESS, PanelRow.LASER ->
            words.say(if (state.picture.containsKey(selected.setting)) Word.HINT_TUNE else Word.HINT_KIND_NONE)
        PanelRow.PICTURE_RESET -> words.say(
            if (state.isPictureDefault) Word.HINT_RESET_DONE else Word.HINT_PICTURE_RESET,
        )
        PanelRow.RESET -> words.say(if (state.isDefault) Word.HINT_RESET_DONE else Word.HINT_RESET)
        PanelRow.OPEN_APP -> words.say(Word.HINT_OPEN_APP)
        PanelRow.SIZE ->
            words.say(if (SizeSteps.isWhole(state.prefs, state.sizes)) Word.HINT_SIZE_WHOLE else Word.HINT_CHANGE)
        PanelRow.ZOOM -> words.say(Word.HINT_ZOOM)
        PanelRow.MOVE, PanelRow.SUBTITLES, PanelRow.REMEMBER -> words.say(Word.HINT_CHANGE)
    }

    /** A row for one of the projector's settings. The mark on its scale is where it stood when the panel was opened. */
    private fun settingRow(row: PanelRow, name: Word, state: PanelState, selected: Boolean, words: Words): RowText {
        val setting = row.setting
        val value = setting?.let { state.picture[it] } ?: return RowText(row, words.say(name), words.say(Word.KIND_UNKNOWN), selected, false, false, false)
        val max = setting.max
        return RowText(
            row, words.say(name), value.now.toString(), selected, true, canGoLeft = value.now > 0, canGoRight = value.now < max,
            gauge = Gauge.Scale(value.now / max.toFloat(), value.before / max.toFloat()),
        )
    }

    private fun kindLabel(kind: PictureKind, words: Words): String = words.say(
        when (kind) {
            PictureKind.DOLBY_VISION -> Word.KIND_DOLBY
            PictureKind.HDR10 -> Word.KIND_HDR10
            PictureKind.SDR -> Word.KIND_SDR
        },
    )

    /** What OK changes the picture type to, and that the app on screen starts again for it. */
    private fun kindHint(state: PanelState, words: Words): String {
        val next = kindLabel(otherKind(state.kind ?: return words.say(Word.HINT_KIND_NONE)), words)
        val app = oneLine(state.kindRestarts) ?: return words.say(Word.HINT_KIND, next)
        return words.say(Word.HINT_KIND_RESTARTS, next, app)
    }

    /** Says why the shape row is faded, naming the zoom method when the host gave its name. */
    private fun cropOnlyHint(state: PanelState, words: Words): String {
        val engine = oneLine(state.engineName) ?: return words.say(Word.HINT_CROP_ONLY)
        return words.say(Word.HINT_CROP_ONLY_NAMED, engine)
    }
}
