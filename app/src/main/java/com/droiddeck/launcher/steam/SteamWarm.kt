package com.droiddeck.launcher.steam

import android.content.Context
import android.util.Log
import com.droiddeck.launcher.black.Black
import com.droiddeck.launcher.black.BlackHost
import com.droiddeck.launcher.black.BlackLaunch
import com.droiddeck.launcher.core.DeviceConditions
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Signing in to Steam takes a second or two, so it is done while the player still looks at the page of a game. There is
 * one signed-in Steam at most, whichever game opens takes it, and it leaves soon after the library does.
 */
internal object SteamWarm {
    private const val TAG = "SteamWarm"
    /** A look at another app and back does not sign in again. */
    private const val REST_SECONDS = 20L

    private class Ready(val host: SteamHost, val login: String)

    private val worker = Executors.newSingleThreadScheduledExecutor { Thread(it, "steam-warm").apply { isDaemon = true } }
    private var ready: Ready? = null
    private var leaving: ScheduledFuture<*>? = null

    /** The player looks at [app]. */
    fun prepare(context: Context, app: String) {
        val application = context.applicationContext
        stay()
        worker.execute { runCatching { signIn(application, app) }.onFailure { Log.w(TAG, "no Steam ahead of the game: ${it.message}") } }
    }

    @Synchronized private fun signIn(context: Context, app: String) {
        if (ready?.let { !it.host.lost && it.login == SteamLogin.stamp(context) } == true || BlackHost.playing) return
        drop()
        if (!Black.supported || !SteamRuntime.installed(context) || !DeviceConditions.hasNetwork(context)) return
        // Steam counts the attempts, so the next one waits for the player to sign in again.
        if (SteamLogin.refused(context)) return
        if (BlackLaunch.installed(context, app) == null) return
        val account = SteamLogin.account(context) ?: return
        val stamp = SteamLogin.stamp(context)
        val login = SteamLogin.lines(context) ?: return
        keep(SteamHost.start(context, login, account.id, SteamHost.LATER), stamp)
    }

    /** [host], which signs in with [login], waits for the game that opens. */
    @Synchronized internal fun keep(host: SteamHost, login: String) {
        drop()
        ready = Ready(host, login)
    }

    /** The Steam for [app], which may still be signing in; null when there is none to use, and then none is left. */
    @Synchronized fun take(context: Context, app: String, alone: Boolean): SteamHost? {
        val mine = ready ?: return null
        if (alone || mine.host.lost || mine.login != SteamLogin.stamp(context) || !DeviceConditions.hasNetwork(context)) {
            drop()
            return null
        }
        ready = null
        mine.host.open(app)
        return mine.host
    }

    /** The library is on screen again. */
    @Synchronized fun stay() {
        leaving?.cancel(false)
        leaving = null
    }

    /** The library left the screen. */
    @Synchronized fun rest() {
        stay()
        if (ready != null) leaving = worker.schedule({ drop() }, REST_SECONDS, TimeUnit.SECONDS)
    }

    @Synchronized private fun drop() {
        val old = ready ?: return
        ready = null
        old.host.close()
    }
}
