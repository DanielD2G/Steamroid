package com.droiddeck.launcher.ui

import androidx.compose.foundation.ScrollState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class GamePageScrollTest {
    private fun page(at: Int) = GamePageScroll(ScrollState(at), bar = 100f, margin = 10f).apply {
        tabsAt = 600f
        tabsHeight = 60
        titleEnd = 400f
    }

    private fun GamePageScroll.bring(part: GamePageScroll.Part, offset: Float, size: Float = 50f): Float {
        this.part = part
        return calculateScrollDistance(offset, size, 800f)
    }

    @Test fun `the header is always shown whole`() {
        assertEquals("already at the top", 0f, page(0).bring(GamePageScroll.Part.HEADER, 450f), 0f)
        assertEquals("comes back from a panel", -500f, page(500).bring(GamePageScroll.Part.HEADER, -50f))
    }

    @Test fun `a header taller than half the screen comes back in two steps`() {
        assertEquals("half of it with the tabs", -250f, page(500).bring(GamePageScroll.Part.TABS, 100f))
        assertEquals("then they do not move the page", 0f, page(250).bring(GamePageScroll.Part.TABS, 350f))
        assertEquals("on a tall screen they never do", 0f, page(500).apply { part = GamePageScroll.Part.TABS }.calculateScrollDistance(100f, 50f, 1200f))
    }

    @Test fun `a panel's row takes the tabs to the bar and stays under them`() {
        assertEquals("the tabs pin", 500f, page(0).bring(GamePageScroll.Part.PANEL, 700f))
        assertEquals("a row under the tabs comes out, with more above it", -380f, page(1200).bring(GamePageScroll.Part.PANEL, 100f))
        assertEquals("the first rows stop where the tabs pin", -200f, page(700).bring(GamePageScroll.Part.PANEL, 100f))
        assertEquals("a row in the middle does not move the page", 0f, page(700).bring(GamePageScroll.Part.PANEL, 500f))
        assertEquals("a row below comes up, with more under it", 215f, page(700).bring(GamePageScroll.Part.PANEL, 800f))
    }

    @Test fun `the tabs stay at the bar and the name follows the logo`() {
        assertEquals(listOf(0, 0, 200), listOf(0, 500, 700).map { page(it).tabsShift() })
        assertEquals(listOf(0f, 0f, 0.5f, 1f, 1f), listOf(0, 260, 280, 300, 700).map { page(it).titleGone(40f) })
    }
}
