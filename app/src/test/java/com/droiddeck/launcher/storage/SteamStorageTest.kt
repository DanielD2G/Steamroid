package com.droiddeck.launcher.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SteamStorageTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun manifest(id: Int, dir: String, flags: Int = 4) = SteamStorage.parseManifest(
        File("appmanifest_$id.acf"),
        """
        "AppState"
        {
            "appid"		"$id"
            "name"		"App $id"
            "StateFlags"		"$flags"
            "installdir"		"$dir"
            "LastPlayed"		"1792072812"
        }
        """.trimIndent(),
    )!!

    @Test fun readsManifestFields() {
        val m = manifest(1794680, "Vampire Survivors")
        assertEquals(1794680, m.appId)
        assertEquals("Vampire Survivors", m.installDir)
        assertTrue(m.installed)
        assertEquals(1792072812L, m.lastPlayed)
        assertFalse(manifest(1, "x", flags = 1026).installed)
    }

    @Test fun rejectsInstallDirsThatEscapeCommon() {
        assertNull(manifest(5, "../steamapps").installDir)
        assertNull(manifest(5, "a/b").installDir)
    }

    @Test fun valvesToolsAreNotGames() {
        assertTrue(SteamStorage.isTool(manifest(1070560, "x")))
        assertTrue(SteamStorage.isTool(manifest(9999999, "Proton 11.0")))
        assertTrue(SteamStorage.isTool(manifest(9999999, "SteamLinuxRuntime_5")))
        assertFalse(SteamStorage.isTool(manifest(620, "Portal 2")))
    }

    @Test fun aDownloadThatHasNoRecordYetIsListed() {
        assertNull("nothing can be told of a folder that cannot be read", SteamStorage.listed(File(tmp.root, "ejected")))
        File(tmp.root, "appmanifest_7.acf").writeText("damaged")
        File(tmp.root, "downloading/20").mkdirs()
        assertEquals(setOf(7, 20), SteamStorage.listed(tmp.root))
    }
}
