package com.isa.framextv.hud

import com.isa.framextv.core.PictureKind
import com.isa.framextv.core.PictureRect
import com.isa.framextv.core.PictureSetting
import com.isa.framextv.core.RememberScope
import com.isa.framextv.core.SettingValue
import com.isa.framextv.core.SizeRange
import com.isa.framextv.core.ZoomChoice
import com.isa.framextv.core.ZoomPrefs
import com.isa.framextv.core.ZoomSpec

// What is drawn over the film, and what it needs from the rest of the app. This file holds the
// contract between the quick panel and its host; the panel itself is in QuickPanel.kt and the
// short note in StatusPill.kt.

/** Everything the quick panel shows. The host builds a fresh one whenever asked. */
data class PanelState(
    /** The app in front, by its visible name ("Netflix"). */
    val appName: String,
    /** The film or show, when known. */
    val title: String?,
    /** What the viewer chose for this film or app: off, automatic, or a picture shape. */
    val choice: ZoomChoice,
    /** How the viewer likes that choice shaped: size, shape, position, room for subtitles. */
    val prefs: ZoomPrefs,
    /** The zoom on right now, whatever it enlarges. This is what the panel tells the viewer. */
    val zoom: ZoomSpec,
    /** Where automatic detection sees the picture, or null if it sees nothing. */
    val detected: PictureRect?,
    /** Screen width divided by height. */
    val frameAspect: Float,
    /** Where the choice is being remembered: for this film, for this app, or nowhere. */
    val remember: RememberScope,
    /** False when the zoom method in use cannot stretch: the shape row is then fixed on "crop". */
    val canStretch: Boolean,
    /** Short name of the zoom method in use ("Display", "Magnifier"), or null when none is ready. */
    val engineName: String?,
    /** One line for the bottom of the panel (a hint or a problem), or null. */
    val notice: String?,
    /** The zoom that the panel itself is drawn under: the same, or none while only the film is enlarged. */
    val screenZoom: ZoomSpec = zoom,
    /** How good the picture is that the app sends ("4K · 24 fps · 18 Mbit/s"), or null when not known. */
    val quality: String? = null,
    /** One line more about that, or null. */
    val qualityNote: String? = null,
    /** What the Size row can do for the picture on screen. */
    val sizes: SizeRange = SizeRange(),
    /** True when nothing was changed for this film and app, so there is nothing to reset. */
    val isDefault: Boolean = false,
    /** True when the projector's picture settings match their values at the start of this Picture page. */
    val isPictureDefault: Boolean = true,
    /** The kind of picture the apps are asked for, or null when that cannot be changed here. */
    val kind: PictureKind? = null,
    /** The projector's own picture settings, as far as they can be read. */
    val picture: Map<PictureSetting, SettingValue> = emptyMap(),
    /** The app that has to start again when it is changed, by name, or null. */
    val kindRestarts: String? = null,
    /**
     * What an enlarged Dolby Vision film gives up: true for its even picture, so that it moves smoothly, false for
     * its smooth motion, so that no dark strips show. Null when there is no choice: another kind of picture is
     * asked for, or the device has no such paths.
     */
    val dolbySmooth: Boolean? = null,
    /** The open app that OK on "Close app" would close, by name, or null. */
    val closeName: String? = null,
    /** How many apps are open. */
    val openCount: Int = 0,
    /** True when the panel opens on the home screen: it then starts on "Close app". */
    val closeFirst: Boolean = false,
)

/** What the viewer did in the panel. */
sealed class PanelAction {
    /** The viewer picked another entry in the Zoom row. */
    data class Choose(val choice: ZoomChoice) : PanelAction()

    /** The viewer changed the size, the shape, the position or the room for subtitles. */
    data class ChangePrefs(val prefs: ZoomPrefs) : PanelAction()

    /** The viewer picked where the choice is remembered. */
    data class Remember(val scope: RememberScope) : PanelAction()

    /**
     * True: show the picture as it came. False: show the zoom again. The panel sends false
     * before it closes if it last sent true, so a comparison never outlives the panel.
     */
    data class Compare(val showOriginal: Boolean) : PanelAction()

    /** Forget what was changed for this film and this app, and go back to what every film starts with. */
    object Reset : PanelAction()

    /** Set one of the projector's picture settings. */
    data class Tune(val setting: PictureSetting, val value: Int) : PanelAction()

    /** Return the projector's picture settings to the values they had when the Picture page opened. */
    object ResetPicture : PanelAction()

    /** Have the apps asked for [kind] from now on. The app on screen starts again, or it would not notice. */
    data class SwitchKind(val kind: PictureKind) : PanelAction()

    /** Have enlarged Dolby Vision films move smoothly ([smooth]), or show them without dark strips. */
    data class PreferSmoothDolby(val smooth: Boolean) : PanelAction()

    /** Point at the next or the previous open app. */
    data class PickApp(val forward: Boolean) : PanelAction()

    /** Close the app pointed at, fully. */
    object CloseApp : PanelAction()

    /** Close every open app, fully. */
    object CloseAllApps : PanelAction()

    /** Open the app's own settings screen. */
    object OpenApp : PanelAction()

    /** The viewer is done; the host hides the panel. */
    object Close : PanelAction()
}

/** The part of the app the panel talks to. */
interface PanelHost {
    /**
     * The state to draw, as it is at this moment. Called on the main thread, on every button press
     * and every refresh, so it should be quick.
     */
    fun panelState(): PanelState

    /** The viewer did [action] in the panel. Called on the main thread, from inside a button event or a timer. */
    fun onPanelAction(action: PanelAction)
}
