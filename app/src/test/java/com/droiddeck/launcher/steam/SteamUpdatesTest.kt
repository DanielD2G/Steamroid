package com.droiddeck.launcher.steam

import org.junit.Assert.assertEquals
import org.junit.Test

class SteamUpdatesTest {
    @Test fun `only a game whose newest build is another one has an update`() {
        val installed = mapOf(7 to "100", 8 to "100", 9 to "100", 10 to "100", 11 to "")
        val newest = mapOf(7 to "100", 8 to "101", 9 to "0", 11 to "5")
        assertEquals(setOf(8, 11), SteamUpdates.newer(installed, newest))
    }
}
