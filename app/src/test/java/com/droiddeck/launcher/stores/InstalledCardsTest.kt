package com.droiddeck.launcher.stores

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class InstalledCardsTest {
    private fun install(store: Store, id: String, title: String) =
        InstalledStoreGame(StoreGameSidecar(store, id, title, "game.exe", cover = "https://img/$id.jpg"), File("/x/$id"))

    @Test fun everyInstallIsACardWhetherOrNotTheLibraryHasLoaded() {
        val installed = listOf(install(Store.STEAM, "1", "DOOM + DOOM II"), install(Store.STEAM, "2", "DOOM I Enhanced"))
        val bare = installedCards(Store.STEAM, installed, emptyList())
        assertEquals(listOf("DOOM + DOOM II", "DOOM I Enhanced"), bare.map { it.title })
        assertEquals("https://img/1.jpg", bare.first().tallImageUrl)
        val library = listOf(
            CatalogItem(Store.STEAM, "1", "DOOM + DOOM II", imageUrl = "wide1", owned = true),
            CatalogItem(Store.STEAM, "999", "DOOM I Enhanced", imageUrl = "wide2", owned = true),
            CatalogItem(Store.STEAM, "3", "Not installed", imageUrl = null, owned = true),
        )
        val joined = installedCards(Store.STEAM, installed, library)
        assertEquals(listOf("wide1", "wide2"), joined.map { it.imageUrl })
        assertEquals(2, joined.size)
    }
}
