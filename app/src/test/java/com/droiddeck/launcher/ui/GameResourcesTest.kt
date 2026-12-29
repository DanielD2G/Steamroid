package com.droiddeck.launcher.ui

import com.droiddeck.launcher.R
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.stores.Store
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.net.URLDecoder

class GameResourcesTest {
    @Test fun searchesPreserveUnicodeAndEscapeQueryDelimiters() {
        val title = "Ōkami HD & friends + 100% #1?"
        val links = gameResources(" $title ", null)
        assertEquals(3, links.size)
        links.forEach { link ->
            val uri = URI(link.url)
            assertEquals("https", uri.scheme)
            assertEquals(null, uri.fragment)
            assertEquals(title, URLDecoder.decode(uri.rawQuery.substringAfter('='), "UTF-8"))
        }
    }

    @Test fun onlySteamClientGamesGetAppSpecificSteamResources() {
        val steam = Library.SteamGame(292030, "The Witcher 3", null, "/steam")
        val links = gameResources(steam.name, steam)
        val storeLink = links.single { it.label == R.string.stores_view_on }
        assertEquals("Steam", storeLink.labelArg)
        assertEquals("https://store.steampowered.com/app/292030/", storeLink.url)
        assertEquals("https://store.steampowered.com/account/remotestorageapp/?appid=292030", links.single { it.label == R.string.game_resource_steam_cloud }.url)
        val others = listOf(
            Library.SteamGame(292030, steam.name, null, Library.ADDED),
            Library.SteamGame(292030, steam.name, null, Library.ADDED, source = Library.ADDED),
            Library.SteamGame(-1, steam.name, null, "/steam"),
        )
        others.forEach { game ->
            val res = gameResources(game.name, game)
            assertEquals(3, res.size)
            assertTrue(res.none { it.label == R.string.game_resource_steam_cloud || it.label == R.string.stores_view_on })
        }
    }

    @Test fun uninstalledSteamLibraryGameGetsSteamStoreLink() {
        val links = gameResources("Hades", game = null, store = Store.STEAM, storeId = "1145360")
        val storeLink = links.first()
        assertEquals(R.string.stores_view_on, storeLink.label)
        assertEquals("Steam", storeLink.labelArg)
        assertEquals("https://store.steampowered.com/app/1145360/", storeLink.url)
    }

    @Test fun loadingPagesHaveNoResourcesUntilTheyHaveATitle() {
        assertTrue(gameResources("  ", null).isEmpty())
    }
}
