package com.droiddeck.launcher.frontend

import android.content.Context
import com.droiddeck.launcher.session.SessionPrefs
import java.io.File

/** Fills Steam's own art cache for installed games. Only Steam's Linux client wrote it, and games no longer need that client. */
object SteamLibraryArt {
    private const val RETRY_AFTER_MS = 24L * 3600 * 1000
    private val lock = Any()

    /** What each picture is called in the cache, after the names that already count as having it. */
    private val PICTURES = listOf(
        listOf("library_capsule.jpg", "library_600x900.jpg") to "library_600x900.jpg",
        listOf("library_hero.jpg") to "library_hero.jpg",
        listOf("logo.png") to "logo.png",
        listOf("library_header.jpg", "header.jpg") to "header.jpg",
    )

    /** The games that got a picture they did not have. */
    fun fetchMissing(context: Context, games: List<Library.SteamGame>, onGame: (Int) -> Unit) =
        fetchMissing(File(SessionPrefs.steamRoot(context), "appcache/librarycache"), games.filter(Library::fromSteamClient).map { it.appId }, AddedGameArt::steamImage, onGame)

    internal fun fetchMissing(cache: File, apps: List<Int>, image: (String, String) -> ByteArray?, onGame: (Int) -> Unit) = synchronized(lock) {
        for (app in apps) {
            val folder = File(cache, app.toString())
            val asked = File(folder, ".steamroid-asked")
            val missing = PICTURES.filter { (names, _) -> Library.steamCacheImage(cache, app, names) == null }.map { it.second }
            if (missing.isEmpty() || System.currentTimeMillis() - asked.lastModified() < RETRY_AFTER_MS) continue
            if (!folder.isDirectory && !folder.mkdirs()) continue
            var got = 0
            for (name in missing) {
                val bytes = image(app.toString(), name) ?: continue
                val tmp = File(folder, "$name.tmp")
                if (runCatching { tmp.writeBytes(bytes) }.isSuccess && tmp.renameTo(File(folder, name))) got++ else tmp.delete()
            }
            // With nothing at all the network is the likelier reason, so the next look asks again.
            if (got == 0) continue
            if (got < missing.size) runCatching { asked.writeText("") }
            onGame(app)
        }
    }
}
