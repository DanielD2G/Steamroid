package com.droiddeck.launcher.stores.steam

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.droiddeck.launcher.steam.SteamLogin
import com.droiddeck.launcher.stores.StoresNative
import org.json.JSONArray
import org.json.JSONObject

/** Blocking calls into the Rust engine; they reach the network, so never on the main thread. */
internal object SteamEngine {
    private const val TAG = "SteamEngine"
    const val MISSING = "engine_missing"
    /** A game is running with the account's connection. */
    const val BUSY = "game_running"
    const val MISSING_TEXT = "Steam: the store engine is not available"

    private const val RETRY_MS = 60_000L
    /** After Steam refuses sign-ins for coming too often, wait well past its limit. */
    private const val THROTTLED_MS = 30 * 60_000L

    private val lock = Any()
    @Volatile private var signedIn = false
    /** Goes up with every new session, which knows nothing of what the one before it was told. */
    @Volatile var sessions = 0
        private set
    private var handedOver = false
    /** The saved login the last sign-in attempt read, so a refusal rejects that login and not one saved since. */
    @Volatile var attempted: String? = null
        private set
    private var failed: JSONObject? = null
    private var failedAt = 0L

    fun failure(error: String): JSONObject = JSONObject().put("ok", false).put("error", error)

    private fun call(op: String, block: () -> String): JSONObject {
        if (!StoresNative.ensureLoaded()) return failure(MISSING)
        val text = try {
            block()
        } catch (e: UnsatisfiedLinkError) {
            Log.w(TAG, "$op: not in this engine build")
            return failure(MISSING)
        } catch (t: Throwable) {
            Log.w(TAG, "$op: ${t.javaClass.simpleName}")
            return failure(t.javaClass.simpleName)
        }
        return runCatching { JSONObject(text) }.getOrElse { failure("$op: unreadable answer") }
    }

    fun signIn(context: Context): JSONObject {
        synchronized(lock) {
            if (handedOver) return failure(BUSY)
            if (live()) return JSONObject().put("ok", true)
            failed?.takeIf { SystemClock.elapsedRealtime() - failedAt < waitAfter(it) }?.let { return it }
            attempted = SteamLogin.stamp(context)
            // What is there but could not be read this time is not a login Steam refused.
            val login = SteamLogin.lines(context) ?: return failure(if (SteamLogin.stamp(context).isEmpty()) "no_saved_login" else "the saved sign-in could not be read")
            val answer = try { call("signIn") { SteamNative.nativeSignIn(login, "") } } finally { login.fill(0) }
            signedIn = answer.optBoolean("ok")
            if (signedIn) sessions++
            failed = if (signedIn) null else answer
            failedAt = SystemClock.elapsedRealtime()
            if (!signedIn) Log.w(TAG, "sign-in: ${answer.optString("error")}")
            return answer
        }
    }

    /** Steam closes the connection on its own: another device took it, or the tablet slept. */
    private fun live(): Boolean = signedIn && try {
        SteamNative.nativeSignedIn()
    } catch (t: Throwable) {
        Log.w(TAG, "signed in: ${t.javaClass.simpleName}")
        false
    }

    private fun waitAfter(failure: JSONObject): Long {
        val error = failure.optString("error")
        return if ("RateLimitExceeded" in error || "Throttle" in error) THROTTLED_MS else RETRY_MS
    }

    /** The account's one connection goes to the Steam a game runs with; until [takeBack] nothing here signs in. */
    fun handOver() = synchronized(lock) {
        forget()
        handedOver = true
    }

    fun takeBack() = synchronized(lock) { handedOver = false }

    fun forget() {
        synchronized(lock) {
            failed = null
            if (!signedIn) return
            signedIn = false
            try {
                SteamNative.nativeSignOut()
            } catch (t: Throwable) {
                Log.w(TAG, "sign-out: ${t.javaClass.simpleName}")
            }
        }
    }

    private fun signedCall(context: Context, op: String, block: () -> String): JSONObject {
        synchronized(lock) {
            var answer = JSONObject()
            // A dead connection may only show when it is used, so a call it fails goes once more on a new one.
            repeat(2) {
                val signIn = signIn(context)
                if (!signIn.optBoolean("ok")) return signIn
                answer = call(op, block)
                if (answer.optBoolean("ok") || live()) return answer
                Log.w(TAG, "$op: connection lost")
            }
            return answer
        }
    }

    fun library(context: Context): JSONObject = signedCall(context, "library") { SteamNative.nativeLibrary() }

    /** Waits for news of the friends, so it does not hold up the other calls. */
    fun people(since: Long, waitMs: Int): JSONObject = call("people") { SteamNative.nativePeople(since, waitMs) }

    fun showAs(state: Int): Boolean = signedIn && try {
        SteamNative.nativeShowAs(state)
    } catch (t: Throwable) {
        Log.w(TAG, "status: ${t.javaClass.simpleName}")
        false
    }

    fun played(context: Context, recent: Int): JSONObject = signedCall(context, "played") { SteamNative.nativePlayed(recent) }

    /** A secret; see JNI.md. */
    fun webToken(context: Context): String? {
        val login = SteamLogin.lines(context) ?: return null
        val answer = try { signedCall(context, "webToken") { SteamNative.nativeWebToken(login) } } finally { login.fill(0) }
        if (!answer.optBoolean("ok")) Log.w(TAG, "web session: ${answer.optString("error")}")
        return answer.optString("token").ifEmpty { null }
    }

    /** The Windows programs Steam offers to start a game with. */
    fun launchOptions(context: Context, appId: Int): JSONObject =
        signedCall(context, "launchOptions") { SteamNative.nativeLaunchOptions(appId) }

    /** The newest build of each game. */
    fun builds(context: Context, appIds: List<Int>): JSONObject =
        signedCall(context, "builds") { SteamNative.nativeBuilds(JSONArray(appIds.map(Integer::toUnsignedLong)).toString()) }

    /** Brings a game's saves and the cloud together; see JNI.md. */
    fun cloud(context: Context, appId: Int, request: JSONObject): JSONObject =
        signedCall(context, "cloud") { SteamNative.nativeCloud(appId, request.toString()) }

    /** The plan of a download of another OS's build or branch, with the app's branches. */
    fun planFor(context: Context, appId: Int, language: String, os: String, branch: String): JSONObject =
        signedCall(context, "planFor") { SteamNative.nativePlanFor(appId, language, os, branch) }

    fun plan(context: Context, appId: Int, language: String): JSONObject =
        signedCall(context, "plan") { SteamNative.nativePlan(appId, language) }

    fun uninstall(appId: Int, steamRoot: String, host: String, guest: String, roots: String): JSONObject {
        synchronized(lock) {
            return call("uninstall") { SteamNative.nativeUninstall(appId, steamRoot, host, guest, roots) }
        }
    }
}
