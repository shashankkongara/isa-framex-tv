package com.isa.framextv.service

import com.isa.framextv.core.PictureSetting
import com.isa.framextv.core.SettingValue
import com.isa.framextv.engine.HelperCommands
import com.isa.framextv.helper.Command
import com.isa.framextv.helper.PictureTuner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureDeskTest {
    private val sent = ArrayList<String>()
    private val answers = ArrayList<(String?) -> Unit>()
    private val desk = PictureDesk { line, onReply -> sent += line; answers += onReply }

    @Test
    fun whileAnArrowIsHeldOnlyTheLatestValueIsSent() {
        desk.open {}
        answers.removeAt(0)("OK colour=50 contrast=55 sharpness=7")
        assertEquals(SettingValue(50, 50), desk.now()[PictureSetting.COLOUR])
        assertEquals("not told, not shown", null, desk.now()[PictureSetting.LASER])
        for (value in 51..60) desk.change(PictureSetting.COLOUR, value)
        assertEquals(SettingValue(60, 50), desk.now()[PictureSetting.COLOUR])
        answers.removeAt(0)("OK")
        answers.removeAt(0)("OK")
        assertEquals(listOf("TUNE", "TUNE colour 51", "TUNE colour 60"), sent)
        assertTrue(answers.isEmpty())
    }

    @Test
    fun theHelperUsesTheCallsOfTheProjectorsMenu() {
        val calls = ArrayList<String>()
        val tuner = PictureTuner { call, arguments, _ -> calls += "$call ${arguments.toList()}"; if (call == 48) intArrayOf(1, 0) else intArrayOf(0, 5) }
        assertEquals(setOf(PictureSetting.COLOUR, PictureSetting.CONTRAST, PictureSetting.LASER), tuner.read().keys)
        calls.clear()
        PictureSetting.entries.forEach { tuner.change(it, 3) }
        assertEquals(listOf("45 [3]", "41 [3]", "47 [3]", "10 [3]"), calls)
    }

    @Test
    fun theWordsOfTheProtocol() {
        assertEquals(Command.Tuned, Command.parse(HelperCommands.TUNE))
        assertEquals(Command.Tune(PictureSetting.LASER, 10), Command.parse(HelperCommands.tune(PictureSetting.LASER, 10)))
        for (bad in listOf("TUNE laser 11", "TUNE laser", "TUNE mode 1", "TUNE colour -1")) assertTrue(bad, Command.parse(bad) is Command.Invalid)
    }

    @Test
    fun resetReturnsTheChangedPictureControlsToTheirOpeningValues() {
        desk.open { assertTrue(desk.isDefault) }
        answers.removeAt(0)("OK colour=50 contrast=55 sharpness=7 laser=2")
        desk.change(PictureSetting.COLOUR, 60)
        assertTrue(!desk.isDefault)
        answers.removeAt(0)("OK")
        desk.reset()
        answers.removeAt(0)("OK")
        assertEquals(SettingValue(50, 50), desk.now()[PictureSetting.COLOUR])
        assertTrue(desk.isDefault)
    }
}
