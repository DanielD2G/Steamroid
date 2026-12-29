package com.droiddeck.launcher.ui

import android.view.KeyEvent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Speed
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsFocused
import com.droiddeck.launcher.session.GameSettings
import com.droiddeck.launcher.session.PictureScaler
import org.robolectric.RuntimeEnvironment
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w960dp-h600dp-land")
class QuickChoiceTest {
    @get:Rule val compose = createRobolectricComposeRule()

    private val picked = mutableListOf<String>()
    private var closed = 0

    private fun show(controller: Boolean) = compose.setContent {
        DroidDeckTheme {
            QuickMenu(true, "Game", null, 60, 60, controller, { closed++ }) {
                for (key in listOf("one", "two")) {
                    var now by remember { mutableStateOf("a") }
                    QuickChoice(key, Icons.Filled.Speed, key, listOf(QuickOption("a", "A"), QuickOption("b", "B", "about b")), now) { now = it; picked += "$key=$it" }
                }
            }
        }
    }

    private fun press(code: Int) = compose.onRoot().performKeyPress(androidx.compose.ui.input.key.KeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)))
    private fun there(tag: String) = compose.onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    @Test fun `scaling locks the original resolution even when inherited`() {
        val context = RuntimeEnvironment.getApplication()
        val general = GameSettings(context, null)
        val game = GameSettings(context, "7")
        game.resolution = "1280x720"
        game.multiplier = "follow/2"
        general.scaler = PictureScaler.GSR
        val revision = mutableStateOf(0)
        compose.setContent {
            DroidDeckTheme {
                androidx.compose.runtime.key(revision.value) {
                    androidx.compose.foundation.layout.Column {
                        PlayRows(rememberMenuHost(), game, general)
                    }
                }
            }
        }
        val picker = compose.onNodeWithTag("setting-resolution")
        picker.assertIsNotEnabled().assertTextEquals("1280×720")
        compose.runOnIdle { game.scaler = PictureScaler.FSR1; revision.value++ }
        picker.assertIsNotEnabled().assertTextEquals("1280×720")
        compose.runOnIdle { game.scaler = PictureScaler.ANDROID; revision.value++ }
        picker.assertIsEnabled().assertTextEquals("1280×720")
    }

    @Test fun `quality appears with the scaling and leaves with it`() {
        val context = RuntimeEnvironment.getApplication()
        val general = GameSettings(context, null)
        val game = GameSettings(context, "7")
        val revision = mutableStateOf(0)
        compose.setContent {
            DroidDeckTheme {
                androidx.compose.runtime.key(revision.value) {
                    androidx.compose.foundation.layout.Column { PlayRows(rememberMenuHost(), game, general) }
                }
            }
        }
        assertEquals(false, there("setting-picture-quality"))
        compose.runOnIdle { game.scaler = PictureScaler.FSR1; revision.value++ }
        compose.waitForIdle()
        assertEquals(true, there("setting-picture-quality"))
        val text = compose.onNodeWithTag("setting-picture-quality").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString()
        org.junit.Assert.assertTrue(text, "×1.5" in text)
        compose.runOnIdle { game.scaler = PictureScaler.ANDROID; revision.value++ }
        compose.waitForIdle()
        assertEquals(false, there("setting-picture-quality"))
        compose.onNodeWithTag("setting-resolution").assertIsEnabled()
    }

    @Test fun `a standard resolution and a short option have aligned edges`() {
        compose.setContent {
            DroidDeckTheme {
                val host = rememberMenuHost()
                androidx.compose.foundation.layout.Column {
                    ResolutionRow(host, 3040 to 1904, "1080p") {}
                    ChoiceRow(host, "test-off", "Scaling", null, listOf(0 to "Off"), 0) {}
                }
            }
        }
        val resolution = compose.onNodeWithTag("setting-resolution").fetchSemanticsNode()
        val off = compose.onNodeWithTag("setting-test-off").fetchSemanticsNode()
        assertEquals(resolution.boundsInRoot.left, off.boundsInRoot.left)
        assertEquals(resolution.boundsInRoot.right, off.boundsInRoot.right)
        val text = resolution.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString()
        org.junit.Assert.assertTrue(text, "1920×1080" in text && "→" !in text)
    }

    @Test fun `the overlay offers all layouts and selects the current one`() {
        compose.setContent {
            DroidDeckTheme {
                QuickMenu(true, "Game", null, 60, 120, false, {}) {
                    QuickChoice("hud-level", Icons.Filled.Speed, "Overlay",
                        overlayNames().map { QuickOption(it.first, it.second) }, "side_strip") { picked += it }
                }
            }
        }
        compose.onNodeWithTag("quick-hud-level").performClick()
        compose.onNodeWithTag("quick-hud-level:side_strip").assertIsSelected()
        compose.onNodeWithTag("quick-hud-level:strip").performClick()
        assertEquals(listOf("strip"), picked)
    }

    @Test fun `a touch opens the options and picks one`() {
        show(controller = false)
        assertEquals(false, there("quick-one:b"))
        compose.onNodeWithTag("quick-one").performClick()
        compose.onNodeWithTag("quick-one:a").assertIsSelected()
        compose.onNodeWithTag("quick-one:b").performClick()
        assertEquals(listOf("one=b"), picked)
        assertEquals(false, there("quick-one:b"))
        compose.onNodeWithTag("quick-one").performClick()
        compose.onNodeWithTag("quick-two").performClick()
        assertEquals("only one list is open", listOf(false, true), listOf("quick-one:b", "quick-two:b").map(::there))
    }

    @Test fun `the controller goes in and out of the options without closing the panel`() {
        show(controller = true)
        compose.waitForIdle()
        compose.onNodeWithTag("quick-one").assertIsFocused()
        press(KeyEvent.KEYCODE_BUTTON_A)
        compose.waitForIdle()
        compose.onNodeWithTag("quick-one:a").assertIsFocused()
        press(KeyEvent.KEYCODE_BUTTON_B)
        compose.waitForIdle()
        assertEquals(false, there("quick-one:a"))
        assertEquals(0, closed)
        compose.onNodeWithTag("quick-one").assertIsFocused()
        press(KeyEvent.KEYCODE_BUTTON_B)
        assertEquals(1, closed)
    }

    private var stopped = 0

    private fun showLong() {
        compose.setContent {
            DroidDeckTheme {
                QuickMenu(true, "Game", null, 60, 60, true, { closed++ }, onStop = { stopped++ }) {
                    QuickHeading("Heading")
                    for (i in 0 until 20) QuickToggle("row$i", Icons.Filled.Speed, "row $i", false, enabled = i > 0) {}
                }
            }
        }
        compose.waitForIdle()
    }

    private fun move(code: Int) { press(code); compose.waitForIdle() }

    @Test fun `the numbers stay in sight at the end of the list and Close game is above its first row`() {
        showLong()
        compose.onNodeWithTag("quick-row1").assertIsFocused()
        repeat(18) { move(KeyEvent.KEYCODE_DPAD_DOWN) }
        compose.onNodeWithTag("quick-row19").assertIsFocused().assertIsDisplayed()
        compose.onNodeWithTag("quick-stats").assertIsDisplayed()
        for (i in 0 until 18) {
            move(KeyEvent.KEYCODE_DPAD_UP)
            compose.onNodeWithTag("quick-row${18 - i}").assertIsFocused().assertIsDisplayed()
        }
        compose.onNodeWithText("HEADING").assertIsDisplayed()
        move(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithTag("quick-close-game").assertIsFocused()
        move(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithTag("quick-row1").assertIsFocused()
    }

    @Test fun `closing the game takes two presses and leaving the button takes the question back`() {
        showLong()
        move(KeyEvent.KEYCODE_DPAD_UP)
        compose.mainClock.autoAdvance = false
        press(KeyEvent.KEYCODE_BUTTON_A)
        compose.mainClock.advanceTimeBy(100)
        press(KeyEvent.KEYCODE_BUTTON_A)
        compose.mainClock.advanceTimeBy(100)
        assertEquals("a double press does not close it", 0, stopped)
        compose.mainClock.autoAdvance = true
        move(KeyEvent.KEYCODE_DPAD_DOWN)
        move(KeyEvent.KEYCODE_DPAD_UP)
        move(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(0, stopped)
        move(KeyEvent.KEYCODE_BUTTON_B)
        assertEquals("B takes the question back first", 0, closed)
        move(KeyEvent.KEYCODE_BUTTON_A)
        compose.mainClock.advanceTimeBy(500)
        move(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(1, stopped)
    }
}
