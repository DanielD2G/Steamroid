package com.droiddeck.launcher.black

import com.droiddeck.launcher.black.Patch.Result
import com.droiddeck.launcher.black.Patch.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PatchesTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun patch(vararg results: Result, image: Boolean = false, id: String = "p", env: Map<String, String> = mapOf("BLACK_X" to "1"), games: Set<String> = emptySet()) =
        Patch(id, 2, id, "", image, games, env, "", results.toList())

    private fun black(text: String) = File.createTempFile("black", null).apply { deleteOnExit(); writeText(text) }

    @Test fun `the installed version of the game counts first`() {
        val tried = patch(Result("7", "100", 2, true), Result("7", "200", 2, false))
        assertEquals(State.WORKS, tried.state("7", "100"))
        assertEquals(State.BROKEN, tried.state("7", "200"))
        assertEquals("the last try", State.BROKEN, tried.state("7", "300"))
        assertEquals(State.WORKED_IN_ANOTHER_BUILD, patch(Result("7", "", 2, true)).state("7", ""))
        assertEquals(State.UNTESTED, tried.state("8", "100"))
    }

    @Test fun `results of an older patch say nothing`() {
        assertEquals(State.UNTESTED, patch(Result("7", "100", 1, false)).state("7", "100"))
    }

    @Test fun `three games without a failure make a patch likely elsewhere`() {
        val good = arrayOf(Result("1", "1", 2, true), Result("2", "1", 2, true), Result("3", "1", 2, true))
        assertEquals(State.UNTESTED, patch(good[0], good[1]).state("9", "1"))
        assertEquals(State.LIKELY, patch(*good).state("9", "1"))
        assertEquals(State.UNTESTED, patch(*good, Result("4", "1", 2, false)).state("9", "1"))
    }

    @Test fun `only what is known to work and keeps the image is on by itself`() {
        assertEquals(listOf(State.WORKS, State.LIKELY), State.entries.filter(patch()::onByDefault))
        assertTrue(State.entries.none(patch(image = true)::onByDefault))
    }

    @Test fun `the player's choice wins except over a failure, and clashing patches replace each other`() {
        val one = patch(id = "one")
        val two = patch(id = "two")
        val all = listOf(one, two)
        Patches.setEnabled(context, "7", one, true, all)
        assertTrue(Patches.enabled(context, "7", one, State.UNTESTED))
        assertFalse(Patches.enabled(context, "7", one, State.BROKEN))
        assertFalse(Patches.enabled(context, "8", one, State.UNTESTED))
        Patches.setEnabled(context, "7", two, true, all)
        assertEquals(listOf(false, true), all.map { Patches.enabled(context, "7", it, State.WORKS) })
    }

    @Test fun `resetting a game forgets only its own choices`() {
        val patch = Patches.all(context).first()
        for (app in listOf("7", "77")) Patches.setEnabled(context, app, patch, true, listOf(patch))
        Patches.reset(context, "7")
        assertFalse(Patches.enabled(context, "7", patch, State.UNTESTED))
        assertTrue(Patches.enabled(context, "77", patch, State.UNTESTED))
    }

    @Test fun `the patches in the app can be read and a Black without their switches gets none`() {
        val all = Patches.all(context)
        assertEquals(context.assets.list("patches")!!.size, all.size)
        val threads = all.single { it.id == "fewer-threads" }
        assertTrue(Patches.forLaunch(context, "7", "", black("")).applied.isEmpty())
        Patches.setEnabled(context, "7", threads, true, all)
        assertEquals(listOf(threads.id), Patches.forLaunch(context, "7", "", black("\u0000BLACK_PROCESS")).unsupported.map { it.id })
        val launch = Patches.forLaunch(context, "7", "", black("\u0000BLACK_PROCESSORS"))
        assertEquals(listOf(threads.label), launch.applied.map { it.label })
        assertEquals(threads.env, launch.env)
    }

    @Test fun `the switches of a Black are looked up again when the file changes`() {
        val file = black("\u0000BLACK_ONE\u0000")
        assertEquals(setOf("BLACK_TWO"), Patches.missing(file, listOf("BLACK_ONE", "BLACK_TWO")))
        assertEquals(setOf("BLACK_THREE", "BLACK_TWO"), Patches.missing(file, setOf("BLACK_THREE", "BLACK_TWO")))
        file.writeText("\u0000BLACK_ONE\u0000BLACK_TWO\u0000")
        assertEquals(emptySet<String>(), Patches.missing(file, listOf("BLACK_ONE", "BLACK_TWO")))
    }

    @Test fun `a patch cannot set what the launcher owns`() {
        fun text(name: String) = """{"id":"a","version":1,"name":{"en":"A","es":"B"},"about":{"en":"C"},"changes_image":false,"games":[],"env":{"$name":"1"},"args":"","results":[]}"""
        assertEquals("B" to "C", Patch.parse(text("BLACK_X"), "es").let { it.name to it.about })
        for (name in listOf("BLACK_GAME_EXE", "PATH")) assertThrows(IllegalArgumentException::class.java) { Patch.parse(text(name), "en") }
    }

    @Test fun `the measured frames are the ones of the installed build when there are any`() {
        val tried = patch(Result("7", "100", 2, true, Patch.Fps(30, 40)), Result("7", "200", 2, true, Patch.Fps(50, 60)), Result("7", "300", 1, true, Patch.Fps(1, 2)), Result("7", "400", 2, true))
        assertEquals(Patch.Fps(30, 40), tried.fps("7", "100"))
        assertEquals(Patch.Fps(50, 60), tried.fps("7", "400"))
        assertEquals(null, tried.fps("8", "100"))
    }
}
