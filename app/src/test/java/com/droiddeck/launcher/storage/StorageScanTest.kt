package com.droiddeck.launcher.storage

import com.droiddeck.launcher.session.SessionPrefs
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class StorageScanTest {
    private val app get() = RuntimeEnvironment.getApplication()
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aFolderThatCannotBeListedIsNotMeasuredAsEmpty() {
        assertEquals(null, StorageScan.measureFolder(File(tmp.root, "ejected")))
        assertTrue(StorageScan.measureFolder(tmp.newFolder("empty")) != null)
    }

    @Test fun aSubfolderThatCannotBeListedFailsTheMeasurementUntilItCanBe() {
        val game = tmp.newFolder("Game")
        val nested = File(game, "data").apply { mkdirs() }
        File(nested, "pak.bin").writeBytes(ByteArray(8192))
        assertEquals(null, StorageScan.measureFolder(game, list = { if (it == nested) null else it.list() }))
        assertTrue(StorageScan.measureFolder(game) != null)
    }

    @Test fun onlyNoSuchFileCountsAsVanished() {
        val dir = File("data")
        fun failing(errno: Int): (String) -> Unit = { throw android.system.ErrnoException("lstat", errno) }
        assertTrue(android.system.OsConstants.ENOENT != android.system.OsConstants.EIO)
        assertTrue(StorageScan.vanished(dir, failing(android.system.OsConstants.ENOENT)))
        assertFalse(StorageScan.vanished(dir, failing(android.system.OsConstants.EIO)))
        assertFalse(StorageScan.vanished(dir, failing(android.system.OsConstants.EACCES)))
        assertFalse(StorageScan.vanished(dir) {})
    }

    @Test fun onlyASubfolderThatIsGoneMayBeSkipped() {
        val game = tmp.newFolder("Game")
        val nested = File(game, "data").apply { mkdirs() }
        val unlisted = { f: File -> if (f == nested) null else f.list() }
        assertEquals(null, StorageScan.measureFolder(game, unlisted) { false })
        assertTrue(StorageScan.measureFolder(game, unlisted) { it == nested } != null)
    }

    private fun put(path: String, bytes: Int, text: String? = null) =
        File(app.filesDir, path).apply { parentFile!!.mkdirs(); if (text != null) writeText(text) else writeBytes(ByteArray(bytes)) }

    private fun manifest(id: Int, dir: String, state: Int = 4) =
        "\"AppState\"\n{\n\t\"appid\"\t\"$id\"\n\t\"name\"\t\"$dir\"\n\t\"StateFlags\"\t\"$state\"\n\t\"installdir\"\t\"$dir\"\n}\n"

    /** Only what files hold: folders and manifests take a few bytes that say nothing here. */
    private fun scanned(): StorageReport {
        val blocks = StorageScan.diskBytes
        StorageScan.diskBytes = { if (android.system.OsConstants.S_ISREG(it.st_mode)) it.st_size else 0 }
        SessionPrefs.setGameStorage(app, SessionPrefs.GAME_STORAGE_OFF, "")
        return try { StorageScan.scan(app) } finally { StorageScan.diskBytes = blocks }
    }

    @Test fun whatAGameTakesIsToldApartFromItsSavesAndFromTheRest() {
        put("steam/steamapps/appmanifest_7.acf", 0, manifest(7, "Seven"))
        put("steam/steamapps/common/Seven/game.exe", 50_000)
        put("steam/steamapps/workshop/content/7/mod.pak", 4_000)
        put("steam/steamapps/compatdata/7/pfx/drive_c/users/steamuser/save.dat", 300)
        put("games/saves/7/user.reg", 200)
        put("games/shaders/cache.bin", 9_000)
        put("store-games/gog/Eight/Eight.exe", 6_000)
        val report = scanned()
        val game = report.games.single()
        assertEquals(listOf(50_000L, 4_000L, 500L), listOf(game.game, game.workshop, game.saves))
        assertEquals(50_000L, report.buckets[Bucket.GAMES])
        assertEquals(4_000L + 500 + 9_000, report.buckets[Bucket.GAME_DATA])
        assertEquals(6_000L, report.buckets[Bucket.STORES])
        assertEquals(0L, report.linux)
        assertTrue(report.leftovers!!.isEmpty())
    }

    @Test fun whatAGoneGameLeftIsListedAndADownloadIsNotGone() {
        put("steam/steamapps/appmanifest_7.acf", 0, manifest(7, "Seven", state = 1026))
        put("games/saves/7/user.reg", 10)
        put("games/saves/20/user.reg", 40)
        put("steam/steamapps/compatdata/20/pfx/save.dat", 60)
        put("steam/steamapps/compatdata/0/pfx/user.reg", 5)
        val report = scanned()
        assertTrue(report.games.isEmpty())
        val left = report.leftovers!!.single()
        assertEquals("20" to 100L, left.app to left.bytes)
        assertEquals(2, left.folders.size)
    }

    @Test fun theOldLinuxSystemIsSafeToRemoveOnlyWithoutGames() {
        put("linuxfs/usr/bin/tool", 7_000)
        val empty = scanned()
        assertEquals(7_000L, empty.linux)
        assertFalse(empty.linuxHoldsGames)
        assertTrue(CleanItem.OLD_LINUX in StorageState.safe(empty))
        put("linuxfs/root/.local/share/Steam/steamapps/compatdata/7/pfx/save.dat", 10)
        val holding = scanned()
        assertTrue(holding.linuxHoldsGames)
        assertFalse(CleanItem.OLD_LINUX in StorageState.safe(holding))
    }
}
