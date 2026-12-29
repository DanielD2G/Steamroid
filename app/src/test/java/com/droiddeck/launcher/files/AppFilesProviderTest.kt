package com.droiddeck.launcher.files

import android.Manifest
import android.content.pm.ProviderInfo
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileNotFoundException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AppFilesProviderTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var provider: AppFilesProvider
    private lateinit var base: File

    @Before fun setUp() {
        base = app.dataDir
        provider = AppFilesProvider()
        provider.attachInfo(app, ProviderInfo().apply {
            authority = "${app.packageName}.documents"
            exported = true
            grantUriPermissions = true
            readPermission = Manifest.permission.MANAGE_DOCUMENTS
            writePermission = Manifest.permission.MANAGE_DOCUMENTS
        })
    }

    private fun file(path: String, text: String = "x") = File(base, path).apply { parentFile!!.mkdirs(); writeText(text) }

    @Test fun ordinaryFileStillOpens() {
        val save = file("files/saves/slot1.sav", "progress")
        provider.openDocument(save.absolutePath, "r", null).use { pfd ->
            assertEquals("progress", android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().readText())
        }
    }

    @Test fun gameDirectoryUriOpensExactFolderAndProvidesItsBreadcrumbs() {
        val game = file("files/steam/steamapps/common/A Game/content.txt").parentFile!!
        val uri = requireNotNull(AppFilesProvider.gameDirectoryUri(app, game))
        assertEquals("${app.packageName}.documents", uri.authority)
        assertEquals(game.absolutePath, DocumentsContract.getDocumentId(uri))
        val path = provider.findDocumentPath(null, game.absolutePath)
        assertEquals("app", path.rootId)
        assertEquals(listOf(base, app.filesDir, File(app.filesDir, "steam"), File(app.filesDir, "steam/steamapps"),
            game.parentFile, game).map { it.absolutePath }, path.path)
        val subtree = provider.findDocumentPath(game.parentFile.absolutePath, game.absolutePath)
        assertNull(subtree.rootId)
        assertEquals(listOf(game.parentFile.absolutePath, game.absolutePath), subtree.path)
    }

    @Test fun privateFoldersCannotBeCreatedOrCarriedOut() {
        File(base, "databases").deleteRecursively()
        assertThrows(FileNotFoundException::class.java) { provider.createDocument(base.absolutePath, Document.MIME_TYPE_DIR, "databases") }
        assertFalse(File(base, "databases").exists())
        file("files/stores/epic/auth.json")
        val files = File(base, "files")
        assertThrows(FileNotFoundException::class.java) { provider.renameDocument(files.absolutePath, "elsewhere") }
        assertThrows(FileNotFoundException::class.java) { provider.deleteDocument(files.absolutePath) }
        assertTrue(File(files, "stores/epic/auth.json").exists())
    }
}
