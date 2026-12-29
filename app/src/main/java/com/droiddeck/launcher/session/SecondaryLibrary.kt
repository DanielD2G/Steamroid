package com.droiddeck.launcher.session

import java.io.File
import java.security.MessageDigest
import java.util.UUID

object SecondaryLibrary {
    fun contentPath(library: File, refused: (String) -> Unit = {}): File {
        val path = library.absolutePath
        if (!path.startsWith("/storage/")) return library
        val candidate = File("/mnt/media_rw/" + path.removePrefix("/storage/"))
        return verifiedAlias(library, candidate, refused)
    }

    internal fun verifiedAlias(
        library: File,
        candidate: File,
        refused: (String) -> Unit = {},
        readableAndWritable: (File) -> Boolean = { it.canRead() && it.canWrite() },
    ): File {
        if (!candidate.isDirectory) return library.also { refused("$candidate is not a folder the app can open") }
        if (!readableAndWritable(candidate)) return library.also { refused("$candidate is not readable and writable") }
        var probe: File? = null
        return try {
            val created = File.createTempFile(".droiddeck-path-", ".probe", candidate)
            probe = created
            val token = UUID.randomUUID().toString()
            created.writeText(token)
            val visible = File(library, created.name)
            when {
                !visible.isFile || visible.readText() != token ->
                    library.also { refused("a file written to $candidate is not the same file in $library") }
                !visible.delete() || created.exists() ->
                    library.also { refused("a file removed from $library is still in $candidate") }
                else -> candidate
            }
        } catch (e: Exception) {
            refused("checking $candidate failed: ${e.javaClass.simpleName}: ${e.message}")
            library
        } finally {
            probe?.delete()
        }
    }

    /** Where earlier versions kept the Windows folders of the games on [library], a card that cannot hold them. */
    fun privateRoot(files: File, library: File): File {
        val own = privateDir(files, library.canonicalPath)
        if (own.exists()) return own
        val raw = UsbLink.rawPath(library.absolutePath)
        val alias = if (raw != library.absolutePath) raw else UsbLink.storagePath(library.absolutePath)
        if (alias == library.absolutePath) return own
        return privateDir(files, runCatching { File(alias).canonicalPath }.getOrDefault(alias)).takeIf { it.exists() } ?: own
    }

    private fun privateDir(files: File, path: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(path.toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        return File(files, "steam-libraries/$digest")
    }

    /** What Steam's list of libraries calls the card. */
    val CARD_GUESTS = listOf("/mnt/droiddeck-sd", "/mnt/bannerlator-sd")
}
