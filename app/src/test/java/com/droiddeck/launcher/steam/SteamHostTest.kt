package com.droiddeck.launcher.steam

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

/** Against a script that answers as libsteamhost.so does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SteamHostTest {
    @get:Rule val temporary = TemporaryFolder()
    private val context = RuntimeEnvironment.getApplication()
    private val hosts = mutableListOf<SteamHost>()

    @Before fun script() {
        SteamFiles.root(context).mkdirs()
        answer("""{"state":"ready","online":true,"ticket":true,"kept":false,"ms":5}""")
    }

    private fun answer(last: String) {
        val folder = temporary.newFolder()
        File(folder, "libsteamhost.so").apply {
            writeText("""
                #!/bin/sh
                read -r name; read -r id; read -r token
                echo '{"state":"signing_in","pid":4321}'
                game=${'$'}3
                if [ "${'$'}game" = later ]; then
                    echo '{"state":"waiting","online":true,"ms":3}'
                    read -r word game || exit 0
                fi
                echo "${'$'}name ${'$'}id ${'$'}token ${'$'}game" > "${folder.path}/heard"
                echo '$last'
                while read -r line; do :; done
            """.trimIndent())
            setExecutable(true)
        }
        context.applicationInfo.nativeLibraryDir = folder.path
    }

    private fun heard() = File(context.applicationInfo.nativeLibraryDir, "heard").takeIf { it.exists() }?.readText()?.trim()

    private fun start(app: String, login: ByteArray = "me\n42\nsecret\n".toByteArray()) = SteamHost.start(context, login, "42", app).also(hosts::add)

    @After fun close() = hosts.forEach { it.close() }

    @Test fun `a game that is known gets its Steam and the account is wiped`() {
        val login = "me\n42\nsecret".toByteArray()
        val host = start("7", login)
        assertNull(host.await())
        assertEquals(4321, host.pid)
        assertTrue(host.online)
        assertEquals("me 42 secret 7", heard())
        assertArrayEquals(ByteArray(login.size), login)
    }

    @Test fun `one that signs in before there is a game waits for its number`() {
        val host = start(SteamHost.LATER)
        while (!host.online) Thread.sleep(5)
        assertNull("no game yet", heard())
        assertFalse(host.lost)
        host.open("1145350")
        assertNull(host.await())
        assertEquals("me 42 secret 1145350", heard())
    }

    @Test fun `a refusal and a sudden end are told apart`() {
        answer("""{"state":"failed","why":"sign_in","result":5}""")
        assertTrue(start("7").await()!!.signInAgain)
        val gone = start(SteamHost.LATER).also { it.close() }
        gone.open("7")
        assertEquals("died", gone.await()!!.why)
        assertTrue(gone.lost)
    }
}
