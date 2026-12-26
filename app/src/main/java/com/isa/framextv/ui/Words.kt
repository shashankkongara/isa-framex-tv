package com.isa.framextv.ui

import android.content.Context
import android.view.KeyEvent
import com.isa.framextv.R
import com.isa.framextv.core.Profile
import com.isa.framextv.core.RememberScope
import com.isa.framextv.core.Shape
import com.isa.framextv.core.ZoomSpec
import com.isa.framextv.data.Hotkey
import com.isa.framextv.data.Settings
import com.isa.framextv.engine.EngineId

/** Puts settings and states into the words the viewer reads. One place, so every page says it the same way. */
internal class Words(private val context: Context) {

    /** "On" or "Off". */
    fun onOff(on: Boolean): String = context.getString(if (on) R.string.ui_on else R.string.ui_off)

    /** The name of a remote button as printed on the remote: "Back", "Play/pause". */
    fun key(keyCode: Int): String = KeyNames.nice(KeyEvent.keyCodeToString(keyCode), keyCode)

    /** A button and how it is pressed, to stand on its own: "Hold Back". */
    fun hotkey(hotkey: Hotkey): String = context.getString(
        when (hotkey.gesture) {
            Hotkey.Gesture.LONG -> R.string.ui_hotkey_hold
            Hotkey.Gesture.SINGLE -> R.string.ui_hotkey_once
            Hotkey.Gesture.DOUBLE -> R.string.ui_hotkey_twice
        },
        key(hotkey.keyCode),
    )

    /** The same for the middle of a sentence: "hold Back". */
    fun hotkeyInSentence(hotkey: Hotkey): String = context.getString(
        when (hotkey.gesture) {
            Hotkey.Gesture.LONG -> R.string.ui_hotkey_hold_mid
            Hotkey.Gesture.SINGLE -> R.string.ui_hotkey_once_mid
            Hotkey.Gesture.DOUBLE -> R.string.ui_hotkey_twice_mid
        },
        key(hotkey.keyCode),
    )

    /** The name of a zoom method as stored in the settings ([Settings.ENGINE_AUTO] or an [EngineId] key). */
    fun engine(pref: String): String = context.getString(
        when (EngineId.of(pref)) {
            EngineId.DISPLAY_CROP -> R.string.ui_engine_crop
            EngineId.DISPLAY_OVERSIZE -> R.string.ui_engine_oversize
            EngineId.VIDEO -> R.string.ui_engine_video
            EngineId.MAGNIFY -> R.string.ui_engine_magnify
            // Anything else, [Settings.ENGINE_AUTO] included, lets the app pick.
            null -> R.string.ui_engine_auto
        },
    )

    /** "Crop", "Balanced" or "Stretch". */
    fun shape(shape: Shape): String = context.getString(
        when (shape) {
            Shape.CROP -> R.string.ui_shape_crop
            Shape.BALANCED -> R.string.ui_shape_balanced
            Shape.STRETCH -> R.string.ui_shape_stretch
        },
    )

    /** "This film", "This app" or "Not at all". */
    fun remember(scope: RememberScope): String = context.getString(
        when (scope) {
            RememberScope.TITLE -> R.string.ui_remember_title
            RememberScope.APP -> R.string.ui_remember_app
            RememberScope.NONE -> R.string.ui_remember_none
        },
    )

    /** A length of time: "5 seconds", "1.2 seconds". */
    fun seconds(ms: Long): String = context.getString(R.string.ui_seconds, Options.seconds(ms))

    /** The zoom on screen: "None", "134%", or "Width 100%, height 134%" when it stretches. */
    fun zoom(zoom: ZoomSpec): String {
        if (zoom.isIdentity) return context.getString(R.string.ui_zoom_none)
        // Math.round and not roundToInt: a scale that is not a number must not throw here.
        val width = Math.round(zoom.sx * zoom.size * 100f)
        val height = Math.round(zoom.sy * zoom.size * 100f)
        return if (width == height) {
            context.getString(R.string.ui_zoom_one, width)
        } else {
            context.getString(R.string.ui_zoom_two, width, height)
        }
    }

    /** A remembered choice in a few short sentences: "Automatic zoom. Cropped to fit." */
    fun profile(profile: Profile): String {
        val facts = ProfileFacts.of(profile)
        val parts = ArrayList<String>()
        parts += when (facts.kind) {
            ProfileFacts.Kind.OFF -> context.getString(R.string.ui_profile_off)
            ProfileFacts.Kind.AUTO -> context.getString(R.string.ui_profile_auto)
            ProfileFacts.Kind.ASPECT -> context.getString(R.string.ui_profile_aspect, facts.aspect.orEmpty())
        }
        when (facts.shape) {
            Shape.CROP -> parts += context.getString(R.string.ui_profile_crop)
            Shape.BALANCED -> parts += context.getString(R.string.ui_profile_balanced)
            Shape.STRETCH -> parts += context.getString(R.string.ui_profile_stretch)
            null -> Unit
        }
        facts.fillPercent?.let { parts += context.getString(R.string.ui_profile_fill, it) }
        facts.extraPercent?.let {
            parts += if (it > 0) context.getString(R.string.ui_profile_extra, it) else context.getString(R.string.ui_profile_smaller, -it)
        }
        when (facts.shift) {
            ProfileFacts.Shift.UP -> parts += context.getString(R.string.ui_profile_up)
            ProfileFacts.Shift.DOWN -> parts += context.getString(R.string.ui_profile_down)
            ProfileFacts.Shift.NONE -> Unit
        }
        if (facts.keepSubtitles) parts += context.getString(R.string.ui_profile_subtitles)
        return parts.joinToString(" ")
    }

    /**
     * What the helper said about the display, in words. A line this app cannot read is shown as
     * it came; null when the helper said nothing.
     */
    fun display(info: String?): String? {
        val line = info?.trim().orEmpty()
        if (line.isEmpty()) return null
        val sizes = DisplayLine.read(line) ?: return line
        val drawn = sizes.drawn
        val panel = sizes.panel
        return when {
            drawn != null && panel != null && drawn != panel ->
                context.getString(R.string.ui_display_both, drawn, panel)
            else -> context.getString(R.string.ui_display_one, drawn ?: panel.orEmpty())
        }
    }
}
