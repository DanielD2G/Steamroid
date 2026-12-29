package com.droiddeck.launcher.stores

import com.droiddeck.launcher.session.SessionPrefs
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class StoreInstallRootTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Before fun resetStoragePreferences() {
        SessionPrefs.setDefaultStorageFolder(app, "", "")
        SessionPrefs.setDefaultStorage(app, SessionPrefs.DEFAULT_STORAGE_ASK)
        SessionPrefs.setGameStorage(app, SessionPrefs.GAME_STORAGE_OFF, "")
    }

    @Test fun defaultStoragePicksTheInternalOrTheConfiguredExternalTarget() {
        val library = File(app.filesDir, "default-card/steam").apply { mkdirs() }
        SessionPrefs.setGameStorage(app, library.path, "Card")
        val external = File(library, "Games")

        SessionPrefs.setDefaultStorage(app, SessionPrefs.DEFAULT_STORAGE_INTERNAL)
        assertEquals(StoreInstallRoot.internalRoot(app).absolutePath, StoreInstallRoot.defaultTarget(app)?.root?.absolutePath)

        SessionPrefs.setDefaultStorage(app, SessionPrefs.DEFAULT_STORAGE_EXTERNAL)
        assertEquals(external.absolutePath, StoreInstallRoot.defaultTarget(app)?.root?.absolutePath)

        SessionPrefs.setDefaultStorage(app, SessionPrefs.DEFAULT_STORAGE_ASK)
        assertNull(StoreInstallRoot.defaultTarget(app))

        SessionPrefs.setDefaultStorage(app, "bogus")
        assertEquals(SessionPrefs.DEFAULT_STORAGE_ASK, SessionPrefs.defaultStorage(app))
    }

    @Test fun defaultExternalStorageFallsBackToInternalWhenNoCardIsPresent() {
        SessionPrefs.setGameStorage(app, SessionPrefs.GAME_STORAGE_OFF, "")
        SessionPrefs.setDefaultStorage(app, SessionPrefs.DEFAULT_STORAGE_EXTERNAL)
        assertEquals(StoreInstallRoot.internalRoot(app).absolutePath, StoreInstallRoot.defaultTarget(app)?.root?.absolutePath)
    }

    @Test fun aChosenFolderIsUsedForDefaultExternalStorage() {
        val folder = File(app.filesDir, "usb/SSD").apply { mkdirs() }
        assertNull(StoreInstallRoot.prepareDefaultFolder(app, folder))
        val root = File(folder, "Games")
        assertTrue(root.isDirectory)
        SessionPrefs.setDefaultStorageFolder(app, folder.path, "SSD")
        SessionPrefs.setDefaultStorage(app, SessionPrefs.DEFAULT_STORAGE_EXTERNAL)

        assertEquals(root.absolutePath, StoreInstallRoot.defaultTarget(app)?.root?.absolutePath)
        assertTrue(StoreInstallRoot.targets(app).any { it.root.absolutePath == root.absolutePath && it.folder })
        assertTrue(StoreInstallRoot.roots(app).any { it.absolutePath == root.absolutePath })
        assertTrue(StoreInstallRoot.externalRoots(app).any { it.first.absolutePath == root.absolutePath })
        assertFalse(File(root, ".droiddeck-write-probe").exists())
    }

    @Test fun aDisconnectedChosenFolderFallsBackToInternalUntilItIsBack() {
        val card = File(app.filesDir, "card/steam").apply { mkdirs() }
        SessionPrefs.setGameStorage(app, card.path, "Card")
        val folder = File(app.filesDir, "usb/SSD").apply { mkdirs() }
        SessionPrefs.setDefaultStorageFolder(app, folder.path, "SSD")
        SessionPrefs.setDefaultStorage(app, SessionPrefs.DEFAULT_STORAGE_EXTERNAL)
        assertNotNull(StoreInstallRoot.defaultTarget(app))

        assertTrue(folder.delete())
        assertEquals(StoreInstallRoot.internalRoot(app).absolutePath, StoreInstallRoot.defaultTarget(app)?.root?.absolutePath)
        assertEquals(File(card, "Games").absolutePath, StoreInstallRoot.detectedExternalTarget(app)?.root?.absolutePath)

        assertTrue(folder.mkdirs())
        assertEquals(File(folder, "Games").absolutePath, StoreInstallRoot.defaultTarget(app)?.root?.absolutePath)
    }

    @Test fun theSteamLibraryFolderIsOfferedAsAnInstallTarget() {
        val library = File(app.filesDir, "Documents/Games").apply { mkdirs() }
        SessionPrefs.setGameStorage(app, library.path, "Games")
        val targets = StoreInstallRoot.targets(app)
        assertEquals(2, targets.size)
        assertEquals(File(library, "Games").absolutePath, targets.last().root.absolutePath)
        assertTrue(targets.last().folder)
        assertTrue(targets.last().label.startsWith("Games"))
        SessionPrefs.setGameStorage(app, SessionPrefs.GAME_STORAGE_OFF, "")
        assertEquals(1, StoreInstallRoot.targets(app).size)
    }

    @Test fun anExistingInstallWinsOverAFreshFolderUnderTheChosenRoot() {
        SessionPrefs.setGameStorage(app, SessionPrefs.GAME_STORAGE_OFF, "")
        val existing = File(StoreInstallRoot.storeDir(StoreInstallRoot.internalRoot(app), Store.STEAM), "Old Name").apply { mkdirs() }
        StoreGameSidecar(Store.STEAM, "42", "New Name", "game.exe").write(existing)
        val other = File(app.filesDir, "elsewhere/Games")
        assertEquals(existing.absolutePath, StoreInstallRoot.folderFor(app, Store.STEAM, "42", "New Name", other).absolutePath)
        assertEquals(File(StoreInstallRoot.storeDir(other, Store.STEAM), "Fresh").absolutePath, StoreInstallRoot.folderFor(app, Store.STEAM, "7", "Fresh", other).absolutePath)
    }

    @Test fun aGameBeingUpdatedIsNotAnUnfinishedInstallForAnyStore() {
        SessionPrefs.setGameStorage(app, SessionPrefs.GAME_STORAGE_OFF, "")
        for (store in listOf(Store.STEAM, Store.STEAM, Store.STEAM, Store.STEAM)) {
            val folder = File(StoreInstallRoot.storeDir(StoreInstallRoot.internalRoot(app), store), StoreInstallRoot.folderName("Updating", "u1")).apply { mkdirs() }
            StoreGameSidecar(store, "u1", "Updating", "Updating.exe", state = StoreGameSidecar.STATE_UPDATING).write(folder)
            assertTrue(StoreInstallRoot.unfinished(app).none { it.folder.absolutePath == folder.absolutePath })
        }
    }

    @Test fun theScratchCacheIsPrivateAndNamedSafely() {
        val dir = StoreInstallRoot.scratchDir(app, Store.STEAM, "a/b:c")
        assertTrue(dir.absolutePath.startsWith(app.cacheDir.absolutePath))
        assertEquals("a_b_c", dir.name)
    }

    @Test fun estimatedBytesNeededUsesKnownInstallSizeForAllStores() {
        val item = CatalogItem(Store.STEAM, "game1", "Game 1", imageUrl = null, owned = true, sizeBytes = 10_000_000L)
        assertEquals(10_000_000L, StoreInstallRoot.estimatedBytesNeeded(item))

        val other = CatalogItem(Store.STEAM, "game2", "Game 2", imageUrl = null, owned = true, sizeBytes = 10_000_000L)
        assertEquals(10_000_000L, StoreInstallRoot.estimatedBytesNeeded(other))
    }

    @Test fun checkStorageReportsEnoughWhenSpaceIsUnknownOrAvailable() {
        val zeroItem = CatalogItem(Store.STEAM, "game1", "Game 1", imageUrl = null, owned = true, sizeBytes = 0L)
        val check = StoreInstallRoot.checkStorage(app, zeroItem, StoreInstallRoot.internalRoot(app))
        assertTrue(check.enough)
    }

    @Test fun availableBytesUsesNearestExistingAncestorWithoutCreatingDirectories() {
        val existing = File(app.filesDir, "storage-probe").apply { mkdirs() }
        val missing = File(existing, "not-created/another-level/game")
        ShadowStatFs.registerStats(existing.path, 1024, 100, 100)

        assertTrue(StoreInstallRoot.availableBytes(missing) > 0L)
        assertFalse(File(existing, "not-created").exists())
    }

    @Test fun resumeChecksUseTheExistingVolumeAndDeferRemainingWork() {
        val card = File(app.filesDir, "resume-card").apply { mkdirs() }
        SessionPrefs.setGameStorage(app, card.path, "Card")
        for (store in listOf(Store.STEAM, Store.STEAM)) {
            val item = CatalogItem(store, "resume-${store.id}", "Partial ${store.id}", imageUrl = null, sizeBytes = Long.MAX_VALUE)
            val folder = File(StoreInstallRoot.storeDir(File(card, "Games"), store), StoreInstallRoot.folderName(item.title, item.id)).apply { mkdirs() }
            StoreInstalls.begin(folder, store, item.id, item.title, null, null)
            val check = StoreInstallRoot.checkStorage(app, item, StoreInstallRoot.internalRoot(app))
            assertTrue(check.enough)
            assertEquals(StoreInstallRoot.availableBytes(folder), check.availableBytes)
            assertEquals(folder, StoreInstallRoot.folderFor(app, store, item.id, item.title))
        }
    }

    @Test fun freshInstallsRejectInsufficientCatalogSpace() {
        StoreInstallRoot.internalRoot(app).mkdirs()
        ShadowStatFs.registerStats(StoreInstallRoot.internalRoot(app).path, 1024, 100, 100)
        for (store in listOf(Store.STEAM, Store.STEAM)) {
            val item = CatalogItem(store, "too-large-${store.id}", "Too large ${store.id}", imageUrl = null, sizeBytes = Long.MAX_VALUE)
            assertFalse(StoreInstallRoot.checkStorage(app, item, StoreInstallRoot.internalRoot(app)).enough)
        }
    }

    @Test fun measuredZeroRejectsFreshInstallsRatherThanBeingUnknown() {
        val root = File(app.filesDir, "zero-space").apply { mkdirs() }
        ShadowStatFs.registerStats(root.path, 1024, 0, 0)
        val missing = File(root, "not-created/game")
        assertEquals(0L, StoreInstallRoot.availableBytes(missing))
        assertFalse(File(root, "not-created").exists())
        for (store in listOf(Store.STEAM, Store.STEAM)) {
            val item = CatalogItem(store, "zero-${store.id}", "Zero ${store.id}", imageUrl = null, sizeBytes = 1L)
            val check = StoreInstallRoot.checkStorage(app, item, missing)
            assertFalse(check.enough)
            assertEquals(0L, check.availableBytes)
        }
    }

    @Test fun failedProbesAreUnknownAndDoNotCreateOrWriteToTargets() {
        val root = File(app.filesDir, "read-only-probe").apply { mkdirs() }
        val missing = File(root, "not-created/game")
        val fail: (File) -> Long = { throw java.io.IOException("unavailable") }
        assertEquals(-1L, StoreInstallRoot.probeAvailableBytes(missing, fail, fail))
        assertEquals(-1L, StoreInstallRoot.probeAvailableBytes(missing, fail, { 0L }))
        assertEquals(42L, StoreInstallRoot.probeAvailableBytes(missing, fail, { 42L }))
        assertEquals(0L, StoreInstallRoot.probeAvailableBytes(missing, { 0L }, fail))
        assertFalse(File(root, "not-created").exists())
        assertTrue(root.listFiles().orEmpty().isEmpty())
        assertFalse(StoreInstallRoot.insufficientSpace(1L, -1L))
        assertTrue(StoreInstallRoot.insufficientSpace(1L, 0L))
        assertFalse(StoreInstallRoot.insufficientSpace(1L, 1L))
        assertFalse(StoreInstallRoot.insufficientSpace(0L, 0L))
    }

    @Test fun anUnpluggedLibraryDriveSendsInstallsToInternalUntilItIsBack() {
        val files = File(app.filesDir, "usb-drive/files")
        val library = File(files, "steamstore")
        SessionPrefs.setGameStorage(app, library.path, "USB drive")
        SessionPrefs.setDefaultStorage(app, SessionPrefs.DEFAULT_STORAGE_EXTERNAL)
        val internal = StoreInstallRoot.internalRoot(app).absolutePath

        assertEquals(internal, StoreInstallRoot.defaultTarget(app)?.root?.absolutePath)
        assertEquals(listOf(internal), StoreInstallRoot.targets(app).map { it.root.absolutePath })
        assertNull(StoreInstallRoot.libraryRoot(app))

        library.mkdirs()
        assertEquals(File(library, "Games").absolutePath, StoreInstallRoot.defaultTarget(app)?.root?.absolutePath)
        assertEquals(File(library, "Games").absolutePath, StoreInstallRoot.libraryRoot(app)?.absolutePath)
    }
}
