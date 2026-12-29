package com.droiddeck.launcher.steam

import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SteamRuntimeOfflineTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val network: ProxySelector? = ProxySelector.getDefault()

    @Before fun disconnect() = ProxySelector.setDefault(object : ProxySelector() {
        override fun select(uri: URI) = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 1)))
        override fun connectFailed(uri: URI, address: SocketAddress, error: IOException) = Unit
    })

    @After fun reconnect() = ProxySelector.setDefault(network)

    @Test fun `a client from before 32-bit games still opens the others`() {
        val root = SteamFiles.root(context).apply { mkdirs() }
        File(root, "client-build").writeText(SteamRuntime.BUILD)
        File(root, "steamclient64.dll").writeText("library")
        SteamRuntime.install(context)
        assertTrue(SteamRuntime.installed(context))
        assertEquals("library", File(root, "steamclient64.dll").readText())
    }

    @Test fun `no game opens without a client`() {
        assertThrows(IOException::class.java) { SteamRuntime.install(context) }
        assertFalse(SteamRuntime.installed(context))
    }
}
