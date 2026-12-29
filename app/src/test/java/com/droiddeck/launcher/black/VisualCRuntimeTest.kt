package com.droiddeck.launcher.black

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater

class VisualCRuntimeTest {
    private fun cabinet(files: Map<String, ByteArray>, reserve: Boolean): ByteArray {
        val all = files.values.fold(ByteArray(0)) { a, b -> a + b }
        val blocks = ByteArrayOutputStream()
        var count = 0
        var previous: ByteArray? = null
        for (from in all.indices step 32768) {
            val block = all.copyOfRange(from, minOf(from + 32768, all.size))
            val deflater = Deflater(9, true)
            previous?.let(deflater::setDictionary)
            deflater.setInput(block)
            deflater.finish()
            val packed = ByteArray(70000).let { it.copyOf(deflater.deflate(it)) }
            blocks.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(0)
                .putShort((packed.size + 2).toShort()).putShort(block.size.toShort()).array())
            blocks.write("CK".toByteArray())
            blocks.write(packed)
            previous = block
            count++
        }
        val head = 36 + (if (reserve) 4 + 20 else 0) + 8
        val names = files.entries.sumOf { 17 + it.key.length }
        val size = head + names + blocks.size()
        val out = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        out.put("MSCF".toByteArray()).putInt(0).putInt(size).putInt(0).putInt(head).putInt(0).putShort(0x103)
            .putShort(1).putShort(files.size.toShort()).putShort(if (reserve) 4 else 0).putInt(0)
        if (reserve) out.putShort(20).put(0).put(0).put(ByteArray(20))
        out.putInt(head + names).putShort(count.toShort()).putShort(1)
        var offset = 0
        for ((name, bytes) in files) {
            out.putInt(bytes.size).putInt(offset).putShort(0).putInt(0).putShort(0).put(name.toByteArray()).put(0)
            offset += bytes.size
        }
        return out.put(blocks.toByteArray()).array()
    }

    private val names = listOf("msvcp140", "msvcp140_1", "msvcp140_2", "msvcp140_atomic_wait", "msvcp140_codecvt_ids",
        "vcruntime140", "vcruntime140_1", "concrt140").map { "$it.dll" }

    @Test fun theX64LibrariesComeOutOfTheInstaller() {
        val wanted = names.withIndex().associate { (i, name) -> name to ByteArray(30000 + i) { (it * 31 / (i + 1)).toByte() } }
        val x64 = cabinet(wanted.mapKeys { "${it.key}_amd64" } + ("other.dll_amd64" to ByteArray(9)), reserve = true)
        val arm = cabinet(mapOf("msvcp140.dll_arm64" to ByteArray(5)), reserve = true)
        val installer = "MZ MSCF".toByteArray() + ByteArray(300) + cabinet(mapOf("a0" to ByteArray(100), "a1" to arm, "a2" to x64), false)
        val found = VisualCRuntime.libraries(installer)
        assertEquals(names, found.keys.toList())
        for ((name, bytes) in wanted) assertArrayEquals(name, bytes, found[name])
    }

    @Test fun anotherFileIsRefused() {
        assertThrows(IOException::class.java) { VisualCRuntime.libraries(ByteArray(5000)) }
    }

    /** With VC_REDIST pointing at Microsoft's installer and VC_LIBRARIES at the same libraries unpacked by another tool. */
    @Test fun theRealInstallerUnpacks() {
        val installer = System.getenv("VC_REDIST")?.let(::File)
        assumeTrue(installer?.isFile == true)
        val found = VisualCRuntime.libraries(installer!!.readBytes())
        for ((name, bytes) in found) assertArrayEquals(name, File(System.getenv("VC_LIBRARIES")!!, name).readBytes(), bytes)
    }
}
