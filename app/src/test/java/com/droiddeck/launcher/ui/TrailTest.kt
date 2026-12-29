package com.droiddeck.launcher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TrailTest {
    private val one = "app:steamstore:1"
    private val two = "app:steamstore:2"
    private val oneInLibrary = "app:1"

    private fun through(vararg pages: String) = pages.fold(Trail(DeckNav.HOME)) { trail, page -> trail.to(page) }
    private fun wayBack(from: Trail) = generateSequence(from) { it.back() }.take(50).map { it.page }.toList()

    @Test fun `back from a game found in the store of another goes out the way it came`() =
        assertEquals(listOf(two, DeckNav.WEB, one, DeckNav.LIBRARY, DeckNav.HOME), wayBack(through(DeckNav.LIBRARY, one, DeckNav.WEB, two)))

    @Test fun `going to and fro between a game and the store does not make back longer`() =
        assertEquals(listOf(two, DeckNav.WEB, one, DeckNav.LIBRARY, DeckNav.HOME), wayBack(through(DeckNav.LIBRARY, one, DeckNav.WEB, two, DeckNav.WEB, one, DeckNav.WEB, two)))

    @Test fun `a page of the menu starts over`() =
        assertEquals(listOf(DeckNav.DOWNLOADS, DeckNav.HOME), wayBack(through(DeckNav.LIBRARY, one, DeckNav.WEB, DeckNav.DOWNLOADS)))

    @Test fun `the profile goes back to where it was opened`() =
        assertEquals(listOf(DeckNav.PROFILE, one, DeckNav.LIBRARY, DeckNav.HOME), wayBack(through(DeckNav.LIBRARY, one, DeckNav.PROFILE)))

    @Test fun `the patches of a game always go back to it`() {
        assertEquals(listOf("$PATCHES_PAGE:$one", one, DeckNav.LIBRARY, DeckNav.HOME), wayBack(through(DeckNav.LIBRARY, one, "$PATCHES_PAGE:$one")))
        assertEquals(listOf("$PATCHES_PAGE:$one", one, DeckNav.HOME), wayBack(through("$PATCHES_PAGE:$one")))
    }

    @Test fun `a game is the same by its name in the library and in the store`() {
        assertEquals(listOf("$PATCHES_PAGE:$oneInLibrary", one, DeckNav.PROFILE, DeckNav.HOME), wayBack(through(DeckNav.PROFILE, one, "$PATCHES_PAGE:$oneInLibrary")))
        assertEquals(listOf(one, DeckNav.WEB, DeckNav.LIBRARY, DeckNav.HOME), wayBack(through(DeckNav.LIBRARY, oneInLibrary, DeckNav.WEB, one)))
    }

    @Test fun `opening the page on screen again changes nothing`() {
        assertEquals(through(DeckNav.LIBRARY, one), through(DeckNav.LIBRARY, one, one))
        assertEquals(through(DeckNav.LIBRARY, one), through(DeckNav.LIBRARY, one, oneInLibrary))
    }

    @Test fun `no way back passes twice by a page`() {
        val pages = DeckNav.ROOTS + listOf(DeckNav.PROFILE, DeckNav.WEB, one, oneInLibrary, two, "${DeckNav.NEWS}:1", "$PATCHES_PAGE:$one", "$PATCHES_PAGE:$oneInLibrary", "$PATCHES_PAGE:$two")
        val random = Random(7)
        repeat(2_000) {
            val walk = List(random.nextInt(1, 14)) { pages.random(random) }
            val back = wayBack(walk.fold(Trail(DeckNav.HOME)) { trail, page -> trail.to(page) })
            assertEquals("$walk", back.distinctBy(Trail::plain), back)
            assertTrue("$walk", back.last() == DeckNav.HOME)
        }
    }
}
