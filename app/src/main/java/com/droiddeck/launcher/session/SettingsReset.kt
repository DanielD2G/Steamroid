package com.droiddeck.launcher.session

import android.content.Context
import android.util.Log
import com.droiddeck.launcher.agent.AgentAccess
import com.droiddeck.launcher.core.DownloadSource
import com.droiddeck.launcher.input.ControllerPrefs

/** Puts the settings back as they came, and the games' own ones too when asked. Games, sign-ins and folders stay. */
object SettingsReset {
    private const val TAG = "SettingsReset"

    internal val SESSION_KEYS = setOf(
        "orientation", "launcherFullscreen", "launcherFullscreenMode",
        "controllerHaptics", "uiSounds", "keepGame", "animations", "addedGamesArt", "gameStoresSpeedTier", "gameStoresParallel",
        "hud", "__KEEP_droidDeckHud__", "__KEEP_droidDeckHudPos__",
        "developerTools",
    )

    internal val SESSION_PREFIXES = GameSettings.PREFIXES

    internal fun isSessionSetting(key: String) = key in SESSION_KEYS || SESSION_PREFIXES.any { key.startsWith(it) }

    fun resetAll(context: Context, gameProfiles: Boolean, gameScopes: Collection<String> = emptyList()): Boolean {
        var ok = true
        val session = context.getSharedPreferences("session", Context.MODE_PRIVATE)
        session.edit().apply { session.all.keys.filter { isSessionSetting(it) }.forEach { remove(it) } }.commit()
        ControllerPrefs.resetAll(context)
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).edit().clear().commit()
        DownloadSource.reset(context)
        AgentAccess.reset(context)
        if (gameProfiles) for (scope in gameScopes.filter { it.isNotEmpty() }.toSet()) {
            runCatching { GameProfileManager.reset(context, scope) }
                .onFailure { ok = false; Log.w(TAG, "Could not reset the settings of $scope", it) }
        }
        Log.i(TAG, "settings reset (games too: $gameProfiles, ok: $ok)")
        return ok
    }
}
