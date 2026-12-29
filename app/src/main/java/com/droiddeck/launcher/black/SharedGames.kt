package com.droiddeck.launcher.black

import android.content.ContentProviderClient
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.DeadObjectException
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.droiddeck.launcher.files.AppFilesProvider
import com.droiddeck.launcher.steam.SteamFiles
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Shows Steam the Windows games DroidDeck already installed, without copying them. Steam gets each game's manifest and a
 * tree of empty files with the real sizes; Black reads the contents from DroidDeck through libsharedfiles.so.
 * DroidDeck's files are only read, through the folder the player picks once.
 */
object SharedGames {
    private const val TAG = "SharedGames"
    private const val PREFS = "shared-games"
    /** Another Steamroid, such as a test build next to the released one, only links games too. */
    private const val OWN = "com.danielg.steamroid"
    private const val STEAMAPPS = "files/linuxfs/root/.local/share/Steam/steamapps"
    private const val COMMON = "/steamapps/common/"
    private const val COPY_LIMIT = 1L shl 20
    private val DIR_NAME = Regex("[^/\\\\\\u0000]+")
    private val NOT_GAMES = Regex("(?i)^(proton\\b.*|steam linux runtime.*|steamworks common redistributables|steamvr)")
    private val COLUMNS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)

    internal data class Node(val id: String, val name: String, val directory: Boolean, val size: Long, val modified: Long)
    internal data class Manifest(val appId: String, val name: String, val folder: String, val build: String, val text: String)
    class Synced(val games: List<String>)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The other DroidDeck on this device, by its documents authority. */
    fun source(context: Context): String? = context.packageManager
        .queryIntentContentProviders(Intent("android.content.action.DOCUMENTS_PROVIDER"), 0)
        .firstOrNull { it.providerInfo.name == AppFilesProvider::class.java.name && !it.providerInfo.packageName.startsWith(OWN) }
        ?.providerInfo?.authority

    fun linked(context: Context): Boolean = tree(context) != null

    fun shouldOffer(context: Context): Boolean =
        !prefs(context).getBoolean("offered", false) && !linked(context) && source(context) != null

    fun offered(context: Context) = prefs(context).edit().putBoolean("offered", true).apply()

    fun pickIntent(context: Context): Intent? {
        val authority = source(context) ?: return null
        val owner = authority.removeSuffix(".documents")
        val start = DocumentsContract.buildDocumentUri(authority,
            File(context.dataDir.path.replace(context.packageName, owner), STEAMAPPS).path)
        return Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(DocumentsContract.EXTRA_INITIAL_URI, start)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
    }

    /** Keeps the folder the player picked; false when DroidDeck's games are not inside it. */
    fun accept(context: Context, picked: Uri): Boolean {
        if (picked.authority != source(context) || steamapps(picked) == null) return false
        context.contentResolver.takePersistableUriPermission(picked, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        prefs(context).edit().putString("tree", picked.toString()).remove("removed").commit()
        return true
    }

    private fun tree(context: Context): Uri? {
        val saved = prefs(context).getString("tree", null)?.let(Uri::parse) ?: return null
        return saved.takeIf { uri -> context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission } }
    }

    private fun steamapps(tree: Uri): String? =
        steamappsId(DocumentsContract.getTreeDocumentId(tree), tree.authority.orEmpty().removeSuffix(".documents"))

    /** The id of DroidDeck's steamapps when [treeId] is that folder or holds it. Its ids are absolute paths. */
    internal fun steamappsId(treeId: String, owner: String): String? {
        val end = (treeId.trimEnd('/') + "/").indexOf("/$owner/").takeIf { it >= 0 } ?: return null
        val steamapps = treeId.substring(0, end) + "/$owner/$STEAMAPPS"
        return steamapps.takeIf { it == treeId || it.startsWith(treeId.trimEnd('/') + "/") }
    }

    private fun field(text: String, key: String): String? = Regex("\"$key\"\\s+\"([^\"]*)\"").find(text)?.groupValues?.get(1)

    internal fun buildId(text: String) = field(text, "buildid").orEmpty()

    /** Steam's StateFlags of a game whose files are whole. In 6 there is an update, and nothing of it has been written. */
    private val WHOLE = setOf("4", "6")
    private const val INSTALLED = 4

    /** An update that began to be written over the game and did not finish. */
    internal fun halfUpdated(text: String): Boolean {
        val state = field(text, "StateFlags") ?: return false
        return state !in WHOLE && (state.toIntOrNull() ?: 0) and INSTALLED != 0
    }

    internal fun parseManifest(appId: String, text: String): Manifest? {
        fun value(key: String) = field(text, key)
        val folder = value("installdir")?.takeIf { DIR_NAME.matches(it) && it != "." && it != ".." } ?: return null
        val name = value("name").orEmpty().ifEmpty { folder }
        if (value("StateFlags") !in WHOLE || NOT_GAMES.matches(name)) return null
        return Manifest(appId, name, folder, "${value("buildid")}/${value("LastUpdated")}/${value("SizeOnDisk")}", text)
    }

    /** Updates belong to DroidDeck: Steam would write them over the empty files. */
    internal fun ownManifest(text: String): String =
        text.replace(Regex("(\"AutoUpdateBehavior\"\\s+)\"\\d+\""), "$1\"1\"")
            .replace(Regex("(\"ScheduledAutoUpdate\"\\s+)\"\\d+\""), "$1\"0\"")

    private class Reader(private val context: Context, private val tree: Uri) : AutoCloseable {
        val steamapps = steamapps(tree) ?: throw IOException("the folder does not hold DroidDeck's games")
        private val signature = tree.authority!!
        @Volatile private var client: ContentProviderClient = connect()

        // An unstable client survives Android ending DroidDeck; a stable one would take this process down with it.
        private fun connect() = context.contentResolver.acquireUnstableContentProviderClient(signature)
            ?: throw IOException("DroidDeck is not available")

        /** Several links ask at once. Only the first that finds DroidDeck gone connects again. */
        private fun <T> call(block: (ContentProviderClient) -> T): T {
            val used = client
            return try { block(used) } catch (e: DeadObjectException) { block(replace(used)) }
        }

        @Synchronized private fun replace(dead: ContentProviderClient): ContentProviderClient {
            if (client === dead) {
                runCatching { dead.close() }
                client = connect()
            }
            return client
        }

        fun children(id: String): List<Node> = call { c ->
            c.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), COLUMNS, null, null, null)?.use { rows ->
                buildList {
                    while (rows.moveToNext()) add(Node(rows.getString(0), rows.getString(1),
                        rows.getString(2) == Document.MIME_TYPE_DIR, rows.getLong(3), rows.getLong(4)))
                }
            } ?: throw IOException("could not list $id")
        }

        fun open(id: String): ParcelFileDescriptor = call { c ->
            c.openFile(DocumentsContract.buildDocumentUriUsingTree(tree, id), "r") ?: throw IOException("could not open $id")
        }

        fun bytes(id: String): ByteArray = ParcelFileDescriptor.AutoCloseInputStream(open(id)).use { it.readBytes() }

        override fun close() { runCatching { client.close() } }
    }

    /** Brings Steam's view up to date. Call it with Steam closed: the client reads its manifests only when it starts. */
    @Synchronized
    fun sync(context: Context, relink: Boolean = false): Synced? {
        val tree = tree(context) ?: return null
        val started = System.currentTimeMillis()
        val own = SteamFiles.steamapps(context)
        val ledger = JSONObject(prefs(context).getString("games", null) ?: "{}")
        // What the player uninstalled in Steam stays uninstalled until they ask for DroidDeck's games again.
        val removed = if (relink) HashSet() else prefs(context).getStringSet("removed", emptySet())!!.toMutableSet()
        if (!own.isDirectory && !own.mkdirs()) throw IOException("could not create $own")
        val names = ArrayList<String>()
        Reader(context, tree).use { reader ->
            val top = reader.children(reader.steamapps)
            val common = top.firstOrNull { it.name == "common" && it.directory } ?: throw IOException("DroidDeck has no games folder")
            val folders = reader.children(common.id).filter { it.directory }.associateBy { it.name }
            val manifests = top.filter { !it.directory }.mapNotNull { node ->
                val id = Regex("appmanifest_(\\d+)\\.acf").matchEntire(node.name)?.groupValues?.get(1) ?: return@mapNotNull null
                parseManifest(id, reader.bytes(node.id).toString(Charsets.UTF_8))
            }
            for (gone in ledger.keys().asSequence().toList() - manifests.map { it.appId }.toSet()) {
                unlink(own, gone, ledger.getJSONObject(gone).getString("folder"))
                ledger.remove(gone)
            }
            for (game in manifests) {
                val source = folders[game.folder] ?: continue
                val known = ledger.optJSONObject(game.appId)
                val target = File(own, "appmanifest_${game.appId}.acf")
                if (known != null && !target.exists()) {
                    removed += game.appId
                    ledger.remove(game.appId)
                }
                if (game.appId in removed || known == null && target.exists()) continue
                if (known != null && buildId(target.readText()) != known.getString("build").substringBefore('/')) {
                    Log.w(TAG, "app ${game.appId}: Steam updated it here, left alone")
                    continue
                }
                if (known == null || known.getString("build") != game.build) {
                    val files = ArrayList<Pair<String, Node>>()
                    walk(reader, source, "", files, 0)
                    if (!isWindowsGame(files.map { it.first })) continue
                    val folder = File(own, "common/${game.folder}")
                    if (known == null && folder.list()?.isNotEmpty() == true && !ours(folder)) continue
                    mirror(folder, files) { reader.bytes(it.id) }
                    write(target, ownManifest(game.text))
                    ledger.put(game.appId, JSONObject().put("folder", game.folder).put("build", game.build))
                    Log.i(TAG, "app ${game.appId}: ${files.size} files linked")
                }
                names += game.name
            }
        }
        prefs(context).edit().putString("games", ledger.toString()).putStringSet("removed", removed).commit()
        Log.i(TAG, "${names.size} games linked in ${System.currentTimeMillis() - started} ms")
        return Synced(names)
    }

    private fun walk(reader: Reader, dir: Node, at: String, out: MutableList<Pair<String, Node>>, depth: Int) {
        if (depth > 32) throw IOException("${dir.id} is nested too deep")
        for (node in reader.children(dir.id)) {
            if (!DIR_NAME.matches(node.name) || '\n' in node.name) throw IOException("unsupported file name in ${dir.id}")
            if (node.directory) walk(reader, node, "$at${node.name}/", out, depth + 1) else out += "$at${node.name}" to node
        }
    }

    /** Steam's own programs open a Linux game's files, and those cannot reach DroidDeck. */
    internal fun isWindowsGame(paths: List<String>): Boolean =
        paths.any { it.endsWith(".exe", ignoreCase = true) } &&
            paths.none { '/' !in it && (it.endsWith(".x86_64") || it.endsWith(".x86") || it.endsWith(".sh")) }

    private fun placeholder(file: File): Boolean = runCatching {
        val mode = Os.lstat(file.path).st_mode
        OsConstants.S_ISREG(mode) && mode and OsConstants.S_ISVTX != 0
    }.getOrDefault(false)

    private fun plain(root: File) = root.walkBottomUp().onEnter { it == root || !java.nio.file.Files.isSymbolicLink(it.toPath()) }

    private fun ours(folder: File): Boolean = plain(folder).filter { it.isFile }.all(::placeholder)

    internal fun mirror(folder: File, files: List<Pair<String, Node>>, contents: (Node) -> ByteArray) {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("could not create $folder")
        val wanted = files.mapTo(HashSet()) { it.first }
        for (old in plain(folder).toList()) {
            if (old == folder) continue
            if (old.isDirectory) old.delete()
            else if (old.relativeTo(folder).path !in wanted && placeholder(old)) old.delete()
        }
        for ((path, node) in files) {
            val file = File(folder, path)
            if (placeholder(file) && file.length() == node.size && file.lastModified() / 1000 == node.modified / 1000) continue
            // The game replaced this one while playing, so it may hold a save.
            if (file.isFile && !placeholder(file)) continue
            file.parentFile!!.let { if (!it.isDirectory && !it.mkdirs()) throw IOException("could not create $it") }
            file.delete()
            // Steam itself reads the install scripts.
            if (file.extension.equals("vdf", ignoreCase = true) && node.size <= COPY_LIMIT) file.writeBytes(contents(node))
            else RandomAccessFile(file, "rw").use { it.setLength(node.size) }
            file.setLastModified(node.modified)
            Os.chmod(file.path, "1644".toInt(8))
        }
    }

    private fun unlink(steamapps: File, appId: String, folder: String) {
        val root = File(steamapps, "common/$folder")
        plain(root).toList().forEach { if (it.isDirectory || placeholder(it)) it.delete() }
        // Files that are not placeholders are the player's own install of the game.
        if (!root.exists()) File(steamapps, "appmanifest_$appId.acf").delete()
    }

    private fun write(file: File, text: String) {
        val pending = File(file.path + ".new")
        pending.writeText(text)
        if (!pending.renameTo(file)) throw IOException("could not write $file")
    }

    fun holds(context: Context, folder: String): Boolean {
        val ledger = JSONObject(prefs(context).getString("games", null) ?: "{}")
        return ledger.keys().asSequence().any { ledger.getJSONObject(it).getString("folder") == folder }
    }

    /** "Game/bin/game.exe" out of the path a placeholder was opened by. */
    internal fun relative(path: String): String? = path.substringAfter(COMMON, "").takeIf { rest ->
        rest.isNotEmpty() && rest.split('/').none { it.isEmpty() || it == "." || it == ".." }
    }

    /** Opens the real files of one running game. */
    class Files(context: Context) : AutoCloseable {
        private val reader = Reader(context, tree(context) ?: throw IOException("DroidDeck's folder is no longer allowed"))
        fun open(path: String): ParcelFileDescriptor? = relative(path)?.let { reader.open("${reader.steamapps}/common/$it") }
        override fun close() = reader.close()
    }
}
