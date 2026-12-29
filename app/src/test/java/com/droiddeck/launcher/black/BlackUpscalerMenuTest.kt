package com.droiddeck.launcher.black

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.droiddeck.launcher.R
import com.droiddeck.launcher.session.GameSettings
import com.droiddeck.launcher.ui.DroidDeckTheme
import com.droiddeck.launcher.ui.createRobolectricComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w960dp-h600dp-land")
class BlackUpscalerMenuTest {
    @get:Rule val compose = createRobolectricComposeRule()
    private val context get() = RuntimeEnvironment.getApplication()
    private val toggle get() = compose.onNodeWithTag("quick-game-upscaler")
    private var upscaler by mutableStateOf<GameUpscaler?>(null)
    private val on get() = hasStateDescription(context.getString(R.string.widgets_on))
    private val off get() = hasStateDescription(context.getString(R.string.widgets_off))

    private fun show(canReplace: Boolean = true) {
        val game = GameSettings(context, "7")
        var saved by mutableStateOf(GameSettings.replacesUpscaler(context, "7"))
        compose.setContent {
            DroidDeckTheme {
                BlackMenu(true, "Game", null, Running(60, 60, null, upscaler), 0, true, true, "minimal", null, saved,
                    canReplace = canReplace, onUpscaler = { saved = it; game.replacesUpscaler = it })
            }
        }
    }

    private fun detect(state: GameUpscaler.State) = compose.runOnIdle {
        upscaler = GameUpscaler(GameUpscaler.Library.XESS, state, 1130 to 636, 1920 to 1080)
    }

    @Test fun anInheritedChoiceCanBeTurnedOffBeforeTheGameReportsAnUpscaler() {
        GameSettings(context, null).replacesUpscaler = true
        show()
        compose.onNodeWithText(context.getString(R.string.upscaler_waiting)).assertExists()
        toggle.assert(on).assertIsEnabled().performClick()
        toggle.assert(off).assertIsNotEnabled()
        compose.onNodeWithText(context.getString(R.string.upscaler_none)).assertExists()
        assertEquals(false, GameSettings(context, "7").replacesUpscaler)
        assertEquals(true, GameSettings(context, null).replacesUpscaler)
    }

    @Test fun anOlderBlackCanClearASavedChoiceWithoutWaitingForAnUpscaler() {
        GameSettings(context, "7").replacesUpscaler = true
        show(canReplace = false)
        compose.onNodeWithText(context.getString(R.string.upscaler_unavailable)).assertExists()
        compose.onNodeWithText(context.getString(R.string.upscaler_waiting)).assertDoesNotExist()
        toggle.assert(on).assertIsEnabled().performClick()
        toggle.assertDoesNotExist()
        assertEquals(false, GameSettings(context, "7").replacesUpscaler)
    }

    @Test fun theSwitchFollowsThePreferenceEvenWhenTheGameStopsSendingUsableData() {
        show()
        toggle.assert(off).assertIsNotEnabled()
        for ((state, message) in listOf(GameUpscaler.State.NO_DEPTH to R.string.upscaler_no_depth,
            GameUpscaler.State.UNSUPPORTED to R.string.upscaler_unsupported)) {
            detect(GameUpscaler.State.OWN)
            toggle.assert(off).assertIsEnabled().performClick()
            detect(GameUpscaler.State.REPLACED)
            toggle.assert(on).assertIsEnabled()
            detect(state)
            compose.onNodeWithText(context.getString(message, "XeSS"), substring = true).assertExists()
            toggle.assert(on).assertIsEnabled().performClick()
            toggle.assert(off).assertIsNotEnabled()
        }
    }
}
