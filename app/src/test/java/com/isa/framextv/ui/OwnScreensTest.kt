package com.isa.framextv.ui

import com.isa.framextv.core.Profile
import com.isa.framextv.core.RememberScope
import com.isa.framextv.core.ZoomChoice
import com.isa.framextv.service.ProfileKeeper
import com.isa.framextv.service.ProfileShelf
import com.isa.framextv.service.VideoAppRule
import com.isa.framextv.service.WatchTracker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnScreensTest {

    private val own = "com.isa.framextv"
    private val home = "com.example.home"

    @After
    fun noFilm() {
        OwnScreens.filmInFront = false
    }

    /** The rule the zoom service goes by: system screens, the home screen and this app's pages. */
    private fun offLimits(pkg: String?) = VideoAppRule.isOffLimits(pkg, home) || OwnScreens.isPage(pkg, own)

    @Test
    fun thePagesAreToldFromTheTestFilm() {
        assertTrue(OwnScreens.isPage(own, own))
        OwnScreens.filmInFront = true
        assertFalse(OwnScreens.isPage(own, own))
    }

    @Test
    fun otherAppsAreNeverOwnPages() {
        for (film in listOf(true, false)) {
            OwnScreens.filmInFront = film
            assertFalse(OwnScreens.isPage("com.netflix.ninja", own))
            assertFalse(OwnScreens.isPage(null, own))
        }
    }

    /** "Take the zoom off while paused" is off, the test film was zoomed, and Back leads to the Set up page. */
    @Test
    fun aPageDoesNotKeepTheTestFilmsZoom() {
        val watch = WatchTracker()
        OwnScreens.filmInFront = true
        watch.update(0, true, !offLimits(own), playing = true, paused = false, hold = false, unzoomWhenPaused = false)
        assertTrue(watch.watching)
        OwnScreens.filmInFront = false
        watch.update(10_000, true, !offLimits(own), playing = false, paused = null, hold = false, unzoomWhenPaused = false)
        assertFalse(watch.watching)
        // Nor does music from another app make a film of the page.
        watch.update(11_000, true, !offLimits(own), playing = true, paused = null, hold = false, unzoomWhenPaused = true)
        assertFalse(watch.watching)
    }

    /** Help, "Open the panel now", Zoom to Off; then the test film, which must still be zoomed. */
    @Test
    fun aChoiceTriedOverAPageIsNotKept() {
        val saved = HashMap<Pair<RememberScope, String?>, Profile>()
        val shelf = object : ProfileShelf {
            override fun find(pkg: String, title: String?) =
                saved[RememberScope.TITLE to title]?.let { ProfileShelf.Saved(it, RememberScope.TITLE) }
                    ?: saved[RememberScope.APP to null]?.let { ProfileShelf.Saved(it, RememberScope.APP) }

            override fun save(scope: RememberScope, pkg: String, title: String?, profile: Profile) {
                saved[scope to title] = profile
            }

            override fun forget(scope: RememberScope, pkg: String, title: String?) {
                saved.remove(scope to title)
            }
        }
        val keeper = ProfileKeeper(shelf) { Profile(choice = ZoomChoice.Auto) to RememberScope.TITLE }
        keeper.open(own, null, passingThrough = offLimits(own))
        keeper.choose(ZoomChoice.Off)
        assertTrue(saved.isEmpty())
        OwnScreens.filmInFront = true
        keeper.open(own, "FrameX test film", passingThrough = offLimits(own))
        assertEquals(ZoomChoice.Auto, keeper.profile.choice)
    }
}
