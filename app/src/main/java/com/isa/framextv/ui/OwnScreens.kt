package com.isa.framextv.ui

/**
 * Which of this app's own screens is in front: the test film or one of the pages.
 *
 * The zoom service goes by the package of the app in front, and that is the same for both. The
 * test film is to be zoomed like any other film; the pages must never be, or their edges would be
 * cut off. Only the screens themselves know which one it is, so the test film says so here.
 */
internal object OwnScreens {

    /** True while the test film is the screen the viewer is looking at. Written on the main thread. */
    @Volatile
    var filmInFront: Boolean = false

    /** True when [pkg] is this app ([ownPkg]) and what it shows is one of its pages, not the test film. */
    fun isPage(pkg: String?, ownPkg: String): Boolean = pkg == ownPkg && !filmInFront
}
