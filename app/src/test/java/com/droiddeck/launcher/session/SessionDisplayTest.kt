package com.droiddeck.launcher.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionDisplayTest {
    @Test fun nativeSteamCanFillEitherDuoDisplayWithoutForcingSixteenByNine() {
        assertEquals(1920 to 1080, SessionDisplay.resolveChoice(1080 to 1920, SessionDisplay.MATCH_SCREEN))
        assertEquals(1280 to 960, SessionDisplay.resolveChoice(960 to 1280, SessionDisplay.MATCH_SCREEN))
        assertEquals(1240 to 1080, SessionDisplay.resolveChoice(1080 to 1240, SessionDisplay.MATCH_SCREEN))
    }

    @Test fun fixedSizesAndMatchScreenResolveWithoutAnyAspectSetting() {
        assertEquals(1280 to 720, SessionDisplay.resolveChoice(1440 to 1080, "1280x720"))
        assertEquals(1600 to 900, SessionDisplay.resolveChoice(1280 to 720, "1600x900"))
        assertEquals(1440 to 1080, SessionDisplay.resolveChoice(1080 to 1440, SessionDisplay.MATCH_SCREEN))
        assertEquals(2400 to 1080, SessionDisplay.resolveChoice(1080 to 2400, SessionDisplay.MATCH_SCREEN))
    }

    @Test fun aTypedScaleTakesEitherSeparatorAndOnlyWhatMakesThePictureSmaller() {
        assertEquals(1.5f, SessionDisplay.parseScale("1.5"))
        assertEquals(1.5f, SessionDisplay.parseScale("1,5"))
        assertEquals(2.3f, SessionDisplay.parseScale("2.26"))
        for (text in listOf("1", "0.5", "-2", "", "x", "1000")) assertNull(text, SessionDisplay.parseScale(text))
    }

    @Test fun aScaleIsKeptAsAChoiceAndReadBack() {
        for (scale in listOf(1.5f, 2f, 2.3f)) assertEquals(scale, SessionDisplay.scale(SessionDisplay.scaled(scale)))
        assertNull(SessionDisplay.scale(SessionDisplay.MATCH_SCREEN))
        assertEquals(1520 to 952, SessionDisplay.resolveChoice(1904 to 3040, SessionDisplay.scaled(2f)))
    }
}
