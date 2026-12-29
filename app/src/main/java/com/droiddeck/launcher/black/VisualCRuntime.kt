package com.droiddeck.launcher.black

import android.content.Context
import android.util.Log
import com.droiddeck.launcher.core.Hashes
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater

/**
 * Microsoft's x64 C++ runtime, which some games need and Black does not implement. Its licence keeps it out of the APK,
 * so the libraries come out of Microsoft's own installer, downloaded once.
 */
object VisualCRuntime {
    private const val TAG = "VisualCRuntime"
    private const val SHA256 = "cc0ff0eb1dc3f5188ae6300faef32bf5beeba4bdd6e8e445a9184072096b713b"
    private const val INSTALLER = "https://download.visualstudio.microsoft.com/download/pr/" +
        "ced55bd0-7b56-4221-832d-ba87f2f40e8c/CC0FF0EB1DC3F5188AE6300FAEF32BF5BEEBA4BDD6E8E445A9184072096B713B/VC_redist.x64.exe"
    private val NAMES = listOf("msvcp140.dll", "msvcp140_1.dll", "msvcp140_2.dll", "msvcp140_atomic_wait.dll",
        "msvcp140_codecvt_ids.dll", "vcruntime140.dll", "vcruntime140_1.dll", "concrt140.dll")

    /** The folder Black reads, installed first when it is missing; null when it could not be. */
    @Synchronized
    fun folder(context: Context): File? {
        val folder = File(context.filesDir, "vcruntime/${SHA256.take(12)}")
        if (folder.isDirectory) return folder
        val installer = File(context.cacheDir, "vc_redist.x64.exe")
        val partial = File(folder.path + ".partial")
        return try {
            download(installer)
            if (Hashes.sha256(installer) != SHA256) throw IOException("the installer is not the expected one")
            val libraries = libraries(installer.readBytes())
            folder.parentFile!!.deleteRecursively()
            if (!partial.mkdirs()) throw IOException("could not create $partial")
            libraries.forEach { (name, bytes) -> File(partial, name).writeBytes(bytes) }
            if (!partial.renameTo(folder)) throw IOException("could not create $folder")
            Log.i(TAG, "installed ${libraries.size} libraries")
            folder
        } catch (e: Exception) {
            Log.w(TAG, "the C++ runtime could not be installed", e)
            null
        } finally {
            installer.delete()
        }
    }

    private fun download(to: File) {
        val connection = (URL(INSTALLER).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
        }
        try {
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            connection.inputStream.use { input -> to.outputStream().use { input.copyTo(it) } }
        } finally {
            connection.disconnect()
        }
    }

    /** The installer carries a cabinet of packages; one of them is the cabinet with the x64 libraries. */
    internal fun libraries(installer: ByteArray): Map<String, ByteArray> {
        for (at in cabinets(installer)) {
            for (inner in Cabinet(installer, at).files().values) {
                if (!isCabinet(inner, 0)) continue
                val cabinet = Cabinet(inner, 0)
                if ("msvcp140.dll_amd64" !in cabinet.names) continue
                val files = cabinet.files()
                return NAMES.associateWith { files["${it}_amd64"] ?: throw IOException("the installer has no $it") }
            }
        }
        throw IOException("the installer has no x64 libraries")
    }

    private fun isCabinet(data: ByteArray, at: Int) = at + 36 <= data.size && data[at] == 'M'.code.toByte() &&
        data[at + 1] == 'S'.code.toByte() && data[at + 2] == 'C'.code.toByte() && data[at + 3] == 'F'.code.toByte() &&
        (4..7).all { data[at + it] == 0.toByte() }

    // The installer's own code also contains the signature, so the size must fit too.
    private fun cabinets(data: ByteArray) = (0..data.size - 36).asSequence().filter { at ->
        isCabinet(data, at) && ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).let {
            it.getInt(at + 8) in 36..data.size - at && it.getShort(at + 26) > 0
        }
    }

    /** A Microsoft cabinet with MSZIP folders, inside [data] at [start]. */
    internal class Cabinet(private val data: ByteArray, private val start: Int) {
        private class Entry(val name: String, val size: Int, val offset: Int, val folder: Int)

        private val bytes = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        private var blockReserve = 0
        private val folders = ArrayList<IntArray>()
        private val entries = ArrayList<Entry>()
        val names get() = entries.map { it.name }

        private fun u16(at: Int) = bytes.getShort(at).toInt() and 0xffff

        init {
            var at = start + 36
            var folderReserve = 0
            if (u16(start + 30) and 4 != 0) {
                folderReserve = data[at + 2].toInt() and 0xff
                blockReserve = data[at + 3].toInt() and 0xff
                at += 4 + u16(at)
            }
            repeat(u16(start + 26)) {
                folders += intArrayOf(bytes.getInt(at), u16(at + 4), u16(at + 6))
                at += 8 + folderReserve
            }
            at = start + bytes.getInt(start + 16)
            repeat(u16(start + 28)) {
                var end = at + 16
                while (data[end] != 0.toByte()) end++
                entries += Entry(String(data, at + 16, end - at - 16, Charsets.UTF_8), bytes.getInt(at), bytes.getInt(at + 4), u16(at + 8))
                at = end + 1
            }
        }

        fun files(): Map<String, ByteArray> {
            val unpacked = HashMap<Int, ByteArray>()
            return entries.associate { entry ->
                val folder = unpacked.getOrPut(entry.folder) { unpack(folders[entry.folder]) }
                entry.name to folder.copyOfRange(entry.offset, entry.offset + entry.size)
            }
        }

        private fun unpack(folder: IntArray): ByteArray {
            if (folder[2] and 15 != 1) throw IOException("cabinet compression ${folder[2]} is not supported")
            val out = ByteArrayOutputStream()
            var at = start + folder[0]
            var previous = ByteArray(0)
            repeat(folder[1]) {
                val packed = u16(at + 4)
                val block = ByteArray(u16(at + 6))
                at += 8 + blockReserve
                if (data[at] != 'C'.code.toByte() || data[at + 1] != 'K'.code.toByte()) throw IOException("damaged cabinet")
                val inflater = Inflater(true)
                try {
                    // Each block continues the 32 KiB window of the one before it.
                    if (previous.isNotEmpty()) inflater.setDictionary(previous)
                    inflater.setInput(data, at + 2, packed - 2)
                    var done = 0
                    while (done < block.size) {
                        val n = inflater.inflate(block, done, block.size - done)
                        if (n == 0) throw IOException("damaged cabinet")
                        done += n
                    }
                } finally {
                    inflater.end()
                }
                out.write(block)
                previous = block
                at += packed
            }
            return out.toByteArray()
        }
    }
}
