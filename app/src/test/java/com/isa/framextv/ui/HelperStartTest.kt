package com.isa.framextv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class HelperStartTest {

    private fun told(failure: String?, running: Boolean = false, linked: Boolean = false, stepsShown: Boolean = false) =
        HelperStart.oldFailure(failure, running, linked, stepsShown)

    @Test
    fun anEarlierFailureIsTold() {
        assertEquals("No answer.", told(" No answer. "))
        assertEquals("", told(null))
        assertEquals("", told("  "))
    }

    @Test
    fun aFailureIsForgottenOnceTheHelperIsLinked() {
        assertEquals("", told("No answer.", linked = true))
    }

    @Test
    fun aFailureIsNotToldDuringANewStartOrTwice() {
        assertEquals("", told("No answer.", running = true))
        assertEquals("", told("No answer.", stepsShown = true))
    }
}
