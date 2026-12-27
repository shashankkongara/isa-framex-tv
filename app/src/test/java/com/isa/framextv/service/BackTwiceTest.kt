package com.isa.framextv.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackTwiceTest {

    private val done = ArrayList<String>()
    private var selected: String? = "an.app"
    private val back = BackTwice(object : BackTwice.Host {
        override fun selectedApp() = selected
        override fun close(app: String) { done.add("close $app") }
        override fun pressBack() { done.add("back") }
        override fun held() { done.add("held") }
    })

    private fun press(at: Long) = back.onBack(true, false, at) && back.onBack(false, false, at + 60)

    @Test
    fun twoPressesCloseTheSelectedApp() {
        assertTrue(press(1000))
        assertTrue(press(1200))
        assertEquals(listOf("close an.app"), done)
    }

    @Test
    fun onePressIsGivenToTheHomeScreenAndItsEchoGoesThrough() {
        press(1000)
        back.onTimer(back.deadlineMs)
        assertEquals(listOf("back"), done)
        assertFalse(back.onBack(true, false, 1500))
    }

    @Test
    fun anotherButtonGivesTheBackAtOnce() {
        press(1000)
        back.onOtherButton(1100)
        assertEquals(listOf("back"), done)
    }

    @Test
    fun heldItIsTheLongPress() {
        back.onBack(true, false, 1000)
        back.onTimer(back.deadlineMs)
        assertTrue(back.onBack(false, false, 1900))
        assertEquals(listOf("held"), done)
    }

    @Test
    fun withNoAppSelectedBackIsLeftAlone() {
        selected = null
        assertFalse(back.onBack(true, false, 1000))
        assertFalse(back.onBack(false, false, 1060))
    }

    @Test
    fun theIconNamesTheApp() {
        val apps = listOf("Netflix" to "com.netflix.ninja", "Apple TV" to "com.apple.tv")
        assertEquals("com.netflix.ninja", HomeIcons.appNamed(listOf("netflix"), apps))
        assertEquals("com.apple.tv", HomeIcons.appNamed(listOf("Apple TV, app"), apps))
        assertNull(HomeIcons.appNamed(listOf("Netflix Original film"), apps))
    }
}
