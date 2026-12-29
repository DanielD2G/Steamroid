package com.droiddeck.launcher.frontend

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SteamNewsTest {
    @Test fun `markup becomes headings paragraphs and pictures`() {
        val blocks = SteamNews.blocks(
            "Hello [b]there[/b].\n\n[img]{STEAM_CLAN_IMAGE}/43/a.png[/img]\n[h2][url=https://x.y]Fixes[/url][/h2]\n[list][*]One[*]Two[/list]\n[previewyoutube=abc;full]https://youtu.be/abc[/previewyoutube]\\[beta] build",
        )
        assertEquals(
            listOf(
                SteamNews.Block.Text("Hello there."), SteamNews.Block.Picture("https://clan.akamai.steamstatic.com/images/43/a.png"),
                SteamNews.Block.Heading("Fixes"), SteamNews.Block.Text("• One\n• Two\n[beta] build"),
            ),
            blocks,
        )
    }

    @Test fun `new markup keeps its paragraphs and quoted pictures`() {
        assertEquals(
            listOf(SteamNews.Block.Text("One"), SteamNews.Block.Text("Two"), SteamNews.Block.Picture("https://clan.akamai.steamstatic.com/images/1/b.png")),
            SteamNews.blocks("[p]One[/p][p]Two[/p][img src=\"{STEAM_CLAN_IMAGE}/1/b.png\"][/img]"),
        )
    }

    @Test fun `a post without a picture is left out and the player's language comes first`() {
        val event = { id: String, data: String -> """{"gid":"$id","appid":7,"event_name":"E","rtime32_start_time":5,"jsondata":${org.json.JSONObject.quote(data)},"announcement_body":{"clanid":"9","headline":"Título","body":"Texto"}}""" }
        val posts = SteamNews.parse("""{"success":1,"events":[${event("1", """{"localized_capsule_image":[null,"c.png"],"localized_summary":[null,"Resumen"]}""")},${event("2", "{}")}]}""")
        assertEquals(listOf("1"), posts.map { it.id })
        assertEquals("https://clan.akamai.steamstatic.com/images/9/c.png", posts[0].image)
        assertEquals("Resumen", posts[0].summary)
        assertEquals(emptyList<SteamNews.Post>(), SteamNews.parse("<html>"))
    }
}
