package com.isa.framextv.helper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupTest {

    private val ok = Exec.Result(0, "", timedOut = false)

    /** What `pm grant` really prints for a permission it does not know (Android 17), with its exit code. */
    private val unknownPermission = Exec.Result(
        255,
        "\nException occurred while executing 'grant':\n" +
            "java.lang.IllegalArgumentException: Unknown permission android.permission.NOT_A_PERMISSION\n" +
            "\tat com.android.server.pm.permission.PermissionManagerServiceImpl.grantRuntimePermissionInternal(PermissionManagerServiceImpl.java:1300)\n" +
            "\tat com.android.server.pm.PackageManagerShellCommand.runGrantRevokePermission(PackageManagerShellCommand.java:2806)",
        timedOut = false,
    )

    /** A clock that only moves when a command "runs". */
    private class Clock(var now: Long = 1_000_000L)

    /** Runs [commands] with canned results, noting each call and the time it was allowed. */
    private fun run(
        commands: List<String>,
        budgetMs: Long = Setup.BUDGET_MS,
        took: Long = 100,
        result: (String) -> Exec.Result = { ok },
    ): Pair<TaskReply, List<Pair<String, Long>>> {
        val clock = Clock()
        val calls = ArrayList<Pair<String, Long>>()
        val reply = Setup.run(commands, budgetMs, { clock.now }) { command, allowed ->
            calls.add(command to allowed)
            clock.now += took
            result(command)
        }
        return reply to calls
    }

    @Test
    fun allCommandsRunInOrder() {
        val (reply, calls) = run(Protocol.SETUP_COMMANDS)
        assertEquals("OK", reply.line())
        assertEquals(Protocol.SETUP_COMMANDS, calls.map { it.first })
    }

    @Test
    fun namesTheCommandThatFailedAndWhy() {
        val failing = Protocol.SETUP_COMMANDS[1]
        val (reply, _) = run(Protocol.SETUP_COMMANDS) { if (it == failing) unknownPermission else ok }
        assertEquals("ERR $failing: Unknown permission android.permission.NOT_A_PERMISSION", reply.line())
    }

    @Test
    fun oneFailureDoesNotStopTheRest() {
        val (reply, calls) = run(listOf("one", "two", "three")) { if (it == "three") ok else Exec.Result(1, "no $it", false) }
        assertEquals(listOf("one", "two", "three"), calls.map { it.first })
        // The first failure is the one reported.
        assertEquals("ERR one: no one", reply.line())
    }

    @Test
    fun eachCommandGetsTheTimeThatIsLeft() {
        val (reply, calls) = run(listOf("one", "two", "three"), budgetMs = 3_500, took = 1_000)
        assertEquals("OK", reply.line())
        assertEquals(listOf(3_500L, 2_500L, 1_500L), calls.map { it.second })
    }

    @Test
    fun stopsStartingCommandsWhenTheTimeIsUp() {
        val (reply, calls) = run(listOf("one", "two", "three"), budgetMs = 3_500, took = 2_000)
        assertEquals(listOf("one", "two"), calls.map { it.first })
        assertEquals("ERR three: no time left", reply.line())
    }

    @Test
    fun aCommandThatTakesTooLong() {
        val (reply, _) = run(listOf("one", "two")) { if (it == "one") Exec.Result(null, "", timedOut = true) else ok }
        assertEquals("ERR one: took too long", reply.line())
    }

    @Test
    fun reasons() {
        assertNull(Setup.problemIn(ok))
        // Output on success is not a problem.
        assertNull(Setup.problemIn(Exec.Result(0, "Success", false)))
        assertEquals("took too long", Setup.problemIn(Exec.Result(null, "half an answer", timedOut = true)))
        assertEquals("exit code 3", Setup.problemIn(Exec.Result(3, "", false)))
        assertEquals("could not run", Setup.problemIn(Exec.Result(null, "", false)))
        assertEquals(
            "Cannot run program \"sh\": error=2, No such file or directory",
            Setup.problemIn(Exec.Result(null, "IOException: Cannot run program \"sh\": error=2, No such file or directory", false)),
        )
        assertEquals("Unknown permission android.permission.NOT_A_PERMISSION", Setup.problemIn(unknownPermission))
        // As printed for a package that is not installed.
        assertEquals(
            "Failure [package not found]",
            Setup.problemIn(Exec.Result(255, "Failure [package not found]\nError: package not found", false)),
        )
        assertEquals(
            "Package com.isa.framextv has not requested permission android.permission.DUMP",
            Setup.problemIn(
                Exec.Result(
                    255,
                    "Exception occurred while executing 'grant':\njava.lang.SecurityException: Package com.isa.framextv " +
                        "has not requested permission android.permission.DUMP\n\tat com.android.server.pm.Something.run(Something.java:1)",
                    false,
                ),
            ),
        )
        assertEquals("Unknown command: allow_listener", Setup.problemIn(Exec.Result(255, "Error: Unknown command: allow_listener", false)))
        assertEquals("exit code 1", Setup.problemIn(Exec.Result(1, "Exception occurred while executing 'put':", false)))
    }

    @Test
    fun aLongReasonIsCutShort() {
        val problem = Setup.problemIn(Exec.Result(1, "x".repeat(5_000), false))
        assertEquals(160, problem?.length)
    }

    @Test
    fun theReplyAlwaysFitsOnOneProtocolLine() {
        val worst = Exec.Result(1, "é".repeat(5_000) + "\nsecond line", false)
        for (failing in Protocol.SETUP_COMMANDS) {
            val (reply, _) = run(Protocol.SETUP_COMMANDS) { if (it == failing) worst else ok }
            val line = reply.line()
            assertTrue(line.startsWith("ERR $failing: "))
            assertEquals("the reply must not need shortening", line, Reply.fit(line))
            assertTrue(!line.contains('\n'))
        }
    }

    @Test
    fun aRunStaysInsideTheTimeTheAppWaitsForAReply() {
        // HelperClient gives up on a reply after four seconds and would then send the command again.
        assertTrue(Setup.BUDGET_MS < 4_000L)
    }
}
