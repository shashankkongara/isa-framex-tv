package com.isa.framextv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyNamesTest {

    private fun nice(raw: String?, keyCode: Int = 0) = KeyNames.nice(raw, keyCode)

    @Test
    fun theButtonsOnEveryRemote() {
        assertEquals("Back", nice("KEYCODE_BACK"))
        assertEquals("Home", nice("KEYCODE_HOME"))
        assertEquals("Menu", nice("KEYCODE_MENU"))
        assertEquals("OK", nice("KEYCODE_DPAD_CENTER"))
        assertEquals("Up", nice("KEYCODE_DPAD_UP"))
        assertEquals("Down", nice("KEYCODE_DPAD_DOWN"))
        assertEquals("Left", nice("KEYCODE_DPAD_LEFT"))
        assertEquals("Right", nice("KEYCODE_DPAD_RIGHT"))
        assertEquals("Volume up", nice("KEYCODE_VOLUME_UP"))
        assertEquals("Volume down", nice("KEYCODE_VOLUME_DOWN"))
        assertEquals("Mute", nice("KEYCODE_VOLUME_MUTE"))
    }

    @Test
    fun mediaButtons() {
        assertEquals("Play/pause", nice("KEYCODE_MEDIA_PLAY_PAUSE"))
        assertEquals("Play", nice("KEYCODE_MEDIA_PLAY"))
        assertEquals("Pause", nice("KEYCODE_MEDIA_PAUSE"))
        assertEquals("Stop", nice("KEYCODE_MEDIA_STOP"))
        assertEquals("Rewind", nice("KEYCODE_MEDIA_REWIND"))
        assertEquals("Fast forward", nice("KEYCODE_MEDIA_FAST_FORWARD"))
        assertEquals("Next", nice("KEYCODE_MEDIA_NEXT"))
        assertEquals("Previous", nice("KEYCODE_MEDIA_PREVIOUS"))
        assertEquals("Audio track", nice("KEYCODE_MEDIA_AUDIO_TRACK"))
    }

    @Test
    fun tvButtons() {
        assertEquals("Red", nice("KEYCODE_PROG_RED"))
        assertEquals("Blue", nice("KEYCODE_PROG_BLUE"))
        assertEquals("Channel up", nice("KEYCODE_CHANNEL_UP"))
        assertEquals("Subtitles", nice("KEYCODE_CAPTIONS"))
        assertEquals("Input", nice("KEYCODE_TV_INPUT"))
        assertEquals("TV", nice("KEYCODE_TV"))
        assertEquals("TV input HDMI 1", nice("KEYCODE_TV_INPUT_HDMI_1"))
        assertEquals("Settings", nice("KEYCODE_SETTINGS"))
        assertEquals("Info", nice("KEYCODE_INFO"))
        assertEquals("Assistant", nice("KEYCODE_ASSIST"))
        assertEquals("Video app 1", nice("KEYCODE_VIDEO_APP_1"))
        assertEquals("3D mode", nice("KEYCODE_3D_MODE"))
    }

    @Test
    fun lettersNumbersAndFunctionKeysKeepTheirCapitals() {
        assertEquals("A", nice("KEYCODE_A"))
        assertEquals("0", nice("KEYCODE_0"))
        assertEquals("11", nice("KEYCODE_11"))
        assertEquals("F5", nice("KEYCODE_F5"))
        assertEquals("Button A", nice("KEYCODE_BUTTON_A"))
        assertEquals("Button L1", nice("KEYCODE_BUTTON_L1"))
        assertEquals("Button 12", nice("KEYCODE_BUTTON_12"))
        assertEquals("Numpad 5", nice("KEYCODE_NUMPAD_5"))
    }

    @Test
    fun keyboardKeys() {
        assertEquals("Enter", nice("KEYCODE_ENTER"))
        assertEquals("Enter", nice("KEYCODE_NUMPAD_ENTER"))
        assertEquals("Escape", nice("KEYCODE_ESCAPE"))
        assertEquals("Space", nice("KEYCODE_SPACE"))
        assertEquals("Backspace", nice("KEYCODE_DEL"))
        assertEquals("Delete", nice("KEYCODE_FORWARD_DEL"))
        assertEquals("Page up", nice("KEYCODE_PAGE_UP"))
    }

    @Test
    fun aKindWordOnItsOwnIsKept() {
        // Only a leading kind word followed by more is dropped; these stand alone.
        assertEquals("Media", nice("KEYCODE_MEDIA"))
        assertEquals("Dpad", nice("KEYCODE_DPAD"))
    }

    @Test
    fun buttonsAndroidHasNoNameFor() {
        // keyCodeToString gives the bare number for a key code it does not know.
        assertEquals("Button 1001", nice("1001", 1001))
        assertEquals("Button 85", nice(null, 85))
        assertEquals("Button 7", nice("", 7))
        assertEquals("Button 0", nice("KEYCODE_UNKNOWN", 0))
        assertEquals("Button 300", nice("KEYCODE_", 300))
        assertEquals("Button 301", nice("KEYCODE___", 301))
    }

    @Test
    fun spacesAroundTheNameDoNotMatter() {
        assertEquals("Back", nice("  KEYCODE_BACK "))
    }
}
