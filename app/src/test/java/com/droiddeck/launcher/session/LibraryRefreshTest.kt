package com.droiddeck.launcher.session

import android.app.Activity
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LibraryRefreshTest {
    private val window = Robolectric.buildActivity(Activity::class.java).setup().get().window
    private val display = window.decorView.display
    private val library = LibraryRefresh(window)
    private val request get() = window.attributes.preferredDisplayModeId
    private fun mode(id: Int, hz: Float, width: Int = 1904) =
        ShadowDisplayManager.ModeBuilder.modeBuilder(id).setWidth(width).setHeight(3040).setRefreshRate(hz).build()

    @Test fun restoreOnceAfterGameEvenIfItResumedFromHome() {
        val original = mode(7, 120f)
        val game = mode(display.mode.modeId, 90f)
        ShadowDisplayManager.setSupportedModes(display.displayId, game, original)
        library.focus(true)
        assertEquals(0, request)
        library.focus(false)
        LibraryRefresh.beforeGameMode(display.displayId, original)
        LibraryRefresh.beforeGameMode(display.displayId, game)
        assertEquals(0, request)
        library.focus(true)
        assertEquals(7, request)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertEquals(0, request)
        library.focus(true)
        assertEquals(0, request)
    }

    @Test fun aNewGameDoesNotHaveToWaitForTheLibraryToLetGo() {
        val original = mode(8, 75f)
        ShadowDisplayManager.setSupportedModes(display.displayId, mode(display.mode.modeId, 165f), original)
        LibraryRefresh.beforeGameMode(display.displayId, original)
        library.focus(true)
        assertEquals(8, request)
        library.focus(false)
        assertEquals(0, request)
        window.attributes = window.attributes.apply { preferredDisplayModeId = 3 }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertEquals(3, request)
    }

    @Test fun recreationDuringTheTransitionRetriesOnTheNewWindow() {
        val original = mode(7, 120f)
        ShadowDisplayManager.setSupportedModes(display.displayId, mode(display.mode.modeId, 165f), original)
        LibraryRefresh.beforeGameMode(display.displayId, original)
        library.focus(true)
        assertEquals(7, request)
        library.focus(false)
        assertEquals(0, request)
        val next = Robolectric.buildActivity(Activity::class.java).setup().get().window
        LibraryRefresh(next).focus(true)
        assertEquals(7, next.attributes.preferredDisplayModeId)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertEquals(0, next.attributes.preferredDisplayModeId)
    }

    @Test fun ignoreAnotherScreenOrChangedResolutionOrMissingMode() {
        val other = mode(9, 60f, 1080)
        val original = mode(7, 120f)
        ShadowDisplayManager.setSupportedModes(display.displayId, mode(display.mode.modeId, 165f), original, other)
        LibraryRefresh.beforeGameMode(display.displayId + 1, original)
        library.focus(true)
        assertEquals(0, request)
        for (old in listOf(other, mode(10, 144f))) {
            LibraryRefresh.beforeGameMode(display.displayId, old)
            library.focus(true)
            assertEquals(0, request)
        }
    }
}
