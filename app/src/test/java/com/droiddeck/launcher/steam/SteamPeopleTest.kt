package com.droiddeck.launcher.steam

import com.droiddeck.launcher.steam.SteamPeople.Group
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SteamPeopleTest {
    private fun person(id: Long, name: String, relation: Int = 3, state: Int = 0, app: Int = 0, game: String = "", seen: Long = 0, avatar: String = "") = JSONObject()
        .put("id", id.toString()).put("name", name).put("relation", relation).put("state", state).put("app", app).put("game", game).put("seen", seen).put("avatar", avatar)

    @Test fun `friends come in the order the page shows them`() {
        val people = SteamPeople.parse(JSONArray(listOf(
            person(1, "gone long ago", seen = 10), person(2, "gone now", seen = 20), person(3, "zoe", state = 1), person(4, "Ada", state = 3),
            person(5, "plays", state = 1, app = 620), person(6, "plays elsewhere", state = 1, game = "Another game"), person(7, "asks", relation = 2, state = 1),
            person(8, "blocked", relation = 1), person(9, "asked by me", relation = 4),
        )))
        assertEquals(listOf("asks", "plays", "plays elsewhere", "Ada", "zoe", "gone now", "gone long ago"), people.map { it.name })
        assertEquals(listOf(Group.REQUESTS, Group.PLAYING, Group.PLAYING, Group.ONLINE, Group.ONLINE, Group.OFFLINE, Group.OFFLINE), people.map { it.group })
    }

    @Test fun `a picture needs a whole hash`() {
        val hash = "ab".repeat(20)
        val people = SteamPeople.parse(JSONArray(listOf(person(1, "a", avatar = hash), person(2, "b", avatar = "ab"))))
        assertEquals(listOf("https://avatars.steamstatic.com/${hash}_full.jpg", null), people.map { it.avatar })
    }

    @Test fun `money is written as its currency is`() {
        java.util.Locale.setDefault(java.util.Locale.US)
        assertEquals("$5.02", SteamPeople.Wallet(502, 1).text)
        assertEquals("5.02", SteamPeople.Wallet(502, 999).text)
    }

    @Test fun `the facts of an account`() {
        assertEquals("1", SteamFacts.friendCode("76561197960265729"))
        assertEquals("1.5", SteamFacts.hours(90))
        assertEquals("4,189", SteamFacts.hours(251_340))
        val card = JSONObject("""{"level":27,"favorite_badge":{"name":"Years","icon":"https://x/y.png"}}""")
        assertEquals(27, SteamFacts.levelOf(card))
        assertEquals(SteamFacts.Badge("Years", "https://x/y.png"), SteamFacts.badgeOf(card))
        assertNull(SteamFacts.levelOf(JSONObject("{}")))
        assertNull(SteamFacts.badgeOf(JSONObject("""{"favorite_badge":{"name":"Years","icon":"javascript:1"}}""")))
        assertNull(SteamFacts.timeOf(JSONObject("""{"ok":false}""")))
        val time = SteamFacts.timeOf(JSONObject("""{"ok":true,"count":3,"played":2,"minutes":90,"fortnight":5,"recent":[{"app":620,"name":"Portal 2","minutes":60,"fortnight":5,"last":7}]}"""))
        assertEquals(SteamFacts.Time(3, 2, 90, 5, listOf(SteamFacts.Played(620, "Portal 2", 60, 5, 7))), time)
    }
}
