package com.droiddeck.launcher.black

import com.droiddeck.launcher.core.Hashes
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/**
 * The Blacks loaded from outside the APK, in this app's external files folder, which only adb and this app can write.
 * tools/black/push.sh shares this layout: versions/NAME/{black,libscreen.so,version}, and the default's name in "default".
 * Whole version folders are renamed into place, so one that is there is complete.
 */
class BlackVersions(private val root: File?) {
    class Invalid(val reason: Reason) : IOException(reason.name)

    enum class Reason { NOT_BLACK, NOT_SCREEN, NO_BLACK_IN_ZIP, UNSAFE_ZIP, TOO_BIG, BAD_NAME, NAME_TAKEN }

    /** [build] is the commit, with a "+" when the checkout had uncommitted changes, or the start of the file's hash. */
    class Version(val name: String, val folder: File, val build: String?, val bytes: Long, val addedAt: Long) {
        val binary = File(folder, BINARY)
        val releaseDigest = File(folder, RELEASE).takeIf { it.isFile }?.readText()?.trim()
        val screen: File? = File(folder, SCREEN).takeIf { it.isFile }
        val label: String get() = label(name, build)
    }

    private val versions = root?.let { File(it, "versions") }

    fun list(): List<Version> {
        migrate()
        return versions?.listFiles().orEmpty()
            .filter { NAME.matches(it.name) && File(it, BINARY).isFile }
            .map { folder ->
                val label = File(folder, LABEL).takeIf { it.isFile }?.readText()?.trim()?.take(80)?.ifEmpty { null }
                Version(folder.name, folder, label, listOf(BINARY, SCREEN).sumOf { File(folder, it).length() }, folder.lastModified())
            }
            .sortedByDescending { it.addedAt }
    }

    fun find(name: String): Version? = list().firstOrNull { it.name.equals(name, ignoreCase = true) }

    /** The default's name, [BUNDLED] when none was chosen. It may name a version that is gone. */
    fun default(): String {
        migrate()
        return root?.let { File(it, DEFAULT) }?.takeIf { it.isFile }?.readText()?.trim()?.ifEmpty { null } ?: BUNDLED
    }

    fun select(name: String) {
        val root = root ?: throw IOException("no external storage")
        root.mkdirs()
        val partial = File(root, "$DEFAULT.importing")
        partial.writeText(name + "\n")
        move(partial, File(root, DEFAULT))
    }

    /** Adds a Black program, or a zip with one, under a free name made from [fileName]. */
    fun add(input: InputStream, fileName: String, releaseDigest: String? = null): Version = synchronized(LOCK) {
        if (releaseDigest != null) list().firstOrNull { it.releaseDigest == releaseDigest }?.let { return@synchronized it }
        val stage = stage()
        try {
            val stream = input.buffered()
            stream.mark(4)
            val head = ByteArray(4).also { stream.read(it) }
            stream.reset()
            if (head.contentEquals(ZIP)) unzip(stream, stage) else copy(stream, File(stage, BINARY), MAX_BINARY)
            check(File(stage, BINARY), File(stage, SCREEN).takeIf { it.exists() })
            val label = File(stage, LABEL)
            if (!label.isFile || label.readText().isBlank()) label.writeText(Hashes.sha256(File(stage, BINARY)).take(8))
            val name = freeName(cleanName(fileName.substringBeforeLast('.')))
            if (releaseDigest != null) File(stage, RELEASE).writeText(releaseDigest)
            place(stage, name)
            find(name) ?: throw IOException("$name was not stored")
        } finally {
            stage.deleteRecursively()
        }
    }

    fun rename(from: String, to: String): String = synchronized(LOCK) {
        val version = find(from) ?: throw IOException("$from is not installed")
        if (!validName(to)) throw Invalid(Reason.BAD_NAME)
        if (!to.equals(version.name, ignoreCase = true) && find(to) != null) throw Invalid(Reason.NAME_TAKEN)
        val wasDefault = default().equals(version.name, ignoreCase = true)
        move(version.folder, File(versions, to))
        if (wasDefault) select(to)
        to
    }

    fun remove(name: String) = synchronized(LOCK) {
        val version = find(name) ?: return@synchronized
        if (default().equals(version.name, ignoreCase = true)) select(BUNDLED)
        val stage = stage()
        move(version.folder, File(stage, "old"))
        stage.deleteRecursively()
        Unit
    }

    /** Before versions had names, push.sh left a single Black at the top of the folder and it was always the one used. */
    private fun migrate() = synchronized(LOCK) {
        val old = root?.let { File(it, BINARY) }?.takeIf { it.isFile } ?: return@synchronized
        val stage = stage()
        for (name in listOf(LABEL, SCREEN, BINARY)) File(old.parentFile, name).takeIf { it.isFile }?.let { move(it, File(stage, name)) }
        place(stage, PUSHED)
        select(PUSHED)
    }

