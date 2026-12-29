package com.droiddeck.launcher.session

import android.view.Display
import android.view.Window

/** Some displays keep the game's rate even after its window drops its mode request. */
internal class LibraryRefresh(private val window: Window) {
    companion object {
        // Both activities run on the main thread. Keep the first mode across game
        // re-entry, display callbacks and recreation of the library activity.
        private val previous = mutableMapOf<Int, Display.Mode>()

        @JvmStatic fun beforeGameMode(displayId: Int, mode: Display.Mode) {
            previous.putIfAbsent(displayId, mode)
        }
    }

    private var request: Pair<Int, Display.Mode>? = null
    private val release = Runnable {
        request?.let { (id, mode) -> previous.remove(id, mode) }
        clearRequest()
    }

    private fun clearRequest() {
        val mode = request?.second ?: return
        request = null
        window.decorView.removeCallbacks(release)
        val attrs = window.attributes
        if (attrs.preferredDisplayModeId == mode.modeId) {
            attrs.preferredDisplayModeId = 0
            window.attributes = attrs
        }
    }

    fun focus(active: Boolean) {
        // If interrupted by a dialog or recreation, retry on the next focus.
        if (!active) return clearRequest()
        if (request != null) return
        val display = window.decorView.display ?: return
        val id = display.displayId
        val mode = previous[id] ?: return
        val current = display.mode
        if (mode.physicalWidth != current.physicalWidth || mode.physicalHeight != current.physicalHeight ||
            mode !in display.supportedModes) {
            previous.remove(id)
            return
        }

        // Ask only during the return transition. Leave idle refresh and later
        // policy changes to Android, even if the library stays open indefinitely.
        request = id to mode
        window.attributes = window.attributes.apply { preferredDisplayModeId = mode.modeId }
        window.decorView.postDelayed(release, 1000)
    }
}
