package com.isa.framextv.service

import com.isa.framextv.core.Profile
import com.isa.framextv.core.RememberScope
import com.isa.framextv.core.Titles
import com.isa.framextv.core.ZoomChoice
import com.isa.framextv.core.ZoomPrefs

/** Where profiles are kept between films. The app's ProfileStore, or a stand-in in tests. */
interface ProfileShelf {
    /** The profile for [title] in [pkg], else the one for the whole app, else null. */
    fun find(pkg: String, title: String?): Saved?

    /** Stores [profile]. [scope] is never NONE here. */
    fun save(scope: RememberScope, pkg: String, title: String?, profile: Profile)

    /** Removes what [save] stored for the same arguments. */
    fun forget(scope: RememberScope, pkg: String, title: String?)

    /** A stored profile and the place it was found in. */
    data class Saved(val profile: Profile, val scope: RememberScope)
}

/**
 * Holds the profile of the film in front and saves what the viewer changes in the right place:
 * for the film, for the whole app, or only for this visit to the app.
 */
class ProfileKeeper(
    private val shelf: ProfileShelf,
    /** The profile and remember scope a film starts with when nothing is saved for it. */
    private val defaults: () -> Pair<Profile, RememberScope>,
) {

    /** [scope] is NONE, or TITLE when the viewer wanted it kept for a film whose title is not known. */
    private class Visit(val pkg: String, val profile: Profile, val scope: RememberScope)

    /** The app the profile is for. */
    var pkg: String? = null
        private set

    /** The film the profile is for, when its title is known. */
    var title: String? = null
        private set

    /** What the viewer chose, or the defaults. */
    var profile: Profile = Profile()
        private set

    /** Where the viewer's changes are remembered. */
    var scope: RememberScope = RememberScope.TITLE
        private set

    /**
     * True when the last change was meant for the film but its title is not known, so it only lasts
     * until the viewer leaves the app.
     */
    var keptForVisitOnly: Boolean = false
        private set

    /** Where on the shelf the profile now lies, or null when it is not on it. */
    private var place: RememberScope? = null

    /** A profile that is not on the shelf: it lasts as long as the visit to its app. */
    private var visit: Visit? = null

    /** Since when nothing has been on in the app of [visit], or [NOT_IDLE]. */
    private var idleSinceMs = NOT_IDLE

    /** The app in front is a system screen: changes made over it are not worth keeping. */
    private var passing = false

    /**
     * Loads the profile for [title] in [pkg]. [passingThrough] is true when [pkg] is a system
     * screen such as a volume or settings overlay: coming back from it is not a new visit.
     */
    fun open(pkg: String?, title: String?, passingThrough: Boolean = false) {
        if (pkg != this.pkg && !passingThrough && visit?.pkg != pkg) visit = null
        this.pkg = pkg
        this.title = title
        passing = passingThrough
        keptForVisitOnly = false
        val saved = pkg?.let { shelf.find(it, title) }
        // A choice for a film without a title gives way to one that was saved for the film in front.
        val kept = visit?.takeIf {
            it.pkg == pkg && !(it.scope == RememberScope.TITLE && saved?.scope == RememberScope.TITLE)
        }
        val found = saved.takeIf { kept == null }
        when {
            kept != null -> {
                profile = kept.profile
                scope = kept.scope
                place = null
            }
            found != null -> {
                profile = found.profile
                scope = found.scope
                place = found.scope
            }
            else -> {
                val (startProfile, startScope) = defaults()
                profile = startProfile
                scope = startScope
                place = null
            }
        }
    }

    /** True when the viewer has made a choice for [pkg] that is still remembered. */
    fun hasChoiceFor(pkg: String, title: String?): Boolean =
        visit?.pkg == pkg || shelf.find(pkg, title) != null

    /**
     * Ends the visit once nothing has been on for [VISIT_ENDS_MS], so that tonight's choice for a
     * film without a title is not waiting for whatever is started tomorrow. [active] is true while a
     * film plays or is paused, or the viewer is choosing. [nowMs] must also run while the device
     * sleeps. Returns true when [profile] has changed.
     */
    fun idle(nowMs: Long, active: Boolean): Boolean {
        val over = visit
        // Looked at before [active]: the first thing heard after a night in standby may be tomorrow's film.
        val ended = over != null && idleSinceMs != NOT_IDLE && nowMs - idleSinceMs >= VISIT_ENDS_MS
        if (over == null || (active && !ended)) {
            idleSinceMs = NOT_IDLE
            return false
        }
        if (idleSinceMs == NOT_IDLE) idleSinceMs = nowMs
        if (!ended) return false
        idleSinceMs = NOT_IDLE
        visit = null
        if (over.pkg != pkg) return false
        open(pkg, title, passing)
        return true
    }

    /** The viewer picked a zoom. */
    fun choose(choice: ZoomChoice) {
        val before = when {
            choice != ZoomChoice.Off -> null
            profile.choice != ZoomChoice.Off -> profile.choice
            else -> profile.beforeOff
        }
        profile = profile.copy(choice = choice, beforeOff = before)
        store()
    }

    /** The viewer changed how the zoom is shaped. */
    fun changePrefs(prefs: ZoomPrefs) {
        profile = profile.copy(prefs = prefs.normalized())
        store()
    }

    /** The viewer picked another place to remember: the profile moves there and leaves the old place. */
    fun remember(newScope: RememberScope) {
        val app = pkg ?: return
        if (passing) return
        place?.let { shelf.forget(it, app, title) }
        place = null
        if (visit?.pkg == app) visit = null
        scope = newScope
        store()
    }

    /** True when nothing was changed for the film and the app in front. */
    val isDefault: Boolean get() = place == null && visit?.pkg != pkg && profile == defaults().first

    /**
     * Forgets what the viewer changed for this film, for its app and for this visit. The film then has
     * what every film starts with. Choices for other films in the app stay.
     */
    fun reset() {
        val app = pkg ?: return
        if (!passing) {
            shelf.forget(RememberScope.TITLE, app, title)
            shelf.forget(RememberScope.APP, app, null)
        }
        if (visit?.pkg == app) visit = null
        open(app, title, passing)
    }

    /**
     * The on/off button: switches the zoom off, or back to what it was (automatic when that is
     * not known). Returns true when the zoom is now on.
     *
     * [insteadOfAuto] is given where the bars cannot be seen. Automatic zooms nothing there, so to
     * the viewer it is the same as off: the button then brings this shape. [zooms] tells whether a
     * shape makes a difference on this screen; one that does not is not worth going back to (the
     * viewer only came past it on the way to off).
     */
    fun toggle(
        insteadOfAuto: ZoomChoice.Aspect? = null,
        zooms: (ZoomChoice.Aspect) -> Boolean = { true },
    ): Boolean {
        val now = profile.choice
        val isOff = now == ZoomChoice.Off || (now == ZoomChoice.Auto && insteadOfAuto != null)
        if (!isOff) {
            choose(ZoomChoice.Off)
            return false
        }
        val before = (profile.beforeOff as? ZoomChoice.Aspect)?.takeIf(zooms)
        choose(before ?: insteadOfAuto ?: ZoomChoice.Auto)
        return true
    }

    private fun store() {
        val app = pkg ?: return
        keptForVisitOnly = false
        // A screen that is never zoomed has no use for a saved zoom; it would only clutter the list.
        if (passing) return
        when (scope) {
            RememberScope.NONE -> {
                visit = Visit(app, profile, scope)
                place = null
            }
            RememberScope.APP -> {
                shelf.save(RememberScope.APP, app, null, profile)
                place = RememberScope.APP
            }
            RememberScope.TITLE ->
                if (Titles.normalize(title) != null) {
                    shelf.save(RememberScope.TITLE, app, title, profile)
                    place = RememberScope.TITLE
                    // The film has a place of its own now.
                    if (visit?.pkg == app) visit = null
                } else {
                    // Without a title there is no film to file it under. Filed under the app, it would
                    // cut off part of every other film there for good; that only happens when the
                    // viewer asks for it.
                    visit = Visit(app, profile, scope)
                    place = null
                    keptForVisitOnly = true
                }
        }
    }

    companion object {
        /** After this long with nothing playing or paused the evening is over. */
        const val VISIT_ENDS_MS = 10 * 60_000L
        private const val NOT_IDLE = -1L
    }
}
