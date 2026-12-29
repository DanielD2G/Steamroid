package com.droiddeck.launcher

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Process
import android.util.Log
import com.droiddeck.launcher.black.SharedGames
import com.droiddeck.launcher.core.AppLanguage
import com.droiddeck.launcher.core.DownloadSource
import com.droiddeck.launcher.lab.LabOverlay
import com.droiddeck.launcher.session.CrashHandler
import com.droiddeck.launcher.steam.SteamMove
import com.droiddeck.launcher.stores.StoresState
import com.droiddeck.launcher.stores.steam.SteamBackend
import com.droiddeck.launcher.ui.DeveloperTools
import com.droiddeck.launcher.ui.ReservationWatermark

class App : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLanguage.wrap(base))
        LabOverlay.load(this, processName() == packageName)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        AppLanguage.systemChanged(newConfig)
    }

    override fun onCreate() {
        super.onCreate()
        ReservationWatermark.install(this)
        CrashHandler.install(this)
        DeveloperTools.load(this)
        DownloadSource.init(this)
        if (processName() == packageName) Thread({
            // The games' records must be in place first: one that is missing means the player uninstalled the game.
            runCatching { if (SteamMove.run(this)) SharedGames.sync(this) }
                .onFailure { Log.w("App", "DroidDeck's games were not updated", it) }
        }, "shared-games").start()
        if (processName() == packageName) com.droiddeck.launcher.session.GameSettings.separateScales(this)
        StoresState.init(this)
        StoresState.register(SteamBackend)
    }

    private fun processName(): String? =
        if (Build.VERSION.SDK_INT >= 28) getProcessName()
        else (getSystemService(ACTIVITY_SERVICE) as? ActivityManager)?.runningAppProcesses
            ?.firstOrNull { it.pid == Process.myPid() }?.processName
}
