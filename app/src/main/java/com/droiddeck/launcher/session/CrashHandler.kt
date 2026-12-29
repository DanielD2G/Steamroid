package com.droiddeck.launcher.session

import android.content.Context
import android.util.Log
import com.droiddeck.launcher.black.Black
import com.droiddeck.launcher.black.BlackLaunch

/** Leaves the app's own crashes among the games' logs, where the player can share them. */
object CrashHandler {
    private const val TAG = "CrashHandler"

    fun install(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                Log.e(TAG, "uncaught on ${thread.name}", error)
                BlackLaunch.newLog(Black.logs(context), "app-crash")
                    .writeText("The app itself crashed on thread \"${thread.name}\":\n\n${error.stackTraceToString()}")
            } catch (e: Throwable) {
                Log.e(TAG, "could not write it down", e)
            } finally {
                previous?.uncaughtException(thread, error) ?: Runtime.getRuntime().halt(2)
            }
        }
    }
}
