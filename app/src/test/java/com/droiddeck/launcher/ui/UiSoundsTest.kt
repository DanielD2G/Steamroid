package com.droiddeck.launcher.ui

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UiSoundsTest {
    @Test fun everySoundIsShortUnclippedAndEndsInSilence() {
        for (cue in UiSounds.Cue.entries) {
            val samples = UiSounds.render(cue)
            assertTrue("$cue is empty", samples.any { abs(it) > 0.01f })
            assertTrue("$cue clips", samples.all { abs(it) <= 1f })
            assertTrue("$cue is long", samples.size < UiSounds.RATE * 2)
            assertTrue("$cue clicks at its end", abs(samples.last()) < 0.02f)
        }
    }

    @Test fun theFileIsMonoSixteenBitPcm() {
        val wav = ByteBuffer.wrap(UiSounds.wav(FloatArray(100) { 0.5f })).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(44 + 200, wav.capacity())
        assertEquals(1, wav.getShort(22).toInt())
        assertEquals(UiSounds.RATE, wav.getInt(24))
        assertEquals(16, wav.getShort(34).toInt())
        assertEquals(200, wav.getInt(40))
    }
}
