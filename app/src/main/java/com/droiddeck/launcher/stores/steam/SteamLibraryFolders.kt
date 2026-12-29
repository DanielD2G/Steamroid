package com.droiddeck.launcher.stores.steam

import com.droiddeck.launcher.storage.SteamStorage
import com.droiddeck.launcher.stores.download.DownloadStage
import java.io.File

internal object SteamLibraryFolders {
    data class Folder(val path: String, val label: String)

    class Mount(guest: String, val host: File) {
        val guest: String = guest.trimEnd('/')
    }

    data class Library(val guest: String, val host: File, val label: String, val main: Boolean)

    data class Installed(val appId: Int, val name: String, val installDir: String?, val library: Library, val sizeOnDisk: Long)

    private val TOKEN = Regex("\"((?:\\\\.|[^\"\\\\])*)\"|[{}]|//[^\n]*")
    private val ACF = Regex("appmanifest_\\d+\\.acf")
    private val SIZE_ON_DISK = Regex("^\\s*\"SizeOnDisk\"\\s*\"(\\d+)\"", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))

    private fun walk(text: String, pair: (blocks: List<String>, key: String, value: String) -> Unit, closed: (blocks: List<String>) -> Unit = {}) {
        val blocks = ArrayList<String>()
        var key: String? = null
        for (m in TOKEN.findAll(text)) {
            val token = m.value
            when {
                token.startsWith("//") -> {}
                token == "{" -> { blocks.add(key.orEmpty()); key = null }
                token == "}" -> { if (blocks.isNotEmpty()) { closed(blocks); blocks.removeAt(blocks.lastIndex) }; key = null }
                key == null -> key = unescape(m.groupValues[1])
                else -> { pair(blocks, key, unescape(m.groupValues[1])); key = null }
            }
        }
    }

    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) { out.append(s[i + 1]); i += 2 } else { out.append(s[i]); i++ }
        }
        return out.toString()
    }

    private fun inRoot(blocks: List<String>) = blocks.firstOrNull()?.equals("libraryfolders", ignoreCase = true) == true

    fun parse(text: String): List<Folder> {
        val out = ArrayList<Folder>()
        var path: String? = null
        var label = ""
        walk(text, pair = { blocks, key, value ->
            if (!inRoot(blocks)) return@walk
            if (blocks.size == 1 && key.isNotEmpty() && key.all(Char::isDigit)) out += Folder(value, "")
            if (blocks.size == 2) when (key.lowercase()) {
                "path" -> path = value
                "label" -> label = value
            }
        }, closed = { blocks ->
            if (blocks.size == 2 && inRoot(blocks)) path?.let { out += Folder(it, label) }
            if (blocks.size == 2) { path = null; label = "" }
        })
        return out
    }

    /** Steam keeps a second copy. Prefer steamapps so stale config entries cannot bring back a removed library. */
    fun read(steamRoot: File): List<Folder> =
        parse(runCatching { File(steamRoot, "steamapps/libraryfolders.vdf").readText() }.getOrDefault(""))
            .ifEmpty { parse(runCatching { File(steamRoot, "config/libraryfolders.vdf").readText() }.getOrDefault("")) }

    /**
     * The list of libraries with those of [wanted] it lacked, or null when it has them all. Steam's client used to write
     * it; the store engine only installs into a library that is on it.
     */
    fun withLibraries(text: String?, wanted: List<Folder>): String? {
        val listed = parse(text.orEmpty()).mapNotNull { normalize(it.path) }.toSet()
        val missing = wanted.filter { normalize(it.path).let { path -> path != null && path !in listed } }.distinctBy { normalize(it.path) }
        if (missing.isEmpty()) return null
        fun quoted(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        val end = text?.lastIndexOf('}')?.takeIf { it > 0 && listed.isNotEmpty() }
        val head = end?.let { text.substring(0, it) } ?: "\"libraryfolders\"\n{\n"
        var index = Regex("^\\t\"(\\d+)\"\\s*$", RegexOption.MULTILINE).findAll(head).maxOfOrNull { it.groupValues[1].toInt() } ?: -1
        return head + missing.joinToString("") { "\t\"${++index}\"\n\t{\n\t\t\"path\"\t\t${quoted(it.path)}\n\t\t\"label\"\t\t${quoted(it.label)}\n\t\t\"apps\"\n\t\t{\n\t\t}\n\t}\n" } + "}\n"
    }

    fun normalize(path: String): String? {
        val p = path.trim().replace(Regex("/+"), "/").trimEnd('/')
        if (!p.startsWith("/") || p.split('/').any { it == ".." || it == "." }) return null
        return p
    }

    private fun under(path: String, prefix: String) = path == prefix || path.startsWith("$prefix/")

    /** Null for a folder that was inside the old Linux system: its games are in the main library now. */
    fun hostFor(guest: String, mounts: List<Mount>): File? {
        val path = normalize(guest) ?: return null
        val mount = mounts.filter { it.guest.isNotEmpty() && under(path, it.guest) }.maxByOrNull { it.guest.length } ?: return null
        val rest = path.removePrefix(mount.guest).trimStart('/')
        return if (rest.isEmpty()) mount.host else File(mount.host, rest)
    }

    fun resolve(folders: List<Folder>, mainGuest: String, aliases: Collection<String>, mainHost: File, mounts: List<Mount>): List<Library> {
        val mains = (aliases + mainGuest).mapNotNull(::normalize).toSet()
        val listed = if (folders.any { normalize(it.path) in mains }) folders else listOf(Folder(mainGuest, "")) + folders
        val out = ArrayList<Library>()
        // The main library first, so an entry reaching the same folder under another path cannot take its place.
        for (f in listed.sortedByDescending { normalize(it.path) in mains }) {
            val guest = normalize(f.path) ?: continue
            val main = guest in mains
            val host = if (main) mainHost else hostFor(guest, mounts) ?: continue
            if (out.any { it.host.path == host.path || (main && it.main) }) continue
            out += Library(guest, host, f.label.trim(), main)
        }
        return out.sortedByDescending { it.main }
    }

    fun installed(libraries: List<Library>, read: (File) -> String? = { runCatching { it.readText() }.getOrNull() }): Map<Int, Installed> {
        val out = LinkedHashMap<Int, Installed>()
        for (library in libraries) {
            val apps = File(library.host, "steamapps")
            val names = apps.list() ?: continue
            for (name in names.sorted()) {
                if (!ACF.matches(name)) continue
                val file = File(apps, name)
                val text = read(file) ?: continue
                val manifest = SteamStorage.parseManifest(file, text) ?: continue
                if (!manifest.installed || SteamStorage.isTool(manifest) || manifest.appId in out) continue
                val size = SIZE_ON_DISK.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                out[manifest.appId] = Installed(manifest.appId, manifest.name, manifest.installDir, library, size)
            }
        }
        return out
    }

    fun stageOf(phase: String): DownloadStage {
        val p = phase.lowercase()
        return when {
            "verif" in p || "validat" in p -> DownloadStage.VERIFY
            listOf("install", "regist", "final", "commit", "acf", "apply").any { it in p } -> DownloadStage.INSTALL
            listOf("manifest", "plan", "prepar", "check", "scan", "clean", "alloc", "connect", "logon", "login", "sign").any { it in p } -> DownloadStage.MANIFEST
            else -> DownloadStage.DOWNLOAD
        }
    }
}
