package com.droiddeck.launcher.ui

import android.app.Activity
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w800dp-h400dp-mdpi")
class EdgeBackTest {
    private var backs = 0
    private val seen = ArrayList<Int>()
    private val activity = Robolectric.buildActivity(Activity::class.java).setup().get().also { activity ->
        activity.setContentView(View(activity).apply { setOnTouchListener { _, e -> seen += e.actionMasked; true } })
        activity.window.decorView.apply {
            measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY))
            layout(0, 0, 800, 400)
        }
        EdgeBack.install(activity.window) { backs++ }
    }

    private fun touch(vararg path: Pair<Float, Float>, end: Int = MotionEvent.ACTION_UP) {
        val at = SystemClock.uptimeMillis()
        path.forEachIndexed { i, (x, y) -> send(at, if (i == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_MOVE, x, y) }
        send(at, end, path.last().first, path.last().second)
    }

    private fun send(at: Long, action: Int, x: Float, y: Float) {
        val e = MotionEvent.obtain(at, at, action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        activity.window.callback.dispatchTouchEvent(e)
        e.recycle()
    }

    @Test fun `a swipe in from either side goes back once and the page never gets it`() {
        touch(5f to 200f, 40f to 202f, 120f to 204f)
        assertEquals(1, backs)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL), seen)
        touch(795f to 200f, 760f to 200f, 680f to 200f)
        assertEquals(2, backs)
    }

    @Test fun `what is not a swipe in from a side is the page's`() {
        touch(5f to 200f)
        touch(300f to 200f, 420f to 200f)
        touch(5f to 100f, 10f to 180f, 120f to 190f)
        assertEquals(0, backs)
        assertEquals(3, seen.count { it == MotionEvent.ACTION_UP })
    }

    @Test fun `it does not go back when the finger returns or Android takes the swipe`() {
        touch(5f to 200f, 120f to 200f, 20f to 200f)
        touch(5f to 200f, 120f to 200f, end = MotionEvent.ACTION_CANCEL)
        assertEquals(0, backs)
    }
}
