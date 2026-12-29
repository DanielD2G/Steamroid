package com.droiddeck.launcher.input

import android.content.Context
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** The buttons that open the menu over a game, besides the guide button and Back: one for each controller. */
object PhysicalShortcuts {
    internal const val KEY = "physicalShortcuts"
    private const val TAG = "PhysicalShortcuts"
    /** Earlier versions also kept buttons for menus of Steam. */
    private const val MENU = "DROIDDECK"

    data class Button(
        val device: String,
        val name: String,
        val keyCode: Int,
        val scanCode: Int,
    ) {
        fun matches(event: KeyEvent): Boolean =
            event.device?.let { device == identity(it) } == true &&
                keyCode == event.keyCode && scanCode == event.scanCode

        fun sameInput(other: Button): Boolean =
            device == other.device && keyCode == other.keyCode && scanCode == other.scanCode

        val label: String
            get() = KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_").removePrefix("BUTTON_")
    }

    private fun identity(device: InputDevice): String =
        "${device.vendorId}:${device.productId}:${device.descriptor.ifBlank { device.name }}"

    fun isVolumeKey(event: KeyEvent): Boolean = when (event.keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> true
        else -> false
    }

    fun isDrawerNavigationKey(event: KeyEvent): Boolean = when (event.keyCode) {
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
        else -> false
    }

    fun button(event: KeyEvent): Button? {
        val device = event.device ?: return null
        if (device.isVirtual || isVolumeKey(event)) return null
        when (event.keyCode) {
            KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_SLEEP,
            KeyEvent.KEYCODE_WAKEUP, KeyEvent.KEYCODE_APP_SWITCH -> return null
        }
        if (event.keyCode == KeyEvent.KEYCODE_UNKNOWN && event.scanCode <= 0) return null
        return Button(identity(device), device.name, event.keyCode, event.scanCode)
    }

    fun read(context: Context): List<Button> {
        val raw = ControllerPrefs.prefs(context).getString(KEY, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::parse) }.distinctBy { Triple(it.device, it.keyCode, it.scanCode) }
        } catch (e: JSONException) {
            Log.w(TAG, "Could not read the menu buttons", e)
            emptyList()
        }
    }

    private fun parse(entry: JSONObject): Button? {
        if (entry.optString("action") != MENU) return null
        val button = Button(entry.optString("device"), entry.optString("name"), entry.optInt("keyCode", -1), entry.optInt("scanCode", -1))
        return button.takeIf { it.device.isNotBlank() && it.keyCode >= 0 && it.scanCode >= 0 }
    }

    /** Replaces what the button's own controller had. */
    fun assign(context: Context, button: Button) = write(context, read(context).filterNot { it.device == button.device } + button)

    fun remove(context: Context, button: Button) = write(context, read(context) - button)

    fun restoreDefault(context: Context) = write(context, emptyList())

    private fun write(context: Context, buttons: List<Button>) {
        val array = JSONArray()
        buttons.forEach {
            array.put(JSONObject().put("device", it.device).put("name", it.name)
                .put("keyCode", it.keyCode).put("scanCode", it.scanCode).put("action", MENU))
        }
        ControllerPrefs.prefs(context).edit().putString(KEY, array.toString()).apply()
    }
}

class PhysicalShortcutRouter {
    var buttons: List<PhysicalShortcuts.Button> = emptyList()
    private data class Press(val device: Int, val keyCode: Int, val scanCode: Int)
    private val held = mutableSetOf<Press>()

    fun onKey(event: KeyEvent, enabled: Boolean, perform: () -> Unit): Boolean {
        val press = Press(event.deviceId, event.keyCode, event.scanCode)
        if (event.action == KeyEvent.ACTION_UP) return held.remove(press)
        if (event.action != KeyEvent.ACTION_DOWN) return false
        if (press in held) return true
        if (!enabled || buttons.isEmpty()) return false
        val button = PhysicalShortcuts.button(event) ?: return false
        if (buttons.none { it.sameInput(button) }) return false
        held.add(press)
        if (event.repeatCount == 0) perform()
        return true
    }

    fun onDeviceRemoved(deviceId: Int) {
        held.removeAll { it.device == deviceId }
    }

    fun clear() {
        held.clear()
    }
}
