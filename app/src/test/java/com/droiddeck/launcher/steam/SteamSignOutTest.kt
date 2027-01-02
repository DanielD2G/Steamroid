package com.droiddeck.launcher.steam

import com.droiddeck.launcher.stores.steam.SteamEngine
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SteamSignOutTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test fun signingOutDoesNotWaitForASignInThatIsStuck() {
        File(context.filesDir, "steam-login.json").writeText("""{"account":"player","id":"76561197960265729"}""")
        assertNotNull(SteamLogin.account(context))
        val lock = SteamEngine::class.java.getDeclaredField("lock").apply { isAccessible = true }.get(null)!!
        synchronized(lock) {
            SteamSignIn.signOut(context)
            val end = System.currentTimeMillis() + 5_000
            while (SteamLogin.account(context) != null && System.currentTimeMillis() < end) Thread.sleep(20)
            assertNull(SteamLogin.account(context))
        }
        assertFalse(SteamLogin.adopt(context))
    }
}
