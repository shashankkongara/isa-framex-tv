package com.isa.framextv.service

import com.isa.framextv.core.ZoomChoice

/** Why the zoom is on or off, as one of a fixed set of answers. The service turns it into words. */
enum class Reason {
    /** The screen is off. */
    SCREEN_OFF,

    /** The master switch in the settings is off. */
    SWITCHED_OFF,

    /** A zoom is wanted but no zoom method can do it. */
    NO_ENGINE,

    /** The viewer is holding "compare" in the panel. */
    COMPARING,

    /** The app in front is not one to zoom. */
    NOT_A_VIDEO_APP,

    /** The viewer chose "off" for this film or app. */
    CHOICE_OFF,

    /** Nothing is playing. */
    NOT_PLAYING,

    /** The film is paused. */
    PAUSED,

    /** The video is a small preview inside a menu. */
    PREVIEW,

    /** The screen cannot be looked at (protected video) and nothing else says where the picture is. */
    BLIND,

    /** Detection has no answer yet. */
    LOOKING,

    /** The video moved while zoomed; the zoom is off for a moment so it can be measured again. */
    MEASURING,

    /** Detection found that the picture fills the screen. */
    NO_BARS,

    /** The shape the viewer chose needs no zoom on this screen. */
    SHAPE_FITS,

    /** The film started a moment ago; the zoom waits until it has settled. */
    SETTLING,

    /** A Dolby Vision film is still coarse, or its stream still gets finer; it is enlarged once that is over. */
    SHARPENING,

    /** A button was pressed a moment ago; the zoom is off so the app's menus are whole. */
    PEEKING,

    /** Zoomed, for black bars seen on screen or measured on the projected picture. */
    ZOOM_PIXELS,

    /** Zoomed, because the video surface is smaller than the screen. */
    ZOOM_GEOMETRY,

    /** Zoomed, for the shape the viewer chose. */
    ZOOM_SHAPE,
}

/** The facts [Reasoner] explains. */
data class ReasonInput(
    /** The screen is off. */
    val screenOff: Boolean,
    /** The master switch in the settings. */
    val enabled: Boolean,
    /** A zoom method is ready. */
    val engineReady: Boolean,
    /** The decision was to zoom. */
    val zooming: Boolean,
    /** The quick panel is on screen. */
    val panelOpen: Boolean,
    /** The viewer is holding "compare". */
    val comparing: Boolean,
    /** The app in front may be zoomed. */
    val eligible: Boolean,
    /** What the viewer chose for this film or app. */
    val choice: ZoomChoice,
    /** A video counts as being watched. */
    val watching: Boolean,
    /** The video is paused. */
    val paused: Boolean,
    /** The video surface is only a preview. */
    val preview: Boolean,
    /** The zoom the profile and detection ask for is "none". */
    val wantedNone: Boolean,
    /** The pixels are black and the video surface's place says nothing either. */
    val blind: Boolean,
    /** How the picture was found, or null when nothing was detected. */
    val source: Detected.Source?,
    /** Playback began too short a time ago. */
    val settling: Boolean,
    /** A button was pressed a moment ago and the zoom is off for it. */
    val peeking: Boolean,
    /** The picture is being measured with the zoom off, because it is new or moved while zoomed. */
    val measuringAgain: Boolean = false,
    /** The app shows its menus: the video it had on screen is gone, whatever its session says. */
    val noVideo: Boolean = false,
    /** The projector is measuring where the picture ends and has no answer yet. */
    val measuring: Boolean = false,
    /** The film has bars to remove, but waits for its stream to settle first (Dolby Vision). */
    val sharpening: Boolean = false,
)

/** Picks the single most useful explanation. Pure logic. */
object Reasoner {

    /** The reason that best explains the state [i] describes. */
    fun explain(i: ReasonInput): Reason {
        if (i.screenOff) return Reason.SCREEN_OFF
        if (!i.enabled) return Reason.SWITCHED_OFF
        if (i.zooming) {
            return when {
                !i.engineReady -> Reason.NO_ENGINE
                i.choice is ZoomChoice.Aspect -> Reason.ZOOM_SHAPE
                i.source == Detected.Source.PIXELS || i.source == Detected.Source.MEASURED -> Reason.ZOOM_PIXELS
                else -> Reason.ZOOM_GEOMETRY
            }
        }
        if (i.panelOpen && i.comparing) return Reason.COMPARING
        if (!i.eligible) return Reason.NOT_A_VIDEO_APP
        if (i.choice == ZoomChoice.Off) return Reason.CHOICE_OFF
        if (!i.watching && !i.panelOpen) return if (i.paused) Reason.PAUSED else Reason.NOT_PLAYING
        if (i.noVideo) return Reason.NOT_PLAYING
        if (i.preview) return Reason.PREVIEW
        if (i.measuringAgain) return Reason.MEASURING
        if (i.wantedNone) {
            return when {
                i.choice is ZoomChoice.Aspect -> Reason.SHAPE_FITS
                i.blind -> Reason.BLIND
                i.source == null || i.measuring -> Reason.LOOKING
                else -> Reason.NO_BARS
            }
        }
        if (i.settling) return Reason.SETTLING
        if (i.sharpening) return Reason.SHARPENING
        if (i.peeking) return Reason.PEEKING
        return Reason.NOT_PLAYING
    }
}

/** Picks the last line of the panel where nothing more pressing has to be said. Pure logic. */
object NoticeRule {

    /**
     * [error] is why a zoom could not be shown, [visitOnly] the note that the choice is not kept.
     * While a zoom is wanted the error comes first: the panel names the shape as if it were on, and
     * nothing else would say why the picture stays as it is.
     */
    fun pick(zoomWanted: Boolean, error: String?, visitOnly: String?): String? =
        if (zoomWanted && error != null) error else visitOnly ?: error
}
