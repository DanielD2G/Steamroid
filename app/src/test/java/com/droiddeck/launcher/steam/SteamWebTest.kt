package com.droiddeck.launcher.steam

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SteamWebTest {
    private fun game(link: String) = SteamWeb.game(Uri.parse(link))

    @Test fun `links of the client open the game's page`() {
        assertEquals(620, game("steam://run/620"))
        assertEquals(620, game("steam://install/620/"))
        assertEquals(620, game("steam://rungameid/620"))
        assertEquals(620, game("steam://nav/games/details/620"))
        assertEquals(null, game("steam://openurl/https://example.com/620"))
        assertEquals(null, game("steam://friends/add/76561197960265729"))
        assertEquals(null, game("steam://run/-5"))
        assertEquals(null, game("https://store.steampowered.com/app/620"))
    }

    @Test fun `only Valve's pages change the library`() {
        assertTrue(SteamWeb.changesLibrary(Uri.parse("https://store.steampowered.com/freelicense/addfreelicense/1")))
        assertTrue(SteamWeb.changesLibrary(Uri.parse("https://checkout.steampowered.com/checkout/finalizetransaction/?x=1")))
        assertFalse(SteamWeb.changesLibrary(Uri.parse("https://store.steampowered.com/app/620/")))
        assertFalse(SteamWeb.changesLibrary(Uri.parse("https://example.com/freelicense")))
    }

    @Test fun `the chat page is told apart from the rest of the community`() {
        assertTrue(SteamWeb.isChat("https://steamcommunity.com/chat/"))
        assertTrue(SteamWeb.isChat("https://steamcommunity.com/chat/friend/1"))
        assertFalse(SteamWeb.isChat("https://steamcommunity.com/profiles/1/"))
        assertFalse(SteamWeb.isChat("https://store.steampowered.com/chat"))
    }
}
