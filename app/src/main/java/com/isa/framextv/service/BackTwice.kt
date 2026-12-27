package com.isa.framextv.service

/**
 * Back twice on an app's icon closes that app. The first press is kept back for a moment: with no
 * second one it is pressed for the home screen after all, and held it does what holding Back does.
 * Pure logic: the caller passes the time in and calls [onTimer] when the clock reaches [deadlineMs].
 */
internal class BackTwice(private val host: Host) {

    interface Host {
        /** The app whose icon is selected on the home screen, or null when this is not the place for it. */
        fun selectedApp(): String?
        fun close(app: String)

        /** Press Back for the home screen. */
        fun pressBack()

        /** Back was held instead. */
        fun held()
    }

    private enum class State { IDLE, HELD, WAITING, DONE_HELD }

    private var state = State.IDLE
    private var app: String? = null
    private var passUntil = 0L

    var deadlineMs: Long = GestureMachine.NO_DEADLINE
        private set

    /** One event of the Back button. True when it must be kept from the app. */
    fun onBack(down: Boolean, repeat: Boolean, nowMs: Long): Boolean {
        when (state) {
            State.IDLE -> {
                // A press made for the home screen may come back here: it goes through.
                if (!down || repeat || nowMs < passUntil) return false
                app = host.selectedApp() ?: return false
                wait(State.HELD, nowMs + GestureMachine.LONG_PRESS_MS)
            }
            State.HELD -> if (!down) wait(State.WAITING, nowMs + SECOND_WITHIN_MS)
            State.WAITING -> if (down) {
                wait(State.DONE_HELD, GestureMachine.NO_DEADLINE)
                app?.let(host::close)
            }
            State.DONE_HELD -> if (!down) wait(State.IDLE, GestureMachine.NO_DEADLINE)
        }
        return true
    }

    /** Another button went down: the first Back was an ordinary one. */
    fun onOtherButton(nowMs: Long) {
        if (state == State.WAITING) giveBack(nowMs)
    }

    fun onTimer(nowMs: Long) {
        if (deadlineMs == GestureMachine.NO_DEADLINE || nowMs < deadlineMs) return
        if (state == State.WAITING) {
            giveBack(nowMs)
        } else if (state == State.HELD) {
            wait(State.DONE_HELD, GestureMachine.NO_DEADLINE)
            host.held()
        }
    }

    fun reset() = wait(State.IDLE, GestureMachine.NO_DEADLINE)

    private fun giveBack(nowMs: Long) {
        wait(State.IDLE, GestureMachine.NO_DEADLINE)
        passUntil = nowMs + KeyFlow.REPLAY_GUARD_MS
        host.pressBack()
    }

    private fun wait(next: State, until: Long) {
        state = next
        deadlineMs = until
    }

    companion object {
        /** How soon the second press must follow. */
        const val SECOND_WITHIN_MS = 400L
    }
}
