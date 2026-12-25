package com.isa.framextv.sense

import org.junit.Assert.assertEquals
import org.junit.Test

class FrontWindowTest {

    private fun app(layer: Int, focused: Boolean = false, active: Boolean = false, small: Boolean = false) =
        WindowFacts(isApp = true, isFocused = focused, isActive = active, isPictureInPicture = small, layer = layer)

    /** A system bar, a keyboard or an overlay. */
    private fun other(layer: Int, focused: Boolean = false, active: Boolean = false) =
        WindowFacts(isApp = false, isFocused = focused, isActive = active, isPictureInPicture = false, layer = layer)

    @Test
    fun takesTheAppWindowWithFocus() {
        // A system bar lies above, but only app windows count.
        assertEquals(1, FrontWindow.choose(listOf(other(5), app(3, focused = true, active = true), app(2))))
    }

    @Test
    fun takesTheFocusedWindowEvenWhenAnotherIsHigher() {
        assertEquals(1, FrontWindow.choose(listOf(app(4), app(2, focused = true))))
    }

    @Test
    fun looksBehindAPanelThatHoldsTheFocus() {
        // The system's panel, or this app's own, has the focus. The film is the top app window under it.
        val windows = listOf(other(9, focused = true, active = true), app(1), app(3))
        assertEquals(2, FrontWindow.choose(windows))
    }

    @Test
    fun prefersTheWindowInUseToTheTopOne() {
        assertEquals(1, FrontWindow.choose(listOf(app(5), app(2, active = true), other(9, focused = true))))
    }

    @Test
    fun passesOverASmallWindowOnTop() {
        val windows = listOf(app(7, small = true), app(2), other(9, focused = true))
        assertEquals(1, FrontWindow.choose(windows))
    }

    @Test
    fun aSmallWindowWithFocusIsStillInFront() {
        assertEquals(0, FrontWindow.choose(listOf(app(7, focused = true, small = true), app(2))))
    }

    @Test
    fun doesNotDependOnTheOrderOfTheList() {
        val windows = listOf(app(1), other(9, focused = true), app(3), app(2))
        assertEquals(2, FrontWindow.choose(windows))
        assertEquals(1, FrontWindow.choose(windows.reversed()))
    }

    @Test
    fun findsNothingWithoutAnAppWindow() {
        assertEquals(-1, FrontWindow.choose(emptyList()))
        assertEquals(-1, FrontWindow.choose(listOf(other(1, focused = true), other(2))))
        // The only app window is a small one without focus: not what the viewer is looking at.
        assertEquals(-1, FrontWindow.choose(listOf(app(3, small = true), other(4, focused = true))))
    }
}
