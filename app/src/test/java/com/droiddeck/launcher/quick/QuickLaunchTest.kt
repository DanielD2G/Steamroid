package com.droiddeck.launcher.quick

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import com.droiddeck.launcher.black.BlackHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class QuickLaunchTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val id = "0123456789abcdef"

    private fun run(closing: Boolean = false, code: Int? = null, frame: Long = 0, ended: Long = 0) =
        QuickLaunch.Run(QuickRequest(id, "7"), true, 1_000).apply {
            game = BlackHost.Game("7", "Game", File("x.log"), true, "Black")
            startedAt = 2_000
            frameAt = frame
            endedAt = ended
            firstCount = 10
            lastCount = 310
            this.code = code
            this.closing = closing
        }

    @Test fun `only the shell can enter`() {
        val packages = context.packageManager
        val activity = packages.getActivityInfo(ComponentName(context, QuickLaunchActivity::class.java), 0)
        val provider = packages.getProviderInfo(ComponentName(context, QuickLaunchProvider::class.java), 0)
        assertEquals("android.permission.DUMP", activity.permission)
        assertEquals("android.permission.DUMP", provider.readPermission)
        assertEquals("android.permission.DUMP", provider.writePermission)
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission("android.permission.DUMP"))
    }

    @Test fun `a refused request opens nothing and says why`() {
        val intent = Intent(context, QuickLaunchActivity::class.java).putExtra("id", id).putExtra("request", "%%%")
        val activity = Robolectric.buildActivity(QuickLaunchActivity::class.java, intent).create().get()
        assertTrue(activity.isFinishing)
        assertNull(shadowOf(activity).nextStartedActivity)
        val answer = QuickLaunch.awaitFrame(id)
        assertFalse(answer.getBoolean("ok"))
        assertTrue(answer.getString("error"), "not JSON" in answer.getString("error"))
    }

    @Test fun `only a folder of the lab can be cleared`() {
        val files = context.getExternalFilesDir(null)!!
        val kept = java.io.File(files, "games/save.dat").apply { parentFile!!.mkdirs(); writeText("save") }
        val run = java.io.File(files, "black-lab/run-1/saves/a b.sav").apply { parentFile!!.mkdirs(); writeText("copy") }
        val provider = Robolectric.setupContentProvider(QuickLaunchProvider::class.java)
        fun clear(name: String) = org.json.JSONObject(provider.call("clear", name, null).getString("json")!!).getBoolean("ok")
        for (name in listOf("", ".", "..", "../games", "run-1/..", "/run-1", "run-1/saves/x")) assertFalse(name, clear(name))
        assertTrue(run.isFile)
        assertTrue(clear("run-1"))
        assertFalse(java.io.File(files, "black-lab/run-1").exists())
        assertTrue(kept.isFile)
    }

    @Test fun `without a Steam account nothing starts`() {
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).get()
        QuickLaunch.begin(activity, QuickRequest(id, "7"))
        assertNull(shadowOf(activity).nextStartedActivity)
        assertTrue("signed in" in QuickLaunch.awaitFrame(id).getString("error"))
        assertNull(QuickLaunch.request("7"))
    }

    @Test fun `the frame rate counts from the first frame to the end`() {
        val answer = run(closing = true, code = -15, frame = 5_000, ended = 15_000).json(99_000, 999)
        assertTrue(answer.getBoolean("ok"))
        assertEquals(listOf(1_000L, 4_000L, 300), listOf(answer.getLong("start_ms"), answer.getLong("frame_ms"), answer.getLong("frames")))
        assertEquals(30.0, answer.getDouble("fps"), 0.01)
        assertTrue(answer.getJSONObject("exit").getBoolean("requested"))
        assertEquals(20, run(frame = 5_000).json(6_000, 30).getInt("frames"))
    }

    @Test fun `a game that stops by itself or shows nothing is a failure`() {
        assertFalse(run(code = 1, frame = 5_000, ended = 6_000).json(7_000, 0).getBoolean("ok"))
        assertFalse(run(code = 0, ended = 6_000).json(7_000, 0).getBoolean("ok"))
        assertTrue(run(code = 0, frame = 5_000, ended = 6_000).json(7_000, 0).getBoolean("ok"))
    }
}
