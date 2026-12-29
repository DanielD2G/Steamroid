package com.droiddeck.launcher.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class GameSettingsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val general get() = GameSettings(context, null)
    private val game get() = GameSettings(context, "7")

    @Test fun `a game follows the general settings until it has its own`() {
        general.limit = 60
        general.even = false
        general.resolution = "720p"
        general.overlay = "full"
        assertEquals(listOf(60, false, "720p", "full"), effective())
        game.limit = 0
        game.even = true
        game.resolution = "1080p"
        game.overlay = GameSettings.OVERLAY_OFF
        assertEquals(listOf(0, true, "1080p", "off"), effective())
        assertEquals(60, GameSettings.limit(context, "8"))
        GameProfileManager.reset(context, "7")
        assertEquals(listOf(60, false, "720p", "full"), effective())
    }

    private fun effective() = listOf(GameSettings.limit(context, "7"), GameSettings.even(context, "7"), GameSettings.resolution(context, "7"), GameSettings.overlay(context, "7"))

    @Test fun `scaling and generated frames follow the general settings too`() {
        fun picture(): List<Any> = listOf(GameSettings.scaler(context, "7"), GameSettings.sharpness(context, "7"), GameSettings.frames(context, "7"))
        assertEquals(listOf(PictureScaler.ANDROID, 50, FrameEngine.OFF), picture())
        general.scaler = PictureScaler.GSR
        general.sharpness = 25
        general.frames = FrameEngine.ZEROFG
        assertEquals(listOf(PictureScaler.GSR, 25, FrameEngine.ZEROFG), picture())
        game.scaler = PictureScaler.ANDROID
        game.sharpness = 0
        game.frames = FrameEngine.OFF
        assertEquals(listOf(PictureScaler.ANDROID, 0, FrameEngine.OFF), picture())
        GameProfileManager.reset(context, "7")
        assertEquals(listOf(PictureScaler.GSR, 25, FrameEngine.ZEROFG), picture())
    }

    @Test fun `GSR 2 takes the place of an upscaler only where the player asked`() {
        game.replacesUpscaler = true
        assertEquals(listOf(true, false), listOf("7", "8").map { GameSettings.replacesUpscaler(context, it) })
        GameProfileManager.reset(context, "7")
        assertEquals(false, GameSettings.replacesUpscaler(context, "7"))
    }

    @Test fun `a game is shown as large as it fits`() {
        val panel = 3040 to 1904
        assertEquals(3040 to 1904, SessionDisplay.shown(panel, SessionDisplay.resolveChoice(panel, "follow/2")))
        assertEquals(3040 to 1710, SessionDisplay.shown(panel, 1920 to 1080))
        assertEquals(panel, SessionDisplay.shown(panel, SessionDisplay.resolveChoice(panel, SessionDisplay.MATCH_SCREEN)))
    }

    @Test fun `multipliers only change the render size while scaling is enabled`() {
        val panel = 3040 to 1904
        assertEquals(listOf("1280x720", "1600x900", "1920x1080", "2560x1440", "screen"), SessionDisplay.resolutionOptions(panel))
        general.scaler = PictureScaler.GSR
        general.multiplier = "follow/1.7"
        fun size() = SessionDisplay.resolveChoice(panel, GameSettings.resolution(context, "7"))
        assertEquals(1788 to 1120, size())
        game.resolution = "1920x1080"
        assertEquals(1920 to 1080, size())
        game.multiplier = "follow/2"
        assertEquals(1520 to 952, size())
        game.scaler = PictureScaler.ANDROID
        assertEquals(1920 to 1080, size())
        game.scaler = PictureScaler.FSR1
        assertEquals(1520 to 952, size())
        game.multiplier = null
        assertEquals(1788 to 1120, size())
        game.multiplier = GameSettings.AUTO
        assertEquals(1920 to 1080, size())
        game.clear()
        assertEquals(1788 to 1120, size())
    }

    @Test fun `scaling starts at Quality and gives the screen back when it goes off`() {
        val panel = 3040 to 1904
        fun size() = SessionDisplay.resolveChoice(panel, GameSettings.resolution(context, "7"))
        assertEquals(panel, size())
        game.scaler = PictureScaler.FSR1
        assertEquals(SessionDisplay.scaled(1.5f), GameSettings.quality(context, "7"))
        assertEquals(2026 to 1268, size())
        game.multiplier = "follow/3"
        assertEquals(1012 to 634, size())
        game.scaler = PictureScaler.ANDROID
        assertEquals(panel, size())
        assertNull(game.resolution)
        game.scaler = PictureScaler.GSR
        assertEquals("the quality chosen before comes back", 1012 to 634, size())
        game.scaler = null
        assertEquals(panel, size())
    }

    @Test fun `scaling starts from the game's own resolution when it is smaller than the screen`() {
        game.resolution = "1280x720"
        game.scaler = PictureScaler.FSR1
        assertEquals(GameSettings.AUTO, GameSettings.quality(context, "7"))
        assertEquals("1280x720", GameSettings.resolution(context, "7"))
        game.scaler = PictureScaler.ANDROID
        assertEquals("1280x720", GameSettings.resolution(context, "7"))
    }

    @Test fun `a scale saved as the resolution moves to the scaling`() {
        general.scaler = PictureScaler.GSR
        general.resolution = "follow/1.7"
        game.resolution = "follow/2"
        val off = GameSettings(context, "8")
        off.scaler = PictureScaler.ANDROID
        off.resolution = "follow/2"
        val fixed = GameSettings(context, "9")
        fixed.resolution = "1280x720"
        val before = listOf("7", "8", "9", "10").map { GameSettings.resolution(context, it) }
        repeat(2) {
            GameSettings.separateScales(context)
            assertEquals("no game starts at another size", before, listOf("7", "8", "9", "10").map { GameSettings.resolution(context, it) })
        }
        assertEquals(listOf(null, "follow/2"), listOf(game.resolution, game.multiplier))
        assertEquals("follow/2", off.resolution)
        assertEquals("1280x720", fixed.resolution)
        general.scaler = PictureScaler.ANDROID
        assertEquals(SessionDisplay.MATCH_SCREEN, GameSettings.resolution(context, "7"))
        assertEquals(SessionDisplay.MATCH_SCREEN, GameSettings.resolution(context, "10"))
    }

    @Test fun `limits saved by earlier versions still count`() {
        context.getSharedPreferences("session", 0).edit().putInt("fpsLimit.game.7", 45).putBoolean("evenFrames.game.7", false).commit()
        assertEquals(45, GameSettings.limit(context, "7"))
        assertEquals(false, GameSettings.even(context, "7"))
    }

    @Test fun `arguments are one line`() {
        game.arguments = "  -windowed\n-novid  "
        assertEquals("-windowed-novid", game.arguments)
        game.arguments = "   "
        assertNull(game.arguments)
    }

    @Test fun `resetting the app's settings reaches every game's`() {
        game.limit = 30
        game.overlay = "strip"
        game.arguments = "-x"
        val keys = context.getSharedPreferences("session", 0).all.keys.filter { ".game." in it }
        assertEquals(3, keys.size)
        assertTrue(keys.all(SettingsReset::isSessionSetting))
    }
}
