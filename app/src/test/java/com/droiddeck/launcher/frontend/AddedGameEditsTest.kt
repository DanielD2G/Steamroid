package com.droiddeck.launcher.frontend

import android.os.Environment
import com.droiddeck.launcher.session.SessionPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AddedGameEditsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    @get:Rule val tmp = TemporaryFolder()

    private fun exe(rel: String, size: Int = 16): File =
        File(Environment.getExternalStorageDirectory(), rel).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(size)) }

    @Before fun noGamesFolders() {
        SessionPrefs.setGameStorage(app, SessionPrefs.GAME_STORAGE_OFF, "")
        SessionPrefs.setAddedGamesDirs(app, emptyList())
    }

    @Test fun addingAFolderAddsEachGameWithItsBestExeAndSkipsThoseListed() {
        exe("Games/Alpha/Alpha.exe")
        exe("Games/Alpha/UnityCrashHandler64.exe")
        exe("Games/Beta/x86/Run.exe")
        exe("Games/Beta/x64/Thing.exe")
        File(Environment.getExternalStorageDirectory(), "Games/Manual").mkdirs()
        val listed = exe("Games/Celeste/Celeste.exe")
        assertTrue(AddedGames.addExe(app, listed) is AddedGames.AddResult.Added)

        val dir = File(Environment.getExternalStorageDirectory(), "Games")
        val result = AddedGames.addFolder(app, dir)
        assertEquals(listOf("Alpha", "Beta"), result.added.map { it.name })
        assertEquals(1, result.already)
        val alpha = result.added.first { it.name == "Alpha" }
        assertEquals("Alpha.exe", alpha.exe.name)
        assertFalse(alpha.exeUncertain)
        assertTrue(result.added.first { it.name == "Beta" }.exeUncertain)
        assertEquals(emptyList<String>(), SessionPrefs.addedGamesDirs(app))
        assertEquals(3, AddedExes.list(app).size)
        assertEquals(setOf("Alpha", "Beta", "Celeste"), AddedGames.scan(app).map { it.name }.toSet())

        val again = AddedGames.addFolder(app, dir)
        assertEquals(emptyList<String>(), again.added.map { it.name })
        assertEquals(3, again.already)
    }

    @Test fun anArtChoiceIsKeptAndResetGoesBackToAutomatic() {
        val game = (AddedGames.addExe(app, exe("Games/Celeste/Celeste.exe")) as AddedGames.AddResult.Added).game
        val image = File(game.folder, "cover-alt.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val option = AddedGameArt.folderImages(game.folder).map { AddedGameArt.Option(AddedGameArt.FOLDER, it.path, it.path) }.single()
        assertEquals(image.path, option.full)

        assertTrue(AddedGameEdits.setArt(app, game.folder.path, AddedGameArt.Slot.COVER, option))
        val cover = AddedGameArt.describe(app, game).first { it.slot == AddedGameArt.Slot.COVER }
        assertTrue(cover.chosen)
        assertEquals(AddedGameArt.FOLDER, cover.source)
        assertEquals(AddedGameArt.FOLDER to image.path, AddedGameArt.chosenSource(app, game, AddedGameArt.Slot.COVER))
        assertEquals(cover.file, AddedGameArt.resolve(app, game).portrait)

        AddedGameEdits.resetArt(app, game.folder.path, AddedGameArt.Slot.COVER)
        val auto = AddedGameArt.describe(app, game).first { it.slot == AddedGameArt.Slot.COVER }
        assertFalse(auto.chosen)
        assertNull(AddedGameArt.resolve(app, game).portrait)
        assertEquals(AddedGameArt.AUTO, auto.source)
    }
}
