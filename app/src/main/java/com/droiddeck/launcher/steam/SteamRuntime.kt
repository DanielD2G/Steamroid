package com.droiddeck.launcher.steam

import android.content.Context
import android.util.Log
import com.droiddeck.launcher.core.Downloader
import com.droiddeck.launcher.core.Hashes
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.function.BooleanSupplier
import java.util.zip.InflaterInputStream
import java.util.zip.Inflater
import java.util.zip.ZipInputStream

/**
 * Valve's Steam client for Android, downloaded once from Valve. The build is fixed: the sign-in goes through interfaces
 * Valve does not publish, and their numbers change between builds. libsteamhost.so checks that it got this one.
 */
object SteamRuntime {
    private const val TAG = "SteamRuntime"
    const val BUILD = "1791918634"
    private const val CDN = "https://client-update.steamstatic.com/"
    private const val CLIENT = "bins_androidarm64_linuxarm64.zip.4070a7e4bd5ed266e67af671eefc88e8a9384e43"
    private const val CLIENT_SHA256 = "ebb41b3917009cc597cfdd7b76e32f0d6dbd73df7ac07648113e0dc137395e05"
    private const val CLIENT_FOLDER = "androidarm64"
    private const val CHECKSUM_BYTES = 20L
    private val LIBRARIES = listOf("libsteamclient.so", "libsteamnetworkingsockets.so", "libtier0_s.so", "libvstdlib_s.so", "steamservice.so")

    /**
     * The Windows libraries that games load themselves, one for 64-bit games and one for 32-bit games. Each is one
     * deflated entry of a package several times their size.
     */
    private const val WINDOWS = "bins_misc_linuxarm64.zip.7ec11b458eb4bbffc6ada9a85924c7d7db25132f"
    private class WindowsLibrary(val name: String, val from: Long, val bytes: Long, val sha256: String)
    private val WINDOWS_LIBRARIES = listOf(
        WindowsLibrary("steamclient64.dll", 11_134_454L, 10_225_515L, "e9045710ec7ee47d7b7488d1c5dda2d933dec7e251e965967a5c48f4df68eb4e"),
        WindowsLibrary("steamclient.dll", 2_550_071L, 8_584_336L, "6b73151780c4d48bc5c37c674a69ef49094b5656482335dcb28730f00b646dbb"),
    )
    private const val CLIENT_BYTES = 17_941_237L

    fun libraries(context: Context) = File(SteamFiles.root(context), CLIENT_FOLDER)

    private fun marker(context: Context) = File(SteamFiles.root(context), "client-build")

    fun installed(context: Context): Boolean = runCatching { marker(context).readText() == BUILD }.getOrDefault(false)

    /** Blocks until Valve's client is here; [progress] goes from 0 to 100 and is not called when it already was. */
    @Synchronized
    @Throws(IOException::class)
    fun install(context: Context, cancelled: BooleanSupplier = BooleanSupplier { false }, progress: (Int) -> Unit = {}) {
        val root = SteamFiles.root(context)
        val all = !installed(context)
        val windows = WINDOWS_LIBRARIES.filter { all || !File(root, it.name).isFile }
        if (windows.isEmpty()) return
        if (!root.isDirectory && !root.mkdirs()) throw IOException("could not create $root")
        val total = windows.sumOf { it.bytes } + if (all) CLIENT_BYTES else 0
        var done = 0L
        fun part(bytes: Long, download: (progress: (Float) -> Unit) -> Unit) {
            download { progress(((done + it * bytes) * 100 / total).toInt()) }
            done += bytes
        }
        progress(0)
        if (all) {
            marker(context).delete()
            part(CLIENT_BYTES) { client(context, root, cancelled, it) }
        }
        try {
            for (library in windows) part(library.bytes) { windowsLibrary(root, library, cancelled, it) }
        } catch (e: IOException) {
            // The app first came without the library of 32-bit games. The others must open without it, also offline.
            if (all || cancelled.asBoolean) throw e
            Log.w(TAG, "a Windows library is still missing", e)
            return
        }
        val partial = File(root, "client-build.partial")
        partial.writeText(BUILD)
        if (!partial.renameTo(marker(context))) throw IOException("could not finish installing Valve's client")
        progress(100)
        Log.i(TAG, "installed Valve's client $BUILD")
    }

    private fun client(context: Context, root: File, cancelled: BooleanSupplier, progress: (Float) -> Unit) {
        val archive = File(context.cacheDir, "steam-client-$BUILD.zip")
        if (!Downloader.downloadFile(CDN + CLIENT, archive, true, CLIENT_SHA256, cancelled) { progress(it) })
            throw IOException(if (cancelled.asBoolean) "cancelled" else "Valve's client could not be downloaded: ${Downloader.lastFailure()}")
        val partial = File(root, "$CLIENT_FOLDER.partial")
        partial.deleteRecursively()
        if (!partial.mkdirs()) throw IOException("could not create $partial")
        unpack(archive, partial)
        val folder = File(root, CLIENT_FOLDER)
        folder.deleteRecursively()
        if (!partial.renameTo(folder)) throw IOException("could not create $folder")
        archive.delete()
    }

    /** Valve puts a checksum before the archive, and Android's ZipFile only opens one that starts at the first byte. */
    internal fun unpack(archive: File, folder: File) {
        val missing = LIBRARIES.toMutableSet()
        ZipInputStream(archive.inputStream().apply { channel.position(CHECKSUM_BYTES) }.buffered()).use { zip ->
            while (true) {
                val name = (zip.nextEntry ?: break).name.removePrefix("$CLIENT_FOLDER/")
                if (missing.remove(name)) File(folder, name).outputStream().use { zip.copyTo(it) }
            }
        }
        if (missing.isNotEmpty()) throw IOException("Valve's client has no $missing")
    }

    private fun windowsLibrary(root: File, library: WindowsLibrary, cancelled: BooleanSupplier, progress: (Float) -> Unit) {
        val partial = File(root, "${library.name}.partial")
        val connection = (URL(CDN + WINDOWS).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Range", "bytes=${library.from}-${library.from + library.bytes - 1}")
        }
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_PARTIAL) throw IOException("HTTP ${connection.responseCode} for ${library.name}")
            val inflater = Inflater(true)
            try {
                var read = 0L
                val counted = object : java.io.FilterInputStream(connection.inputStream) {
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (cancelled.asBoolean) throw IOException("cancelled")
                        return super.read(b, off, len).also { if (it > 0) { read += it; progress(read.toFloat() / library.bytes) } }
                    }
                }
                InflaterInputStream(counted, inflater, 64 * 1024).use { from -> partial.outputStream().use { from.copyTo(it) } }
            } finally {
                inflater.end()
            }
        } finally {
            connection.disconnect()
        }
        if (Hashes.sha256(partial) != library.sha256) {
            partial.delete()
            throw IOException("${library.name} is not the expected one")
        }
        if (!partial.renameTo(File(root, library.name))) throw IOException("could not create ${library.name}")
    }
}
