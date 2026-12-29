package com.droiddeck.launcher.frontend

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.ByteArrayInputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class GameFilesTest {
    private val app get() = RuntimeEnvironment.getApplication()
    @get:Rule val tmp = TemporaryFolder()
    private fun game(id: String = "8400", name: String = "Geometry Wars") =
        Library.SteamGame(8400, name, null, "internal", id.toULong().toLong())

    @Test fun exportsPortableFilesAndAcceptsFileUriRawPathAndContentUri() {
        val folder = tmp.newFolder()
        val file = GameFiles.export(app, folder, game("18446744073709551615", "A/B: C"))
        assertEquals("A_B_ C.steam", file.name)
        assertEquals("18446744073709551615", file.readText())
        val context = RuntimeEnvironment.getApplication()
        listOf(Uri.fromFile(file), Uri.parse(file.path)).forEach { uri ->
            assertEquals("18446744073709551615", GameFiles.readIntent(context, Intent(Intent.ACTION_VIEW, uri))?.id)
        }
        val provider = LaunchFileProvider(file)
        provider.attachInfo(context, android.content.pm.ProviderInfo().apply { authority = "frontend" })
        ShadowContentResolver.registerProviderInternal("frontend", provider)
        val uri = Uri.parse("content://frontend/document/opaque%3A42")
        assertEquals("18446744073709551615", GameFiles.readIntent(context, Intent(Intent.ACTION_VIEW, uri))?.id)
    }

    @Test fun readsIdsFromEveryFrontendFileFormat() {
        listOf("8400\n", "steam://rungameid/8400", "droiddeck://game/8400",
            "# Daijishou Player Template\n[steamappid] 8400\n", "# DST\n[steamappid] 8400\n",
            "[InternetShortcut]\r\nIconIndex=0\r\nURL=steam://rungameid/8400\r\nIconFile=C:\\steam.ico\r\n").forEach { value ->
            assertEquals(value, "8400", GameFiles.read(ByteArrayInputStream(value.toByteArray())))
        }
    }

    @Test fun rejectsCommandsMalformedIdsLargeFilesAndUnsupportedIntents() {
        listOf("", "0", "01", "-1", "18446744073709551616", "steam://rungameid/8400?x=1", "steam://run/8400",
            "8400\n8401", "droiddeck://game/8400?command=quit", "x".repeat(4097),
            "[InternetShortcut]\nURL=https://example.com/8400", "[InternetShortcut]\nURL=8400",
            "# Daijishou Player Template\n[epicappid] 8400").forEach { value ->
            assertNull(value, GameFiles.read(ByteArrayInputStream(value.toByteArray())))
        }
        val context = RuntimeEnvironment.getApplication()
        assertNull(GameFiles.readIntent(context, Intent(Intent.ACTION_SEND, Uri.parse("droiddeck://game/8400"))))
        assertNull(GameFiles.readIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/8400.steam"))))
        assertNull(GameFiles.readIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse("file://remote/game.steam"))))
        assertNull(GameFiles.readIntent(context, Intent(Intent.ACTION_VIEW, Uri.fromFile(File(tmp.root, "missing.steam")))))
        assertEquals("8400", GameFiles.readIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse("droiddeck://game/8400")))?.id)
        assertEquals("8400", GameFiles.readIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse("8400")))?.id)
        assertEquals("8400", GameFiles.readIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse("steam://rungameid/8400")))?.id)
    }

    @Test fun programFilesArriveAsPathsNotContents() {
        val context = RuntimeEnvironment.getApplication()
        val exe = File(tmp.newFolder("Game"), "Game.exe").apply { writeBytes(byteArrayOf(0x4d, 0x5a)) }
        val request = GameFiles.readIntent(context, Intent(Intent.ACTION_VIEW, Uri.fromFile(exe)))!!
        assertEquals(exe.canonicalFile, request.program)
        assertNull(request.id)
        val provider = LaunchFileProvider(exe)
        provider.attachInfo(context, android.content.pm.ProviderInfo().apply { authority = "frontend.files" })
        ShadowContentResolver.registerProviderInternal("frontend.files", provider)
        val shared = Uri.parse("content://frontend.files/root" + exe.canonicalPath)
        assertEquals(exe.canonicalFile, GameFiles.readIntent(context, Intent(Intent.ACTION_VIEW, shared))?.program)
        assertNull(GameFiles.readIntent(context, Intent(Intent.ACTION_VIEW, Uri.fromFile(File(exe.parentFile, "Missing.exe")))))
    }





    @Test fun sanitizedNamesFitFilesystemLimitsAndDoNotEscapeFolder() {
        val folder = tmp.newFolder()
        val games = listOf(game(name = "../.."), game(name = "🎮".repeat(200)), game(name = "\u0000\n"))
        games.forEach { game ->
            val file = GameFiles.export(app, folder, game)
            assertEquals(folder.canonicalFile, file.canonicalFile.parentFile)
            assertTrue(file.name.toByteArray().size < 255)
        }
    }


    @Test fun refusesSymlinksLeavingTheExportFolder() {
        val folder = tmp.newFolder()
        val outside = tmp.newFile()
        outside.writeText("8400")
        java.nio.file.Files.createSymbolicLink(File(folder, GameFiles.filename(game())).toPath(), outside.toPath())
        assertThrows(IllegalArgumentException::class.java) { GameFiles.export(app, folder, game()) }
        assertEquals("8400", outside.readText())
    }



    @Test fun steamExportContainsOnlyIdForSteamAndAddedGames() {
        val folder = tmp.newFolder()
        val file = GameFiles.export(app, folder, game("620", "Portal 2"))
        assertEquals("Portal 2.steam", file.name)
        assertEquals("620", file.readText())
        assertEquals("620", GameFiles.readIntent(RuntimeEnvironment.getApplication(), Intent(Intent.ACTION_VIEW, Uri.fromFile(file)))?.id)
        val added = Library.SteamGame(1, "Added Game", null, Library.ADDED, -1L)
        val addedFile = GameFiles.export(app, folder, added)
        assertEquals("Added Game.steam", addedFile.name)
        assertEquals("18446744073709551615", addedFile.readText())
    }

    @Test fun exportsGameIconBeforeCapsuleAndPreservesCustomArtwork() {
        val folder = tmp.newFolder()
        val art = tmp.newFile("cover.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val icon = tmp.newFile("icon.jpg").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val game = Library.SteamGame(8400, "Geometry Wars: Retro Evolved", art, "internal", icon = icon)
        GameFiles.export(app, folder, game)
        val image = File(folder, "images/geometry-wars-retro-evolved-icon.jpg")
        assertArrayEquals(icon.readBytes(), image.readBytes())
        LibraryCache.save(RuntimeEnvironment.getApplication(), listOf(game))
        assertEquals(icon, LibraryCache.load(RuntimeEnvironment.getApplication()).single().icon)
        image.writeText("custom artwork")
        GameFiles.export(app, folder, game)
        assertEquals("custom artwork", image.readText())
        assertEquals("8400", File(folder, GameFiles.filename(game)).readText())
        assertEquals(1, folder.listFiles { f -> f.extension == GameFiles.EXTENSION }!!.size)
        icon.delete()
        val fallback = tmp.newFolder()
        GameFiles.export(app, fallback, game)
        assertArrayEquals(art.readBytes(), File(fallback, "images/${image.name}").readBytes())
    }

    @Test fun longTitlesKeepTheirEndingAndStayApart() {
        val folder = tmp.newFolder()
        val first = game("32370", "STAR WARS™ Knights of the Old Republic™")
        val second = game("208580", "STAR WARS™ Knights of the Old Republic™ II - The Sith Lords™")
        assertEquals("STAR WARS™ Knights of the Old Republic™ II - The Sith Lords™.steam", GameFiles.filename(second))
        repeat(2) { for (g in listOf(first, second)) GameFiles.export(app, folder, g) }
        assertEquals("32370", File(folder, "STAR WARS™ Knights of the Old Republic™.steam").readText())
        assertEquals("208580", File(folder, "STAR WARS™ Knights of the Old Republic™ II - The Sith Lords™.steam").readText())
        assertEquals(2, folder.listFiles()!!.count { it.extension == GameFiles.EXTENSION })
        assertEquals("a".repeat(200) + ".steam", GameFiles.filename(game(name = "a".repeat(300))))
        assertEquals("a".repeat(199) + ".steam", GameFiles.filename(game(name = "a".repeat(199) + " b")))
        assertEquals("Game.steam", GameFiles.filename(game(name = " . ")))
        assertEquals("Game.steam", GameFiles.filename(game(name = "Game . .")))
        assertEquals("a".repeat(197) + ".steam", GameFiles.filename(game(name = "a".repeat(197) + " . b")))
    }

    @Test fun aTakenNameIsNeverOverwritten() {
        val folder = tmp.newFolder()
        val collision = File(folder, "Geometry Wars.steam").apply { writeText("other file") }
        val existing = File(folder, "Geometry Wars (8400).steam").apply { writeText("8400") }
        assertEquals(existing, GameFiles.export(app, folder, game()))
        assertEquals("other file", collision.readText())
        assertEquals("8400", existing.readText())
        existing.writeText("another file")
        assertThrows(IllegalArgumentException::class.java) {
            GameFiles.export(app, folder, game())
        }
        assertEquals("another file", existing.readText())
    }

    private class LaunchFileProvider(private val file: File) : ContentProvider() {
        override fun onCreate() = true
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        override fun getType(uri: Uri) = "application/octet-stream"
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }
}
