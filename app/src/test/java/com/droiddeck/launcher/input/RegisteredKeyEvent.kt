package com.droiddeck.launcher.input

import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowKeyEvent

/** A key whose device is the one registered under its id, as on Android; Robolectric's own has none. */
@Implements(KeyEvent::class)
class RegisteredKeyEvent : ShadowKeyEvent() {
    @RealObject private lateinit var event: KeyEvent
    @Implementation override fun getDevice(): InputDevice? = Shadow.directlyOn(event as InputEvent, InputEvent::class.java, "getDevice")
}
