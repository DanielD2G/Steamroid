package com.droiddeck.launcher.session

import android.content.Context
import com.droiddeck.launcher.black.ExternalBlack
import com.droiddeck.launcher.black.Patches

/** Forgets what the player chose for one game. */
object GameProfileManager {
    fun reset(context: Context, scope: String) {
        followGeneral(context, scope)
        Patches.reset(context, scope)
    }

    /** Back to the general settings. Patches have none, so they stay as they are. */
    fun followGeneral(context: Context, scope: String) {
        ExternalBlack.setGameChoice(context, scope, null)
        GameSettings(context, scope).clear()
    }
}
