package com.droiddeck.launcher.stores.steam

import android.content.Context
import android.os.Environment
import com.droiddeck.launcher.R
import com.droiddeck.launcher.frontend.AddedGames
import com.droiddeck.launcher.session.GameStorage
import com.droiddeck.launcher.session.SecondaryLibrary
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.session.SteamLibraries
import com.droiddeck.launcher.stores.StoreInstallRoot
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Steam's libraries as the app and its store engine see them. The engine knows each by the name Steam's Linux client gave
 * it, so the lists and unfinished downloads of earlier versions stay good. Reads storage; call off the main thread.
 */
internal object SteamClient {
    class Target(
        val library: SteamLibraryFolders.Library, val engineHost: File, val label: String,
        val freeBytes: Long, val removable: Boolean, val folder: Boolean,
    )

    const val GUEST_ROOT = "/root/.local/share/Steam"
    private val ALIASES = listOf(GUEST_ROOT, "/root/.steam/steam", "/root/.steam/root")

    /** [guest] names [library]; the main library also answers to the client's other spellings of its root. */
    fun sameLibrary(library: SteamLibraryFolders.Library, guest: String): Boolean =
        library.guest == guest || (library.main && SteamLibraryFolders.normalize(guest) in ALIASES)

    fun root(context: Context): File = SessionPrefs.steamRoot(context)

    /** The language games are downloaded in. */
    const val LANGUAGE = "english"

    fun mounts(context: Context): List<SteamLibraryFolders.Mount> {
        val out = ArrayList<SteamLibraryFolders.Mount>()
        GameStorage.effective(context)?.let { card -> SecondaryLibrary.CARD_GUESTS.forEach { out += SteamLibraryFolders.Mount(it, File(card.path)) } }
        SteamLibraries.list(context).forEach { out += SteamLibraryFolders.Mount(it.guest, it.host) }
        AddedGames.roots(context).forEach { out += SteamLibraryFolders.Mount(it.guest, it.host) }
        StoreInstallRoot.externalRoots(context).forEach { (host, guest) -> out += SteamLibraryFolders.Mount(guest, host) }
        out += SteamLibraryFolders.Mount("/root/Storage", Environment.getExternalStorageDirectory())
        return out
    }

    /** Every library the client lists in libraryfolders.vdf that maps to a folder of the app. */
    fun libraries(context: Context): List<SteamLibraryFolders.Library> {
        val root = root(context)
        return SteamLibraryFolders.resolve(SteamLibraryFolders.read(root), GUEST_ROOT, ALIASES, root, mounts(context))
    }

    /** The card and added libraries are written through the raw card view when Android allows it, as the session binds them. */
    private fun engineView(context: Context): (File) -> File {
        val bases = listOfNotNull(GameStorage.effective(context)?.let { File(it.path) }) + SteamLibraries.list(context).map { it.host }
        val seen = HashMap<String, File>()
        return { host ->
            val path = host.absolutePath
            val base = bases.filter { path == it.absolutePath || path.startsWith(it.absolutePath + "/") }.maxByOrNull { it.absolutePath.length }
            if (base == null) host else {
                val content = seen.getOrPut(base.absolutePath) { SecondaryLibrary.contentPath(base) }
                if (content.absolutePath == base.absolutePath) host
                else path.removePrefix(base.absolutePath).trimStart('/').let { if (it.isEmpty()) content else File(content, it) }
            }
        }
    }

    class EngineLibraries(val libraries: List<Pair<SteamLibraryFolders.Library, File>>) {
        val json: String get() = JSONArray().apply {
            for ((library, host) in libraries) put(JSONObject().put("host", host.absolutePath).put("guest", library.guest))
        }.toString()

        fun hostOf(library: SteamLibraryFolders.Library): File =
            libraries.firstOrNull { it.first.guest == library.guest }?.second ?: library.host
    }

    fun engineLibraries(context: Context): EngineLibraries {
        val view = engineView(context)
        return EngineLibraries(libraries(context).filter { it.host.isDirectory }.map { it to view(it.host) })
    }

    /** The player's own libraries: the card, the added ones and the folders of games that are one. */
    private fun configuredLibraries(context: Context): List<SteamLibraryFolders.Library> = buildList {
        GameStorage.effective(context)?.let { add(SteamLibraryFolders.Library(SecondaryLibrary.CARD_GUESTS.first(), File(it.path), it.label, main = false)) }
        for (entry in SteamLibraries.list(context)) {
            if (entry.host.isDirectory && entry.host.canWrite()) add(SteamLibraryFolders.Library(entry.guest, entry.host, entry.label, main = false))
        }
        GameStorage.gamesFolderLibraries(context).forEach { add(SteamLibraryFolders.Library(it.guest, it.host, it.label, main = false)) }
    }

    /** Puts the app's own library and the player's folders on the list the store engine reads. */
    @Synchronized
    private fun register(context: Context, configured: List<SteamLibraryFolders.Library>) {
        val root = root(context)
        val wanted = listOf(SteamLibraryFolders.Folder(GUEST_ROOT, "")) +
            configured.map { SteamLibraryFolders.Folder(it.guest, it.label) }
        for (file in listOf(File(root, "steamapps/libraryfolders.vdf"), File(root, "config/libraryfolders.vdf"))) {
            val text = SteamLibraryFolders.withLibraries(runCatching { file.readText() }.getOrNull(), wanted) ?: continue
            file.parentFile!!.mkdirs()
            val partial = File(file.path + ".partial")
            partial.writeText(text)
            if (!partial.renameTo(file)) throw java.io.IOException("could not write $file")
        }
    }

    internal fun writableLibrary(host: File): Boolean =
        host.isDirectory && File(host, "steamapps").let { it.isDirectory && it.canWrite() }

    fun destinations(context: Context): List<Target> {
        val card = GameStorage.effective(context)?.let { SteamLibraries.canonical(File(it.path)) }
        val configured = configuredLibraries(context)
        register(context, configured)
        val known = configured.associateBy { SteamLibraries.canonical(it.host) }
        val registered = libraries(context)
        val view = engineView(context)
        return registered.mapNotNull { library ->
            if (!library.host.isDirectory) return@mapNotNull null
            val host = view(library.host)
            if (!writableLibrary(host)) return@mapNotNull null
            val path = SteamLibraries.canonical(library.host)
            val onCard = card != null && (path == card || path.startsWith("$card/"))
            val label = library.label.ifBlank {
                if (library.main) context.getString(R.string.stores_target_internal)
                else known[path]?.label?.takeIf { it.isNotBlank() } ?: File(library.guest).name
            }
            Target(library, host, label, StoreInstallRoot.availableBytes(host), removable = onCard, folder = !library.main && !onCard)
        }.distinctBy { SteamLibraries.canonical(it.library.host) }
    }
}
