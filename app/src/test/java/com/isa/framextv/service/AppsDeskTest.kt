package com.isa.framextv.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppsDeskTest {

    private val sent = ArrayList<String>()
    private val desk = AppsDesk { line, onReply ->
        sent.add(line)
        onReply(if (line == "APPS") "OK a.one b.two home.screen c.vpn" else "OK")
    }

    @Test
    fun theAppInFrontIsOfferedFirstAndTheHomeScreenNever() {
        desk.open("b.two", "home.screen") {}
        assertEquals(listOf("a.one", "b.two", "c.vpn"), desk.apps)
        assertEquals("b.two", desk.picked)
        desk.pick(forward = true)
        desk.pick(forward = true)
        assertEquals("a.one", desk.picked)
        desk.pick(forward = false)
        assertEquals("c.vpn", desk.picked)
    }

    @Test
    fun closingTakesTheAppOffTheList() {
        desk.open(null, "home.screen") {}
        assertEquals("a.one", desk.close())
        assertEquals("CLOSE a.one", sent.last())
        assertEquals("b.two", desk.picked)
    }

    @Test
    fun closingAllSparesTheVpn() {
        desk.open(null, "home.screen") {}
        desk.closeAll()
        assertEquals("CLOSE a.one b.two", sent.last())
        assertEquals(listOf("c.vpn"), desk.apps)
        desk.closeAll()
        assertEquals("CLOSE a.one b.two", sent.last())
    }

    @Test
    fun withNothingOpenThereIsNothingToClose() {
        assertNull(desk.close())
        desk.closeAll()
        assertEquals(emptyList<String>(), sent)
    }
}
