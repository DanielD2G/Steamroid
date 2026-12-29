package com.droiddeck.launcher.black

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.droiddeck.launcher.R
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The logs the last games left: one text file each. */
object BlackLogs {
    /** How many the next game leaves: its own and the ones before it. */
    const val KEEP = 12

    private val main = Handler(Looper.getMainLooper())

    /** How much of the log being packed is done; null while none is. */
    var progress by mutableStateOf<Float?>(null)
        private set

    /** The newest first. */
    fun list(context: Context): List<File> = list(Black.logs(context))

    internal fun list(folder: File): List<File> =
        folder.listFiles { file -> file.isFile && file.name.endsWith(".log") }.orEmpty().sortedByDescending { it.name }

    /** The game that writes it is still open. */
    fun inUse(log: File): Boolean = BlackHost.current?.let { !it.ended && it.log.name == log.name } == true

    fun delete(log: File): Boolean = !inUse(log) && log.delete()

    /** How many went away. */
    fun clear(context: Context): Int = list(context).count(::delete)

    /** Packs [log] to hand it to another app; [done] gets null when it could not. */
    fun pack(context: Context, log: File, done: (File?) -> Unit) {
        if (progress != null) return
        progress = 0f
        Thread({
            val zip = runCatching { zip(log, shared(context)) { p -> main.post { if (progress != null) progress = p } } }
                .onFailure { Log.w("BlackLogs", "could not pack ${log.name}", it) }.getOrNull()
            main.post { progress = null; done(zip) }
        }, "pack-log").start()
    }

    internal fun zip(log: File, folder: File, onProgress: (Float) -> Unit = {}): File {
        folder.deleteRecursively()
        folder.mkdirs()
        val out = File(folder, "Steamroid-${log.nameWithoutExtension}.zip")
        val total = log.length().coerceAtLeast(1)
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(log.name))
            log.inputStream().use { input ->
                val buffer = ByteArray(1 shl 16)
                var copied = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    zip.write(buffer, 0, read)
                    copied += read
                    onProgress((copied.toFloat() / total).coerceAtMost(1f))
                }
            }
            zip.closeEntry()
        }
        return out
    }

    /** What earlier shares left behind. */
    fun forgetShared(context: Context) { shared(context).deleteRecursively() }

    private fun shared(context: Context) = File(context.cacheDir, "share")

    fun shareIntent(context: Context, zip: File): Intent {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".logs", zip)
        val send = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, zip.nameWithoutExtension).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(zip.name, uri)
        return Intent.createChooser(send, context.getString(R.string.logshare_chooser)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
