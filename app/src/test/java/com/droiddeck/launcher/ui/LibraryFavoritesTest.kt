package com.droiddeck.launcher.ui

import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.stores.CatalogItem
import com.droiddeck.launcher.stores.Store
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryFavoritesTest {
    private fun steam(id: Int, name: String) = LibraryEntry("app:$id", Library.SOURCE_STEAM, name, Library.SteamGame(id, name, null, "Steam library"), null, true)

    private fun owned(id: String, name: String): LibraryEntry {
        val item = CatalogItem(Store.STEAM, id, name, imageUrl = null, owned = true)
        return LibraryEntry("app:steam:$id", Store.STEAM.id, name, null, item, false)
    }

    @Test fun togglingAddsThenRemovesAKey() {
        val on = toggled(emptySet(), "app:440")
        assertEquals(setOf("app:440"), on)
        assertEquals(emptySet<String>(), toggled(on, "app:440"))
    }

    @Test fun installingAnOwnedGameKeepsTheHeart() {
        assertEquals(steam(440, "Team Fortress 2").favoriteKey, owned("440", "Team Fortress 2").favoriteKey)
    }

    @Test fun aGameWithoutAStoreIsKeyedByItsLibraryKey() {
        assertEquals("app:440", steam(440, "Team Fortress 2").favoriteKey)
    }

}
