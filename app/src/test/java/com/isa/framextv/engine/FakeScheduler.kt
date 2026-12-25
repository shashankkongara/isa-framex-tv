package com.isa.framextv.engine

/**
 * A made-up main thread for tests: time only moves when the test says so, and waiting tasks run
 * in the order of their times (and, at the same time, in the order they were posted), just as
 * Android's main thread runs them.
 */
internal class FakeScheduler(private var now: Long = 1_000_000L) : Scheduler {

    private class Entry(val at: Long, val order: Long, val task: Runnable)

    private val queue = ArrayList<Entry>()
    private var posted = 0L

    override fun nowMs(): Long = now

    override fun post(task: Runnable, delayMs: Long) {
        queue.add(Entry(now + delayMs, posted++, task))
    }

    override fun cancel(task: Runnable) {
        queue.removeAll { it.task === task }
    }

    /** How many runs of anything are still waiting. */
    val waiting: Int get() = queue.size

    /** Lets [ms] pass and runs everything that falls due on the way, including what those runs post. */
    fun advance(ms: Long) {
        val end = now + ms
        while (true) {
            val next = queue.filter { it.at <= end }.minWithOrNull(compareBy<Entry>({ it.at }, { it.order })) ?: break
            queue.remove(next)
            if (next.at > now) now = next.at
            next.task.run()
        }
        now = end
    }

    /** Runs what was posted "for a moment later", without letting time pass. */
    fun runDue() = advance(0L)
}
