package com.isa.framextv.helper

import com.isa.framextv.core.PictureSetting

/** Reads and changes the projector's picture settings, by the calls that its own menu uses. */
internal class PictureTuner(private val ask: (call: Int, arguments: IntArray, results: Int) -> IntArray) {

    /** Each setting as it is now. One that cannot be read is left out. */
    fun read(): Map<PictureSetting, Int> = PictureSetting.entries.mapNotNull { setting ->
        val answer = runCatching { ask(getter(setting), intArrayOf(), 2) }.getOrNull()
        if (answer != null && answer[0] == 0 && answer[1] in 0..setting.max) setting to answer[1] else null
    }.toMap()

    fun change(setting: PictureSetting, value: Int) {
        require(value in 0..setting.max) { "out of range" }
        ask(getter(setting) - 1, intArrayOf(value), 1)
    }

    /** The call that reads it. The one before it sets it. */
    private fun getter(setting: PictureSetting): Int = when (setting) {
        PictureSetting.LASER -> 11
        PictureSetting.CONTRAST -> 42
        PictureSetting.COLOUR -> 46
        PictureSetting.SHARPNESS -> 48
    }
}
