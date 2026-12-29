package com.droiddeck.launcher.black

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedGamesTest {
    private fun manifest(name: String = "Hades II", folder: String = "Hades II", flags: String = "4") = """
"AppState"
{
	"appid"		"1145350"
	"name"		"$name"
	"StateFlags"		"$flags"
	"installdir"		"$folder"
	"LastUpdated"		"17"
	"SizeOnDisk"		"99"
	"buildid"		"5"
	"AutoUpdateBehavior"		"0"
	"ScheduledAutoUpdate"		"1700000000"
}"""

    @Test fun onlyFinishedGamesAreTaken() {
        val game = SharedGames.parseManifest("1145350", manifest())!!
        assertEquals("Hades II", game.folder)
        assertEquals("5/17/99", game.build)
        assertNull(SharedGames.parseManifest("1", manifest(flags = "1026")))
        assertNull(SharedGames.parseManifest("1", manifest(flags = "1030")))
        assertNotNull(SharedGames.parseManifest("1", manifest(flags = "6")))
        assertEquals(listOf("1030", "1542"), listOf("4", "6", "1026", "1030", "1542").filter { SharedGames.halfUpdated(manifest(flags = it)) })
        assertNull(SharedGames.parseManifest("1", manifest(name = "Proton Experimental")))
        assertNull(SharedGames.parseManifest("1", manifest(name = "Steam Linux Runtime 4.0")))
        for (folder in listOf("..", "a/b", "a\\b")) assertNull(folder, SharedGames.parseManifest("1", manifest(folder = folder)))
    }

    @Test fun steamDoesNotUpdateALinkedGameByItself() {
        val text = SharedGames.ownManifest(manifest())
        assertTrue(text.contains("\"AutoUpdateBehavior\"\t\t\"1\""))
        assertTrue(text.contains("\"ScheduledAutoUpdate\"\t\t\"0\""))
        assertTrue(text.contains("\"buildid\"\t\t\"5\""))
    }

    @Test fun thePickedFolderMustHoldTheGames() {
        val owner = "com.example.deck"
        val root = "/data/user/0/$owner"
        val steamapps = "$root/files/linuxfs/root/.local/share/Steam/steamapps"
        for (picked in listOf(root, "$root/files", steamapps)) assertEquals(steamapps, SharedGames.steamappsId(picked, owner))
        for (picked in listOf("$steamapps/common", "$root/file", "/data/user/0/com.other")) assertNull(picked, SharedGames.steamappsId(picked, owner))
    }

    @Test fun pathsStayInsideTheGames() {
        val at = "/data/data/x/root/.local/share/Steam/steamapps/common/"
        assertEquals("Game/bin/a.exe", SharedGames.relative(at + "Game/bin/a.exe"))
        for (path in listOf(at, at + "../x", at + "Game/../../x", at + "Game//x", "/etc/passwd")) assertNull(path, SharedGames.relative(path))
    }

    @Test fun linuxBuildsAreLeftToDroidDeck() {
        assertTrue(SharedGames.isWindowsGame(listOf("bin/Game.EXE", "data/tool.sh")))
        assertFalse(SharedGames.isWindowsGame(listOf("Game.exe", "Game.x86_64")))
        assertFalse(SharedGames.isWindowsGame(listOf("data.pak")))
    }
}
