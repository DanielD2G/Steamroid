package com.droiddeck.launcher.stores.steam

import com.droiddeck.launcher.stores.download.DownloadStage
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SteamLibraryFoldersTest {
    private val card = File("/storage/1A2B-3C4D/Android/data/com.droiddeck.launcher/files/steam")
    private val lib = File("/storage/1A2B-3C4D/SteamLibrary")
    private val games = File("/storage/1A2B-3C4D/Games")
    private val armAliases = listOf("/root/.local/share/Steam", "/root/.steam/steam", "/root/.steam/root")

    private val vdf = """
        "libraryfolders"
        {
        	"contentstatsid"		"-4785"
        	"0"
        	{
        		"path"		"/root/.local/share/Steam"
        		"label"		"Internal Storage"
        		"contentid"		"123"
        		"totalsize"		"0"
        		"apps"
        		{
        			"228980"		"0"
        		}
        	}
        	"1"
        	{
        		"path"		"/mnt/droiddeck-sd"
        		"label"		"SD card"
        		"apps"
        		{
        			"291550"		"1500000000"
        		}
        	}
        	"2"
        	{
        		"path"		"/mnt/droiddeck-lib/1"
        		"label"		"Steam \"Lib\""
        	}
        	"3"
        	{
        		"path"		"/root/Games/Card"
        		"label"		""
        	}
        	"4"
        	{
        		"path"		"/root/.droiddeck-x64/shared/x86-64"
        		"label"		"x86-64 client games"
        	}
        	"5"
        	{
        		"path"		"/mnt/droiddeck-lib/9"
        		"label"		"Removed"
        	}
        	"6"
        	{
        		"path"		"/root/Games/Gone"
        		"label"		"Gone"
        	}
        }
    """.trimIndent()

    @Test fun readsEveryFolderWithItsLabel() {
        val folders = SteamLibraryFolders.parse(vdf)
        assertEquals(
            listOf("/root/.local/share/Steam", "/mnt/droiddeck-sd", "/mnt/droiddeck-lib/1", "/root/Games/Card",
                "/root/.droiddeck-x64/shared/x86-64", "/mnt/droiddeck-lib/9", "/root/Games/Gone"),
            folders.map { it.path },
        )
        assertEquals("Internal Storage", folders[0].label)
        assertEquals("Steam \"Lib\"", folders[2].label)
        assertEquals("", folders[3].label)
    }

    @Test fun readsTheOldFormatAndEscapedPaths() {
        val old = """
            "LibraryFolders"
            {
            	"TimeNextStatsReport"		"1700000000"
            	"ContentStatsID"		"-1"
            	"1"		"/mnt/droiddeck-sd"
            	"2"		"/root/odd\\name"
            }
        """.trimIndent()
        assertEquals(
            listOf(SteamLibraryFolders.Folder("/mnt/droiddeck-sd", ""), SteamLibraryFolders.Folder("/root/odd\\name", "")),
            SteamLibraryFolders.parse(old),
        )
        assertTrue(SteamLibraryFolders.parse("").isEmpty())
    }

    @Test fun fallsBackToConfigOnlyUntilSteamappsRegistryExists() {
        val root = Files.createTempDirectory("steam-library-registry").toFile()
        try {
            val config = File(root, "config/libraryfolders.vdf")
            config.parentFile!!.mkdirs()
            config.writeText(vdf)
            assertEquals(SteamLibraryFolders.parse(vdf), SteamLibraryFolders.read(root))

            val primary = File(root, "steamapps/libraryfolders.vdf")
            primary.parentFile!!.mkdirs()
            primary.writeText("incomplete write")
            assertEquals(SteamLibraryFolders.parse(vdf), SteamLibraryFolders.read(root))

            primary.writeText(""" "libraryfolders" { "0" { "path" "/root/.local/share/Steam" } } """)
            assertEquals(listOf(armAliases.first()), SteamLibraryFolders.read(root).map { it.path })
        } finally {
            root.deleteRecursively()
        }
    }

    private fun acf(library: File, appId: Int, name: String, flags: Int, dir: String = name, size: Long = 0L) {
        val apps = File(library, "steamapps").apply { mkdirs() }
        File(apps, "appmanifest_$appId.acf").writeText(
            """
            "AppState"
            {
            	"appid"		"$appId"
            	"name"		"$name"
            	"StateFlags"		"$flags"
            	"installdir"		"$dir"
            	"SizeOnDisk"		"$size"
            }
            """.trimIndent(),
        )
    }

    @Test fun onlyFullyInstalledGamesCountAsInstalled() {
        val base = Files.createTempDirectory("steam-libs").toFile()
        try {
            val first = SteamLibraryFolders.Library("/root/.local/share/Steam", File(base, "internal"), "Internal Storage", true)
            val second = SteamLibraryFolders.Library("/mnt/droiddeck-sd", File(base, "card"), "SD card", false)
            val missing = SteamLibraryFolders.Library("/mnt/droiddeck-lib/1", File(base, "gone"), "Gone", false)
            acf(first.host, 291550, "Brawlhalla", 4, size = 1_500_000_000L)
            acf(first.host, 620, "Portal 2", 1026)
            acf(first.host, 1628350, "Steam Linux Runtime 3.0 (sniper)", 4, dir = "SteamLinuxRuntime_sniper")
            acf(second.host, 291550, "Brawlhalla copy", 4)
            acf(second.host, 413150, "Stardew Valley", 6)
            File(second.host, "steamapps/appmanifest_400.acf.tmp").writeText("\"AppState\" { \"appid\" \"400\" \"StateFlags\" \"4\" }")
            File(second.host, "steamapps/libraryfolder.vdf").writeText("\"libraryfolder\" { }")

            val found = SteamLibraryFolders.installed(listOf(first, second, missing))
            assertEquals(setOf(291550, 413150), found.keys)
            assertEquals("Brawlhalla", found.getValue(291550).name)
            assertEquals(first, found.getValue(291550).library)
            assertEquals(1_500_000_000L, found.getValue(291550).sizeOnDisk)
            assertEquals(second, found.getValue(413150).library)
            assertEquals("Stardew Valley", found.getValue(413150).installDir)
        } finally {
            base.deleteRecursively()
        }
    }

    @Test fun enginePhasesShowAsDownloadStages() {
        assertEquals(DownloadStage.DOWNLOAD, SteamLibraryFolders.stageOf("download"))
        assertEquals(DownloadStage.DOWNLOAD, SteamLibraryFolders.stageOf("Downloading"))
        assertEquals(DownloadStage.DOWNLOAD, SteamLibraryFolders.stageOf(""))
        assertEquals(DownloadStage.VERIFY, SteamLibraryFolders.stageOf("verify"))
        assertEquals(DownloadStage.MANIFEST, SteamLibraryFolders.stageOf("manifests"))
        assertEquals(DownloadStage.MANIFEST, SteamLibraryFolders.stageOf("cleanup"))
        assertEquals(DownloadStage.INSTALL, SteamLibraryFolders.stageOf("register"))
        assertEquals(DownloadStage.INSTALL, SteamLibraryFolders.stageOf("finalize"))
    }

    @Test fun aLibraryListIsStartedAndCompletedWithoutSteam() {
        val main = SteamLibraryFolders.Folder("/root/.local/share/Steam", "")
        val card = SteamLibraryFolders.Folder("/mnt/droiddeck-sd", "The \"card\"")
        val first = SteamLibraryFolders.withLibraries(null, listOf(main))!!
        assertEquals(listOf(main), SteamLibraryFolders.parse(first))
        val both = SteamLibraryFolders.withLibraries(first, listOf(main, card, card))!!
        assertEquals(listOf(main, card), SteamLibraryFolders.parse(both))
        assertTrue("\t\"1\"\n" in both && both.startsWith(first.removeSuffix("}\n")))
        assertNull(SteamLibraryFolders.withLibraries(both, listOf(card, main.copy(path = main.path + "/"))))
        assertEquals("a damaged list is written again", listOf(main), SteamLibraryFolders.parse(SteamLibraryFolders.withLibraries("}{", listOf(main))!!))
    }
}
