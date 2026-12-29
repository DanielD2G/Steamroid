package com.droiddeck.launcher.frontend

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SteamLibraryArtTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun fetch(image: (String, String) -> ByteArray?): List<Int> =
        mutableListOf<Int>().also { got -> SteamLibraryArt.fetchMissing(tmp.root, listOf(620), image) { got += it } }

    @Test fun onlyMissingPicturesAreAskedFor() {
        File(tmp.root, "620").mkdirs()
        File(tmp.root, "620/library_hero.jpg").writeText("steam")
        val asked = mutableListOf<String>()
        assertEquals(listOf(620), fetch { _, name -> asked += name; byteArrayOf(1) })
        assertFalse("library_hero.jpg" in asked)
        assertEquals("steam", File(tmp.root, "620/library_hero.jpg").readText())
        assertTrue(File(tmp.root, "620/library_600x900.jpg").isFile)
        assertTrue(fetch { _, _ -> error("nothing is missing") }.isEmpty())
    }

    @Test fun aPictureSteamLacksIsNotAskedForAgainThatDay() {
        assertEquals(listOf(620), fetch { _, name -> if (name == "logo.png") null else byteArrayOf(1) })
        assertTrue(fetch { _, _ -> error("asked again") }.isEmpty())
    }

    @Test fun withoutNetworkTheNextLookAsksAgain() {
        assertTrue(fetch { _, _ -> null }.isEmpty())
        assertEquals(listOf(620), fetch { _, _ -> byteArrayOf(1) })
    }
}
