package com.droiddeck.launcher.steam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SteamProfileTest {
    @Test fun readsTheNameAndThePicture() {
        val xml = """<?xml version="1.0"?><profile><steamID64>76561197960287930</steamID64>
            <steamID><![CDATA[Some <one>]]></steamID><avatarFull><![CDATA[https://avatars.example/a_full.jpg]]></avatarFull></profile>"""
        assertEquals("Some <one>" to "https://avatars.example/a_full.jpg", SteamProfile.parse(xml))
        assertEquals("x" to null, SteamProfile.parse("<profile><steamID>x</steamID><avatarFull></avatarFull></profile>"))
        assertNull(SteamProfile.parse("<response><error>The specified profile could not be found.</error></response>"))
        assertNull(SteamProfile.parse("<html></html>"))
    }
}
