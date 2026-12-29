package com.droiddeck.launcher.ui

import android.app.Application
import android.content.res.Configuration
import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import com.droiddeck.launcher.R
import com.droiddeck.launcher.input.RegisteredKeyEvent
import com.droiddeck.launcher.input.PhysicalShortcuts
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.InputDeviceBuilder
import org.robolectric.shadows.ShadowDialog
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w960dp-h640dp-land",
    shadows = [RegisteredKeyEvent::class])
class PhysicalShortcutsDialogTest {
    @get:Rule val compose = createRobolectricComposeRule()
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var device: InputDevice

    @Before fun setUp() {
        context.getSharedPreferences("controller", 0).edit().clear().commit()
        device = InputDeviceBuilder.newBuilder().setId(10).setName("Retroid extra buttons")
            .setDescriptor("retroid-extra").setSources(InputDevice.SOURCE_KEYBOARD)
            .setKeyboardType(InputDevice.KEYBOARD_TYPE_ALPHABETIC)
            .setKeyCharacterMap(KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)).build()
        shadowOf(context.getSystemService(InputManager::class.java)).addInputDevice(device)
    }

    @Test fun assignmentSavesAutomaticallyOnRelease() {
        var changes = 0
        compose.setContent { DroidDeckTheme { MenuButtonRow(onChanged = { changes++ }) } }
        assign()
        send(KeyEvent.KEYCODE_F1, KeyEvent.ACTION_DOWN)
        compose.onNodeWithText(context.getString(R.string.shortcuts_release)).assertExists()
        assertTrue(PhysicalShortcuts.read(context).isEmpty())
        send(KeyEvent.KEYCODE_F1, KeyEvent.ACTION_UP)
        compose.runOnIdle {
            assertEquals(KeyEvent.KEYCODE_F1, PhysicalShortcuts.read(context).single().keyCode)
            assertEquals(1, changes)
        }
    }

    @Test fun backCancelsCaptureWithoutSaving() {
        compose.setContent { DroidDeckTheme { MenuButtonRow() } }
        assign()
        send(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN)
        compose.onNodeWithTag("shortcuts-cancel").assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(PhysicalShortcuts.read(context).isEmpty())
        }
        compose.onNodeWithTag("menu-button").assertExists()
    }

    @Test fun controllerBCancelsCaptureWithoutSaving() {
        compose.setContent { DroidDeckTheme { MenuButtonRow() } }
        assign()
        send(KeyEvent.KEYCODE_BUTTON_B, KeyEvent.ACTION_DOWN)
        compose.onNodeWithTag("menu-button").assertExists()
        assertTrue(PhysicalShortcuts.read(context).isEmpty())
    }

    @Test fun theDefaultComesBack() {
        PhysicalShortcuts.assign(context, requireNotNull(PhysicalShortcuts.button(event(KeyEvent.KEYCODE_F1, KeyEvent.ACTION_DOWN))))
        compose.setContent { DroidDeckTheme { MenuButtonRow() } }
        assign()
        send(KeyEvent.KEYCODE_F3, KeyEvent.ACTION_DOWN)
        compose.onNodeWithTag("shortcuts-restore-default").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(PhysicalShortcuts.read(context).isEmpty()) }
        compose.onNodeWithTag("menu-button").assertTextContains(context.getString(R.string.input_shortcut_guide))
    }

    @Test fun retryRecoversFromAMissingReleaseWithoutSavingTheOldButton() {
        compose.setContent { DroidDeckTheme { MenuButtonRow() } }
        assign()
        send(KeyEvent.KEYCODE_F1, KeyEvent.ACTION_DOWN)
        compose.onNodeWithTag("shortcuts-retry").performScrollTo().performClick()
        send(KeyEvent.KEYCODE_F1, KeyEvent.ACTION_UP)
        send(KeyEvent.KEYCODE_F2, KeyEvent.ACTION_DOWN)
        send(KeyEvent.KEYCODE_F1, KeyEvent.ACTION_UP)
        send(KeyEvent.KEYCODE_F2, KeyEvent.ACTION_UP)
        val button = requireNotNull(PhysicalShortcuts.button(event(KeyEvent.KEYCODE_F2, KeyEvent.ACTION_DOWN)))
        compose.onNodeWithText("${button.label} · ${button.name}").assertExists()
        compose.runOnIdle { assertEquals(KeyEvent.KEYCODE_F2, PhysicalShortcuts.read(context).single().keyCode) }
    }

    @Test fun longControllerNameDoesNotSqueezeTheMenuLabelInANarrowDrawer() {
        val button = requireNotNull(PhysicalShortcuts.button(event(KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.ACTION_DOWN)))
            .copy(name = "Xbox Wireless Controller with a long device name")
        PhysicalShortcuts.assign(context, button)
        compose.setContent {
            DroidDeckTheme {
                Box(Modifier.width(360.dp)) { MenuButtonRow() }
            }
        }
        val control = compose.onNodeWithTag("menu-button").getUnclippedBoundsInRoot()
        val label = compose.onNodeWithText(context.getString(R.string.shortcuts_dd_menu)).getUnclippedBoundsInRoot()
        assertTrue(control.right - control.left < 200.dp)
        assertTrue("Menu label must not wrap vertically: $label", label.bottom - label.top <= 48.dp)
        compose.onNodeWithTag("menu-button").assertTextContains(button.label)
        compose.onNodeWithText("${button.label} · ${button.name}").assertExists()
    }

    @Test fun replacingSameActionsButtonSavesWithoutConfirmation() {
        val oldButton = requireNotNull(PhysicalShortcuts.button(event(KeyEvent.KEYCODE_F1, KeyEvent.ACTION_DOWN)))
        PhysicalShortcuts.assign(context, oldButton)
        compose.setContent { DroidDeckTheme { MenuButtonRow() } }
        assign()
        send(KeyEvent.KEYCODE_F2, KeyEvent.ACTION_DOWN)
        assertEquals(oldButton, PhysicalShortcuts.read(context).single())
        send(KeyEvent.KEYCODE_F2, KeyEvent.ACTION_UP)
        compose.runOnIdle { assertEquals(KeyEvent.KEYCODE_F2, PhysicalShortcuts.read(context).single().keyCode) }
    }

    @Test
    @Config(qualifiers = "de-rDE-w400dp-h850dp-port")
    fun narrowLargeTextKeepsTranslatedCaptureReachableAndSavesOnRelease() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.5f)) {
                DroidDeckTheme { MenuButtonRow() }
            }
        }
        assign()
        compose.onNodeWithText(context.getString(R.string.shortcuts_capture,
            context.getString(R.string.shortcuts_dd_menu))).assertExists()
        send(KeyEvent.KEYCODE_F1, KeyEvent.ACTION_DOWN)
        send(KeyEvent.KEYCODE_F1, KeyEvent.ACTION_UP)
        compose.runOnIdle { assertEquals(KeyEvent.KEYCODE_F1, PhysicalShortcuts.read(context).single().keyCode) }
    }

    @Test
    @Config(qualifiers = "ar-rEG-w400dp-h850dp-port")
    fun rightToLeftDialogKeepsCancelReachable() {
        compose.setContent { DroidDeckTheme { MenuButtonRow() } }
        assign()
        compose.onNodeWithTag("shortcuts-cancel").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("menu-button").assertExists()
    }

    @Test fun everySupportedLanguageHasALocalizedShortcutTitleAndValidFormatArguments() {
        val languages = mutableListOf<String>()
        context.resources.getXml(R.xml.locales_config).use { xml ->
            while (xml.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (xml.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && xml.name == "locale") {
                    languages.add(xml.getAttributeValue("http://schemas.android.com/apk/res/android", "name"))
                }
            }
        }
        val english = context.getString(R.string.shortcuts_title)
        for (language in languages) {
            val config = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
            val localized = context.createConfigurationContext(config)
            if (language != "en") assertNotEquals(language, english, localized.getString(R.string.shortcuts_title))
            assertTrue(localized.getString(R.string.shortcuts_capture, "ACTION").contains("ACTION"))
            val detected = localized.getString(R.string.shortcuts_detected, "DEVICE", "BUTTON")
            assertTrue(detected.contains("DEVICE"))
            assertTrue(detected.contains("BUTTON"))
        }
    }

    private fun assign() {
        compose.onNodeWithTag("menu-button").performClick()
    }

    private fun send(code: Int, action: Int) {
        compose.runOnIdle {
            assertTrue(ShadowDialog.getLatestDialog().window!!.callback.dispatchKeyEvent(event(code, action)))
        }
        compose.waitForIdle()
    }

    private fun event(code: Int, action: Int) =
        KeyEvent(100L, 100L, action, code, 0, 0, device.id, 700, 0, InputDevice.SOURCE_KEYBOARD)
}
