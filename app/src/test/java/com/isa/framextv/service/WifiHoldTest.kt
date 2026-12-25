package com.isa.framextv.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiHoldTest {

    private val log = ArrayList<String>()

    @Test
    fun itIsTakenOnceAndLetGoOnce() {
        val hold = Hold({ log += "take" }, { log += "give" })
        hold.want(false)
        hold.want(true)
        hold.want(true)
        assertTrue(hold.isHeld)
        hold.want(false)
        hold.want(false)
        assertFalse(hold.isHeld)
        assertEquals(listOf("take", "give"), log)
    }

    @Test
    fun whatTheSystemRefusesIsNotAskedForAgain() {
        val hold = Hold({ log += "take"; throw SecurityException("no") }, { log += "give" })
        hold.want(true)
        hold.want(true)
        hold.want(false)
        assertFalse(hold.isHeld)
        assertEquals(listOf("take"), log)
    }
}
