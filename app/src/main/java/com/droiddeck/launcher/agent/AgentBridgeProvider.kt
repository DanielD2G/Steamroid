package com.droiddeck.launcher.agent

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.util.Base64
import com.droiddeck.launcher.BuildConfig
import com.droiddeck.launcher.BuildInfo
import com.droiddeck.launcher.black.BlackHost
import com.droiddeck.launcher.black.BlackLogs
import com.droiddeck.launcher.lab.LabOverlay
import com.droiddeck.launcher.quick.QuickLaunch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.UUID

/** What tools/droiddeckctl asks the app for; games are opened and measured by tools/black/play.sh, through QuickLaunchProvider. */
class AgentBridgeProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val context = requireNotNull(context)
        if (Binder.getCallingUid() != Process.myUid() &&
            context.checkCallingPermission(Manifest.permission.DUMP) != PackageManager.PERMISSION_GRANTED
        ) {
            throw SecurityException("android.permission.DUMP is required")
        }
        val response = try {
            val request = decode(extras?.getString(EXTRA_REQUEST))
            val token = Binder.clearCallingIdentity()
            try {
                dispatch(context, method, request)
            } finally {
                Binder.restoreCallingIdentity(token)
            }
        } catch (e: AgentException) {
            error(e.code, e.message ?: e.code)
        } catch (e: Exception) {
            error("COMMAND_FAILED", e.message ?: e.javaClass.simpleName)
        }
        val json = response.toString().let {
            if (it.length <= 384 * 1024) it else error("RESPONSE_TOO_LARGE", "Reduce the command output or select fewer fields").toString()
        }
        return Bundle().apply { putString(RESULT_JSON, json) }
    }

    private fun dispatch(context: Context, method: String, request: JSONObject): JSONObject = when (method) {
        "state" -> state(context).put("ok", true)
        "stop" -> QuickLaunch.stop().let { if (it.optBoolean("open")) it.put("command", "stop") else error("NO_GAME", "No game is open") }
        "library" -> AgentStores.library(context, request)
        "ui" -> AgentUi.handle(request)
        "drawer" -> AgentDrawer.handle(request)
        "settings" -> AgentSettings.handle(context, request)
        "lab-stage" -> {
            // A local build is signed with a public key, so adb can already replace its code.
            if (BuildConfig.CI_BUILD) AgentAccess.requireCommands(context)
            val info = LabOverlay.accept(context, request.getString("build"), request.getString("sha256"))
            JSONObject().put("ok", true).put("command", "lab-stage").put("label", info.label)
                .put("recompile", LabOverlay.needsRecompile(context))
        }
        "prefs" -> prefs(context, request)
        "logs" -> logs(context)
        "access" -> JSONObject().put("ok", true).put("commands", AgentAccess.commandsEnabled(context)).put("debugBuild", BuildConfig.DEBUG)
        else -> error("UNKNOWN_COMMAND", "Unknown command '$method'")
    }

    private fun state(context: Context): JSONObject {
        val game = BlackHost.current
        return JSONObject()
            .put("schema", SCHEMA)
            .put("build", BuildInfo.LABEL)
            .put("apkCommit", LabOverlay.apkCommit)
            .put("lab", LabOverlay.active?.label ?: JSONObject.NULL)
            .put("labOff", LabOverlay.skipped ?: JSONObject.NULL)
            .put("appVersion", context.packageManager.getPackageInfo(context.packageName, 0).versionName)
            .put("commands", AgentAccess.commandsEnabled(context))
            .put("game", if (game == null) JSONObject.NULL else JSONObject()
                .put("appId", game.appId).put("name", game.title).put("running", !game.ended).put("stage", game.stage.name)
                .put("shown", game.shownAt != 0L).put("closing", game.quitting).put("black", game.build)
                .put("gameBuild", game.gameBuild).put("patches", JSONArray(game.patches)).put("displayMode", game.displayMode)
                .put("log", game.log.name))
    }

    private fun cleanupExpiredLogExports(exports: File) {
        val now = System.currentTimeMillis()
        val canonicalRoot = exports.canonicalFile
        exports.listFiles()?.forEach { candidate ->
            val isUuid = runCatching { UUID.fromString(candidate.name).toString() == candidate.name }.getOrDefault(false)
            if (!isUuid || !candidate.isDirectory || Files.isSymbolicLink(candidate.toPath())) return@forEach
            if (candidate.canonicalFile.parentFile != canonicalRoot) return@forEach
            if (now - candidate.lastModified() >= LOG_EXPORT_RETENTION_MS) candidate.deleteRecursively()
        }
    }

    // The logs are app-private, so adb pulls this copy of the last one from external files instead.
    private fun logs(context: Context): JSONObject {
        val log = BlackLogs.list(context).firstOrNull() ?: return error("NO_LOGS", "No game has left a log yet")
        val external = context.getExternalFilesDir(null) ?: return error("NO_LOGS", "External app storage is unavailable")
        val exports = File(external, "agent-logs")
        if (!exports.isDirectory && !exports.mkdirs()) return error("NO_LOGS", "Could not create the export folder")
        cleanupExpiredLogExports(exports)
        val output = File(exports, UUID.randomUUID().toString())
        val zip = try {
            BlackLogs.zip(log, output)
        } catch (error: Exception) {
            output.deleteRecursively()
            throw error
        }
        return JSONObject().put("ok", true).put("command", "logs").put("log", log.name)
            .put("zip", zip.absolutePath).put("cleanupDir", output.absolutePath)
    }

    private fun prefs(context: Context, request: JSONObject): JSONObject {
        AgentAccess.requireCommands(context)
        val file = request.optString("file")
        val result = when (val op = request.optString("op", "get")) {
            "get" -> AgentPrefs.get(context, file)
            "set" -> AgentPrefs.set(context, file, request.optString("key"), request.optString("type", "string"),
                if (request.isNull("value")) null else request.optString("value"))
            else -> throw AgentException("INVALID_REQUEST", "prefs op '$op' is not get or set")
        }
        return result.put("ok", true).put("command", "prefs")
    }

    private fun decode(encoded: String?): JSONObject {
        if (encoded.isNullOrBlank()) return JSONObject()
        if (encoded.length > AgentAccess.MAX_REQUEST_CHARS) throw AgentException("INVALID_REQUEST", "The encoded request exceeds 256 KiB")
        return try {
            JSONObject(String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8))
        } catch (e: Exception) {
            throw AgentException("INVALID_REQUEST", "The request extra is not base64 JSON")
        }
    }

    private fun error(code: String, message: String) = JSONObject()
        .put("ok", false)
        .put("error", JSONObject().put("code", code).put("message", message))

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val RESULT_JSON = "json"
        const val EXTRA_REQUEST = "request"
        const val SCHEMA = 3
        private const val LOG_EXPORT_RETENTION_MS = 24 * 60 * 60 * 1000L
    }
}
