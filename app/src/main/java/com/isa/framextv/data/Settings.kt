package com.isa.framextv.data

import android.content.Context
import android.content.SharedPreferences
import android.view.KeyEvent
import com.isa.framextv.core.PictureKind
import com.isa.framextv.core.Shape
import com.isa.framextv.core.ZoomPrefs

/** A remote button and how it is pressed. */
data class Hotkey(val keyCode: Int, val gesture: Gesture) {
    enum class Gesture(val key: String) {
        /** One press. The button is then no longer passed on to apps. */
        SINGLE("single"),

        /** Held down for about half a second. */
        LONG("long"),

        /** Pressed twice quickly. */
        DOUBLE("double");

        companion object {
            fun of(key: String?): Gesture = values().firstOrNull { it.key == key } ?: LONG
        }
    }

    fun encode(): String = "$keyCode:${gesture.key}"

    companion object {
        val DEFAULT = Hotkey(KeyEvent.KEYCODE_BACK, Gesture.LONG)

        fun decode(text: String?): Hotkey? {
            val parts = text?.split(':') ?: return null
            val code = parts.getOrNull(0)?.toIntOrNull() ?: return null
            if (code <= 0) return null
            return Hotkey(code, Gesture.of(parts.getOrNull(1)))
        }
    }
}

/** The app's settings. One instance per process; reads are cheap, writes are saved in the background. */
class Settings private constructor(context: Context) {

    val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Master switch. Off = the app never zooms. */
    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    /** Which zoom method to use: [ENGINE_AUTO], or the key of an EngineId ("crop", "oversize", "video", "magnify"). */
    var enginePref: String
        get() = prefs.getString(KEY_ENGINE, ENGINE_AUTO) ?: ENGINE_AUTO
        set(value) = prefs.edit().putString(KEY_ENGINE, value).apply()

    /** Look for black bars and remove them without being asked. */
    var autoDetect: Boolean
        get() = prefs.getBoolean(KEY_AUTO_DETECT, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_DETECT, value).apply()

    /** Take the zoom off while remote buttons are being pressed, so app menus are whole. */
    var peek: Boolean
        get() = prefs.getBoolean(KEY_PEEK, true)
        set(value) = prefs.edit().putBoolean(KEY_PEEK, value).apply()

    /** How long after the last button press the zoom stays off. */
    var peekMs: Long
        get() = prefs.getLong(KEY_PEEK_MS, 5_000L).coerceIn(1_000L, 30_000L)
        set(value) = prefs.edit().putLong(KEY_PEEK_MS, value).apply()

    /** How long a video must have been playing before the zoom goes on. */
    var settleMs: Long
        get() = prefs.getLong(KEY_SETTLE_MS, 1_200L).coerceIn(0L, 10_000L)
        set(value) = prefs.edit().putLong(KEY_SETTLE_MS, value).apply()

    /** How long the zoom takes to glide in or out. 0 = jump. */
    var glideMs: Long
        get() = prefs.getLong(KEY_GLIDE_MS, 300L).coerceIn(0L, 1_000L)
        set(value) = prefs.edit().putLong(KEY_GLIDE_MS, value).apply()

    /** Take the zoom off when the video is paused. */
    var unzoomWhenPaused: Boolean
        get() = prefs.getBoolean(KEY_UNZOOM_PAUSED, true)
        set(value) = prefs.edit().putBoolean(KEY_UNZOOM_PAUSED, value).apply()

    /** Use the projector's fast picture path for enlarged Dolby Vision films, so that no shade stays where the bars were. */
    var evenDolby: Boolean
        get() = prefs.getBoolean(KEY_EVEN_DOLBY, true)
        set(value) = prefs.edit().putBoolean(KEY_EVEN_DOLBY, value).apply()

    /** The kind of picture the streaming apps are asked for. */
    var pictureKind: PictureKind
        get() = PictureKind.of(prefs.getString(KEY_PICTURE_KIND, null)) ?: PictureKind.DOLBY_VISION
        set(value) = prefs.edit().putString(KEY_PICTURE_KIND, value.key).apply()

