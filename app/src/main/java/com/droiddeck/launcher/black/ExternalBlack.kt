package com.droiddeck.launcher.black

import android.content.Context
import com.droiddeck.launcher.BuildInfo
import com.droiddeck.launcher.R
import com.droiddeck.launcher.core.Hashes
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Which Black runs a game: the one asked for, the game's own choice, the default, or the one inside the APK. */
object ExternalBlack {
    /** [name] is null for the bundled Black. [missing] is a chosen version that is no longer installed, so another one is used. */
    class Build(val name: String?, val binary: File, val screen: File, val label: String, val missing: String?)

    internal class Pick(val name: String?, val missing: String?)

    private const val PREFS = "black-versions"
    private const val GAME = "game."

    fun versions(context: Context) = BlackVersions(context.getExternalFilesDir("black"))

    fun runDir(context: Context) = File(context.filesDir, "black")

    fun bundledLabel(context: Context): String =
        BlackVersions.label(context.getString(R.string.black_included), BuildInfo.BLACK_COMMIT.ifEmpty { null })

    /**
     * The Black for one launch of [appId]. [requestedName] applies to this launch only and changes no setting;
     * [BlackVersions.BUNDLED] asks for the one inside the APK. A name that is not installed comes back as [Build.missing]. Reads and copies files, so not for the main thread.
     */
    @Synchronized
    @Throws(IOException::class)
    fun resolve(context: Context, appId: String?, requestedName: String? = null): Build {
        val versions = versions(context)
        val pick = pick(listOf(requestedName, appId?.let { gameChoice(context, it) }, versions.default())) { settled(versions, it)?.name }
        val private = runDir(context)
        if (pick.name == null) {
            private.deleteRecursively()
            return Build(null, Black.bundled(context), Black.bundledScreen(context), bundledLabel(context), pick.missing)
        }
        val (binary, screen, label) = load(private) { settled(versions, pick.name) ?: throw IOException("${pick.name} was removed") }
        return Build(pick.name, binary, screen ?: Black.bundledScreen(context), label, pick.missing)
    }

    /** The first choice that is installed. */
    internal fun pick(choices: List<String?>, installed: (String) -> String?): Pick {
        var missing: String? = null
        for (choice in choices) {
            if (choice == null) continue
            if (choice.equals(BlackVersions.BUNDLED, ignoreCase = true)) return Pick(null, missing)
            installed(choice)?.let { return Pick(it, missing) }
            if (missing == null) missing = choice
        }
        return Pick(null, missing)
    }

    /** push.sh swaps a version's folder with two renames, so one that is not there may be back a moment later. */
    private fun settled(versions: BlackVersions, name: String): BlackVersions.Version? {
        repeat(3) {
            versions.find(name)?.let { return it }
            Thread.sleep(100)
        }
        return versions.find(name)
    }

    /**
     * Shared storage is mounted noexec, so games run a private copy, named by content: a library already loaded or a
     * Black still running keeps its own file. Only the last one used is kept.
     */
    internal fun load(private: File, version: () -> BlackVersions.Version): Triple<File, File?, String> {
        private.mkdirs()
        repeat(3) {
            val from = version()
            val before = stamp(from.folder)
            val files = try {
                BlackVersions.check(from.binary, from.screen)
                place(from.binary, private, BlackVersions.BINARY) to from.screen?.let { place(it, private, BlackVersions.SCREEN) }
            } catch (e: IOException) {
                if (stamp(from.folder) == before) throw e
                return@repeat
            }
            // A push in the middle could leave the binary of one build with the library of another.
            if (stamp(from.folder) != before) return@repeat
            private.listFiles()?.filter { it != files.first && it != files.second }?.forEach { it.delete() }
            return Triple(files.first, files.second, from.label)
        }
        throw IOException("the version keeps changing")
    }

    private fun stamp(folder: File) = folder.lastModified() to
        folder.listFiles().orEmpty().map { Triple(it.name, it.length(), it.lastModified()) }.toSet()

    private fun place(from: File, dir: File, name: String): File {
        fun target(file: File) = File(dir, "${Hashes.sha256(file).take(16)}-$name")
        target(from).takeIf { it.isFile }?.let { return it }
        val partial = File(dir, "$name.partial")
        partial.delete()
        from.copyTo(partial)
        val target = target(partial)
        partial.setReadOnly()
        Files.move(partial.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        return target
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The version chosen for a game, null when it follows the default. */
    fun gameChoice(context: Context, appId: String): String? = prefs(context).getString(GAME + appId, null)

    fun setGameChoice(context: Context, appId: String, name: String?) =
        prefs(context).edit().apply { if (name == null) remove(GAME + appId) else putString(GAME + appId, name) }.apply()

    @Synchronized
    fun rename(context: Context, from: String, to: String) {
        val renamed = versions(context).rename(from, to)
        val prefs = prefs(context)
        val edit = prefs.edit()
        for ((key, value) in prefs.all) if (key.startsWith(GAME) && from.equals(value as? String, ignoreCase = true)) edit.putString(key, renamed)
        edit.apply()
    }
}
