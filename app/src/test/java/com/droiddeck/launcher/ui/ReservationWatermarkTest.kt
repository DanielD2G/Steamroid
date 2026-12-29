package com.droiddeck.launcher.ui

import android.app.Activity
import android.app.Application
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReservationWatermarkTest {
    private fun mark(activity: Activity): View? = activity.window.decorView.findViewWithTag(ReservationWatermark.TAG)

    @Test
    fun `nothing covers the screen unless a task has the device`() {
        val app = RuntimeEnvironment.getApplication()
        ReservationWatermark.install(app)
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        assertNull(mark(activity))

        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 3)
        val lease = File(app.getExternalFilesDir(null), ".dd-lease")
        val until = SystemClock.elapsedRealtime() / 1000 + 60
        lease.writeText("3\n" + JSONObject().put("until", until).put("owner", "Library ratings"))
        ReservationWatermark.reload(app)
        assertNotNull(mark(activity))

        lease.delete()
        ReservationWatermark.reload(app)
        assertNull(mark(activity))
    }

    @Test
    fun `it says who has the device and for how long`() {
        val lease = JSONObject().put("until", 172).put("owner", "Library ratings")
        assertEquals("RESERVED 1:12 | Library ratings", ReservationWatermark.label(lease, 100))
        assertEquals("RESERVED 0:00 | Library ratings | 2 waiting", ReservationWatermark.label(lease.put("waiting", 2), 200))
        assertEquals("PERSONAL 1:12 | Library ratings", ReservationWatermark.label(lease.put("human", true).put("waiting", 0), 100))
        assertEquals("PERSONAL • Until released", ReservationWatermark.label(lease.put("forever", true), 100))
    }

    @Test
    fun `the time left has whole minutes and padded seconds`() {
        assertEquals("0:09", ReservationWatermark.countdown(9))
        assertEquals("120:01", ReservationWatermark.countdown(7201))
    }
}
