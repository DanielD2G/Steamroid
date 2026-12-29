package com.droiddeck.launcher.steam

import android.content.Context
import android.util.Log
import com.droiddeck.launcher.core.DeviceConditions
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Valve's Steam client, signed in, in a process of its own for as long as one game runs. Black finds it by [pid].
 * What it prints is described at the top of steamhost.cpp.
 */
class SteamHost private constructor(private val process: Process) : AutoCloseable {
    /** Why there is no signed-in Steam. [result] is Steam's own answer, or 0. */
    class Failure(val why: String, val result: Int) {
        /** Waiting or trying again does not help: the player has to sign in. */
        val signInAgain: Boolean get() = why == "credentials" || why == "sign_in" && result in REFUSED
        val noConnection: Boolean get() = why == "timeout" || why == "sign_in" && result in OFFLINE

        override fun toString() = if (result == 0) why else "$why, result $result"
    }

    private val answered = CountDownLatch(1)
    /** It ended, or it will not get anywhere. */
    val lost: Boolean get() = failure != null
    @Volatile var pid = 0
        private set
    @Volatile var online = false
        private set
    @Volatile private var failure: Failure? = null

    private val reader = Thread({
        try {
            process.inputStream.bufferedReader().forEachLine(::heard)
        } catch (e: IOException) {
            // Closed.
        }
        failure = failure ?: Failure("died", 0)
        online = false
        answered.countDown()
    }, "steam-host").apply { isDaemon = true }

    private fun heard(line: String) {
        val o = runCatching { JSONObject(line) }.getOrNull() ?: return
        Log.i(TAG, line)
        when (o.optString("state")) {
            "signing_in" -> pid = o.optInt("pid")
            "waiting" -> online = o.optBoolean("online")
            "ready" -> { online = o.optBoolean("online"); answered.countDown() }
            "online" -> online = true
            "offline" -> online = false
            "failed" -> { failure = Failure(o.optString("why"), o.optInt("result")); answered.countDown() }
        }
    }

    /** For one that was started with [LATER]: the game that opens. */
    fun open(app: String) {
        try {
            process.outputStream.write("app $app\n".toByteArray())
            process.outputStream.flush()
        } catch (e: IOException) {
            // It ended, which [await] tells.
        }
    }

    /** Null once the account is signed in and the game can start. */
    fun await(): Failure? {
        if (!answered.await(READY_SECONDS, TimeUnit.SECONDS)) return Failure("timeout", 0)
        return failure
    }

    /** Signs out in order, which lets Steam know at once that the account no longer plays. */
    override fun close() {
        runCatching { process.outputStream.close() }
        if (!process.waitFor(CLOSE_SECONDS, TimeUnit.SECONDS)) process.destroyForcibly()
    }

    companion object {
        private const val TAG = "SteamHost"
        /** In place of the game's number: sign in now and [open] the game when the player picks one. */
        const val LATER = "later"
        private const val READY_SECONDS = 70L
        private const val CLOSE_SECONDS = 4L
        /** InvalidPassword, AccessDenied, Banned, AccountNotFound, Revoked, Expired, AccountLogonDenied and similar. */
        private val REFUSED = setOf(5, 15, 17, 18, 26, 27, 63, 65, 85)
        /** NoConnection, ServiceUnavailable, TryAnotherCM and similar. */
        private val OFFLINE = setOf(3, 16, 20, 48)

        fun log(context: Context) = File(SteamFiles.root(context), "host.txt")

        /** [login] is wiped. Without a network, or [alone], the account only gets in if it did before on this device. */
        @Throws(IOException::class)
        fun start(context: Context, login: ByteArray, steamId: String, app: String, alone: Boolean = false): SteamHost {
            val program = File(context.applicationInfo.nativeLibraryDir, "libsteamhost.so")
            val home = SteamFiles.home(context, steamId).apply { mkdirs() }
            val offline = if (DeviceConditions.hasNetwork(context) && !alone) emptyList() else listOf("offline")
            val process = ProcessBuilder(listOf(program.path, SteamRuntime.libraries(context).path, home.path, app) + offline)
                .redirectError(log(context)).start()
            try {
                process.outputStream.write(login)
                if (login.lastOrNull() != '\n'.code.toByte()) process.outputStream.write('\n'.code)
                process.outputStream.flush()
            } catch (e: IOException) {
                process.destroyForcibly()
                throw e
            } finally {
                login.fill(0)
            }
            return SteamHost(process).also { it.reader.start() }
        }
    }
}
