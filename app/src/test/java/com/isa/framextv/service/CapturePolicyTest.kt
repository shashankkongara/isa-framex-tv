package com.isa.framextv.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapturePolicyTest {
    @Test fun meterFailuresCannotStallTheLaser() {
        for (working in listOf(true, false)) {
            assertFalse(allowFrameCapture("hengshan", "SmartLaser 4K", working))
        }
    }

    @Test fun otherDevicesRetainTheirFallback() {
        assertTrue(allowFrameCapture("hengshan", "SmartTV", false))
        assertTrue(allowFrameCapture(null, null, false))
        assertFalse(allowFrameCapture("other", "other", true))
    }
}
