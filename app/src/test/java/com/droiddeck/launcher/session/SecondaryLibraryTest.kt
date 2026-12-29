package com.droiddeck.launcher.session

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SecondaryLibraryTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aCardReachedThroughItsOtherPathKeepsItsPrivateDirectories() {
        val files = tmp.newFolder("files")
        val raw = SecondaryLibrary.privateRoot(files, File("/mnt/media_rw/A042-9B16/Games")).apply { mkdirs() }
        assertEquals(raw, SecondaryLibrary.privateRoot(files, File("/storage/A042-9B16/Games")))
        val storage = SecondaryLibrary.privateRoot(files, File("/storage/B2BD-BCFC/Games")).apply { mkdirs() }
        assertEquals(storage, SecondaryLibrary.privateRoot(files, File("/mnt/media_rw/B2BD-BCFC/Games")))
    }

    @Test fun aLibraryWithItsOwnPrivateDirectoriesKeepsThem() {
        val files = tmp.newFolder("files")
        val own = SecondaryLibrary.privateRoot(files, File("/storage/A042-9B16/Games")).apply { mkdirs() }
        val raw = File(own.parentFile, SecondaryLibrary.privateRoot(tmp.newFolder("other"), File("/mnt/media_rw/A042-9B16/Games")).name)
        raw.mkdirs()
        assertEquals(own, SecondaryLibrary.privateRoot(files, File("/storage/A042-9B16/Games")))
        assertEquals(raw, SecondaryLibrary.privateRoot(files, File("/mnt/media_rw/A042-9B16/Games")))
        assertFalse(SecondaryLibrary.privateRoot(files, File("/storage/emulated/0/Games")).exists())
    }

    @Test fun aWritableAliasIsSelectedAndItsProbeIsRemoved() {
        val library = tmp.newFolder("shared")
        val candidate = File(tmp.root, "direct")
        Files.createSymbolicLink(candidate.toPath(), library.toPath())
        assertEquals(candidate, SecondaryLibrary.verifiedAlias(library, candidate))
        assertTrue(library.listFiles()!!.isEmpty())
    }

    @Test fun aDeniedAliasFallsBackBeforeCreatingAProbe() {
        val library = tmp.newFolder("shared")
        val candidate = tmp.newFolder("denied")
        assertEquals(library, SecondaryLibrary.verifiedAlias(library, candidate) { false })
        assertTrue(candidate.listFiles()!!.isEmpty())
        assertTrue(library.listFiles()!!.isEmpty())
    }

    @Test fun anUnrelatedOrMissingDirectoryCannotReplaceTheLibrary() {
        val library = tmp.newFolder("shared")
        val candidate = tmp.newFolder("other")
        assertEquals(library, SecondaryLibrary.verifiedAlias(library, candidate))
        assertTrue(candidate.listFiles()!!.isEmpty())
        assertTrue(library.listFiles()!!.isEmpty())
        assertEquals(library, SecondaryLibrary.verifiedAlias(library, File(tmp.root, "missing")))
    }

    @Test fun aWorkingAliasReportsNoRefusal() {
        val library = tmp.newFolder("shared")
        val candidate = File(tmp.root, "direct")
        Files.createSymbolicLink(candidate.toPath(), library.toPath())
        val reasons = ArrayList<String>()
        assertEquals(candidate, SecondaryLibrary.verifiedAlias(library, candidate, { reasons.add(it) }))
        assertEquals(emptyList<String>(), reasons)
    }

    @Test fun eachRefusedAliasSaysWhyItFellBack() {
        val library = tmp.newFolder("shared")
        val missing = File(tmp.root, "missing")
        val denied = tmp.newFolder("denied")
        val other = tmp.newFolder("other")
        val reasons = ArrayList<String>()
        assertEquals(library, SecondaryLibrary.verifiedAlias(library, missing, { reasons.add(it) }))
        assertEquals(library, SecondaryLibrary.verifiedAlias(library, denied, { reasons.add(it) }) { false })
        assertEquals(library, SecondaryLibrary.verifiedAlias(library, other, { reasons.add(it) }))
        assertEquals(3, reasons.size)
        assertTrue(reasons[0], reasons[0].startsWith("$missing ") && reasons[0].contains("not a folder"))
        assertTrue(reasons[1], reasons[1].startsWith("$denied ") && reasons[1].contains("not readable and writable"))
        assertTrue(reasons[2], reasons[2].contains("$other") && reasons[2].contains("not the same file in $library"))
        assertTrue(denied.listFiles()!!.isEmpty())
        assertTrue(other.listFiles()!!.isEmpty())
        assertTrue(library.listFiles()!!.isEmpty())
    }

    @Test fun aNonStorageLibraryReportsNoRefusal() {
        val library = tmp.newFolder("internal")
        val reasons = ArrayList<String>()
        assertSame(library, SecondaryLibrary.contentPath(library) { reasons.add(it) })
        assertEquals(emptyList<String>(), reasons)
    }

    @Test fun aNonStorageLibraryKeepsItsConfiguredPath() {
        val library = tmp.newFolder("games")
        assertSame(library, SecondaryLibrary.contentPath(library))
    }

    @Test fun changingLibraryUsesADifferentPrivatePrefixDirectory() {
        val files = tmp.newFolder("files")
        assertNotEquals(SecondaryLibrary.privateRoot(files, tmp.newFolder("one")),
            SecondaryLibrary.privateRoot(files, tmp.newFolder("two")))
    }
}
