package com.droiddeck.launcher.ui

import android.view.KeyEvent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyPress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** With a controller, going all the way down a page and back up shows its top again: its art, logo and titles take no focus. */
@OptIn(ExperimentalTestApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w960dp-h540dp-land")
class PageScrollTest {
    @get:Rule val compose = createRobolectricComposeRule()

    private val steps = mutableListOf<Float>()

    private fun scrolled() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
        .fetchSemanticsNodes().maxOfOrNull { it.config[SemanticsProperties.VerticalScrollAxisRange].value() } ?: 0f

    private fun press(code: Int) {
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) compose.onRoot().performKeyPress(androidx.compose.ui.input.key.KeyEvent(KeyEvent(action, code)))
        compose.waitForIdle()
    }

    private fun downAndUp(name: String, into: Int? = null) {
        val case = previewCases.first { it.name == name }
        compose.setContent {
            val input = LocalInputModeManager.current
            LaunchedEffect(Unit) { input.requestInputMode(InputMode.Keyboard) }
            case.content()
        }
        compose.waitForIdle()
        into?.let(::press)
        repeat(20) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        assertTrue("$name never scrolled", scrolled() > 0f)
        val height = compose.onRoot().fetchSemanticsNode().size.height
        repeat(30) {
            val before = scrolled()
            if (before == 0f) return@repeat
            press(KeyEvent.KEYCODE_DPAD_UP)
            steps += before - scrolled()
        }
        assertTrue("$name jumps: $steps", steps.all { it <= height * 0.6f })
        assertEquals(name, 0f, scrolled())
    }

    @Test fun `the page of a game`() = downAndUp("game-page")
    @Test fun `the display settings`() = downAndUp("settings-display", KeyEvent.KEYCODE_DPAD_RIGHT)
    @Test fun `the launcher settings`() = downAndUp("settings-launcher", KeyEvent.KEYCODE_DPAD_RIGHT)
    @Test fun `the developer settings`() = downAndUp("settings-developer", KeyEvent.KEYCODE_DPAD_RIGHT)
    @Test fun `the storage settings`() = downAndUp("settings-storage", KeyEvent.KEYCODE_DPAD_RIGHT)
    @Test fun `the patches of a game`() = downAndUp("black-patches")
    @Test fun `the general settings`() = downAndUp("settings", KeyEvent.KEYCODE_DPAD_RIGHT)
    @Test fun `the panel over a game`() = downAndUp("black-menu")
    @Test fun `the library`() = downAndUp("library")
    @Test fun `home`() = downAndUp("home")

    @Config(qualifiers = "w1280dp-h800dp-land") @Test fun `the page of a game on a tablet`() = downAndUp("game-page")
    @Config(qualifiers = "w800dp-h360dp-land") @Test fun `the page of a game on a low screen`() = downAndUp("game-page")
    @Config(qualifiers = "w411dp-h960dp") @Test fun `the page of a game on a tall screen`() = downAndUp("game-page")

    @Test fun `any item settles whole, clear of the bar over the page`() {
        val view = 360f
        val bar = 50f
        for (top in 0..2000 step 23) for (height in listOf(20f, 90f, 200f, 300f)) {
            val item = Rect(0f, top.toFloat(), 100f, top + height)
            val room = pageRoom(item, view, bar)
            assertTrue("$item $room", room.height <= view + 0.01f && room.bottom >= item.bottom)
            assertTrue("$item $room", room.top <= 0f || item.top - room.top >= bar - 0.01f)
        }
    }
}
