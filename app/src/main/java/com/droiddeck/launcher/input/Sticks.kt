package com.droiddeck.launcher.input

import android.os.Build
import android.view.InputDevice
import android.view.MotionEvent
import kotlin.math.abs

/** Tells a controller's right stick from its triggers: Android names their axes differently by controller. */
object Sticks {
    fun fromController(event: MotionEvent): Boolean {
        val device = event.device ?: return false
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK) || virtual(device)) return false
        return device.supportsSource(InputDevice.SOURCE_GAMEPAD) ||
            (device.supportsSource(InputDevice.SOURCE_JOYSTICK) && !digitizer(device))
    }

    /** Whether the right stick is RX and RY rather than Z and RZ; null while that cannot be told yet. */
    fun rightIsRxRy(event: MotionEvent, device: InputDevice, known: MutableMap<Int, Boolean>): Boolean? {
        val source = event.source
        if (wiredXbox(device, source)) return true
        fun has(axis: Int) = device.getMotionRange(axis, source) != null
        val rxRy = has(MotionEvent.AXIS_RX) && has(MotionEvent.AXIS_RY)
        val zRz = has(MotionEvent.AXIS_Z) && has(MotionEvent.AXIS_RZ)
        if (!rxRy) return if (zRz) false else null
        if (!zRz) return true
        known[event.deviceId]?.let { return it }
        // Idle triggers sit at the start of their range, and an idle stick in the middle of it.
        val rxRyIsStick = idleTriggers(event, device, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ) &&
            idleStick(event, device, MotionEvent.AXIS_RX, MotionEvent.AXIS_RY)
        val zRzIsStick = idleTriggers(event, device, MotionEvent.AXIS_RX, MotionEvent.AXIS_RY) &&
            idleStick(event, device, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ)
        if (rxRyIsStick == zRzIsStick) return null
        known[event.deviceId] = rxRyIsStick
        return rxRyIsStick
    }

    private fun idleTriggers(event: MotionEvent, device: InputDevice, vararg axes: Int) = axes.all { axis ->
        val range = device.getMotionRange(axis, event.source)
        event.getAxisValue(axis) - range.min <= (range.max - range.min) * 0.02f
    }

    private fun idleStick(event: MotionEvent, device: InputDevice, vararg axes: Int) = axes.all { axis ->
        val range = device.getMotionRange(axis, event.source)
        val span = range.max - range.min
        span > 0f && abs(event.getAxisValue(axis) - (range.min + range.max) / 2f) / span <= 0.1f
    }

    private fun virtual(device: InputDevice): Boolean =
        // Xiaomi's own input device reports a gamepad too. scrcpy's pad is internal and says it is a wired Xbox 360 one.
        device.isVirtual || device.name.trim().lowercase().let { it.startsWith("uinput-") || it.startsWith("uinput_") || it == "ui-input-xiaomi" } ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !device.isExternal &&
            device.vendorId == 0x045e && device.productId == 0x028e && device.name == "Microsoft X-Box 360 Pad")

    /** Touch and pen digitizers can say they are joysticks too. */
    private fun digitizer(device: InputDevice) = device.supportsSource(InputDevice.SOURCE_TOUCHSCREEN) ||
        device.supportsSource(InputDevice.SOURCE_STYLUS) || device.supportsSource(InputDevice.SOURCE_BLUETOOTH_STYLUS)

    private fun wiredXbox(device: InputDevice, source: Int) =
        ((device.vendorId == 0x20d6 && device.productId == 0x2063) || (device.vendorId == 0x0e6f && device.productId == 0x02f0)) &&
            listOf(MotionEvent.AXIS_RX, MotionEvent.AXIS_RY, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ)
                .all { device.getMotionRange(it, source) != null }
}
