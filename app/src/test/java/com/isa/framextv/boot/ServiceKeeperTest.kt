package com.isa.framextv.boot

import com.isa.framextv.helper.Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceKeeperTest {

    private val other = "com.other/com.other.Reader"
    private val own = Protocol.SERVICE_COMPONENT

    @Test
    fun aWantedServiceThatWasDroppedIsPutBackBesideTheOthers() {
        assertEquals("$other:$own", ServiceKeeper.listToWrite(true, other))
        assertEquals(own, ServiceKeeper.listToWrite(true, ""))
        assertEquals(own, ServiceKeeper.listToWrite(true, null))
    }

    @Test
    fun aServiceThatIsListedIsLeftAlone() {
        assertNull(ServiceKeeper.listToWrite(true, "$other:$own"))
        assertNull(ServiceKeeper.listToWrite(true, "com.isa.framextv/.service.FrameXService"))
    }

    @Test
    fun aServiceSwitchedOffOnPurposeOrNeverUsedStaysOff() {
        assertNull(ServiceKeeper.listToWrite(false, other))
        assertNull(ServiceKeeper.listToWrite(null, other))
    }

    @Test
    fun aServiceThatVanishedWithoutARestartWasStoppedByForce() {
        assertTrue(ServiceKeeper.wasStopped(ranIn = "17", now = "17"))
        // After a restart it is the projector that dropped it.
        assertFalse(ServiceKeeper.wasStopped(ranIn = "17", now = "18"))
        // Not known: then a wanted service is put back, as after a restart.
        assertFalse(ServiceKeeper.wasStopped(ranIn = null, now = "18"))
        assertFalse(ServiceKeeper.wasStopped(ranIn = null, now = null))
    }
}
