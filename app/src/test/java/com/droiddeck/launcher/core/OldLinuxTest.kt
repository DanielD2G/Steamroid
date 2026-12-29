package com.droiddeck.launcher.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OldLinuxTest {
    @get:Rule val home = TemporaryFolder()

    private fun put(path: String, text: String = "x") = File(home.root, path).apply { parentFile!!.mkdirs(); writeText(text) }
    private fun holds() = OldLinux.holdsGames(home.root)

    @Test fun `a system without games may go`() {
        assertFalse(holds())
        put(".local/share/Steam/steamapps/appmanifest_1070560.acf", "\"appid\" \"1070560\"")
        put(".local/share/Steam/steamapps/compatdata/0/pfx/user.reg")
        File(home.root, "Games/Stores/gog").mkdirs()
        assertFalse("Valve's tools, the shared prefix and an empty store are not games", holds())
    }

    @Test fun `a game, a save or a store's game keeps it`() {
        val kept = listOf(
            ".local/share/Steam/steamapps/appmanifest_7.acf" to "\"appid\" \"7\"",
            ".droiddeck-x64/.local/share/Steam/steamapps/compatdata/7/pfx/user.reg" to "x",
            "Games/Stores/gog/Game/Game.exe" to "x",
        )
        for ((path, text) in kept) {
            val file = put(path, text)
            assertTrue(path, holds())
            generateSequence(file) { it.parentFile }.takeWhile { it != home.root }.last().deleteRecursively()
            assertFalse(holds())
        }
    }
}
