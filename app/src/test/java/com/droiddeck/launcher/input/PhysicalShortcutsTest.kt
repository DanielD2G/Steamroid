package com.droiddeck.launcher.input

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.InputDeviceBuilder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, shadows = [RegisteredKeyEvent::class])
class PhysicalShortcutsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val router = PhysicalShortcutRouter()
    private var opened = 0
    private lateinit var pad: InputDevice

    @Before fun setUp() {
        ControllerPrefs.prefs(context).edit().clear().commit()
        pad = device(10, "retroid")
    }

    @Test fun defaultsDoNotInterceptAnyButton() {
        assertTrue(PhysicalShortcuts.read(context).isEmpty())
        for (code in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_MODE,
                KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_1)) {
            assertFalse(route(key(code)))
            assertFalse(route(key(code, KeyEvent.ACTION_UP)))
        }
        assertEquals(0, opened)
    }

    @Test fun assignmentPersistsAndConsumesTheWholePressWithoutRepeating() {
        assign(key())
        assertEquals(listOf(button(key())), PhysicalShortcuts.read(context))
        assertTrue(route(key()))
        assertTrue(route(key(repeat = 1)))
        assertTrue(route(key(repeat = 2)))
        assertTrue(route(key(action = KeyEvent.ACTION_UP)))
        assertEquals(1, opened)
        assertFalse(route(key(action = KeyEvent.ACTION_UP)))
    }

    @Test fun releaseIsConsumedEvenIfAnActionChangedTheRoutingContextOrSettings() {
        assign(key())
        assertTrue(route(key()))
        router.buttons = emptyList()
        assertTrue(route(key(action = KeyEvent.ACTION_UP), enabled = false))
        assertEquals(1, opened)
    }

    @Test fun aRepeatedDownWithoutAnInitialPressDoesNotTriggerAnAction() {
        assign(key())
        assertTrue(route(key(repeat = 1)))
        assertTrue(route(key(action = KeyEvent.ACTION_UP)))
        assertEquals(0, opened)
    }

    @Test fun disabledMappedConfirmLeavesTheWholePressForDrawerNavigation() {
        assign(key(KeyEvent.KEYCODE_BUTTON_A))
        assertFalse(route(key(KeyEvent.KEYCODE_BUTTON_A), enabled = false))
        assertFalse(route(key(KeyEvent.KEYCODE_BUTTON_A, repeat = 1), enabled = false))
        assertFalse(route(key(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.ACTION_UP), enabled = false))
        assertEquals(0, opened)
    }

    @Test fun mappedConfirmOpeningTheDrawerConsumesItsReleaseWithoutStayingHeld() {
        assign(key(KeyEvent.KEYCODE_BUTTON_A))
        assertTrue(route(key(KeyEvent.KEYCODE_BUTTON_A)))
        assertTrue(route(key(KeyEvent.KEYCODE_BUTTON_A, repeat = 1), enabled = false))
        assertTrue(route(key(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.ACTION_UP), enabled = false))
        assertFalse(route(key(KeyEvent.KEYCODE_BUTTON_A), enabled = false))
        assertFalse(route(key(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.ACTION_UP), enabled = false))
        assertTrue(route(key(KeyEvent.KEYCODE_BUTTON_A)))
        assertTrue(route(key(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.ACTION_UP)))
        assertEquals(2, opened)
    }

    @Test fun aResumePressKeepsItsRepeatsAndReleaseInTheResumePath() {
        assign(key())
        assertFalse(route(key(), enabled = false))
        assertFalse(route(key(repeat = 1), enabled = false))
        assertFalse(route(key(action = KeyEvent.ACTION_UP), enabled = false))
        assertEquals(0, opened)
        assertTrue(route(key()))
        assertEquals(1, opened)
    }

    @Test fun deviceIdentitySurvivesReconnectionButDoesNotMatchAnUnrelatedController() {
        assign(key())
        assertFalse(route(key(device = device(11, "other"))))
        val reconnected = device(12, "retroid")
        assertTrue(route(key(device = reconnected)))
        assertEquals(1, opened)
    }

    @Test fun virtualAndSystemKeysCannotBeAssigned() {
        val virtual = device(-1, "virtual")
        assertNull(PhysicalShortcuts.button(key(device = virtual)))
        for (code in listOf(KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_APP_SWITCH,
                KeyEvent.KEYCODE_SLEEP, KeyEvent.KEYCODE_WAKEUP, KeyEvent.KEYCODE_VOLUME_UP,
                KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE)) {
            assertNull(PhysicalShortcuts.button(key(code)))
        }
        assertNull(PhysicalShortcuts.button(key(KeyEvent.KEYCODE_UNKNOWN, scan = 0)))
        assertNotNull(PhysicalShortcuts.button(key(KeyEvent.KEYCODE_UNKNOWN, scan = 700)))
    }

    @Test fun drawerDirectionalKeysRemainAvailableForNavigation() {
        for (code in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) {
            assertTrue(PhysicalShortcuts.isDrawerNavigationKey(key(code)))
        }
        assertFalse(PhysicalShortcuts.isDrawerNavigationKey(key(KeyEvent.KEYCODE_BUTTON_A)))
    }

    @Test fun disconnectAndPauseClearHeldButtons() {
        assign(key())
        assertTrue(route(key()))
        router.onDeviceRemoved(pad.id)
        assertFalse(route(key(action = KeyEvent.ACTION_UP)))
        assertTrue(route(key()))
        router.clear()
        assertFalse(route(key(action = KeyEvent.ACTION_UP)))
        assertTrue(route(key()))
        assertEquals(3, opened)
    }

    @Test fun malformedPreferencesDoNotCrashInputDispatch() {
        ControllerPrefs.prefs(context).edit().putString("physicalShortcuts", "invalid").commit()
        assertTrue(PhysicalShortcuts.read(context).isEmpty())
    }

    @Test fun eachControllerKeepsOneButton() {
        val second = device(11, "bluetooth")
        assign(key())
        assign(key(device = second))
        assign(key(KeyEvent.KEYCODE_BUTTON_2))
        assertEquals(listOf(button(key(device = second)), button(key(KeyEvent.KEYCODE_BUTTON_2))), PhysicalShortcuts.read(context))
        assertFalse(route(key()))
        assertFalse("another key of the same code", route(key(KeyEvent.KEYCODE_BUTTON_2, scan = 701)))
        PhysicalShortcuts.remove(context, button(key(device = second)))
        assertEquals(listOf(button(key(KeyEvent.KEYCODE_BUTTON_2))), PhysicalShortcuts.read(context))
        PhysicalShortcuts.restoreDefault(context)
        assertTrue(PhysicalShortcuts.read(context).isEmpty())
    }

    @Test fun onlyTheMenusButtonIsReadFromWhatEarlierVersionsSaved() {
        assign(key())
        val saved = JSONArray(ControllerPrefs.prefs(context).getString("physicalShortcuts", null)).getJSONObject(0)
        val old = JSONArray().put(JSONObject(saved.toString()).put("action", "STEAM").put("keyCode", KeyEvent.KEYCODE_BUTTON_2))
            .put(JSONObject().put("action", "DROIDDECK")).put("not an object").put(saved)
        ControllerPrefs.prefs(context).edit().putString("physicalShortcuts", old.toString()).commit()
        assertEquals(listOf(button(key())), PhysicalShortcuts.read(context))
    }

    @Test fun buttonSummaryKeepsTechnicalDetailsSeparate() {
        val select = button(key(KeyEvent.KEYCODE_BUTTON_SELECT, scan = 314))
        val androidName = KeyEvent.keyCodeToString(KeyEvent.KEYCODE_BUTTON_SELECT)
        assertEquals(androidName.removePrefix("KEYCODE_").removePrefix("BUTTON_"), select.label)
        assertFalse(select.label.contains("(314)"))
    }

    private fun assign(event: KeyEvent) {
        PhysicalShortcuts.assign(context, button(event))
        router.buttons = PhysicalShortcuts.read(context)
    }

    private fun button(event: KeyEvent) = requireNotNull(PhysicalShortcuts.button(event))

    private fun route(event: KeyEvent, enabled: Boolean = true) = router.onKey(event, enabled) { opened++ }

    private fun key(code: Int = KeyEvent.KEYCODE_BUTTON_1, action: Int = KeyEvent.ACTION_DOWN,
        repeat: Int = 0, scan: Int = 700, device: InputDevice = pad): KeyEvent =
        KeyEvent(100L, 100L, action, code, repeat, 0, device.id, scan, 0, device.sources)

    private fun device(id: Int, descriptor: String, sources: Int = InputDevice.SOURCE_GAMEPAD,
        type: Int = InputDevice.KEYBOARD_TYPE_NONE): InputDevice {
        val device = InputDeviceBuilder.newBuilder().setId(id).setName("Test $descriptor")
            .setDescriptor(descriptor).setSources(sources).setKeyboardType(type)
            .setKeyCharacterMap(KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)).build()
        shadowOf(context.getSystemService(InputManager::class.java)).addInputDevice(device)
        return device
    }
}
