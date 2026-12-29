package com.droiddeck.launcher.steam

import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class SteamFilesTest {
    private val user = createTempDirectory("user").toFile()

    @After
    fun clean() {
        user.deleteRecursively()
    }

    @Test
    fun aFolderAGameMadeInItsOwnCaseIsTheOneTheCloudUses() {
        val made = File(user, "appdata/roaming/Studio").apply { mkdirs() }
        assertEquals(made.parentFile!!.canonicalFile, SteamFiles.anyCase(user, "AppData/Roaming").canonicalFile)
        assertEquals(File(made.parentFile!!.parentFile, "Local").canonicalFile, SteamFiles.anyCase(user, "AppData/Local").canonicalFile)
    }

    @Test
    fun aMissingFolderIsSpelledAsWindowsDoes() {
        assertEquals(File(user, "Saved Games"), SteamFiles.anyCase(user, "Saved Games"))
        for (name in SteamFiles.WINDOWS_FOLDERS) SteamFiles.anyCase(user, name).mkdirs()
        assertEquals(setOf("AppData", "Desktop", "Documents", "Downloads", "Saved Games"), user.list()!!.toSet())
    }
}
