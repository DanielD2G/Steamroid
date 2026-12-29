package com.droiddeck.launcher.steam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SteamRuntimeTest {
    @get:Rule val temporary = TemporaryFolder()

    private val names = listOf("libsteamclient.so", "libsteamnetworkingsockets.so", "libtier0_s.so", "libvstdlib_s.so", "steamservice.so")

    private fun archive(files: List<String>): File = temporary.newFile().also { file ->
        file.outputStream().use { out ->
            out.write(ByteArray(20) { it.toByte() })
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("androidarm64/"))
                for (name in files) { zip.putNextEntry(ZipEntry("androidarm64/$name")); zip.write(name.toByteArray()) }
            }
        }
    }

    @Test fun `takes the libraries out from behind Valve's checksum`() {
        val folder = temporary.newFolder()
        SteamRuntime.unpack(archive(names + "other.so"), folder)
        assertEquals(names.toSet(), folder.list()!!.toSet())
        for (name in names) assertEquals(name, File(folder, name).readText())
    }

    @Test fun `an archive without one of them is refused`() {
        assertThrows(IOException::class.java) { SteamRuntime.unpack(archive(names.drop(1)), temporary.newFolder()) }
    }
}