    private fun stage(): File {
        val stage = File(root ?: throw IOException("no external storage"), ".importing")
        stage.deleteRecursively()
        if (!stage.mkdirs()) throw IOException("cannot write to $root")
        return stage
    }

    private fun place(stage: File, name: String) {
        val target = File(versions!!.apply { mkdirs() }, name)
        target.deleteRecursively()
        move(stage, target)
    }

    private fun move(from: File, to: File) {
        if (!from.renameTo(to)) throw IOException("cannot move $from to $to")
    }

    private fun freeName(name: String): String {
        if (find(name) == null) return name
        return (2..999).asSequence().map { "${name.take(MAX_NAME - 4)}-$it" }.first { find(it) == null }
    }

    private fun unzip(input: InputStream, stage: File) {
        ZipInputStream(input).use { zip ->
            var left = MAX_ZIP
            var entries = 0
            while (true) {
                val entry: ZipEntry = zip.nextEntry ?: break
                val parts = entry.name.split('/')
                if (++entries > MAX_ENTRIES) throw Invalid(Reason.TOO_BIG)
                if (entry.name.startsWith('/') || '\\' in entry.name || ".." in parts) throw Invalid(Reason.UNSAFE_ZIP)
                val target = when (parts.last()) {
                    BINARY, "libblackrun.so" -> BINARY
                    SCREEN -> SCREEN
                    LABEL -> LABEL
                    else -> null
                }?.takeIf { !entry.isDirectory && parts.first() != "__MACOSX" }?.let { File(stage, it) }
                if (target?.exists() == true) throw Invalid(Reason.UNSAFE_ZIP)
                val most = when (target?.name) { SCREEN -> MAX_SCREEN; LABEL -> MAX_LABEL; else -> MAX_BINARY }
                left -= copy(zip, target, minOf(most, left))
            }
        }
        if (!File(stage, BINARY).isFile) throw Invalid(Reason.NO_BLACK_IN_ZIP)
    }

    private fun copy(input: InputStream, target: File?, most: Long): Long {
        var written = 0L
        val out = target?.outputStream()
        try {
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) return written
                written += n
                if (written > most) throw Invalid(Reason.TOO_BIG)
                out?.write(buffer, 0, n)
            }
        } finally {
            out?.close()
        }
    }

    companion object {
        const val BUNDLED = "bundled"
        private val LOCK = Any()
        internal const val BINARY = "black"
        internal const val SCREEN = "libscreen.so"
        internal const val LABEL = "version"
        private const val RELEASE = "release.sha256"
        private const val DEFAULT = "default"
        private const val PUSHED = "pushed"
        private const val MAX_NAME = 40
        private const val MAX_BINARY = 256L shl 20
        private const val MAX_SCREEN = 16L shl 20
        private const val MAX_LABEL = 4096L
        private const val MAX_ZIP = 512L shl 20
        private const val MAX_ENTRIES = 1000
        private val ZIP = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4)
        private val NAME = Regex("[A-Za-z0-9]([A-Za-z0-9._ -]{0,38}[A-Za-z0-9])?")
        private const val NATIVE = "Java_com_danielg_droiddeck_black_BlackActivity_"

        fun label(name: String, build: String?): String = listOfNotNull(name, build).joinToString(" · ")

        fun validName(name: String): Boolean = NAME.matches(name) && !name.equals(BUNDLED, ignoreCase = true)

        fun cleanName(text: String): String = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "").replace(Regex("[^A-Za-z0-9._ -]+"), "-").trim('.', '_', ' ', '-').take(MAX_NAME)
            .trimEnd('.', '_', ' ', '-').takeIf(::validName) ?: "black"

        internal fun check(binary: File, screen: File?) {
            if (!arm64Elf(binary)) throw Invalid(Reason.NOT_BLACK)
            if (screen != null && !(arm64Elf(screen) && holds(screen, NATIVE + "serve") && holds(screen, NATIVE + "frames")))
                throw Invalid(Reason.NOT_SCREEN)
        }

        /** Whether a display library can take over from another one, or give way to it, inside a running app. */
        @JvmStatic
        fun replaceable(screen: File): Boolean = has(screen, "stopServing")

        /** Whether a display library implements a native method of BlackActivity. */
        @JvmStatic
        fun has(screen: File, method: String): Boolean = holds(screen, NATIVE + method)

        private fun holds(file: File, symbol: String): Boolean =
            file.length() <= MAX_SCREEN && String(file.readBytes(), Charsets.ISO_8859_1).contains(symbol)

        private fun arm64Elf(file: File): Boolean {
            val head = ByteArray(20)
            val read = file.inputStream().use { it.read(head) }
            return read == head.size && head[0] == 0x7f.toByte() && head[1] == 'E'.code.toByte() && head[2] == 'L'.code.toByte() &&
                head[3] == 'F'.code.toByte() && head[4] == 2.toByte() && head[18] == 0xb7.toByte() && head[19] == 0.toByte()
        }
    }
}
