package com.isa.framextv.helper

import com.isa.framextv.core.PictureKind
import com.isa.framextv.core.Spot
import com.isa.framextv.engine.HelperCommands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandTest {

    private fun invalid(line: String): String {
        val command = Command.parse(line)
        assertTrue("\"$line\" should be refused but is $command", command is Command.Invalid)
        return (command as Command.Invalid).reason
    }

    @Test
    fun commandsWithoutArguments() {
        assertEquals(Command.Ping, Command.parse("PING"))
        assertEquals(Command.Info, Command.parse("INFO"))
        assertEquals(Command.Quit, Command.parse("QUIT"))
        assertEquals("usage: PING", invalid("PING now"))
        assertEquals("usage: INFO", invalid("INFO 1"))
        assertEquals("usage: QUIT", invalid("QUIT please"))
    }

    @Test
    fun spacesAroundAndBetweenAreFine() {
        assertEquals(Command.Ping, Command.parse("  PING \t"))
        assertEquals(Command.Key(4), Command.parse("KEY\t4"))
        assertEquals(
            Command.Set("crop", Projector.Zoom(1.5f, 1.5f, 0.5f, 0.5f), 200),
            Command.parse("SET  crop 1.5   1.5 0.5 0.5\t200"),
        )
    }

    @Test
    fun kindsOfPicture() {
        assertEquals(Command.KindNow, Command.parse("KIND"))
        for (kind in PictureKind.entries) {
            assertEquals(Command.Kind(kind, null), Command.parse(HelperCommands.kind(kind)))
            assertEquals(Command.Kind(kind, "com.netflix.ninja"), Command.parse(HelperCommands.kind(kind, "com.netflix.ninja")))
        }
        invalid("KIND HDR")
        invalid("KIND hdr10")
        invalid("KIND SDR com.netflix.ninja more")
        assertEquals("not a known video app", invalid("KIND SDR com.android.settings"))
        assertEquals("not a known video app", invalid("KIND SDR com.netflix.ninja;reboot"))
        assertEquals("not a known video app", invalid("KIND SDR ${Protocol.PACKAGE}"))
    }

    @Test
    fun namesAreExact() {
        assertEquals("empty line", invalid(""))
        assertEquals("empty line", invalid("   "))
        assertEquals("unknown command", invalid("ping"))
        assertEquals("unknown command", invalid("HELLO 0123456789abcdef0123456789abcdef"))
        assertEquals("unknown command", invalid("WHO"))
        assertEquals("unknown command", invalid("PING\u0000"))
        assertEquals("unknown command", invalid("x".repeat(512)))
    }

    @Test
    fun setReadsAZoom() {
        assertEquals(
            Command.Set("crop", Projector.Zoom(1.344f, 1.344f, 0.5f, 0.5f), 200),
            Command.parse("SET crop 1.344 1.344 0.5 0.5 200"),
        )
        assertEquals(
            Command.Set("oversize", Projector.Zoom(1f, 1.344f, 0.25f, 1f), 0),
            Command.parse("SET oversize 1 1.344 0.25 1 0"),
        )
        assertEquals(Command.Film, Command.parse("FILM"))
        assertTrue(Command.parse("FILM now") is Command.Invalid)
        assertEquals(
            Command.Spots(listOf(Spot(0, 10_000), Spot(5_000, 1_281))),
            Command.parse("SPOTS 0,10000 5000,1281"),
        )
        for (bad in listOf("", " 5000", " 1,2,3", " -1,5", " 10001,5", " 1.5,2", " a,b", " 1,2".repeat(41))) {
            assertTrue(bad, Command.parse("SPOTS$bad") is Command.Invalid)
        }
        assertEquals(
            Command.Set("video", Projector.Zoom(1.344f, 1.344f, 0.5f, 0.5f), 300),
            Command.parse("SET video 1.344 1.344 0.5 0.5 300"),
        )
        // The app writes numbers as Kotlin prints floats, which can be in this form.
        assertEquals(
            Command.Set("crop", Projector.Zoom(1.3f, 4f, 0.0001f, 0.5f), 0),
            Command.parse("SET crop 1.3E0 4.0 1.0E-4 .5 0"),
        )
    }

    @Test
    fun setWithoutADurationJumps() {
        assertEquals(
            Command.Set("crop", Projector.Zoom(2f, 2f, 0.5f, 0.5f), 0),
            Command.parse("SET crop 2 2 0.5 0.5"),
        )
    }

    @Test
    fun setCountsItsArguments() {
        val usage = "usage: SET <crop|oversize|video> <sx> <sy> <cx> <cy> [durationMs [size]]"
        assertEquals(usage, invalid("SET"))
        assertEquals(usage, invalid("SET crop"))
        assertEquals(usage, invalid("SET crop 1.3 1.3 0.5"))
        assertEquals(usage, invalid("SET crop 1.3 1.3 0.5 0.5 0 1 extra"))
    }

    @Test
    fun setRefusesWhatIsNotAZoom() {
        assertEquals("unknown mode", invalid("SET zoom 1.3 1.3 0.5 0.5 0"))
        assertEquals("unknown mode", invalid("SET CROP 1.3 1.3 0.5 0.5 0"))
        for (bad in listOf("NaN", "Infinity", "-Infinity", "1.3f", "1.3d", "0x1p1", "1,3", "one", "1e", "--1", "1.2.3", "\u0661")) {
            assertEquals(bad, "bad number", invalid("SET crop $bad 1.3 0.5 0.5 0"))
            assertEquals(bad, "bad number", invalid("SET crop 1.3 1.3 0.5 $bad 0"))
        }
        assertEquals("bad number", invalid("SET crop ${"1".repeat(40)} 1.3 0.5 0.5 0"))
        assertEquals("bad number", invalid("SET crop 1e99 1.3 0.5 0.5 0"))
        assertEquals("scale out of range", invalid("SET crop 0.9 1.3 0.5 0.5 0"))
        assertEquals("scale out of range", invalid("SET crop 1.3 4.5 0.5 0.5 0"))
        assertEquals("scale out of range", invalid("SET crop -2 1.3 0.5 0.5 0"))
        assertEquals("scale out of range", invalid("SET crop 0 1.3 0.5 0.5 0"))
        assertEquals("centre out of range", invalid("SET crop 1.3 1.3 -0.2 0.5 0"))
        assertEquals("centre out of range", invalid("SET crop 1.3 1.3 0.5 1.2 0"))
        assertEquals("bad duration", invalid("SET crop 1.3 1.3 0.5 0.5 abc"))
        assertEquals("bad duration", invalid("SET crop 1.3 1.3 0.5 0.5 -5"))
        assertEquals("bad duration", invalid("SET crop 1.3 1.3 0.5 0.5 1.5"))
        assertEquals("bad duration", invalid("SET crop 1.3 1.3 0.5 0.5 12345678901"))
    }

    @Test
    fun numbersAHairOutsideTheRangeAreMovedOntoItsEdge() {
        val command = Command.parse("SET crop 0.99995 4.0005 -0.0005 1.0005 0") as Command.Set
        assertEquals(Projector.Zoom(1f, 4f, 0f, 1f), command.zoom)
        // What a zoom of exactly 1 can look like after a few sums in floating point.
        assertEquals(1f, (Command.parse("SET crop 0.99999994 1 0.5 0.5 0") as Command.Set).zoom.sx, 0f)
    }

    @Test
    fun longGlidesAreShortened() {
        assertEquals(Wire.MAX_GLIDE_MS, (Command.parse("SET crop 2 2 0.5 0.5 99999") as Command.Set).durationMs)
        assertEquals(Command.Reset(Wire.MAX_GLIDE_MS), Command.parse("RESET 60000"))
    }

    @Test
    fun reset() {
        assertEquals(Command.Reset(0), Command.parse("RESET"))
        assertEquals(Command.Reset(300), Command.parse("RESET 300"))
        assertEquals("bad duration", invalid("RESET soon"))
        assertEquals("bad duration", invalid("RESET -1"))
        assertEquals("usage: RESET [durationMs]", invalid("RESET 1 2"))
    }

    @Test
    fun key() {
        assertEquals(Command.Key(4), Command.parse("KEY 4"))
        assertEquals(Command.Key(1), Command.parse("KEY 1"))
        assertEquals(Command.Key(Wire.MAX_KEY_CODE), Command.parse("KEY ${Wire.MAX_KEY_CODE}"))
        assertEquals("usage: KEY <keyCode>", invalid("KEY"))
        assertEquals("usage: KEY <keyCode>", invalid("KEY 4 4"))
        for (bad in listOf("0", "-4", "+4", "4.0", "four", "1001", "99999999999", "0x04", "KEYCODE_BACK", "\u0664")) {
            assertEquals(bad, "bad key code", invalid("KEY $bad"))
        }
    }

    @Test
    fun shellTasksAreAFixedList() {
        assertEquals(Command.Shell(ShellTask.SETUP), Command.parse("SH setup"))
        assertEquals(Command.Shell(ShellTask.MEDIA), Command.parse("SH media"))
        assertEquals(Command.Shell(ShellTask.GRANT_SECURE_SETTINGS), Command.parse("SH grant-secure-settings"))
        assertEquals("usage: SH <task>", invalid("SH"))
        assertEquals("usage: SH <task>", invalid("SH media now"))
        assertEquals("unknown task", invalid("SH reboot"))
        assertEquals("unknown task", invalid("SH SETUP"))
        assertEquals("unknown task", invalid("SH setup;reboot"))
        assertEquals("unknown task", invalid("SH \$(reboot)"))
    }

    @Test
    fun everyTaskHasItsOwnName() {
        val names = ShellTask.values().map { it.id }
        assertEquals(names.size, names.toSet().size)
        for (task in ShellTask.values()) assertEquals(task, ShellTask.find(task.id))
        assertEquals(null, ShellTask.find(null))
        assertEquals(null, ShellTask.find(""))
    }

    @Test
    fun everyRefusalFitsInOneReplyLine() {
        val lines = listOf("", "FOO", "SET", "SET crop a 1 1 1", "RESET x", "KEY x", "SH x", "PING x", "x".repeat(2000))
        for (line in lines) {
            val reply = "ERR " + invalid(line)
            assertEquals(reply, Reply.fit(reply))
        }
    }

    @Test
    fun onlyAFilmCanBeMadeSmaller() {
        assertEquals(
            Command.Set("video", Projector.Zoom(1f, 1f, 0.5f, 0.5f, 0.9f), 300L),
            Command.parse("SET video 1 1 0.5 0.5 300 0.9"),
        )
        for (bad in listOf("crop 1 1 0.5 0.5 300 0.9", "video 1 1 0.5 0.5 300 0.4", "video 1 1 0.5 0.5 300 1.1", "video 1 1 0.5 0.5 300 NaN")) {
            assertTrue(bad, Command.parse("SET $bad") is Command.Invalid)
        }
    }
}
