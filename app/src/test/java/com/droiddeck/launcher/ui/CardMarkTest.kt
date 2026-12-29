package com.droiddeck.launcher.ui

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class CardMarkTest {
    private val card = Rect(400f, 100f, 500f, 140f)

    @Test fun aCardMarkIsTakenOnceAndOnlyForItsGame() {
        StoresMotion.markCard(CardMark("gog:1", card, 10f, null))
        assertNull(StoresMotion.takeCard("gog:2"))
        StoresMotion.markCard(CardMark("gog:1", card, 10f, null))
        assertNotNull(StoresMotion.takeCard("gog:1"))
        assertNull(StoresMotion.takeCard("gog:1"))
    }
}
