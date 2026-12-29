package com.droiddeck.launcher.black

import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import com.droiddeck.launcher.session.GameLaunch
import com.droiddeck.launcher.session.LaunchTimes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.time.Duration
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class BlackLoadingTest {
    @Test fun `black frames stay covered until something is drawn`() {
        assertFalse(BlackLoading.shows(picture = 0, presenting = -1))
        assertFalse(BlackLoading.shows(picture = 0, presenting = 20_000))
        assertTrue(BlackLoading.shows(picture = 1, presenting = 200))
    }

    @Test fun `a game that stays black is shown in the end`() = assertTrue(BlackLoading.shows(picture = 0, presenting = 45_000))

    @Test fun `a display library that cannot tell shows the first frame, not before it`() {
        assertFalse(BlackLoading.shows(picture = -1, presenting = -1))
        assertTrue(BlackLoading.shows(picture = -1, presenting = 0))
    }

    @Test fun `progress follows the usual time and never ends by itself`() {
        assertEquals(-1, LaunchTimes.percent(500, 0))
        assertEquals(50, LaunchTimes.percent(5_000, 10_000))
        val all = (0..100_000L step 100).map { LaunchTimes.percent(it, 10_000) }
        assertEquals(all.sorted(), all)
        assertTrue(all.last() in 95..99)
    }

    @Test fun `a time is remembered for each game and stage`() {
        val times = LaunchTimes(RuntimeEnvironment.getApplication())
        times.learn("10", GameLaunch.Stage.LOADING, 8_000)
        times.learn("10", GameLaunch.Stage.LOADING, 4_000)
        assertEquals(6_000, times.usual("10", GameLaunch.Stage.LOADING))
        assertEquals(0, times.usual("10", GameLaunch.Stage.STARTING))
        assertEquals(0, times.usual("20", GameLaunch.Stage.LOADING))
    }

    @Test fun `the screen covers the game from its start to its first picture`() {
        // The animations never end, and by default Robolectric runs their frames without moving its clock.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        var picture = 0
        var frames = 0
        var shown = 0
        val loading = BlackLoading(activity.get(), object : BlackLoading.Screen {
            override fun picture() = picture
            override fun frames() = frames
        }, { shown++ }, {}, {}, {})
        val root = FrameLayout(activity.get())
        activity.get().setContentView(root)
        loading.attach(root)
        fun pass() = ShadowLooper.idleMainLooper(200, TimeUnit.MILLISECONDS)

        val game = BlackHost.Game("10", "One", File("one.log"), true, "build").apply { held = true }
        loading.follow(game)
        pass()
        loading.connected()
        frames = 5
        pass()
        assertTrue(loading.covering)
        picture = 1
        pass()
        assertTrue("the cloud may still have a newer save", loading.covering)
        game.held = false
        pass()
        assertFalse(loading.covering)
        assertEquals(1, shown)
        activity.pause().stop().destroy()
    }
}
