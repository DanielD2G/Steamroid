package com.droiddeck.launcher.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentControlsTest {
    @Test
    fun optionsMatchExactlyBeforePartly() {
        val labels = listOf("Off", "30 fps", "60 fps", "Offline")
        assertEquals(0, AgentSettings.optionIndex(labels, "off"))
        assertEquals(1, AgentSettings.optionIndex(labels, " 30 FPS "))
        assertEquals(2, AgentSettings.optionIndex(labels, "60"))
        assertNull(AgentSettings.optionIndex(labels, "fps"))
        assertNull(AgentSettings.optionIndex(labels, "90"))
    }

    @Test
    fun chipTextLosesItsMenuArrow() {
        assertEquals("Follow device rotation", AgentSettings.chipText(" Follow device rotation ▾"))
        assertEquals("30 fps", AgentSettings.chipText("30 fps"))
    }

    @Test
    fun switchValuesReadAsBooleans() {
        assertEquals(true, AgentSettings.switchValue("ON"))
        assertEquals(true, AgentSettings.switchValue("true"))
        assertEquals(false, AgentSettings.switchValue("0"))
        assertEquals(false, AgentSettings.switchValue("disabled"))
        assertNull(AgentSettings.switchValue("maybe"))
    }

    @Test
    fun aControlBelongsToTheLabelAboveItOnly() {
        assertTrue(AgentSettings.controlBelongs(100f, 140f, 110f))
        assertTrue(AgentSettings.controlBelongs(100f, 140f, 300f))
        assertFalse(AgentSettings.controlBelongs(100f, 140f, 500f))
    }
}
