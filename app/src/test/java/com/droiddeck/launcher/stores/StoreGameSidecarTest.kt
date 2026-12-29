package com.droiddeck.launcher.stores

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class StoreGameSidecarTest {
    private val sample = StoreGameSidecar(
        Store.STEAM, "abc123", "Celeste", "Celeste.exe", launcher = ".droiddeck-launch.bat",
        args = listOf("-windowed", "-name=\"Some One\""), env = mapOf("FOO" to "bar"),
        installVersion = "1.4.0", installedAt = 1700000000L, cover = "https://x/c.jpg",
        extra = mapOf("namespace" to "ns"),
    )

    @Test fun roundTripsThroughJson() {
        val back = StoreGameSidecar.parse(sample.toJson().toString())!!
        assertEquals(Store.STEAM, back.store)
        assertEquals("abc123", back.id)
        assertEquals("Celeste", back.title)
        assertEquals("Celeste.exe", back.exe)
        assertEquals(".droiddeck-launch.bat", back.launcher)
        assertEquals(sample.args, back.args)
        assertEquals(sample.env, back.env)
        assertEquals("1.4.0", back.installVersion)
        assertEquals(1700000000L, back.installedAt)
        assertEquals("https://x/c.jpg", back.cover)
        assertEquals("ns", back.extra["namespace"])
    }

    @Test fun theStoreLogoRoundTripsAndOlderFilesHaveNone() {
        val withLogo = sample.copy(logo = "https://x/logo.png")
        val back = StoreGameSidecar.parse(withLogo.toJson().toString())!!
        assertEquals("https://x/logo.png", back.logo)
        assertEquals("https://x/logo.png", back.copy(state = StoreGameSidecar.STATE_UPDATING).logo)
        assertFalse(sample.toJson().has("logo"))
        assertNull(StoreGameSidecar.parse(sample.toJson().toString())!!.logo)
        assertNull(StoreGameSidecar.parse("""{"store":"steamstore","id":"1","title":"T","exe":"game.exe","cover":"c","hero":"h"}""")!!.logo)
        assertNull(StoreGameSidecar.parse("""{"store":"steamstore","id":"1","title":"T","exe":"game.exe","logo":""}""")!!.logo)
    }

    @Test fun defaultsWhenFieldsAreAbsent() {
        val back = StoreGameSidecar.parse("""{"store":"steamstore","id":"1","title":"T","exe":"bin\\game.exe","addToSteam":false}""")!!
        assertEquals("bin/game.exe", back.exe)
        assertNull(back.launcher)
        assertTrue(back.args.isEmpty())
        assertTrue(back.isInstalled)
    }

    @Test fun anInstallUnderWayHasNoExeYetAndIsNotInstalled() {
        val started = StoreGameSidecar(Store.STEAM, "Metalstorm", "Metalstorm", exe = "", state = StoreGameSidecar.STATE_INSTALLING)
        val back = StoreGameSidecar.parse(started.toJson().toString())!!
        assertFalse(back.isInstalled)
        assertEquals("", back.exe)
        assertNull(StoreGameSidecar.parse("""{"store":"steamstore","id":"1","title":"T","exe":""}"""))
        assertTrue(StoreGameSidecar.parse(back.copy(exe = "Metalstorm.exe", state = StoreGameSidecar.STATE_INSTALLED).toJson().toString())!!.isInstalled)
    }

    @Test fun refusesWhatIsNotASidecar() {
        assertNull(StoreGameSidecar.parse("not json"))
        assertNull(StoreGameSidecar.parse("""{"store":"humble","id":"1","title":"T","exe":"a.exe"}"""))
        assertNull(StoreGameSidecar.parse("""{"store":"steamstore","id":"","title":"T","exe":"a.exe"}"""))
        assertNull(StoreGameSidecar.parse("""{"store":"steamstore","id":"1","title":"T","exe":"../other/a.exe"}"""))
        assertNull(StoreGameSidecar.parse("""{"store":"steamstore","id":"1","title":"T","exe":"/abs/a.exe"}"""))
        assertNull(StoreGameSidecar.parse("""{"store":"steamstore","id":"1","title":"T","exe":"C:\\a.exe"}"""))
    }

    @Test fun folderNamesAreSafeAndStable() {
        assertEquals("Heroes of Might and Magic 3 Complete", StoreInstallRoot.folderName("Heroes of Might and Magic 3: Complete", "1"))
        assertEquals("What Remains of Edith Finch", StoreInstallRoot.folderName("What  Remains of Edith Finch...", "1"))
        assertEquals("1207658924", StoreInstallRoot.folderName("日本語のみ", "1207658924"))
        assertTrue(StoreInstallRoot.folderName("x".repeat(200), "1").length <= 60)
    }

    @Test fun aWorkingDirectoryTravelsWithTheSidecar() {
        val root = StoreGameSidecar(Store.STEAM, "1207658924", "The Witcher", "System/witcher.exe", workdir = "")
        assertTrue(root.toJson().has("workdir"))
        assertEquals("", StoreGameSidecar.parse(root.toJson().toString())!!.workdir)
        assertEquals("bin", StoreGameSidecar.parse(root.copy(workdir = "bin").toJson().toString())!!.workdir)
        assertNull(StoreGameSidecar.parse(root.copy(workdir = null).toJson().toString())!!.workdir)
        assertNull(StoreGameSidecar.parse("""{"store":"steamstore","id":"1","title":"T","exe":"game.exe"}""")!!.workdir)
        assertNull(StoreGameSidecar.parse("""{"store":"steamstore","id":"1","title":"T","exe":"game.exe","workdir":"../x"}""")!!.workdir)
    }

}
