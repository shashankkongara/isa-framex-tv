package com.isa.framextv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** Everything in Profile.kt: profiles as text, preferences, presets and film titles. */
class ProfileTest {

    /** Runs [block] on a device set to [tag], then puts the language back. */
    private fun inLocale(tag: String, block: () -> Unit) {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(tag))
        try {
            block()
        } finally {
            Locale.setDefault(before)
        }
    }

    // Profile as text

    @Test
    fun encodeWritesOneLineOfSevenParts() {
        assertEquals("v1;auto;crop;1.0;1.0;0.0;0", Profile().encode())
        assertEquals("v1;aspect:2.39;crop;1.0;1.0;0.0;0", Profile(ZoomChoice.Aspect(2.39f)).encode())
        assertEquals(
            "v1;off;stretch;0.5;1.25;-0.5;1",
            Profile(ZoomChoice.Off, ZoomPrefs(Shape.STRETCH, 0.5f, 1.25f, -0.5f, true)).encode(),
        )
        assertEquals("v1;auto;balanced;1.0;1.0;0.0;0", Profile(prefs = ZoomPrefs(Shape.BALANCED)).encode())
    }

    @Test
    fun encodeWritesNumbersTheSameInEveryLanguage() {
        val profile = Profile(ZoomChoice.Aspect(2.35f), ZoomPrefs(Shape.CROP, 0.75f, 1.5f, 0.25f, false))
        // German writes 0,75 and Arabic has digits of its own; the saved text must not follow.
        for (tag in listOf("de-DE", "ar-EG", "tr-TR")) {
            inLocale(tag) {
                assertEquals("v1;aspect:2.35;crop;0.75;1.5;0.25;0", profile.encode())
                assertEquals(profile, Profile.decode("v1;aspect:2.35;crop;0.75;1.5;0.25;0"))
            }
        }
    }

    @Test
    fun encodeWritesPreferencesWithinTheirLimits() {
        assertEquals("v1;auto;crop;1.0;2.0;-1.0;0", Profile(prefs = ZoomPrefs(fill = 3f, extra = 9f, shiftY = -4f)).encode())
        assertEquals("v1;auto;crop;0.0;0.5;1.0;1", Profile(prefs = ZoomPrefs(fill = -1f, extra = 0.2f, shiftY = 7f, keepSubtitles = true)).encode())
        assertEquals("v1;auto;crop;1.0;1.0;0.0;0", Profile(prefs = ZoomPrefs(fill = Float.NaN, extra = Float.NaN, shiftY = Float.NaN)).encode())
    }

    @Test
    fun everyProfileComesBackFromItsText() {
        val choices = listOf(ZoomChoice.Off, ZoomChoice.Auto) +
            Presets.ASPECTS.map { ZoomChoice.Aspect(it) } +
            listOf(ZoomChoice.Aspect(0.5625f), ZoomChoice.Aspect(0.21f), ZoomChoice.Aspect(9.99f), ZoomChoice.Aspect(2.3912345f))
        val prefs = listOf(
            ZoomPrefs(),
            ZoomPrefs(fill = 0f, extra = 1f, shiftY = 0f, keepSubtitles = true),
            ZoomPrefs(fill = 0.37f, extra = 1.63f, shiftY = -0.81f, keepSubtitles = true),
            ZoomPrefs(fill = 1f, extra = ZoomPrefs.MAX_EXTRA, shiftY = 1f),
            ZoomPrefs(fill = 1e-4f, extra = 1.0000001f, shiftY = -1e-5f),
        )
        for (choice in choices) {
            for (shape in Shape.values()) {
                for (p in prefs) {
                    val profile = Profile(choice, p.copy(shape = shape))
                    assertEquals(profile.encode(), profile, Profile.decode(profile.encode()))
                }
            }
        }
    }

    @Test
    fun aProfileOutsideTheLimitsComesBackInsideThem() {
        val wild = Profile(ZoomChoice.Auto, ZoomPrefs(Shape.BALANCED, fill = 4f, extra = 0f, shiftY = -9f, keepSubtitles = true))
        assertEquals(Profile(ZoomChoice.Auto, ZoomPrefs(Shape.BALANCED, 1f, ZoomPrefs.MIN_EXTRA, -1f, true)), Profile.decode(wild.encode()))
    }

    @Test
    fun decodeRefusesWhatItDoesNotUnderstand() {
        val bad = listOf(
            "",
            ";",
            "v1",
            "v1;auto;crop;1.0;1.0;0.0",
            "v2;auto;crop;1.0;1.0;0.0;0",
            "V1;auto;crop;1.0;1.0;0.0;0",
            " v1;auto;crop;1.0;1.0;0.0;0",
            "auto;crop;1.0;1.0;0.0;0;v1",
            "v1;AUTO;crop;1.0;1.0;0.0;0",
            "v1;zoom;crop;1.0;1.0;0.0;0",
            "v1;;crop;1.0;1.0;0.0;0",
            "v1;aspect;crop;1.0;1.0;0.0;0",
            "v1;aspect:;crop;1.0;1.0;0.0;0",
            "v1;aspect:wide;crop;1.0;1.0;0.0;0",
            "v1;aspect:2,39;crop;1.0;1.0;0.0;0",
            "v1;auto;crop;x;1.0;0.0;0",
            "v1;auto;crop;1.0;;0.0;0",
            "v1;auto;crop;1.0;1.0;much;0",
            "v1;auto;crop;1,0;1.0;0.0;0",
            "v1,auto,crop,1.0,1.0,0.0,0",
        )
        for (text in bad) assertNull("\"$text\"", Profile.decode(text))
    }

    @Test
    fun decodeRefusesShapesNoPictureHas() {
        for (aspect in listOf("0", "0.2", "0.1", "-2.39", "10", "10.0", "250", "NaN", "Infinity", "-Infinity")) {
            assertNull(aspect, Profile.decode("v1;aspect:$aspect;crop;1.0;1.0;0.0;0"))
        }
        assertEquals(Profile(ZoomChoice.Aspect(0.21f)), Profile.decode("v1;aspect:0.21;crop;1.0;1.0;0.0;0"))
        assertEquals(Profile(ZoomChoice.Aspect(9.99f)), Profile.decode("v1;aspect:9.99;crop;1.0;1.0;0.0;0"))
        // What cannot be read back is not a profile, even if this app wrote it.
        assertNull(Profile.decode(Profile(ZoomChoice.Aspect(0f)).encode()))
        assertNull(Profile.decode(Profile(ZoomChoice.Aspect(Float.NaN)).encode()))
    }

    @Test
    fun whatWasChosenBeforeOffIsKept() {
        val off = Profile(ZoomChoice.Off, beforeOff = ZoomChoice.Aspect(2.39f))
        assertEquals("v1;off;crop;1.0;1.0;0.0;0;before=aspect:2.39", off.encode())
        assertEquals(off, Profile.decode(off.encode()))
        assertEquals(Profile(ZoomChoice.Off), Profile.decode("v1;off;crop;1.0;1.0;0.0;0;before=nonsense"))
        // It only means something while the zoom is off.
        assertEquals("v1;auto;crop;1.0;1.0;0.0;0", Profile(ZoomChoice.Auto, beforeOff = ZoomChoice.Aspect(2f)).encode())
        assertEquals(Profile(), Profile.decode("v1;auto;crop;1.0;1.0;0.0;0;before=aspect:2.39"))
    }

    @Test
    fun decodeForgivesSmallThings() {
        // A shape from a later version: the safe one is used.
        assertEquals(Profile(), Profile.decode("v1;auto;round;1.0;1.0;0.0;0"))
        // More parts than this version knows are left alone.
        assertEquals(
            Profile(ZoomChoice.Auto, ZoomPrefs(keepSubtitles = true)),
            Profile.decode("v1;auto;crop;1.0;1.0;0.0;1;later;things"),
        )
        // Only "1" switches the subtitle strip on.
        for (flag in listOf("0", "", "true", "yes", "2", "1.0")) {
            assertEquals(flag, Profile(), Profile.decode("v1;auto;crop;1.0;1.0;0.0;$flag"))
        }
        // Whole numbers are numbers too.
        assertEquals(Profile(ZoomChoice.Aspect(2f), ZoomPrefs(fill = 0f, extra = 2f, shiftY = 1f)), Profile.decode("v1;aspect:2;crop;0;2;1;0"))
    }

    @Test
    fun decodeBringsPreferencesWithinTheirLimits() {
        assertEquals(
            Profile(ZoomChoice.Off, ZoomPrefs(Shape.STRETCH, fill = 1f, extra = ZoomPrefs.MIN_EXTRA, shiftY = -1f)),
            Profile.decode("v1;off;stretch;7;0.3;-3;0"),
        )
        assertEquals(
            Profile(ZoomChoice.Auto, ZoomPrefs(fill = 0f, extra = ZoomPrefs.MAX_EXTRA, shiftY = 1f)),
            Profile.decode("v1;auto;crop;-1;99;1.5;0"),
        )
        assertEquals(Profile(), Profile.decode("v1;auto;crop;NaN;NaN;NaN;0"))
        assertEquals(
            Profile(ZoomChoice.Auto, ZoomPrefs(fill = 1f, extra = ZoomPrefs.MAX_EXTRA, shiftY = -1f)),
            Profile.decode("v1;auto;crop;Infinity;Infinity;-Infinity;0"),
        )
    }

    @Test
    fun choicesCompareByWhatTheyAre() {
        assertEquals(ZoomChoice.Aspect(2.39f), ZoomChoice.Aspect(2.39f))
        assertNotEquals(ZoomChoice.Aspect(2.39f), ZoomChoice.Aspect(2.35f))
        assertNotEquals(ZoomChoice.Auto, ZoomChoice.Off)
        assertEquals("Off", ZoomChoice.Off.toString())
        assertEquals("Auto", ZoomChoice.Auto.toString())
        // A new profile finds the bars by itself and crops.
        assertEquals(Profile(ZoomChoice.Auto, ZoomPrefs(Shape.CROP, 1f, 1f, 0f, false)), Profile())
    }

    // Shape, RememberScope, ZoomPrefs

    @Test
    fun shapeKeys() {
        for (shape in Shape.values()) assertEquals(shape, Shape.of(shape.key))
        assertEquals(listOf("crop", "balanced", "stretch"), Shape.values().map { it.key })
        for (unknown in listOf(null, "", "CROP", "Stretch", "fill", " crop")) assertEquals(Shape.CROP, Shape.of(unknown))
    }

    @Test
    fun rememberScopeKeys() {
        for (scope in RememberScope.values()) assertEquals(scope, RememberScope.of(scope.key))
        assertEquals(listOf("title", "app", "none"), RememberScope.values().map { it.key })
        for (unknown in listOf(null, "", "TITLE", "App", "film")) assertEquals(RememberScope.TITLE, RememberScope.of(unknown))
    }

    @Test
    fun normalizedHoldsPreferencesWithinTheirLimits() {
        assertEquals(
            ZoomPrefs(Shape.STRETCH, 0f, ZoomPrefs.MIN_EXTRA, 1f, true),
            ZoomPrefs(Shape.STRETCH, fill = -1f, extra = 0.2f, shiftY = 5f, keepSubtitles = true).normalized(),
        )
        assertEquals(
            ZoomPrefs(Shape.BALANCED, 1f, ZoomPrefs.MAX_EXTRA, -1f, false),
            ZoomPrefs(Shape.BALANCED, fill = 2f, extra = 3f, shiftY = -5f).normalized(),
        )
        assertEquals(ZoomPrefs(), ZoomPrefs(fill = Float.NaN, extra = Float.NaN, shiftY = Float.NaN).normalized())
        val fine = ZoomPrefs(Shape.BALANCED, 0.3f, 1.7f, -0.4f, true)
        assertEquals(fine, fine.normalized())
        assertEquals(ZoomPrefs(Shape.CROP, 1f, 1f, 0f, false), ZoomPrefs())
    }

    // Presets

    @Test
    fun presetsRunFromNarrowToWide() {
        assertEquals(8, Presets.ASPECTS.size)
        assertEquals(Presets.ASPECTS.sorted(), Presets.ASPECTS)
        assertEquals(Presets.ASPECTS.size, Presets.ASPECTS.toSet().size)
        assertEquals(4f / 3f, Presets.ASPECTS.first(), 0f)
        assertEquals(2.76f, Presets.ASPECTS.last(), 0f)
        assertTrue(Presets.ASPECTS.containsAll(listOf(Presets.FOUR_THREE, Presets.SIXTEEN_NINE, 1.85f, 2.0f, 2.2f, 2.35f, 2.39f)))
    }

    @Test
    fun presetLabels() {
        assertEquals(
            listOf("4:3", "16:9", "1.85:1", "2.00:1", "2.20:1", "2.35:1", "2.39:1", "2.76:1"),
            Presets.ASPECTS.map { Presets.label(it) },
        )
        // The two shapes people know by their fraction are named so even when measured roughly.
        assertEquals("4:3", Presets.label(1.33f))
        assertEquals("16:9", Presets.label(1.78f))
        assertEquals("1.30:1", Presets.label(1.3f))
        assertEquals("1.80:1", Presets.label(1.8f))
        assertEquals("2.42:1", Presets.label(2.424f))
    }

    @Test
    fun presetLabelsUseADotInEveryLanguage() {
        for (tag in listOf("de-DE", "fr-FR", "ar-EG")) {
            inLocale(tag) { assertEquals("2.39:1", Presets.label(2.39f)) }
        }
    }

    @Test
    fun nearestFindsThePresetNextToAMeasuredShape() {
        for (preset in Presets.ASPECTS) assertEquals(preset, Presets.nearest(preset))
        assertEquals(2.39f, Presets.nearest(2.4f))
        assertEquals(2.39f, Presets.nearest(2.42f))
        assertEquals(2.35f, Presets.nearest(2.36f))
        assertEquals(2.35f, Presets.nearest(2.33f))
        assertEquals(Presets.SIXTEEN_NINE, Presets.nearest(1.8f))
        assertEquals(1.85f, Presets.nearest(1.82f))
        assertEquals(Presets.FOUR_THREE, Presets.nearest(1.3f))
        assertEquals(2.76f, Presets.nearest(2.79f))
    }

    @Test
    fun nearestGivesNothingForAShapeBetweenPresets() {
        for (odd in listOf(0.5f, 1f, 1.2f, 1.5f, 1.6f, 1.93f, 2.1f, 2.28f, 2.5f, 2.6f, 3.2f)) {
            assertNull("$odd", Presets.nearest(odd))
        }
        assertNull(Presets.nearest(Float.NaN))
        assertNull(Presets.nearest(Float.POSITIVE_INFINITY))
    }

    @Test
    fun nearestTakesItsOwnTolerance() {
        assertEquals(2.39f, Presets.nearest(2.5f, tolerance = 0.2f))
        assertEquals(2.76f, Presets.nearest(2.6f, tolerance = 0.2f))
        assertNull(Presets.nearest(2.4f, tolerance = 0.005f))
        assertEquals(2.39f, Presets.nearest(2.39f, tolerance = 0f))
        assertNull(Presets.nearest(2.391f, tolerance = 0f))
        // However loose, it is still the closest one that is given.
        assertEquals(2.0f, Presets.nearest(2.05f, tolerance = 5f))
        assertEquals(Presets.FOUR_THREE, Presets.nearest(0.1f, tolerance = 5f))
    }

    // Titles

    @Test
    fun normalizeMakesTheSameFilmTheSameKey() {
        assertEquals("the matrix", Titles.normalize("  The  Matrix \n"))
        assertEquals("blade runner 2049", Titles.normalize("Blade\tRunner\r\n2049"))
        assertEquals(Titles.normalize("BLADE RUNNER 2049"), Titles.normalize(" blade   runner 2049"))
        assertEquals("x", Titles.normalize("X"))
        assertEquals("s1:e4 – the long night", Titles.normalize("S1:E4 – The Long Night"))
        assertEquals("amélie", Titles.normalize("AMÉLIE"))
        assertEquals("七人の侍", Titles.normalize(" 七人の侍 "))
    }

    @Test
    fun normalizeKeepsDifferentFilmsApart() {
        assertNotEquals(Titles.normalize("Alien"), Titles.normalize("Aliens"))
        assertNotEquals(Titles.normalize("Blade Runner"), Titles.normalize("BladeRunner"))
        assertNotEquals(Titles.normalize("Rocky II"), Titles.normalize("Rocky III"))
    }

    @Test
    fun normalizeGivesNothingForNoTitle() {
        assertNull(Titles.normalize(null))
        assertNull(Titles.normalize(""))
        assertNull(Titles.normalize("   "))
        assertNull(Titles.normalize("\n\t \r"))
    }

    @Test
    fun normalizeRefusesTextTooLongToBeATitle() {
        assertEquals("a".repeat(200), Titles.normalize("A".repeat(200)))
        assertNull(Titles.normalize("a".repeat(201)))
        // The length is taken after the spaces are tidied.
        assertEquals(199, Titles.normalize(List(100) { "a" }.joinToString("   "))!!.length)
        assertNull(Titles.normalize(List(101) { "a" }.joinToString("   ")))
        assertEquals(200, Titles.normalize("   " + "b".repeat(200) + "   ")!!.length)
    }

    @Test
    fun normalizeDoesNotDependOnTheDevicesLanguage() {
        // In Turkish a capital I becomes a dotless ı; the key must not change with the language.
        inLocale("tr-TR") { assertEquals("titanic iii", Titles.normalize("TITANIC III")) }
        inLocale("en-US") { assertEquals("titanic iii", Titles.normalize("TITANIC III")) }
    }
}
