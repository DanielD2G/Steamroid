package com.droiddeck.launcher.ui

import com.droiddeck.launcher.hud.DroidDeckHudConfig
import com.droiddeck.launcher.session.SessionPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class BlackMenusTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test fun `search finds no Proton setting`() {
        for (entry in SettingsIndex.entries) {
            val title = context.getString(entry.title)
            assertFalse(title, listOf("Proton", "sync", "xalia").any { it in title && "Sync" !in title })
        }
        for (query in listOf("proton", "wine", "dxvk", "vkd3d", "directaudio", "fossilize", "precompile"))
            assertEquals(query, emptyList<SettingsEntry>(), SettingsIndex.search(context, query))
    }

    @Test fun `the HUD drops a Proton row an old choice asked for`() {
        SessionPrefs.setDroidDeckHudConfig(context, "showProton=1,showFPS=1")
        assertFalse("showProton" in DroidDeckHudConfig.load(context))
    }
}
