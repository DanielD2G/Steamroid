package com.droiddeck.launcher.black

import android.content.Context
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.io.IOException

/** Hands libsharedfiles.so, inside Black, the descriptors of a linked game's files. */
internal class SharedFilesServer(context: Context, use: String = "files") : AutoCloseable {
    val name = "${Black.socket(context)}.$use"
    private val files = SharedGames.Files(context)
    private val server = LocalServerSocket(name)
    @Volatile private var closed = false

    init {
        thread("shared-files") {
            while (!closed) {
                val client = try { server.accept() } catch (e: IOException) { break }
                if (client.peerCredentials.uid != Process.myUid()) { client.close(); continue }
                thread("shared-files-link") {
                    try { client.use(::serve) } catch (e: IOException) { if (!closed) Log.w(TAG, "link closed", e) }
                }
            }
        }
    }

    private fun thread(name: String, body: () -> Unit) = Thread(body, name).apply { isDaemon = true; start() }

    private fun serve(client: LocalSocket) {
        val lines = client.inputStream.bufferedReader()
        while (true) {
            val path = lines.readLine() ?: return
            val file = try { files.open(path) } catch (e: Exception) { Log.w(TAG, "no file for $path", e); null }
            if (file == null) client.outputStream.write(0)
            else file.use {
                client.setFileDescriptorsForSend(arrayOf(it.fileDescriptor))
                client.outputStream.write(1)
                client.setFileDescriptorsForSend(null)
            }
        }
    }

    override fun close() {
        closed = true
        // close() alone does not wake accept().
        runCatching { Os.shutdown(server.fileDescriptor, OsConstants.SHUT_RDWR) }
        runCatching { server.close() }
        files.close()
    }

    private companion object { const val TAG = "SharedFiles" }
}
