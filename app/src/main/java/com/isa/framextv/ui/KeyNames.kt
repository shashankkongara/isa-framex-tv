package com.isa.framextv.ui

import java.util.Locale

/**
 * Turns Android's names for remote buttons ("KEYCODE_MEDIA_PLAY_PAUSE") into the words printed on
 * a remote ("Play/pause").
 *
 * Pure text handling, so it can be tested without a device: the caller passes in what
 * KeyEvent.keyCodeToString gave.
 */
internal object KeyNames {

    private const val PREFIX = "KEYCODE_"

    /** Buttons whose Android name says little about what the viewer sees on the remote. */
    private val SPECIAL: Map<String, String> = mapOf(
        "DPAD_CENTER" to "OK",
        "ENTER" to "Enter",
        "NUMPAD_ENTER" to "Enter",
        "VOLUME_MUTE" to "Mute",
        "MUTE" to "Microphone mute",
        "MEDIA_PLAY_PAUSE" to "Play/pause",
        "MEDIA_NEXT" to "Next",
        "MEDIA_PREVIOUS" to "Previous",
        "CAPTIONS" to "Subtitles",
        "ASSIST" to "Assistant",
        "VOICE_ASSIST" to "Voice assistant",
        "APP_SWITCH" to "Recent apps",
        "TV_INPUT" to "Input",
        "DEL" to "Backspace",
        "FORWARD_DEL" to "Delete",
    )

    /** Leading words that only say what kind of button it is: "DPAD_UP" is simply "Up". */
    private val KIND_PREFIXES: List<String> = listOf("DPAD_", "MEDIA_", "PROG_")

    /** Words that stay in capitals. */
    private val CAPITALS: Set<String> = setOf("TV", "HDMI", "VGA", "DVR", "STB", "AVR")

    /**
     * A name for the button with key code [keyCode]. [raw] is what KeyEvent.keyCodeToString returned
     * for it: "KEYCODE_BACK" gives "Back"; a bare number or nothing, which is what Android gives
     * for a button it has no name for, gives "Button 1001".
     */
    fun nice(raw: String?, keyCode: Int): String {
        val name = raw?.trim().orEmpty()
        if (!name.startsWith(PREFIX)) return unnamed(keyCode)
        val key = name.removePrefix(PREFIX)
        if (key.isEmpty() || key == "UNKNOWN") return unnamed(keyCode)
        SPECIAL[key]?.let { return it }

        val kind = KIND_PREFIXES.firstOrNull { key.startsWith(it) && key.length > it.length }
        val words = (if (kind != null) key.removePrefix(kind) else key)
            .split('_')
            .filter { it.isNotEmpty() }
            .map { if (staysInCapitals(it)) it else it.lowercase(Locale.ROOT) }
        if (words.isEmpty()) return unnamed(keyCode)
        return words.joinToString(" ").replaceFirstChar { it.uppercase(Locale.ROOT) }
    }

    private fun unnamed(keyCode: Int): String = "Button $keyCode"

    /** "TV", single letters ("A") and anything with a number in it ("F5", "L1", "3D") are not lowered. */
    private fun staysInCapitals(word: String): Boolean =
        word in CAPITALS || word.length == 1 || word.any { it.isDigit() }
}
