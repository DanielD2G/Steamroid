package com.droiddeck.launcher.frontend

import com.droiddeck.launcher.black.CloudSave
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GameRemovalTest {
    @get:Rule val temp = TemporaryFolder()

    private val game by lazy { temp.newFolder("steamapps", "common", "Game") }
    private val save by lazy { File(game, "saves/a.sav").apply { parentFile!!.mkdirs(); writeText("a") } }
    private val manifest by lazy { File(temp.root, "appmanifest_1.acf").apply { writeText("") } }

    private fun remove(folder: File = game) = GameRemoval.delete(GameRemoval.SteamFiles(folder, manifest, null))

    @Test
    fun `no file of a game goes before the marks of the cloud`() {
        val stuck = File(game, ".cloud-1.steamroid/x").apply { mkdirs() }
        assertTrue(save.isFile && manifest.isFile)
        assertFalse(remove())
        assertTrue(save.isFile && manifest.isFile)

        stuck.delete()
        assertTrue(remove())
        assertFalse(game.exists() || manifest.exists())
        assertTrue("what is left of an earlier removal", manifest.createNewFile() && remove())
    }

    @Test
    fun `nothing goes when the marks cannot be looked for`() {
        val unreadable = temp.newFile("Game")
        assertFalse(manifest.isFile && remove(unreadable))
        assertTrue(unreadable.isFile && manifest.isFile)
    }

    @Test(timeout = 10_000)
    fun `a game stays while its saves are synced`() {
        assertTrue(save.isFile && manifest.isFile)
        val removal = Thread { remove() }
        synchronized(CloudSave) {
            removal.start()
            while (removal.state != Thread.State.BLOCKED) Thread.sleep(1)
            assertTrue(save.isFile)
        }
        removal.join()
        assertFalse(game.exists())
    }
}
