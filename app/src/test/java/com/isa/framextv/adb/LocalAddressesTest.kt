package com.isa.framextv.adb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet6Address
import java.net.InetAddress

class LocalAddressesTest {

    /** An address from its digits; nothing is looked up. */
    private fun address(text: String): InetAddress = InetAddress.getByName(text)

    private val own = listOf(address("127.0.0.1"), address("192.168.1.20"), address("fe80::1c2d:3eff:fe4f:5a6b"))

    @Test
    fun anAddressOfThisDeviceIsRecognised() {
        assertTrue(LocalAddresses.anyIsOwn(listOf(address("192.168.1.20")), own))
        assertTrue(LocalAddresses.anyIsOwn(listOf(address("10.9.8.7"), address("192.168.1.20")), own))
    }

    @Test
    fun anotherDevicesAddressIsNot() {
        assertFalse(LocalAddresses.anyIsOwn(listOf(address("192.168.1.21")), own))
        assertFalse(LocalAddresses.anyIsOwn(listOf(address("fe80::1c2d:3eff:fe4f:5a6c")), own))
        assertFalse(LocalAddresses.anyIsOwn(emptyList(), own))
        assertFalse(LocalAddresses.anyIsOwn(listOf(address("192.168.1.20")), emptyList()))
    }

    @Test
    fun theLoopbackAddressIsAlwaysThisDevice() {
        assertTrue(LocalAddresses.anyIsOwn(listOf(address("127.0.0.1")), emptyList()))
        assertTrue(LocalAddresses.anyIsOwn(listOf(address("::1")), emptyList()))
    }

    @Test
    fun theInterfaceAttachedToAnIpv6AddressMakesNoDifference() {
        val bytes = address("fe80::1c2d:3eff:fe4f:5a6b").address
        val onInterfaceThree = Inet6Address.getByAddress(null, bytes, 3)
        val onInterfaceSeven = Inet6Address.getByAddress(null, bytes, 7)
        assertTrue(LocalAddresses.anyIsOwn(listOf(onInterfaceThree), own))
        assertTrue(LocalAddresses.anyIsOwn(listOf(onInterfaceThree), listOf(onInterfaceSeven)))
    }

    @Test
    fun beingOnANetworkTakesAnAddressThatReachesBeyondTheDevice() {
        assertFalse(LocalAddresses.onNetwork(emptyList()))
        assertFalse(LocalAddresses.onNetwork(listOf(address("127.0.0.1"), address("::1"))))
        // What an interface gives itself before the network has handed out a real address.
        assertFalse(LocalAddresses.onNetwork(listOf(address("fe80::1c2d:3eff:fe4f:5a6b"), address("169.254.17.4"))))
        assertTrue(LocalAddresses.onNetwork(listOf(address("127.0.0.1"), address("192.168.1.20"))))
        assertTrue(LocalAddresses.onNetwork(listOf(address("2001:db8::20"))))
        assertTrue(LocalAddresses.onNetwork(own))
    }

    @Test
    fun theAddressesOfThisComputerCanBeListed() {
        val current = LocalAddresses.current()
        assertTrue(current.any { it.isLoopbackAddress })
        assertTrue(LocalAddresses.anyIsOwn(current, current))
    }
}
