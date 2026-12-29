package com.droiddeck.launcher.ui

import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.stores.CatalogItem
import com.droiddeck.launcher.stores.Store
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryTabsTest {
    private fun steam(id: Int, name: String) = LibraryEntry("app:$id", Library.SOURCE_STEAM, name, Library.SteamGame(id, name, null, "Steam library"), null, true)

    private val tf2 = steam(440, "Team Fortress 2")
    private val cs = steam(10, "Counter-Strike")
    private val owned = LibraryEntry("app:steam:620", Library.SOURCE_STEAM, "Portal 2", null, CatalogItem(Store.STEAM, "620", "Portal 2", imageUrl = null, owned = true), false)
    private val added = LibraryEntry("app:-5", Library.ADDED, "My game", Library.SteamGame(-5, "My game", null, Library.ADDED, source = Library.ADDED), null, true)
    private val all = listOf(tf2, cs, owned, added)
    private val nothingHidden: (LibraryEntry) -> Boolean = { false }

    private fun shown(tab: LibraryTab, favorites: Set<String> = emptySet(), hidden: (LibraryEntry) -> Boolean = nothingHidden) =
        all.filter { tab.holds(it, favorites, hidden) }

    @Test fun eachTabHoldsItsOwnGames() {
        assertEquals(all, shown(LibraryTab.ALL))
        assertEquals(listOf(tf2, cs, added), shown(LibraryTab.INSTALLED))
        assertEquals(listOf(owned), shown(LibraryTab.AVAILABLE))
        assertEquals(listOf(added), shown(LibraryTab.ADDED))
        assertEquals(listOf(cs), shown(LibraryTab.FAVORITES, setOf(cs.favoriteKey)))
    }

    @Test fun aHiddenGameIsOnlyInTheHiddenTab() {
        val hidden: (LibraryEntry) -> Boolean = { it === tf2 }
        val favorites = setOf(tf2.favoriteKey)
        for (tab in LibraryTab.entries) {
            if (tab == LibraryTab.HIDDEN) assertEquals(listOf(tf2), shown(tab, favorites, hidden))
            else assertFalse(tab.name, tf2 in shown(tab, favorites, hidden))
        }
    }

    @Test fun favoritesAndHiddenAppearOnlyWithGamesInThem() {
        val plain = libraryTabs(all, emptySet(), nothingHidden)
        assertFalse(LibraryTab.FAVORITES in plain)
        assertFalse(LibraryTab.HIDDEN in plain)
        assertTrue(LibraryTab.ADDED in libraryTabs(emptyList(), emptySet(), nothingHidden))
        assertTrue(LibraryTab.FAVORITES in libraryTabs(all, setOf(tf2.favoriteKey), nothingHidden))
        assertTrue(LibraryTab.HIDDEN in libraryTabs(all, emptySet()) { it === cs })
        assertFalse(LibraryTab.FAVORITES in libraryTabs(all, setOf(tf2.favoriteKey)) { it === tf2 })
    }

    @Test fun anOwnedGameThatSteamAlreadyListsIsNotRepeated() {
        val catalog = listOf(440 to "Team Fortress 2", 620 to "Portal 2").map { (id, name) -> CatalogItem(Store.STEAM, "$id", name, imageUrl = null, owned = true) }
        val entries = libraryEntries(listOf(tf2.game!!), mapOf(Store.STEAM to catalog), emptySet())
        assertEquals(listOf("Team Fortress 2" to true, "Portal 2" to false), entries.map { it.title to it.installed })
    }
}
