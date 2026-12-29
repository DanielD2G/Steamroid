package com.droiddeck.launcher.quick

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import com.droiddeck.launcher.black.Black
import com.droiddeck.launcher.black.BlackHost
import com.droiddeck.launcher.steam.SteamLogin
import com.droiddeck.launcher.steam.SteamRuntime
import com.droiddeck.launcher.steam.SteamSignIn
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** Answers `content call` and `content read` from tools/black/play.sh: results of a launch, and Black's log. */
class QuickLaunchProvider : ContentProvider() {
    override fun onCreate() = true

    // Android does not apply the manifest's permission to call().
    private fun requireShell(context: Context) {
        if (Binder.getCallingUid() != Process.myUid() &&
            context.checkCallingPermission(Manifest.permission.DUMP) != PackageManager.PERMISSION_GRANTED)
            throw SecurityException("android.permission.DUMP is required")
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val context = requireNotNull(context)
        requireShell(context)
        val token = Binder.clearCallingIdentity()
        val answer = try {
            answer(context, method, arg.orEmpty())
        } finally {
            Binder.restoreCallingIdentity(token)
        }
        return Bundle().apply { putString("json", answer.toString()) }
    }

    private fun answer(context: Context, method: String, arg: String): JSONObject {
        val id = arg.substringBefore('/')
        return when {
            method == "stop" -> QuickLaunch.stop()
            method == "games" -> JSONObject().put("ok", true).put("games", JSONObject(QuickLaunch.installed(context) as Map<*, *>))
            method == "account" -> account(context, arg)
            method == "clear" -> clear(context, arg)
            !QuickRequest.validId(id) -> JSONObject().put("ok", false).put("error", "invalid request id")
            method == "frame" -> QuickLaunch.awaitFrame(id)
            method == "picture" -> QuickLaunch.awaitPicture(id)
            method == "end" -> QuickLaunch.awaitEnd(id, arg.substringAfter('/', "").toLongOrNull()?.coerceIn(1, 86_400))
            else -> JSONObject().put("ok", false).put("error", "unknown method: $method")
        }
    }

    /** Deletes a folder that a tool of Black made in `black-lab`: the shell cannot delete the saves Black writes there. */
    private fun clear(context: Context, name: String): JSONObject {
        val answer = JSONObject().put("ok", false)
        if (!LAB_FOLDER.matches(name)) return answer.put("error", "invalid folder")
        if (BlackHost.current?.ended == false) return answer.put("error", "a game is open")
        return answer.put("ok", File(context.getExternalFilesDir(null), "black-lab/$name").deleteRecursively())
    }

    /** `account` says who is signed in to Steam; `scan` starts a sign-in, whose code to show is in the next answers. */
    private fun account(context: Context, arg: String): JSONObject {
        if (arg == "scan") SteamSignIn.scan(context)
        val state = SteamSignIn.state.value
        return JSONObject().put("ok", true).put("account", SteamLogin.account(context) != null)
            .put("client", SteamRuntime.installed(context)).put("state", state.javaClass.simpleName).apply {
                (state as? SteamSignIn.State.Scan)?.let { put("url", it.url).put("scanned", it.scanned) }
                (state as? SteamSignIn.State.Failed)?.let { put("why", it.why.name) }
            }
    }

    /** `log` is the open or last game's, `log/<id>` a request's, and `follow/<id>` stays open until that game ends. */
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val context = requireNotNull(context)
        requireShell(context)
        if (mode != "r") throw FileNotFoundException("read only")
        val path = uri.pathSegments
        val id = path.getOrNull(1)
        if (path.size == 2 && !QuickRequest.validId(id)) throw FileNotFoundException("invalid request id")
        return when {
            path == listOf("log") -> latest(context)?.let(::read) ?: throw FileNotFoundException("no log yet")
            path.size == 2 && path[0] == "log" -> QuickLaunch.gameOf(id!!)?.log?.let(::read) ?: throw FileNotFoundException("the game did not start")
            path.size == 2 && path[0] == "follow" -> follow(id!!)
            else -> throw FileNotFoundException("$uri")
        }
    }

    private fun read(log: File) = ParcelFileDescriptor.open(log, ParcelFileDescriptor.MODE_READ_ONLY)

    private fun latest(context: Context): File? = BlackHost.current?.log?.takeIf { it.isFile }
        ?: Black.logs(context).listFiles { file -> file.name.endsWith(".log") }?.maxByOrNull { it.name }

    private fun follow(id: String): ParcelFileDescriptor {
        val (reader, writer) = ParcelFileDescriptor.createPipe()
        Thread({
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(writer).use { out ->
                    val game = QuickLaunch.gameOf(id) ?: return@use
                    while (!game.log.isFile && !game.ended) Thread.sleep(FOLLOW_MS)
                    if (game.log.isFile) game.log.inputStream().use { log ->
                        while (true) {
                            val last = game.ended
                            if (log.copyTo(out) == 0L) { if (last) break else Thread.sleep(FOLLOW_MS) }
                        }
                    }
                }
            } catch (_: IOException) {
                // The reader went away.
            }
        }, "quick-log").apply { isDaemon = true; start() }
        return reader
    }

    override fun getType(uri: Uri): String = "text/plain"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    internal companion object {
        val LAB_FOLDER = Regex("[a-z0-9][a-z0-9-]*(/[a-z0-9][a-z0-9-]*)?")
        private const val FOLLOW_MS = 100L
    }
}
