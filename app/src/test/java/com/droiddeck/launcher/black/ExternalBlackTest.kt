package com.droiddeck.launcher.black

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ExternalBlackTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val root get() = context.getExternalFilesDir("black")!!
    private val runDir get() = ExternalBlack.runDir(context)
    private val store get() = ExternalBlack.versions(context)

    @Before fun clean() {
        root.listFiles()?.forEach { it.deleteRecursively() }
        runDir.deleteRecursively()
    }

    private fun elf(mark: Int, tail: String = ""): ByteArray = ByteArray(64).also {
        byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2).copyInto(it); it[18] = 0xb7.toByte(); it[40] = mark.toByte()
    } + tail.toByteArray()

    private fun screen(mark: Int, vararg natives: String = arrayOf("serve", "frames", "stopServing")) =
        elf(mark, natives.joinToString("\u0000") { "Java_com_danielg_droiddeck_black_BlackActivity_$it" })

    private fun push(name: String, mark: Int, screen: ByteArray? = null, build: String = "abc1234") {
        val folder = File(root, "versions/$name").apply { mkdirs() }
        File(folder, "black").writeBytes(elf(mark))
        screen?.let { File(folder, "libscreen.so").writeBytes(it) }
        File(folder, "version").writeText(build + "\n")
    }

    private fun zip(vararg entries: Pair<String, ByteArray>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> for ((name, data) in entries) { z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() } }
    }.toByteArray()

    @Test fun releaseImportKeepsLocalBuildAndDefaultAndSurvivesRename() {
        val tag = "v0.1.0-rc1"
        push(tag, 1)
        store.select(tag)
        val archive = zip("black-$tag-android-arm64/LICENSE" to byteArrayOf(), "black-$tag-android-arm64/black" to elf(2))
        fun install() = store.add(archive.inputStream(), "$tag.zip", "a".repeat(64))
        val installed = install()
        assertEquals("$tag-2", installed.name)
        assertEquals(tag, store.default())
        assertTrue(store.find(tag)!!.binary.readBytes().contentEquals(elf(1)))
        store.rename(installed.name, "candidate")
        assertEquals("candidate", install().name)
        assertEquals(2, store.list().size)
    }

    private fun refused(data: ByteArray): BlackVersions.Reason {
        val e = assertThrows(BlackVersions.Invalid::class.java) { store.add(data.inputStream(), "x.zip") }
        assertTrue(store.list().isEmpty())
        assertFalse(File(root, ".importing").exists())
        return e.reason
    }

    @Test fun `with nothing loaded games use the bundled Black`() {
        val build = ExternalBlack.resolve(context, "7")
        assertNull(build.name)
        assertNull(build.missing)
        assertEquals(Black.bundled(context), build.binary)
        assertEquals(Black.bundledScreen(context), build.screen)
    }

    @Test fun `the order is requested, game, default, bundled`() {
        push("one", 1); push("two", 2); push("three", 3)
        store.select("one")
        ExternalBlack.setGameChoice(context, "7", "two")
        assertEquals("one", ExternalBlack.resolve(context, "8").name)
        assertEquals("one", ExternalBlack.resolve(context, null).name)
        assertEquals("two", ExternalBlack.resolve(context, "7").name)
        assertEquals("three", ExternalBlack.resolve(context, "7", "three").name)
        assertNull(ExternalBlack.resolve(context, "7", BlackVersions.BUNDLED).name)
        assertEquals("one", store.default())
        assertEquals("two", ExternalBlack.gameChoice(context, "7"))
    }

    @Test fun `a removed version falls back and says so`() {
        push("one", 1); push("two", 2)
        store.select("one")
        ExternalBlack.setGameChoice(context, "7", "two")
        store.remove("two")
        val build = ExternalBlack.resolve(context, "7")
        assertEquals("one" to "two", build.name to build.missing)
        assertEquals("one · abc1234", build.label)
        assertEquals("gone", ExternalBlack.resolve(context, "8", "gone").missing)
        store.remove("one")
        assertEquals(BlackVersions.BUNDLED, store.default())
        assertNull(ExternalBlack.resolve(context, "8").missing)
    }

    @Test fun `a game runs a private read-only copy that a new push replaces`() {
        push("n2", 1, screen(1), "ec2c90f+")
        store.select("n2")
        val old = ExternalBlack.resolve(context, "7")
        assertEquals(runDir, old.binary.parentFile)
        assertFalse(old.binary.canWrite())
        assertEquals("n2 · ec2c90f+", old.label)
        assertEquals(old.binary.path to old.screen.path, ExternalBlack.resolve(context, "7").let { it.binary.path to it.screen.path })
        push("n2", 3, screen(1))
        val new = ExternalBlack.resolve(context, "7")
        assertEquals(old.screen, new.screen)
        assertEquals(setOf(new.binary, new.screen), runDir.listFiles()!!.toSet())
    }

    @Test fun `a version without a display library uses the bundled one`() {
        push("n2", 1)
        assertEquals(Black.bundledScreen(context), ExternalBlack.resolve(context, null, "n2").screen)
    }

    @Test fun `the single Black of the old layout becomes the default version`() {
        File(root, "black").writeBytes(elf(1))
        File(root, "libscreen.so").writeBytes(screen(1))
        File(root, "version").writeText("n2-cpu ec2c90f 22/12 14:03\n")
        val version = store.list().single()
        assertEquals("pushed" to "n2-cpu ec2c90f 22/12 14:03", version.name to version.build)
        assertTrue(version.screen!!.isFile)
        assertEquals("pushed", ExternalBlack.resolve(context, "7").name)
        assertEquals(setOf("versions", "default"), root.list()!!.toSet())
    }

    @Test fun `half a push is not a version`() {
        File(root, ".push-1-2").mkdirs()
        File(root, ".push-1-2/black").writeBytes(elf(1))
        File(root, "versions/empty").mkdirs()
        assertTrue(store.list().isEmpty())
    }

    @Test fun `a program or a zip is added under a free name`() {
        assertEquals("black-n2", store.add(elf(1).inputStream(), "black-n2").name)
        assertEquals("black-n2-2", store.add(elf(2).inputStream(), "black-n2.bin").name)
        val zipped = store.add(zip("arm64-v8a/libblackrun.so" to elf(3), "arm64-v8a/libscreen.so" to screen(3),
            "version" to "1234567+".toByteArray(), "notes.txt" to ByteArray(9), "__MACOSX/black" to ByteArray(9)).inputStream(), "Mí versión (3).zip")
        assertEquals("Mi version -3", zipped.name)
        assertEquals("1234567+", zipped.build)
        assertTrue(zipped.screen!!.isFile)
        assertEquals(setOf("black", "libscreen.so", "version"), zipped.folder.list()!!.toSet())
        assertEquals(BlackVersions.BUNDLED, store.default())
    }

    @Test fun `anything else is refused and leaves nothing behind`() {
        assertEquals(BlackVersions.Reason.NOT_BLACK, refused("not a program".toByteArray()))
        assertEquals(BlackVersions.Reason.NOT_BLACK, refused(ByteArray(0)))
        assertEquals(BlackVersions.Reason.NOT_BLACK, refused(elf(1).also { it[18] = 0x3e }))
        assertEquals(BlackVersions.Reason.NOT_BLACK, refused(zip("black" to "text".toByteArray())))
        assertEquals(BlackVersions.Reason.NO_BLACK_IN_ZIP, refused(zip("libscreen.so" to screen(1))))
        assertEquals(BlackVersions.Reason.NOT_SCREEN, refused(zip("black" to elf(1), "libscreen.so" to elf(2))))
        for (path in listOf("../black", "a/../../black", "/black", "..\\black"))
            assertEquals(path, BlackVersions.Reason.UNSAFE_ZIP, refused(zip(path to elf(1))))
        assertEquals(BlackVersions.Reason.UNSAFE_ZIP, refused(zip("black" to elf(1), "libblackrun.so" to elf(2))))
        assertEquals(BlackVersions.Reason.TOO_BIG, refused(zip("black" to elf(1), "version" to ByteArray(5000))))
        assertEquals(BlackVersions.Reason.TOO_BIG, refused(zip("black" to elf(1), "libscreen.so" to ByteArray((16 shl 20) + 1))))
    }

    @Test fun `renaming keeps the default and the games that use it`() {
        push("one", 1); push("two", 2)
        store.select("one")
        ExternalBlack.setGameChoice(context, "7", "one")
        ExternalBlack.rename(context, "one", "uno")
        assertEquals("uno", store.default())
        assertEquals("uno", ExternalBlack.gameChoice(context, "7"))
        for (bad in listOf("../x", "", "bundled", "a/b", ".x"))
            assertEquals(BlackVersions.Reason.BAD_NAME, assertThrows(BlackVersions.Invalid::class.java) { store.rename("uno", bad) }.reason)
        assertEquals(BlackVersions.Reason.NAME_TAKEN, assertThrows(BlackVersions.Invalid::class.java) { store.rename("uno", "TWO") }.reason)
    }

    @Test fun `only a display library that can stop is swapped in a running app`() {
        fun file(data: ByteArray) = File(runDir.apply { mkdirs() }, "s.so").apply { writeBytes(data) }
        assertTrue(BlackVersions.replaceable(file(screen(1))))
        assertFalse(BlackVersions.replaceable(file(screen(1, "serve", "frames"))))
    }

    @Test fun `every native method of the screen is bound when a library takes over`() {
        val natives = com.danielg.droiddeck.black.BlackActivity::class.java.declaredMethods
            .filter { java.lang.reflect.Modifier.isNative(it.modifiers) }.map { it.name }.toSet()
        val bound = Regex("METHOD\\((\\w+), \"").findAll(File("src/main/cpp/steamroid/screen.cpp").readText()).map { it.groupValues[1] }.toSet()
        assertEquals(natives, bound)
    }
}
