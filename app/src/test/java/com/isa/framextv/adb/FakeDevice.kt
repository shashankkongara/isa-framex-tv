package com.isa.framextv.adb

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch

/** The device, as far as an attempt to start the helper can tell, with every answer set by the test. */
internal class FakeDevice(override val sdk: Int = 34) : StartHost {
    override val apkPath = "/data/app/~~4kE1==/com.isa.framextv-9Qz==/base.apk"

    @Volatile
    override var paired = false

    @Volatile
    override var cameInWireless = false

    /** The helper answers before anything is done. */
    @Volatile
    var helperUp = false

    /** The helper answers once it has been started. */
    @Volatile
    var helperComesUp = true

    @Volatile
    var wirelessOn = true

    /** Wireless debugging was off and has to be switched on for this attempt. */
    @Volatile
    var wirelessWasOff = false

    /** How often a search was reported to have ended without a port. */
    @Volatile
    var searchesInVain = 0

    /** The ports the search turns up, in order. */
    @Volatile
    var ports: List<Int> = emptyList()

    /** When true, a search that has run out of ports waits out its time, as a real one would. */
    @Volatile
    var searchBlocks = false

    /** When set, the very first step waits here until the test lets it go on. */
    @Volatile
    var hold: CountDownLatch? = null

    /** Counted down when the first step has been reached. */
    val reached = CountDownLatch(1)

    /** Counted down when a search has run out of ports. */
    val searching = CountDownLatch(1)

    val calls = CopyOnWriteArrayList<String>()
    val notes = CopyOnWriteArrayList<String>()

    override fun helperReachable(): Boolean {
        calls.add("helperReachable")
        reached.countDown()
        hold?.await()
        return helperUp
    }

    override fun awaitHelper(timeoutMs: Long): Boolean {
        calls.add("awaitHelper")
        return helperComesUp
    }

    override fun letIn(wireless: Boolean) {
        cameInWireless = wireless
    }

    override fun wirelessDebugging(): Wireless {
        calls.add("wirelessDebugging")
        return when {
            !wirelessOn -> Wireless.OFF
            wirelessWasOff -> Wireless.SWITCHED_ON
            else -> Wireless.ON
        }
    }

    override fun noWirelessPort() {
        searchesInVain++
    }

    override fun searchWirelessPort(): PortSearch {
        calls.add("search")
        val left = ArrayDeque(ports)
        return object : PortSearch {
            override fun next(timeoutMs: Long): Int? {
                left.removeFirstOrNull()?.let { return it }
                searching.countDown()
                if (searchBlocks) Thread.sleep(timeoutMs)
                return null
            }

            override fun close() {
                calls.add("search closed")
            }
        }
    }

    override fun note(message: String) {
        notes.add(message)
    }
}
