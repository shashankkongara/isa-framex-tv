package com.isa.framextv.helper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The scripts in tools/ run on a Mac and cannot read Kotlin, so tools/common.sh repeats a few
 * strings of the app. This test fails as soon as one of them is changed in one place only.
 */
class ToolsInStepTest {

    /** tools/common.sh, found from wherever Gradle runs the tests (the app folder or the project folder). */
    private val script: String by lazy {
        val start = File(System.getProperty("user.dir") ?: ".").absoluteFile
        val file = generateSequence(start) { it.parentFile }
            .take(4)
            .map { File(it, "tools/common.sh") }
            .firstOrNull { it.isFile }
        checkNotNull(file) { "tools/common.sh was not found above $start" }
        file.readText()
    }

    /** The text between the quotes of a line `NAME="..."`. */
    private fun value(name: String): String {
        val line = script.lineSequence().firstOrNull { it.startsWith("$name=\"") && it.endsWith("\"") }
        checkNotNull(line) { "tools/common.sh has no line $name=\"...\"" }
        return line.substring(name.length + 2, line.length - 1)
    }

    @Test
    fun names() {
        assertEquals(Protocol.PACKAGE, value("FRAMEX_PACKAGE"))
        assertEquals(Protocol.MAIN_CLASS, value("FRAMEX_MAIN_CLASS"))
        assertEquals(Protocol.SERVICE_COMPONENT, value("FRAMEX_SERVICE"))
    }

    @Test
    fun setupCommands() {
        val lines = script.lines()
        val from = lines.indexOf("FRAMEX_SETUP_COMMANDS=(")
        assertTrue("tools/common.sh has no FRAMEX_SETUP_COMMANDS=(", from >= 0)
        val inScript = lines.drop(from + 1).takeWhile { it != ")" }.map { it.trim().removeSurrounding("\"") }
        assertEquals(Protocol.SETUP_COMMANDS, inScript)
    }

    @Test
    fun launchCommand() {
        assertEquals(Protocol.launchCommand("%s"), value("FRAMEX_LAUNCH_FORMAT"))
    }

    @Test
    fun wordsTheHelperPrints() {
        assertEquals(Main.SAYS_RUNNING, value("FRAMEX_SAYS_RUNNING"))
        assertEquals(Main.SAYS_STOPPED, value("FRAMEX_SAYS_STOPPED"))
    }

    @Test
    fun nothingInTheseStringsNeedsEscapingInAShellScript() {
        // They sit between double quotes in the script and inside the command sent to the device.
        val all = Protocol.SETUP_COMMANDS + Protocol.launchCommand("%s") + Protocol.PACKAGE + Protocol.MAIN_CLASS +
            Protocol.SERVICE_COMPONENT + Main.SAYS_RUNNING + Main.SAYS_STOPPED
        for (text in all) {
            assertTrue(text, text.none { it == '"' || it == '\\' || it == '$' || it == '`' || it == '\n' })
        }
        // One place for the APK path and no other printf directive.
        assertEquals(1, Protocol.launchCommand("%s").count { it == '%' })
    }
}
