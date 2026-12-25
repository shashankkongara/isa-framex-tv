package com.isa.framextv.helper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket

class DoorwayTest {

    @Test
    fun theUsualPortIsUsedWhenItIsFree() {
        val port = ServerSocket(0, 1, Protocol.LOOPBACK).use { it.localPort }
        Doorway.open(port).use { assertEquals(port, it.localPort) }
    }

    @Test
    fun aTakenPortIsNoReasonToGiveUp() {
        ServerSocket(0, 1, Protocol.LOOPBACK).use { stranger ->
            Doorway.open(stranger.localPort).use { ours ->
                assertNotEquals(stranger.localPort, ours.localPort)
                // One the app accepts from the announcement.
                assertTrue(ours.localPort in 1024..65535)
                assertTrue(ours.inetAddress.isLoopbackAddress)
                Socket(Protocol.LOOPBACK, ours.localPort).use { ours.accept().close() }
            }
        }
    }
}
