package com.droiddeck.launcher.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-port", application = android.app.Application::class)
class GameTabBarTest {
    @get:Rule val compose = createRobolectricComposeRule()

    @Test fun narrowGameDetailsKeepEachTabInTheStrip() {
        compose.setContent {
            DroidDeckTheme {
                Box(Modifier.width(320.dp)) {
                    var selected by remember { mutableIntStateOf(0) }
                    GameTabBar(listOf("About", "Launch", "Install"), selected, { selected = it })
                }
            }
        }
        compose.onNodeWithTag("tab-menu").assertDoesNotExist()
        for (index in 0..2) {
            compose.onNodeWithTag("tab-$index").assertIsDisplayed().performClick().assertIsSelected()
        }
    }

    @Test fun theControllerComesInAtTheOpenTab() {
        compose.setContent {
            DroidDeckTheme {
                val input = LocalInputModeManager.current
                val play = remember { FocusRequester() }
                val tabs = remember { List(3) { FocusRequester() } }
                Column {
                    Box(Modifier.size(80.dp, 40.dp).testTag("play").focusRequester(play).focusable())
                    GameTabBar(listOf("About", "Settings", "Install"), 1, {}, focusRequesters = tabs)
                }
                LaunchedEffect(Unit) { input.requestInputMode(InputMode.Keyboard); play.requestFocus() }
                move = LocalFocusManager.current
                direct = { tabs[2].requestFocus() }
            }
        }
        compose.onNodeWithTag("play").assertIsFocused()
        compose.runOnIdle { move.moveFocus(FocusDirection.Down) }
        compose.onNodeWithTag("tab-1").assertIsFocused()
        compose.runOnIdle { move.moveFocus(FocusDirection.Up); direct() }
        compose.onNodeWithTag("tab-2").assertIsFocused()
    }

    private lateinit var move: androidx.compose.ui.focus.FocusManager
    private lateinit var direct: () -> Unit
}
