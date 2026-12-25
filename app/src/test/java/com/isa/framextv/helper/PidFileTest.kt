package com.isa.framextv.helper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PidFileTest {

    /** A command line as /proc gives it: the arguments, each followed by a NUL. */
    private fun cmdline(vararg argv: String) = argv.joinToString("") { it + "\u0000" }

    private val main = Protocol.MAIN_CLASS
    private val supervisorLine = cmdline("app_process", "/", main, "daemon")
    private val workerLine = cmdline("/system/bin/app_process64", "/", main, "worker", "47611")

    @Test
    fun readsBothPids() {
        assertEquals(HelperPids(8458, 8468), PidFile.parse("8458 8468\n"))
        assertEquals(HelperPids(8458, 0), PidFile.parse("8458 0\n"))
        assertEquals(HelperPids(0, 9639), PidFile.parse("0 9639\n"))
        assertEquals(HelperPids(8458, 8468), PidFile.parse("  8458\t8468  "))
    }

    @Test
    fun readsTheFileOfAnOlderHelper() {
        // Before there was a supervisor the file held the one pid of the daemon.
        assertEquals(HelperPids(6842, 0), PidFile.parse("6842\n"))
        assertEquals(HelperPids(6842, 0), PidFile.parse("6842"))
    }

    @Test
    fun refusesWhatIsNotAPidFile() {
        for (text in listOf("", "\n", "abc", "12 abc", "1 2 3", "0 0", "0", "-5 3", "12.5", "1e3", "99999999999", "8458;reboot")) {
            assertNull("\"$text\"", PidFile.parse(text))
        }
    }

    @Test
    fun writesWhatItReads() {
        for (pids in listOf(HelperPids(8458, 8468), HelperPids(8458, 0), HelperPids(0, 9639))) {
            assertEquals(pids, PidFile.parse(PidFile.format(pids)))
        }
        assertEquals("8458 8468\n", PidFile.format(HelperPids(8458, 8468)))
    }

    @Test
    fun knowsTheHelperByItsCommandLine() {
        assertEquals(Role.SUPERVISOR, Processes.roleOf(supervisorLine))
        assertEquals(Role.SUPERVISOR, Processes.roleOf(cmdline("app_process", "/", main, "daemon", "47621")))
        assertEquals(Role.WORKER, Processes.roleOf(workerLine))
        assertEquals(Role.WORKER, Processes.roleOf(cmdline("app_process32", "/", main, "worker")))
    }

    @Test
    fun theShellThatStartedTheHelperIsNotAHelper() {
        // The launch command runs inside "sh -c <the whole line>": the same words, in one argument.
        assertNull(Processes.roleOf(cmdline("sh", "-c", Protocol.launchCommand("/data/app/x/base.apk"))))
        assertNull(Processes.roleOf(cmdline("/system/bin/sh", "-c", "app_process / $main daemon")))
        assertNull(Processes.roleOf(cmdline("nohup", "app_process", "/", main, "daemon")))
    }

    @Test
    fun otherProcessesAreNotHelpers() {
        // One-shot commands of the helper itself come and go; they are not the helper to stop.
        assertNull(Processes.roleOf(cmdline("app_process", "/", main, "info")))
        assertNull(Processes.roleOf(cmdline("app_process", "/", main, "stop")))
        assertNull(Processes.roleOf(cmdline("app_process", "/", main)))
        assertNull(Processes.roleOf(cmdline("app_process", "/system/bin", "com.android.commands.am.Am", "broadcast", "daemon")))
        assertNull(Processes.roleOf(cmdline("app_process", "/", "com.other.Main", "daemon")))
        assertNull(Processes.roleOf(cmdline("com.isa.framextv")))
        assertNull(Processes.roleOf(cmdline("daemon", "/", main, "daemon")))
        // A process that has ended but is not collected yet has an empty command line.
        assertNull(Processes.roleOf(""))
    }

    @Test
    fun readsThePortOffTheCommandLine() {
        assertEquals(47621, Processes.portOf(cmdline("app_process", "/", main, "daemon", "47621")))
        assertEquals(47611, Processes.portOf(workerLine))
        assertEquals(Protocol.DEFAULT_PORT, Processes.portOf(supervisorLine))
        assertEquals(Protocol.DEFAULT_PORT, Processes.portOf(cmdline("app_process", "/", main, "daemon", "soon")))
    }

    @Test
    fun readsTheUserOfAProcess() {
        val status = "Name:\tmain\nUmask:\t0000\nState:\tS (sleeping)\nTgid:\t8458\nPid:\t8458\nPPid:\t1\n" +
            "TracerPid:\t0\nUid:\t2000\t2000\t2000\t2000\nGid:\t2000\t2000\t2000\t2000\n"
        assertEquals(2000, Processes.uidOf(status))
        assertEquals(0, Processes.uidOf("Name:\tinit\nUid:\t0\t0\t0\t0\n"))
        assertNull(Processes.uidOf("Name:\tmain\nGid:\t2000\n"))
        assertNull(Processes.uidOf(""))
    }

    private val roles = mapOf(100 to Role.SUPERVISOR, 200 to Role.WORKER, 300 to Role.SUPERVISOR, 400 to Role.WORKER)
    private fun plan(pids: HelperPids?, self: Int, parent: Int) = Retirement.plan(pids, self, parent) { roles[it] }

    @Test
    fun stopsTheSupervisorBeforeItsWorker() {
        assertEquals(listOf(100, 200), plan(HelperPids(100, 200), self = 300, parent = 1))
        // Whatever order the file names them in: a supervisor left alive would start a new worker.
        assertEquals(listOf(100, 200), plan(HelperPids(200, 100), self = 300, parent = 1))
    }

    @Test
    fun neverStopsItselfOrItsParent() {
        assertEquals(listOf(200), plan(HelperPids(300, 200), self = 300, parent = 1))
        assertEquals(listOf(100), plan(HelperPids(100, 400), self = 400, parent = 1))
        // A worker asked to tidy up must not stop the supervisor that started it.
        assertEquals(emptyList<Int>(), plan(HelperPids(100, 200), self = 200, parent = 100))
        assertEquals(listOf(200), plan(HelperPids(100, 200), self = 400, parent = 100))
        assertEquals(emptyList<Int>(), plan(HelperPids(300, 0), self = 300, parent = 1))
    }

    @Test
    fun leavesAloneWhatIsNotAHelperNow() {
        // The pids in an old file may belong to other programs by now.
        assertEquals(emptyList<Int>(), plan(HelperPids(555, 666), self = 300, parent = 1))
        assertEquals(listOf(200), plan(HelperPids(555, 200), self = 300, parent = 1))
        assertEquals(emptyList<Int>(), plan(null, self = 300, parent = 1))
    }

    @Test
    fun neverStopsTheSystem() {
        val everythingIsAHelper: (Int) -> Role? = { Role.SUPERVISOR }
        assertEquals(emptyList<Int>(), Retirement.plan(HelperPids(1, 0), 300, 2, everythingIsAHelper))
        assertEquals(emptyList<Int>(), Retirement.plan(HelperPids(0, 1), 300, 2, everythingIsAHelper))
        assertEquals(listOf(7), Retirement.plan(HelperPids(7, 7), 300, 2, everythingIsAHelper))
    }

    @Test
    fun anOlderHelpersFileStillFindsIt() {
        assertEquals(listOf(100), plan(PidFile.parse("100\n"), self = 300, parent = 1))
    }

    @Test
    fun roleWords() {
        // The words are part of the command line that other helpers look for; they must not drift.
        assertEquals("daemon", Role.SUPERVISOR.word)
        assertEquals("worker", Role.WORKER.word)
        assertTrue(Protocol.launchCommand("/x.apk").contains(" $main ${Role.SUPERVISOR.word} "))
    }
}
