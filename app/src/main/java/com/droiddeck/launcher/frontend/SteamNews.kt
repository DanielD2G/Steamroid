package com.droiddeck.launcher.frontend

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.droiddeck.launcher.stores.steam.SteamLanguage
import com.droiddeck.launcher.stores.StoreNet
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** What the makers of the player's games have posted on Steam, newest first. */
object SteamNews {
    class Post(val id: String, val appId: Int, val title: String, val summary: String, val image: String, val at: Long, val body: String)

    sealed interface Block {
        data class Heading(val text: String) : Block
        data class Text(val text: String) : Block
        data class Picture(val url: String) : Block
    }

    private const val TAG = "SteamNews"
    private const val IMAGES = "https://clan.akamai.steamstatic.com/images/"
    private const val FRESH_MS = 3 * 60 * 60 * 1000L
    private const val GAMES = 12
    private const val PER_GAME = 3
    private const val POSTS = 20

    var posts by mutableStateOf<List<Post>>(emptyList())
        internal set
    private val loading = AtomicBoolean(false)

    fun load(context: Context, games: List<Library.SteamGame>) {
        val apps = games.filter(Library::fromSteamClient).sortedByDescending { it.lastPlayed }.map { it.appId }.distinct().take(GAMES)
        if (apps.isEmpty() || !loading.compareAndSet(false, true)) return
        val file = File(context.applicationContext.cacheDir, "steam-news.json")
        val ui = android.os.Handler(android.os.Looper.getMainLooper())
        Thread({
            try {
                val language = SteamLanguage.forLocale(Locale.getDefault())
                val key = "$language:${apps.sorted().joinToString(",")}"
                val saved = runCatching { JSONObject(file.readText()) }.getOrNull()
                if (saved != null && posts.isEmpty()) read(saved).filter { it.appId in apps }.let { ui.post { if (posts.isEmpty()) posts = it } }
                if (saved?.optString("key") == key && System.currentTimeMillis() - saved.optLong("at") in 0 until FRESH_MS) return@Thread
                val pool = Executors.newFixedThreadPool(4)
                val answers = try {
                    pool.invokeAll(apps.map { app ->
                        Callable { StoreNet.get("https://store.steampowered.com/events/ajaxgetadjacentpartnerevents/?appid=$app&count_before=0&count_after=$PER_GAME&l=$language") }
                    }).map { runCatching { it.get() }.getOrNull() }
                } finally {
                    pool.shutdown()
                }
                if (answers.all { it == null }) return@Thread
                val fresh = answers.filterNotNull().flatMap(::parse).distinctBy { it.id }.distinctBy { it.title }.sortedByDescending { it.at }.take(POSTS)
                runCatching { file.writeText(write(fresh).put("key", key).put("at", System.currentTimeMillis()).toString()) }
                ui.post { posts = fresh }
            } catch (e: Exception) {
                Log.w(TAG, "news: ${e.javaClass.simpleName}")
            } finally {
                loading.set(false)
            }
        }, "steam-news").start()
    }

    internal fun parse(answer: String): List<Post> {
        val events = runCatching { JSONObject(answer) }.getOrNull()?.optJSONArray("events") ?: return emptyList()
        return (0 until events.length()).mapNotNull { i ->
            val e = events.optJSONObject(i) ?: return@mapNotNull null
            val body = e.optJSONObject("announcement_body") ?: return@mapNotNull null
            val more = runCatching { JSONObject(e.optString("jsondata")) }.getOrNull() ?: JSONObject()
            fun first(name: String): String? = more.optJSONArray(name)?.let { a -> (0 until a.length()).firstNotNullOfOrNull { n -> if (a.isNull(n)) null else a.optString(n).takeIf(String::isNotBlank) } }
            val text = body.optString("body")
            val image = (first("localized_capsule_image") ?: first("localized_title_image"))?.let { "$IMAGES${body.optString("clanid")}/$it" }
                ?: blocks(text).firstNotNullOfOrNull { (it as? Block.Picture)?.url } ?: return@mapNotNull null
            val title = body.optString("headline").ifBlank { e.optString("event_name") }.trim().ifEmpty { return@mapNotNull null }
            Post(e.optString("gid"), e.optInt("appid"), title, first("localized_summary") ?: first("localized_subtitle") ?: "", image, e.optLong("rtime32_start_time"), text)
        }
    }

    private fun write(list: List<Post>) = JSONObject().put("posts", JSONArray(list.map {
        JSONObject().put("id", it.id).put("app", it.appId).put("title", it.title).put("summary", it.summary).put("image", it.image).put("time", it.at).put("body", it.body)
    }))

    private fun read(saved: JSONObject): List<Post> {
        val a = saved.optJSONArray("posts") ?: return emptyList()
        return (0 until a.length()).mapNotNull(a::optJSONObject).map {
            Post(it.optString("id"), it.optInt("app"), it.optString("title"), it.optString("summary"), it.optString("image"), it.optLong("time"), it.optString("body"))
        }
    }

    private val VIDEO = Regex("""\[(previewyoutube|video)[^\]]*].*?\[/\1]""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val PIECE = Regex("""\[img(?:\s+src="([^"]*)")?[^\]]*](.*?)\[/img]|\[h[1-6][^\]]*](.*?)\[/h[1-6]]""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val BULLET = Regex("""\[\*]\s*""")
    private val PARAGRAPH = Regex("""\[/?p[^\]]*]""", RegexOption.IGNORE_CASE)
    private val MARK = Regex("""(?<!\\)\[/?[a-zA-Z*][^\]]*]""")
    private val GAPS = Regex("""\n[ \t]*\n\s*""")

    /** Steam's markup as headings, paragraphs and pictures; the rest of it is dropped. */
    fun blocks(body: String): List<Block> {
        val text = VIDEO.replace(body.replace("\r", ""), "")
        val out = ArrayList<Block>()
        fun plain(s: String) = MARK.replace(s, "").replace("\\[", "[").replace("\\]", "]").trim()
        fun words(s: String) {
            val marked = PARAGRAPH.replace(BULLET.replace(s, "\n• "), "\n\n")
            plain(marked).split(GAPS).map(String::trim).filter(String::isNotEmpty).forEach { out.add(Block.Text(it)) }
        }
        var at = 0
        for (m in PIECE.findAll(text)) {
            words(text.substring(at, m.range.first))
            at = m.range.last + 1
            val heading = m.groupValues[3]
            if (heading.isNotEmpty()) plain(heading).takeIf(String::isNotEmpty)?.let { out.add(Block.Heading(it)) }
            else picture(m.groupValues[1].ifBlank { m.groupValues[2] })?.let { out.add(Block.Picture(it)) }
        }
        words(text.substring(at))
        return out
    }

    private fun picture(source: String): String? =
        source.trim().replace("{STEAM_CLAN_IMAGE}", IMAGES.removeSuffix("/")).takeIf { it.startsWith("https://") }
}
