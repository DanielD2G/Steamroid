package com.droiddeck.launcher.input

import android.content.Context

/** What the player chose about controllers. */
object ControllerPrefs {
    internal fun prefs(context: Context) = context.getSharedPreferences("controller", Context.MODE_PRIVATE)

    fun resetAll(context: Context) { prefs(context).edit().clear().commit() }
}
