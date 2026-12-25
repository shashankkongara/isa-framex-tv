package com.isa.framextv.adb

/**
 * Decides whether the app may switch wireless debugging on by itself.
 *
 * On a Wi-Fi network it has not been told to trust, Android answers the switch by turning it off
 * again and putting a question on screen ("Allow wireless debugging on this network?"). That is
 * fine while somebody is watching a start. With nobody watching, the question lands in the middle
 * of a film, and after a restart it would come every time. So the first such refusal is
 * remembered, until a start through wireless debugging has worked.
 */
internal class WirelessSwitch(private val device: Device) {

    /** Android's switch, and what bears on it. */
    interface Device {
        /** Whether wireless debugging is on, or null when Android does not tell. */
        fun isOn(): Boolean?

        /** True when Android lets this app change the switch. */
        fun maySwitch(): Boolean

        /** Switches it on. False when that did not work; the reason goes to the log. */
        fun switchOn(): Boolean

        /** True when a network, of whatever kind, is connected and set up. */
        fun onNetwork(): Boolean

        /** Whether Wi-Fi is connected, or null when there is no telling. */
        fun onWifi(): Boolean?

        /** Kept across restarts: Android did not leave the switch on when nobody was watching. */
        var refusedUnseen: Boolean

        /** Takes one line for the log. */
        fun note(message: String)
    }

    /** Switched on with nobody watching, and nothing has come of it yet. */
    @Volatile
    private var switchedUnseen = false

    /** Makes sure wireless debugging is on, if that can and may be done. */
    fun turnOn(viewerPresent: Boolean): Wireless {
        val on = device.isOn()
        if (on == true) return Wireless.ON
        if (!device.maySwitch()) {
            // Not known to be off: then the search for its port has the say.
            if (on == null) return Wireless.ON
            device.note("wireless debugging is off, and this app may not switch it on (the one-time set-up has not run)")
            return Wireless.OFF
        }
        val wifi = device.onWifi()
        if (!viewerPresent) {
            // Without Wi-Fi, a network cable included, Android turns the switch off again, and the one go would be wasted.
            if (wifi == false || !device.onNetwork()) {
                // A switch that went off because Wi-Fi did was not refused: there is a new go once Wi-Fi is back.
                switchedUnseen = false
                device.note("not on Wi-Fi yet, so wireless debugging stays off for now")
                return Wireless.OFF
            }
            if (switchedUnseen || device.refusedUnseen) {
                device.note("wireless debugging is off again; leaving it until somebody starts the helper from the app")
                return Wireless.OFF
            }
            switchedUnseen = true
        }
        if (!device.switchOn()) return Wireless.OFF
        // Without Wi-Fi Android asks nothing, so there is no answer to wait for.
        return if (wifi == false) Wireless.ON else Wireless.SWITCHED_ON
    }

    /** No port turned up. Finds out whether that is because Android turned the switch off again. */
    fun noPort() {
        if (!switchedUnseen || device.isOn() != false) return
        when (device.onWifi()) {
            true -> device.refusedUnseen = true
            // Off because Wi-Fi has gone is no refusal.
            false -> switchedUnseen = false
            null -> Unit
        }
    }

    /** Wireless debugging let this app in, so the network is one Android trusts. */
    fun worked() {
        switchedUnseen = false
        if (device.refusedUnseen) device.refusedUnseen = false
    }
}
