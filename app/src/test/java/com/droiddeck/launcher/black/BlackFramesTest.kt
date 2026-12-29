package com.droiddeck.launcher.black

import android.view.Display
import com.droiddeck.launcher.hud.FrameStats
import com.droiddeck.launcher.hud.GamePicture
import com.droiddeck.launcher.session.PictureScaler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class BlackFramesTest {
    private class FakeScreen(val timed: Boolean = true) : BlackFrames.Screen {
        val shown = ArrayList<Long>()
        override fun pace(fps: Int, even: Boolean) = timed
        override fun count() = shown.size
        override fun latches(since: Int, times: LongArray): Int {
            if (!timed) return -1
            shown.drop(since).takeLast(times.size).forEachIndexed { i, at -> times[i] = at }
            return shown.size
        }
    }

    /** Shows a frame every [gapMs], looking every 8 ms, and returns what the HUD would have. */
    private fun play(screen: FakeScreen, gapMs: (Int) -> Long, looks: Int = 700): FrameStats {
        var now = 1_000_000_000L
        val stats = FrameStats()
        val frames = BlackFrames(screen) { now }
        var next = now + 1_000_000
        repeat(looks) {
            while (next <= now) {
                screen.shown += next
                next += gapMs(screen.shown.size) * 1_000_000
            }
            frames.poll(stats)
            now += 8_000_000
        }
        return stats
    }

    @Test fun `the HUD gets the game's own rate and frame times`() {
        val stats = play(FakeScreen(), { if (it % 2 == 0) 10 else 30 })
        assertEquals(50f, stats.fps, 1f)
        assertEquals(30f, stats.graphMaxMs(), 0.1f)
        assertEquals(10f, stats.graphMinMs(), 0.1f)
    }

    @Test fun `the upscaler of a game is read as Black sends it`() {
        assertEquals(GameUpscaler(GameUpscaler.Library.XESS, GameUpscaler.State.REPLACED, 853 to 533, 1280 to 800), GameUpscaler.of(intArrayOf(1, 1, 853, 533, 1280, 800)))
        assertFalse(GameUpscaler.of(intArrayOf(2, 2, 853, 533, 1280, 800))!!.replaceable)
        assertEquals(listOf(null, null, null), listOf(0 to 0, 3 to 0, 1 to 4).map { (library, state) -> GameUpscaler.of(intArrayOf(library, state, 1, 1, 1, 1)) })
        assertEquals(null, BlackFrames(FakeScreen()).upscaler)
    }

    @Test fun `a library that only counts frames still gives the rate`() {
        assertEquals(50f, play(FakeScreen(timed = false), { 20 }).fps, 3f)
    }

    @Test fun `frames shown while nobody looked are not one long frame`() {
        val screen = FakeScreen()
        var now = 1_000_000_000L
        val stats = FrameStats()
        val frames = BlackFrames(screen) { now }
        frames.poll(stats)
        now += 5_000_000_000L
        repeat(300) { screen.shown += now - it }
        assertFalse(frames.poll(stats))
        now += 16_000_000L
        screen.shown += now
        assertTrue(frames.poll(stats))
        assertEquals(1L, stats.count)
    }

    @Test fun `the panel learns what is done to the picture`() {
        val screen = object : BlackFrames.Screen {
            var known = false
            override fun pace(fps: Int, even: Boolean) = true
            override fun latches(since: Int, times: LongArray) = 0
            override fun count() = 0
            override fun pictureInfo(into: LongArray): Boolean {
                if (known) longArrayOf(1520, 952, 3040, 1904, 1, 1, 90, 2_500_000, 20_000_000).copyInto(into)
                return known
            }
        }
        val frames = BlackFrames(screen)
        assertEquals(null, frames.picture)
        screen.known = true
        assertEquals(GamePicture(1520 to 952, 3040 to 1904, PictureScaler.FSR1, GamePicture.Frames.ON, 90, 2_500_000, 20_000_000), frames.picture)
    }

    @Test fun `generated pictures are counted over the last second`() {
        val rate = GeneratedRate()
        var last = 0
        for (tenth in 0..50) last = rate.add(tenth * 100_000_000L, if (tenth < 20) 0 else (tenth - 20) * 6)
        assertEquals(60, last)
    }

    @Test fun `a restarted generator never subtracts frames`() {
        val rate = GeneratedRate()
        rate.add(0, 100)
        assertEquals(60, rate.add(1_001_000_000L, 160))
        assertEquals(0, rate.add(1_100_000_000L, 0))
        assertEquals(0, rate.add(9_100_000_000L, 500))
    }

    private fun mode(id: Int, hz: Float): Display.Mode =
        ShadowDisplayManager.ModeBuilder.modeBuilder(id).setWidth(3200).setHeight(2136).setRefreshRate(hz).build()

    @Test fun `the display mode suits the limit`() {
        val modes = listOf(60f, 90f, 120f, 144f, 165f).mapIndexed { i, hz -> mode(i + 1, hz) }.toTypedArray()
        fun hz(limit: Int, requested: Int = 0) = blackDisplayMode(modes, modes[4], limit, requested).refreshRate
        assertEquals(120f, hz(60), 0f)
        assertEquals(120f, hz(40), 0f)
        assertEquals(90f, hz(45), 0f)
        assertEquals(144f, hz(72), 0f)
        assertEquals(165f, hz(55), 0f)
        assertEquals("no even multiple", 165f, hz(50), 0f)
        assertEquals("no limit", 165f, hz(0), 0f)
        assertEquals("Black's own request", 90f, hz(0, 72 + 10), 0f)
        fun doubled(limit: Int) = blackDisplayMode(modes, modes[4], limit, 72, generate = true).refreshRate
        assertEquals("two pictures for each frame", listOf(120f, 90f, 120f, 144f, 165f, 165f), listOf(30, 45, 60, 72, 90, 0).map(::doubled))
        assertEquals("the limit wins over Black's request", 120f, hz(60, 90), 0f)
    }
}
