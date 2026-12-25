package com.isa.framextv.adb

import java.net.InetAddress
import java.net.NetworkInterface

/** The network addresses this device has, and two questions about them. */
internal object LocalAddresses {

    /** Every address of every network interface right now. Empty when they cannot be listed. */
    fun current(): List<InetAddress> = try {
        // Null on a device without any network interface at all.
        val interfaces = NetworkInterface.getNetworkInterfaces()?.asSequence() ?: emptySequence()
        interfaces.flatMap { it.inetAddresses.asSequence() }.toList()
    } catch (e: Exception) {
        // Whatever stops the listing, the honest answer is the same: no address is known.
        emptyList()
    }

    /**
     * True when one of [shown] is an address of this device, given its addresses [own]. Compared
     * byte by byte: the same IPv6 address can come with or without the name of its interface
     * attached, and that must make no difference.
     */
    fun anyIsOwn(shown: List<InetAddress>, own: List<InetAddress>): Boolean =
        shown.any { candidate ->
            candidate.isLoopbackAddress || own.any { it.address.contentEquals(candidate.address) }
        }

    /**
     * True when [own] holds an address that reaches beyond this device and its own cable or radio
     * link, which is the sign that Wi-Fi (or a network cable) is connected and set up.
     */
    fun onNetwork(own: List<InetAddress>): Boolean =
        own.any { !it.isLoopbackAddress && !it.isLinkLocalAddress && !it.isAnyLocalAddress }
}
