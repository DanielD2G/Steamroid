package com.droiddeck.launcher.stores

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StoreExeTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun windowsHintThenTitle() {
        val game = temp.newFolder("game")
        game.resolve("Start.exe").writeText("start")
        game.resolve("MainGame.EXE").writeText("main")
        assertEquals("Start.exe", StoreExe.pickWindows(game, "Start.exe", "Main Game"))
        assertEquals("MainGame.EXE", StoreExe.pickWindows(game, null, "Main Game"))
    }

    @Test fun rejectsLinksOutsideTheInstallAndNativeExecutables() {
        val game = temp.newFolder("game")
        game.resolve("Native.x86_64").writeText("game")
        Files.createSymbolicLink(game.resolve("Game.exe").toPath(), temp.newFile("Outside.exe").toPath())
        assertEquals("", StoreExe.pickWindows(game, "Game.exe", "Game"))
    }
}
