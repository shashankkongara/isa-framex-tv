package com.isa.framextv.core

/**
 * The kind of picture the streaming apps are asked for. An app sends the best kind it is told the
 * screen can show, so leaving some out makes it send another. [hidden] are the ones left out, in
 * Android's own numbers (1 Dolby Vision, 2 HDR10, 3 HLG, 4 HDR10+). It cannot make any app send more
 * than it has for a title.
 */
enum class PictureKind(val key: String, val hidden: Set<Int>) {
    /** Everything the projector can show, as it comes from the maker. */
    DOLBY_VISION("dolby", emptySet()),

    /** HDR10 and HDR10+. */
    HDR10("hdr10", setOf(1)),

    /** The ordinary picture. */
    SDR("sdr", setOf(1, 2, 3, 4));

    companion object {
        fun of(key: String?): PictureKind? = entries.firstOrNull { it.key == key }
    }
}