    /** Show a short note on screen when the zoom changes. */
    var showPill: Boolean
        get() = prefs.getBoolean(KEY_SHOW_PILL, true)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_PILL, value).apply()

    /** The button that opens the quick panel. */
    var hotkey: Hotkey
        get() = Hotkey.decode(prefs.getString(KEY_HOTKEY, null)) ?: Hotkey.DEFAULT
        set(value) = prefs.edit().putString(KEY_HOTKEY, value.encode()).apply()

    /** An optional second button that switches the zoom on and off without opening the panel. */
    var toggleKey: Hotkey?
        get() = Hotkey.decode(prefs.getString(KEY_TOGGLE_KEY, null))
        set(value) = prefs.edit().putString(KEY_TOGGLE_KEY, value?.encode()).apply()

    /** Start the helper by itself after the projector restarts (needs the one-time pairing). */
    var startHelperAtBoot: Boolean
        get() = prefs.getBoolean(KEY_START_HELPER, true)
        set(value) = prefs.edit().putBoolean(KEY_START_HELPER, value).apply()

    /** The shape used for films that have no setting of their own yet. */
    var defaultShape: Shape
        get() = Shape.of(prefs.getString(KEY_DEFAULT_SHAPE, null))
        set(value) = prefs.edit().putString(KEY_DEFAULT_SHAPE, value.key).apply()

    /** Keep room for subtitles by default. */
    var defaultKeepSubtitles: Boolean
        get() = prefs.getBoolean(KEY_DEFAULT_SUBTITLES, false)
        set(value) = prefs.edit().putBoolean(KEY_DEFAULT_SUBTITLES, value).apply()

    /** The size films start with that have none of their own yet: 1 fills the screen. */
    var defaultSize: Float
        get() = ZoomPrefs(extra = prefs.getFloat(KEY_DEFAULT_SIZE, 1f)).normalized().extra
        set(value) = prefs.edit().putFloat(KEY_DEFAULT_SIZE, value).apply()

    /** Where a choice made in the quick panel is remembered unless the viewer says otherwise. A RememberScope key. */
    var defaultRemember: String
        get() = prefs.getString(KEY_DEFAULT_REMEMBER, "title") ?: "title"
        set(value) = prefs.edit().putString(KEY_DEFAULT_REMEMBER, value).apply()

    /** True once the viewer has been through the first-run guide. */
    var setupDone: Boolean
        get() = prefs.getBoolean(KEY_SETUP_DONE, false)
        set(value) = prefs.edit().putBoolean(KEY_SETUP_DONE, value).apply()

    /**
     * A yes/no fact the app has learned about this device (for example whether screenshots show
     * the zoomed picture), or null when not known yet. [name] is free text chosen by the caller.
     */
    fun flag(name: String): Boolean? =
        if (prefs.contains(EXTRA_PREFIX + name)) prefs.getBoolean(EXTRA_PREFIX + name, false) else null

    /** Stores a fact for [flag]; null forgets it. */
    fun setFlag(name: String, value: Boolean?) {
        val editor = prefs.edit()
        if (value == null) editor.remove(EXTRA_PREFIX + name) else editor.putBoolean(EXTRA_PREFIX + name, value)
        editor.apply()
    }

    /** Like [flag], for a short text. */
    fun text(name: String): String? = prefs.getString(TEXT_PREFIX + name, null)

    fun setText(name: String, value: String?) {
        val editor = prefs.edit()
        if (value == null) editor.remove(TEXT_PREFIX + name) else editor.putString(TEXT_PREFIX + name, value)
        editor.apply()
    }

    /** Forgets every text whose name begins with [start]. */
    fun forgetTexts(start: String) {
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith(TEXT_PREFIX + start) }.forEach { editor.remove(it) }
        editor.apply()
    }

    /** The preferences new films start from. */
    fun defaultPrefs(): ZoomPrefs = ZoomPrefs(shape = defaultShape, extra = defaultSize, keepSubtitles = defaultKeepSubtitles)

    fun addListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.registerOnSharedPreferenceChangeListener(listener)

    fun removeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(listener)

    companion object {
        const val ENGINE_AUTO = "auto"

        const val KEY_ENABLED = "enabled"
        const val KEY_ENGINE = "engine"
        const val KEY_AUTO_DETECT = "autoDetect"
        const val KEY_PEEK = "peek"
        const val KEY_PEEK_MS = "peekMs"
        const val KEY_SETTLE_MS = "settleMs"
        const val KEY_GLIDE_MS = "glideMs"
        const val KEY_UNZOOM_PAUSED = "unzoomWhenPaused"
        const val KEY_EVEN_DOLBY = "evenDolby"
        const val KEY_PICTURE_KIND = "pictureKind"
        const val KEY_SHOW_PILL = "showPill"
        const val KEY_HOTKEY = "hotkey"
        const val KEY_TOGGLE_KEY = "toggleKey"
        const val KEY_START_HELPER = "startHelperAtBoot"
        const val KEY_DEFAULT_SHAPE = "defaultShape"
        const val KEY_DEFAULT_SUBTITLES = "defaultKeepSubtitles"
        const val KEY_DEFAULT_SIZE = "defaultSize"
        const val KEY_DEFAULT_REMEMBER = "defaultRemember"
        const val KEY_SETUP_DONE = "setupDone"
        private const val EXTRA_PREFIX = "x."
        private const val TEXT_PREFIX = "t."

        @Volatile
        private var instance: Settings? = null

        fun get(context: Context): Settings =
            instance ?: synchronized(this) {
                instance ?: Settings(context.applicationContext).also { instance = it }
            }
    }
}
