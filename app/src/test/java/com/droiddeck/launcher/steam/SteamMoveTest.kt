package com.droiddeck.launcher.steam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class SteamMoveTest {
    @get:Rule val folder = TemporaryFolder()
    private val home get() = File(folder.root, "linuxfs/root")
    private val old get() = File(home, ".local/share/Steam/steamapps")
    private val apps get() = File(folder.root, "steam/steamapps")
    private val games get() = File(folder.root, "games")

    private fun put(file: File, text: String) = file.apply { parentFile!!.mkdirs(); writeText(text) }
    private fun game(app: String, dir: String) {
        put(File(old, "appmanifest_$app.acf"), "\"AppState\"\n{\n\t\"installdir\"\t\t\"$dir\"\n}\n")
        put(File(old, "common/$dir/game.exe"), dir)
    }
    private fun move() = SteamMove.move(home, File(folder.root, "steam"), games) { File(folder.root, "steam-home/$it") }

    @Before fun install() {
        game("7", "Game")
        game("228980", "Steamworks Shared")
        game("1070560", "Steam Linux Runtime 1.0 (scout)")
        put(File(old, "compatdata/7/pfx/drive_c/users/steamuser/Saved Games/Game/a.sav"), "save")
        put(File(home, ".local/share/steamroid/saves/7/backups/a.sav"), "before")
        put(File(home, ".local/share/steamroid/shaders/x.bin"), "shader")
        put(File(home, ".local/share/Steam/userdata/42/7/remote/cfg"), "cfg")
    }

    @Test fun `games, saves and shaders come out of the Linux system`() {
        assertTrue(move())
        assertEquals("Game", File(apps, "common/Game/game.exe").readText())
        assertTrue(File(apps, "appmanifest_7.acf").isFile && File(apps, "common/Steamworks Shared").isDirectory)
        assertEquals("save", File(apps, "compatdata/7/pfx/drive_c/users/steamuser/Saved Games/Game/a.sav").readText())
        assertEquals("before", File(games, "saves/7/backups/a.sav").readText())
        assertEquals("shader", File(games, "shaders/x.bin").readText())
        assertEquals("cfg", File(folder.root, "steam-home/76561197960265770/Steam/userdata/42/7/remote/cfg").readText())
        assertFalse("tools for Linux stay behind", File(apps, "appmanifest_1070560.acf").exists())
        assertFalse(File(old, "appmanifest_7.acf").exists())
        assertTrue("again is nothing", move())
    }

    @Test fun `what was there already is not replaced`() {
        put(File(apps, "compatdata/7/pfx/drive_c/users/steamuser/Saved Games/Game/a.sav"), "newer")
        File(games, "saves/7").mkdirs()
        assertTrue(move())
        assertEquals("newer", File(apps, "compatdata/7/pfx/drive_c/users/steamuser/Saved Games/Game/a.sav").readText())
        assertTrue("and the old one is kept", File(old, "compatdata/7/pfx/drive_c/users/steamuser/Saved Games/Game/a.sav").isFile)
        assertEquals("an empty folder is no save", "before", File(games, "saves/7/backups/a.sav").readText())
    }

    @Test fun `a move that was cut short goes on`() {
        File(apps, "common").mkdirs()
        assertTrue(File(old, "common/Game").renameTo(File(apps, "common/Game")))
        assertTrue(move())
        assertTrue(File(apps, "appmanifest_7.acf").isFile && File(apps, "common/Game/game.exe").isFile)
    }

    @Test fun `the games of other stores go to their own folder`() {
        val stores = File(folder.root, "stores-old")
        val to = File(folder.root, "store-games")
        put(File(stores, "gog/One/One.exe"), "one")
        put(File(stores, "epic/Two/Two.exe"), "two")
        put(File(to, "epic/Two/Two.exe"), "newer")
        assertTrue(SteamMove.moveStores(stores, to))
        assertEquals("one", File(to, "gog/One/One.exe").readText())
        assertEquals("newer", File(to, "epic/Two/Two.exe").readText())
        assertTrue("and the old one is kept", File(stores, "epic/Two/Two.exe").isFile)
        assertTrue("without that folder there is nothing to do", SteamMove.moveStores(File(folder.root, "none"), to))
    }

    @Test fun `a link into the Linux system is not followed`() {
        Files.createSymbolicLink(File(old, "compatdata/9").toPath(), File("/root/elsewhere").toPath())
        Files.createSymbolicLink(File(old, "compatdata/8").toPath(), File(old, "compatdata/7").toPath())
        assertTrue(move())
        assertFalse(File(apps, "compatdata/8").exists())
    }
}
