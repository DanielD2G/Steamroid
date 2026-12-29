package com.droiddeck.launcher.session

import android.content.Context
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SettingsResetTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun prefs(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val session get() = prefs("session")

    @Before fun clear() {
        listOf("session", "controller", "input-profiles", "input-surfaces", "app-ui", "frame_gen", "steam_touch", "agent").forEach {
            prefs(it).edit().clear().commit()
        }
    }

    @Test fun aResetTakesWhatThePlayerSetAndLeavesTheirGames() {
        listOf("displayResolution.steam", "fpsLimit.game.620", "evenFrames.game.620", "hud", "__KEEP_droidDeckHud__")
            .forEach { assertTrue(it, SettingsReset.isSessionSetting(it)) }
        listOf("addedName:/x", "addedAppId:/x", "gameStorage", "steamLibraries", "removedAddedGames")
            .forEach { assertFalse(it, SettingsReset.isSessionSetting(it)) }
    }
}
