package com.droiddeck.launcher.steam

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Steam takes one session per account, so the one that signed in ahead must be used or be gone before another starts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SteamWarmTest {
    @get:Rule val temporary = TemporaryFolder()
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var folder: File

    @Before fun script() {
        SteamFiles.root(context).mkdirs()
        folder = temporary.newFolder()
        File(folder, "libsteamhost.so").apply {
            writeText("""
                #!/bin/sh
                read -r name; read -r id; read -r token
                echo '{"state":"waiting","online":true,"ms":3}'
                if read -r word game; then
                    echo "${'$'}game" > "${folder.path}/heard"
                    echo '{"state":"ready","online":true}'
                    while read -r line; do :; done
                fi
                : > "${folder.path}/gone"
            """.trimIndent())
            setExecutable(true)
        }
        context.applicationInfo.nativeLibraryDir = folder.path
    }

    @After fun close() {
        SteamWarm.take(context, "0", alone = true)
    }

    private fun ahead(login: String = SteamLogin.stamp(context)): SteamHost {
        val host = SteamHost.start(context, "me\n42\nsecret\n".toByteArray(), "42", SteamHost.LATER)
        while (!host.online) Thread.sleep(5)
        SteamWarm.keep(host, login)
        return host
    }

    private fun gone() = File(folder, "gone").exists()

    @Test fun `the game that opens takes it, once`() {
        val host = ahead()
        assertSame(host, SteamWarm.take(context, "1145350", alone = false))
        assertNull(host.await())
        assertEquals("1145350", File(folder, "heard").readText().trim())
        assertNull(SteamWarm.take(context, "1145350", alone = false))
        assertFalse(gone())
        host.close()
    }

    @Test fun `a game without Steam's servers leaves none behind`() {
        ahead()
        assertNull(SteamWarm.take(context, "7", alone = true))
        assertTrue(gone())
    }

    @Test fun `one of another account is not used`() {
        ahead(login = "someone else")
        assertNull(SteamWarm.take(context, "7", alone = false))
        assertTrue(gone())
    }

    @Test fun `one that ended is not used`() {
        val host = ahead()
        host.close()
        while (!host.lost) Thread.sleep(5)
        assertNull(SteamWarm.take(context, "7", alone = false))
    }
}
