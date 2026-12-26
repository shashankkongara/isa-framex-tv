package com.isa.framextv.hud

import com.isa.framextv.core.FilmPicture
import com.isa.framextv.core.FilmQuality
import com.isa.framextv.core.Hdr

/** Puts the quality of a film into words, for the quick panel and the status screen. */
internal object QualityWriter {

    /** "4K Dolby Vision · 24 fps · 18 Mbit/s". What is not known is left out. */
    fun line(quality: FilmQuality, words: Words): String {
        val now = quality.now
        val size = words.say(
            when (now.size) {
                FilmPicture.Size.UHD -> Word.QUALITY_4K
                FilmPicture.Size.QHD -> Word.QUALITY_QHD
                FilmPicture.Size.FULL_HD -> Word.QUALITY_FULL_HD
                FilmPicture.Size.HD -> Word.QUALITY_HD
                FilmPicture.Size.SD -> Word.QUALITY_SD
            },
        )
        val kind = when (now.hdr) {
            Hdr.DOLBY_VISION -> Word.QUALITY_DOLBY_VISION
            Hdr.HDR10_PLUS -> Word.QUALITY_HDR10_PLUS
            Hdr.HDR -> Word.QUALITY_HDR
            Hdr.SDR, Hdr.UNKNOWN -> null
        }
        return listOfNotNull(
            listOfNotNull(size, kind?.let { words.say(it) }).joinToString(" "),
            now.fps.takeIf { it > 0 }?.let { words.say(Word.QUALITY_FPS, it) },
            quality.mbits?.let { words.say(Word.QUALITY_MBITS, it) },
        ).joinToString(QUALITY_GAP)
    }

    /** Says that nothing better is coming, once a film has been below 4K for a while. Null otherwise. */
    fun note(quality: FilmQuality, words: Words): String? =
        if (quality.verdict == FilmQuality.Verdict.STEADY_BELOW_4K) words.say(Word.QUALITY_NOTE) else null
}
