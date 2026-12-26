package com.isa.framextv.helper

/** One yes-or-no fact that others can wait for: tells the app at once what it would otherwise have to keep asking. */
internal class Bulletin {
    private val lock = Object()
    private var value = false

    fun set(on: Boolean) = synchronized(lock) {
        if (value != on) {
            value = on
            lock.notifyAll()
        }
    }

    /** Waits until the fact is other than [known], at most [limitMs], and returns what it is then. */
    fun await(known: Boolean, limitMs: Long): Boolean = synchronized(lock) {
        val end = System.nanoTime() + limitMs * 1_000_000
        while (value == known) {
            val left = (end - System.nanoTime()) / 1_000_000
            if (left <= 0) break
            lock.wait(left)
        }
        value
    }
}
