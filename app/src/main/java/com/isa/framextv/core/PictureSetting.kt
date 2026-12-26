package com.isa.framextv.core

/**
 * One of the projector's own picture settings, on the projector's own scale from 0 to [max]. It belongs
 * to the picture mode that is on, as in the projector's menu: each mode, and each kind of film, keeps its own.
 */
enum class PictureSetting(val key: String, val max: Int) {
    COLOUR("colour", 100),
    CONTRAST("contrast", 100),
    SHARPNESS("sharpness", 20),
    LASER("laser", 10);

    companion object {
        fun of(key: String): PictureSetting? = entries.firstOrNull { it.key == key }
    }
}

/** Where a setting stands [now], and where it stood when the panel was opened. */
data class SettingValue(val now: Int, val before: Int)
