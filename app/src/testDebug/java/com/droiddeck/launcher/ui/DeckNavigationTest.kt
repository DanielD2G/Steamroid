package com.droiddeck.launcher.ui

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import com.droiddeck.launcher.stores.Store
import com.droiddeck.launcher.stores.StoresState
import com.droiddeck.launcher.stores.download.DownloadEntry
import com.droiddeck.launcher.stores.download.DownloadStage
import com.droiddeck.launcher.stores.download.DownloadState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w1105dp-h692dp-land-xhdpi")
class DeckNavigationTest {
    @get:Rule val compose = createRobolectricComposeRule()
    private lateinit var activity: ComponentActivity

    private fun home() {
        // The launcher always has something moving, so the clock is stepped by hand.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            activity = LocalContext.current as ComponentActivity
            PreviewHost { FrontEndScreen(sampleState(navigate = "home"), sampleActions) }
        }
        settle()
    }

    private fun settle() = repeat(3) {
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    private fun press(code: Int) {
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) compose.runOnUiThread { activity.dispatchKeyEvent(KeyEvent(action, code)) }
        settle()
    }

    private fun focused() = compose.onAllNodes(isFocused()).fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.TestTag) }

    @Test fun `back opens the menu on Home and closes it again`() {
        home()
        val seen = mutableListOf<Pair<Boolean, Int>>()
        for (key in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_B)) { press(key); seen += DeckNav.menuOpen to focused().size }
        assertEquals(listOf(true to 1, false to 1, true to 1, false to 1), seen)
    }

    private fun openDownloads() {
        compose.runOnUiThread { DeckNav.menuKey!!() }
        settle()
        repeat(DeckNav.ROOTS.indexOf(DeckNav.DOWNLOADS)) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        press(KeyEvent.KEYCODE_BUTTON_A)
    }

    private fun download(appId: Int, name: String, state: DownloadState) = DownloadEntry(Store.STEAM, "$appId", name, null, state, DownloadStage.DOWNLOAD, 1_000_000, 4_000_000, 1_000, 60)

    @Test fun `the focus stays on the page when the download it was on ends`() {
        val first = download(1, "One", DownloadState.RUNNING)
        val second = download(2, "Two", DownloadState.QUEUED)
        StoresState.publishDownloads(listOf(first, second))
        try {
            home()
            openDownloads()
            val before = focused()
            compose.runOnUiThread { StoresState.publishDownloads(listOf(second.copy(state = DownloadState.RUNNING))) }
            settle()
            assertEquals(listOf(1, 1), listOf(before.size, focused().size))
        } finally {
            StoresState.publishDownloads(emptyList())
        }
    }
}
