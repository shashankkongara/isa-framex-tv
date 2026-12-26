package com.isa.framextv.service

import com.isa.framextv.core.Profile
import com.isa.framextv.core.RememberScope
import com.isa.framextv.core.Shape
import com.isa.framextv.core.Titles
import com.isa.framextv.core.ZoomChoice
import com.isa.framextv.core.ZoomPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileKeeperTest {

    /** Keeps profiles the way the app's store does: by app, and by app and film. */
    private class FakeShelf : ProfileShelf {
        val saved = HashMap<String, Profile>()

        private fun key(scope: RememberScope, pkg: String, title: String?) =
            if (scope == RememberScope.TITLE) "t|$pkg|${Titles.normalize(title)}" else "a|$pkg"

        override fun find(pkg: String, title: String?): ProfileShelf.Saved? {
            if (Titles.normalize(title) != null) {
                saved[key(RememberScope.TITLE, pkg, title)]?.let { return ProfileShelf.Saved(it, RememberScope.TITLE) }
            }
            return saved[key(RememberScope.APP, pkg, null)]?.let { ProfileShelf.Saved(it, RememberScope.APP) }
        }

        override fun save(scope: RememberScope, pkg: String, title: String?, profile: Profile) {
            saved[key(scope, pkg, title)] = profile
        }

        override fun forget(scope: RememberScope, pkg: String, title: String?) {
            saved.remove(key(scope, pkg, title))
        }
    }

    private val shelf = FakeShelf()
    private var startScope = RememberScope.TITLE
    private val keeper = ProfileKeeper(shelf) { Profile(ZoomChoice.Auto, ZoomPrefs()) to startScope }
    private val app = "com.netflix.ninja"
    private val scope239 = ZoomChoice.Aspect(2.39f)

    @Test
    fun aNewFilmStartsFromTheDefaults() {
        keeper.open(app, "Dune")
        assertEquals(ZoomChoice.Auto, keeper.profile.choice)
        assertEquals(RememberScope.TITLE, keeper.scope)
        assertFalse(keeper.hasChoiceFor(app, "Dune"))
        assertTrue(shelf.saved.isEmpty())
    }

    @Test
    fun aResetForgetsTheFilmAndTheAppButNoOtherFilm() {
        keeper.open(app, "Arrival")
        keeper.choose(scope239)
        keeper.open(app, "Dune")
        assertTrue(keeper.isDefault)
        keeper.changePrefs(ZoomPrefs(extra = 1.88f))
        keeper.remember(RememberScope.APP)
        assertFalse(keeper.isDefault)
        keeper.reset()
        assertTrue(keeper.isDefault)
        assertEquals(Profile(ZoomChoice.Auto, ZoomPrefs()), keeper.profile)
        assertEquals(RememberScope.TITLE, keeper.scope)
        assertEquals(setOf("t|$app|arrival"), shelf.saved.keys)
    }

    @Test
    fun aResetAlsoEndsAChoiceForThisVisit() {
        startScope = RememberScope.NONE
        keeper.open(app, null)
        keeper.choose(ZoomChoice.Off)
        assertFalse(keeper.isDefault)
        keeper.reset()
        assertEquals(ZoomChoice.Auto, keeper.profile.choice)
        assertTrue(keeper.isDefault)
    }

    @Test
    fun aChoiceIsSavedForTheFilm() {
        keeper.open(app, "Dune")
        keeper.choose(scope239)
        assertEquals(setOf("t|$app|dune"), shelf.saved.keys)
        assertFalse(keeper.keptForVisitOnly)
        keeper.open(app, "Other film")
        assertEquals(ZoomChoice.Auto, keeper.profile.choice)
        keeper.open(app, "  DUNE ")
        assertEquals(scope239, keeper.profile.choice)
        assertEquals(RememberScope.TITLE, keeper.scope)
    }

    @Test
    fun nothingIsSavedOverAScreenThatIsNeverZoomed() {
        val home = "com.google.android.apps.tv.launcherx"
        keeper.open(home, null, passingThrough = true)
        keeper.choose(scope239)
        keeper.remember(RememberScope.APP)
        // The panel still shows what was picked, but none of it is kept.
        assertEquals(scope239, keeper.profile.choice)
        assertTrue(shelf.saved.isEmpty())
        assertFalse(keeper.hasChoiceFor(home, null))
        assertFalse(keeper.keptForVisitOnly)
        // The next real app saves as usual.
        keeper.open(app, "Dune")
        keeper.choose(scope239)
        assertEquals(setOf("t|$app|dune"), shelf.saved.keys)
    }

    @Test
    fun withoutATitleTheChoiceLastsForTheVisitAndSaysSo() {
        keeper.open(app, null)
        keeper.choose(scope239)
        assertTrue(shelf.saved.isEmpty())
        assertTrue(keeper.keptForVisitOnly)
        assertTrue(keeper.hasChoiceFor(app, null))
        assertEquals(RememberScope.TITLE, keeper.scope)
        // An overlay or the home screen in between is not the end of it, another app is.
        keeper.open("com.android.systemui", null, passingThrough = true)
        keeper.open(app, null)
        assertEquals(scope239, keeper.profile.choice)
        assertFalse(keeper.keptForVisitOnly)
        keeper.open("org.videolan.vlc", null)
        keeper.open(app, null)
        assertEquals(ZoomChoice.Auto, keeper.profile.choice)
    }

    @Test
    fun aChoiceWithoutATitleGivesWayToOneSavedForTheFilm() {
        shelf.save(RememberScope.TITLE, app, "Dune", Profile(ZoomChoice.Off))
        keeper.open(app, null)
        keeper.choose(scope239)
        keeper.open(app, "Dune")
        assertEquals(ZoomChoice.Off, keeper.profile.choice)
        // The title may also only have come late: then the choice still holds.
        keeper.open(app, "Other film")
        assertEquals(scope239, keeper.profile.choice)
    }

    @Test
    fun askedForTheWholeAppItIsSavedForTheWholeApp() {
        keeper.open(app, null)
        keeper.choose(scope239)
        keeper.remember(RememberScope.APP)
        assertEquals(setOf("a|$app"), shelf.saved.keys)
        assertFalse(keeper.keptForVisitOnly)
        keeper.open("org.videolan.vlc", null)
        keeper.open(app, null)
        assertEquals(scope239, keeper.profile.choice)
    }

    @Test
    fun aVisitEndsWhenNothingHasBeenOnForAWhile() {
        val end = ProfileKeeper.VISIT_ENDS_MS
        keeper.open(app, null)
        keeper.choose(scope239)
        assertFalse(keeper.idle(0, active = true))
        assertFalse(keeper.idle(1_000, active = false))
        assertFalse(keeper.idle(end, active = false))
        // Playing again starts the count afresh, so a long film never runs into it.
        assertFalse(keeper.idle(end + 500, active = true))
        assertFalse(keeper.idle(3 * end, active = false))
        assertFalse(keeper.idle(4 * end - 1, active = false))
        assertEquals(scope239, keeper.profile.choice)
        assertTrue(keeper.idle(4 * end, active = false))
        assertEquals(ZoomChoice.Auto, keeper.profile.choice)
        assertFalse(keeper.hasChoiceFor(app, null))
        assertFalse(keeper.idle(9 * end, active = false))
    }

    @Test
    fun aVisitAlsoEndsBehindTheHomeScreen() {
        keeper.open(app, null)
        keeper.choose(scope239)
        keeper.open("com.google.android.tvlauncher", null, passingThrough = true)
        assertFalse(keeper.idle(0, active = false))
        assertFalse(keeper.idle(ProfileKeeper.VISIT_ENDS_MS, active = false))
        keeper.open(app, null)
        assertEquals(ZoomChoice.Auto, keeper.profile.choice)
    }

    @Test
    fun changingPrefsSavesToo() {
        keeper.open(app, "Dune")
        keeper.changePrefs(ZoomPrefs(shape = Shape.STRETCH, fill = 3f))
        val saved = shelf.saved.getValue("t|$app|dune")
        assertEquals(Shape.STRETCH, saved.prefs.shape)
        assertEquals(1f, saved.prefs.fill, 0f)
    }

    @Test
    fun rememberMovesTheProfileAndForgetsTheOldPlace() {
        keeper.open(app, "Dune")
        keeper.choose(scope239)
        keeper.remember(RememberScope.APP)
        assertEquals(setOf("a|$app"), shelf.saved.keys)
        assertEquals(RememberScope.APP, keeper.scope)
        keeper.remember(RememberScope.TITLE)
        assertEquals(setOf("t|$app|dune"), shelf.saved.keys)
        keeper.remember(RememberScope.NONE)
        assertTrue(shelf.saved.isEmpty())
        assertEquals(scope239, keeper.profile.choice)
    }

    @Test
    fun rememberNowhereTakesTheAppsProfileAway() {
        keeper.open(app, null)
        keeper.choose(scope239)
        keeper.remember(RememberScope.APP)
        keeper.remember(RememberScope.NONE)
        assertTrue(shelf.saved.isEmpty())
        assertEquals(scope239, keeper.profile.choice)
    }

    @Test
    fun rememberedNowhereLastsForTheVisitToTheApp() {
        startScope = RememberScope.NONE
        keeper.open(app, "Dune")
        keeper.choose(scope239)
        assertTrue(shelf.saved.isEmpty())
        assertTrue(keeper.hasChoiceFor(app, "Dune"))
        keeper.open(app, "Next episode")
        assertEquals(scope239, keeper.profile.choice)
        assertEquals(RememberScope.NONE, keeper.scope)
        // A volume or settings overlay is not a new visit.
        keeper.open("com.android.systemui", null, passingThrough = true)
        keeper.open(app, "Next episode")
        assertEquals(scope239, keeper.profile.choice)
        // Another app is.
        keeper.open("org.videolan.vlc", null)
        keeper.open(app, "Dune")
        assertEquals(ZoomChoice.Auto, keeper.profile.choice)
        assertFalse(keeper.hasChoiceFor(app, "Dune"))
    }

    @Test
    fun aSavedProfileForTheAppIsChangedInPlace() {
        shelf.save(RememberScope.APP, app, null, Profile(scope239))
        keeper.open(app, "Dune")
        assertEquals(RememberScope.APP, keeper.scope)
        keeper.choose(ZoomChoice.Off)
        assertEquals(setOf("a|$app"), shelf.saved.keys)
        assertEquals(ZoomChoice.Off, shelf.saved.getValue("a|$app").choice)
    }

    @Test
    fun theOnOffButtonGoesBackToWhatItWas() {
        keeper.open(app, "Dune")
        keeper.choose(scope239)
        assertFalse(keeper.toggle())
        assertEquals(ZoomChoice.Off, keeper.profile.choice)
        assertEquals(ZoomChoice.Off, shelf.saved.getValue("t|$app|dune").choice)
        assertTrue(keeper.toggle())
        assertEquals(scope239, keeper.profile.choice)
    }

    @Test
    fun theOnOffButtonStillKnowsTheShapeOnAnotherDay() {
        keeper.open(app, "Dune")
        keeper.choose(scope239)
        keeper.toggle()
        keeper.open("org.videolan.vlc", null)
        keeper.open(app, "Dune")
        assertEquals(ZoomChoice.Off, keeper.profile.choice)
        assertTrue(keeper.toggle())
        assertEquals(scope239, keeper.profile.choice)
        assertNull(keeper.profile.beforeOff)
    }

    @Test
    fun theOnOffButtonTurnsAnOffFilmToAutomatic() {
        shelf.save(RememberScope.TITLE, app, "Dune", Profile(ZoomChoice.Off))
        keeper.open(app, "Dune")
        assertTrue(keeper.toggle())
        assertEquals(ZoomChoice.Auto, keeper.profile.choice)
    }

    @Test
    fun whereBarsCannotBeSeenTheOnOffButtonBringsAShapeAndTakesItAway() {
        keeper.open(app, null)
        assertTrue(keeper.toggle(insteadOfAuto = scope239))
        assertEquals(scope239, keeper.profile.choice)
        assertFalse(keeper.toggle(insteadOfAuto = scope239))
        assertEquals(ZoomChoice.Off, keeper.profile.choice)
        // It is this film's own shape that comes back, whatever was picked elsewhere meanwhile.
        assertTrue(keeper.toggle(insteadOfAuto = ZoomChoice.Aspect(2.0f)))
        assertEquals(scope239, keeper.profile.choice)
    }

    @Test
    fun fromOffTheOnOffButtonDoesNotGoBackToAnAutomaticThatZoomsNothing() {
        keeper.open(app, null)
        keeper.choose(ZoomChoice.Off)
        assertEquals(ZoomChoice.Auto, keeper.profile.beforeOff)
        assertTrue(keeper.toggle(insteadOfAuto = scope239))
        assertEquals(scope239, keeper.profile.choice)
    }

    @Test
    fun aShapeThatZoomsNothingIsNotBroughtBack() {
        val zooms = { shape: ZoomChoice.Aspect -> ShapeMemory.zooms(shape, 16f / 9f) }
        keeper.open(app, null)
        // Left from Off and right again: 16:9 was only passed.
        keeper.choose(ZoomChoice.Aspect(16f / 9f))
        keeper.choose(ZoomChoice.Off)
        assertTrue(keeper.toggle(insteadOfAuto = scope239, zooms = zooms))
        assertEquals(scope239, keeper.profile.choice)
        keeper.choose(ZoomChoice.Aspect(16f / 9f))
        keeper.choose(ZoomChoice.Off)
        assertTrue(keeper.toggle(zooms = zooms))
        assertEquals(ZoomChoice.Auto, keeper.profile.choice)
    }

    @Test
    fun whereBarsCanBeSeenTheOnOffButtonStillSwitchesAutomaticOffAndOn() {
        keeper.open(app, "Dune")
        assertFalse(keeper.toggle())
        assertTrue(keeper.toggle())
        assertEquals(ZoomChoice.Auto, keeper.profile.choice)
    }

    @Test
    fun withNoAppNothingIsSaved() {
        keeper.open(null, null)
        keeper.choose(scope239)
        keeper.remember(RememberScope.APP)
        assertTrue(shelf.saved.isEmpty())
        assertNull(keeper.pkg)
    }

    @Test
    fun aNightInStandbyEndsTheVisitEvenWhenAFilmIsTheFirstThingHeard() {
        keeper.open(app, null)
        keeper.choose(scope239)
        assertFalse(keeper.idle(1_000, active = false))
        // Nothing is asked while the projector sleeps; eight hours later a film is already on.
        assertTrue(keeper.idle(1_000 + 8 * 3_600_000L, active = true))
        assertEquals(ZoomChoice.Auto, keeper.profile.choice)
    }
}
