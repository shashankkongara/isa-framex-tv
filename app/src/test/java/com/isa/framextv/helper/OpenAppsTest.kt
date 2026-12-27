package com.isa.framextv.helper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAppsTest {

    private fun task(id: Int, component: String, user: Int = 0) =
        "  taskId=$id: $component bounds=[0,0][1920,1080] userId=$user visible=false topActivity=ComponentInfo{$component}"

    @Test
    fun theOpenAppsAreReadWithoutThePartsOfTheSystem() {
        val dump = listOf(
            "RootTask id=1 bounds=[0,0][1920,1080] displayId=0 userId=0",
            task(1, "com.google.android.apps.tv.launcherx/com.google.android.apps.tv.launcherx.home.HomeActivity"),
            task(2, "com.netflix.ninja/com.netflix.ninja.MainActivity"),
            task(3, "com.vt.laserpoweronassistant/com.hisense.laserpoweronassistant.MainActivity"),
            task(4, "com.isa.framextv/com.isa.framextv.MainActivity"),
            task(5, "com.disney.disneyplus/com.bamtechmedia.dominguez.main.MainActivity"),
            task(6, "com.netflix.ninja/com.netflix.ninja.Other"),
            task(7, "com.sonyliv/com.sonyliv.Main", user = 10),
        ).joinToString("\n")
        assertEquals(listOf("com.netflix.ninja", "com.disney.disneyplus"), OpenApps.read(dump))
    }

    @Test
    fun thisAppAndTheSystemAreNeverClosed() {
        assertTrue(OpenApps.mayClose("com.google.android.youtube.tv"))
        for (pkg in listOf(Protocol.PACKAGE, "com.android.tv.settings", "com.vt.tv.tvcenter", "com.a;reboot", "")) {
            assertFalse(pkg, OpenApps.mayClose(pkg))
        }
        assertEquals(Command.Close(listOf("com.netflix.ninja")), Command.parse("CLOSE com.netflix.ninja"))
        assertTrue(Command.parse("CLOSE ${Protocol.PACKAGE}") is Command.Invalid)
        assertTrue(Command.parse("CLOSE") is Command.Invalid)
        assertEquals(Command.Apps, Command.parse("APPS"))
    }
}
