package com.isa.framextv.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the app may switch wireless debugging on, given how Android takes it. */
class WirelessSwitchTest {

    /** Android's switch. On a network that is not trusted it goes off again by itself, with a question on screen. */
    private class Phone : WirelessSwitch.Device {
        var on: Boolean? = false
        var allowed = true
        var trusted = true
        var network = true
        var wifi: Boolean? = true
        var questions = 0

        override fun isOn() = on
        override fun maySwitch() = allowed
        override fun switchOn(): Boolean {
            when {
                wifi == false -> on = false
                trusted -> on = true
                else -> {
                    on = false
                    questions++
                }
            }
            return true
        }

        override fun onNetwork() = network
        override fun onWifi() = wifi
        override var refusedUnseen = false
        override fun note(message: String) = Unit
    }

    private val phone = Phone()

    @Test
    fun aSwitchThatIsOnIsLeftAlone() {
        phone.on = true
        phone.refusedUnseen = true
        assertEquals(Wireless.ON, WirelessSwitch(phone).turnOn(viewerPresent = false))
    }

    @Test
    fun withoutTheRightToSwitchOnlyAnUnknownStateIsWorthASearch() {
        phone.allowed = false
        assertEquals(Wireless.OFF, WirelessSwitch(phone).turnOn(viewerPresent = true))
        phone.on = null
        assertEquals(Wireless.ON, WirelessSwitch(phone).turnOn(viewerPresent = true))
    }

    @Test
    fun aQuestionNobodyAskedForComesOnceAndNotAgainAfterARestart() {
        phone.trusted = false
        val first = WirelessSwitch(phone)
        assertEquals(Wireless.SWITCHED_ON, first.turnOn(viewerPresent = false))
        first.noPort()
        assertEquals(Wireless.OFF, first.turnOn(viewerPresent = false))
        // The projector restarts: a new object, the same memory.
        assertEquals(Wireless.OFF, WirelessSwitch(phone).turnOn(viewerPresent = false))
        assertEquals(1, phone.questions)
    }

    @Test
    fun aViewerWhoStartsTheHelperIsAskedAgainAndSettlesIt() {
        phone.trusted = false
        phone.refusedUnseen = true
        val switch = WirelessSwitch(phone)
        assertEquals(Wireless.SWITCHED_ON, switch.turnOn(viewerPresent = true))
        assertEquals(1, phone.questions)
        phone.trusted = true
        switch.worked()
        assertFalse(phone.refusedUnseen)
        phone.on = false
        assertEquals(Wireless.SWITCHED_ON, WirelessSwitch(phone).turnOn(viewerPresent = false))
    }

    @Test
    fun aPortThatIsOnlySlowIsNoRefusal() {
        val switch = WirelessSwitch(phone)
        switch.turnOn(viewerPresent = false)
        switch.noPort()
        assertFalse(phone.refusedUnseen)
        assertEquals(Wireless.ON, switch.turnOn(viewerPresent = false))
    }

    @Test
    fun theOneGoIsNotWastedWithoutWifi() {
        val switch = WirelessSwitch(phone)
        phone.network = false
        assertEquals(Wireless.OFF, switch.turnOn(viewerPresent = false))
        // A network cable is a network, but not one Android offers wireless debugging on.
        phone.network = true
        phone.wifi = false
        assertEquals(Wireless.OFF, switch.turnOn(viewerPresent = false))
        phone.wifi = true
        assertEquals(Wireless.SWITCHED_ON, switch.turnOn(viewerPresent = false))
    }

    @Test
    fun wifiThatDropsOutIsNoRefusal() {
        val switch = WirelessSwitch(phone)
        switch.turnOn(viewerPresent = false)
        phone.on = false
        phone.wifi = false
        switch.noPort()
        assertFalse(phone.refusedUnseen)
    }

    @Test
    fun aViewerWithoutWifiIsNotKeptWaitingForAQuestion() {
        phone.wifi = false
        assertEquals(Wireless.ON, WirelessSwitch(phone).turnOn(viewerPresent = true))
    }

    @Test
    fun whenAndroidDoesNotTellAboutWifiAnyNetworkWillDo() {
        phone.wifi = null
        assertEquals(Wireless.SWITCHED_ON, WirelessSwitch(phone).turnOn(viewerPresent = false))
        assertTrue(phone.on == true)
    }

    @Test
    fun wifiThatComesBackGetsAnotherGo() {
        val switch = WirelessSwitch(phone)
        assertEquals(Wireless.SWITCHED_ON, switch.turnOn(viewerPresent = false))
        phone.on = false
        phone.wifi = false
        switch.noPort()
        assertEquals(Wireless.OFF, switch.turnOn(viewerPresent = false))
        phone.wifi = true
        assertEquals(Wireless.SWITCHED_ON, switch.turnOn(viewerPresent = false))
    }
}
