package com.droiddeck.launcher.black

import com.droiddeck.launcher.steam.SteamCloud
import com.droiddeck.launcher.steam.SteamCloud.Answer
import com.droiddeck.launcher.steam.SteamCloud.Pick
import com.droiddeck.launcher.steam.SteamFiles
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
class CloudSaveTest {
    private val context = RuntimeEnvironment.getApplication()
    private val asked = mutableListOf<String>()
    private val calls = mutableListOf<Pair<Pick, Boolean>>()

    /** Steam gives [steam] in order and the player picks [player] in order. */
    private fun bring(steam: List<Answer>, vararg player: Int?): Boolean {
        val picks = player.toMutableList()
        return CloudSave.bring(context, "Game", { asked += it.title; picks.removeAt(0) }) { pick, anyway ->
            calls += pick to anyway
            steam[calls.size - 1]
        }.also { assertTrue("the player is asked no more than needed", picks.isEmpty()) }
    }

    private val done = Answer.Done(1, 0, 0)
    private val game = BlackLaunch.Installed("7", "Game", File("Game"), "1")
    private val shown = BlackHost.Game("7", "Game", File("x.log"), false, "Black")
    private val differs = Answer.Differs(SteamCloud.Conflict(1_797_085_287, 1_797_390_575, "PC"))

    @Test fun `only unfinished transfers retry without a player decision`() {
        assertTrue(CloudSave.needsRetry(Answer.Failed("offline")))
        assertTrue(CloudSave.needsRetry(Answer.Done(0, 1, 1)))
        assertFalse(CloudSave.needsRetry(done))
        assertFalse(CloudSave.needsRetry(differs))
        assertFalse(CloudSave.needsRetry(Answer.Elsewhere("PC", true)))
    }

    @Test fun `retry waits for a network and belongs to the original account`() {
        val scheduler = context.getSystemService(android.app.job.JobScheduler::class.java)
        CloudUploadJob.schedule(context, "1145350", "42")
        val job = scheduler.getPendingJob(1145350)!!
        assertEquals("42", job.extras.getString("account"))
        assertEquals("1145350", job.extras.getString("app"))
        assertTrue(job.requiredNetwork != null)
        CloudUploadJob.cancel(context, "1145350")
        assertNull(scheduler.getPendingJob(1145350))
    }

    @Test fun `a game that already loads goes on only when nothing here changed`() {
        assertTrue(CloudSave.unchanged(Answer.Done(0, 0, 0)))
        assertTrue("what is only here goes up after the game", CloudSave.unchanged(Answer.Done(0, 0, 3)))
        assertFalse(CloudSave.unchanged(done))
        assertFalse(CloudSave.unchanged(Answer.Done(0, 0, 0, dropped = 1)))
        for (other in listOf(differs, Answer.Elsewhere("PC", true), Answer.Elsewhere("PC", false), Answer.Failed("connection"))) assertFalse(CloudSave.unchanged(other))
    }

    @Test fun `an answer that is known is not asked for again`() {
        assertTrue(CloudSave.bring(context, game, "42", shown, first = done))
        val waiting = thread { assertTrue(CloudSave.bring(context, game, "42", shown, first = Answer.Failed("no network"))) }
        while (shown.question == null) Thread.sleep(5)
        shown.question!!.pick(0)
        waiting.join(TimeUnit.SECONDS.toMillis(5))
        assertNull(shown.question)
    }

    @Test fun `a save that syncs asks nothing`() {
        assertTrue(bring(listOf(done)))
        assertEquals(listOf(Pick.ASK to false), calls)
    }

    @Test fun `the player picks between two saves`() {
        assertTrue(bring(listOf(differs, done), 0))
        assertEquals(Pick.CLOUD, calls.last().first)
        calls.clear()
        assertTrue(bring(listOf(differs, done), 1))
        assertEquals(Pick.LOCAL, calls.last().first)
    }

    @Test fun `leaving a question touches no save`() {
        for (left in listOf(2, null)) {
            calls.clear()
            assertFalse(bring(listOf(differs), left))
            assertEquals(1, calls.size)
        }
    }

    @Test fun `progress on another device can be ignored once, and the rest still counts`() {
        val elsewhere = Answer.Elsewhere("PC", playing = false)
        assertTrue(bring(listOf(elsewhere, differs, done), 0, 0))
        assertEquals(listOf(Pick.ASK to false, Pick.ASK to true, Pick.CLOUD to true), calls)
        calls.clear()
        assertFalse(bring(listOf(elsewhere), 1))
    }

    @Test fun `a refused login offers sign in instead of starting without the save`() {
        for (choice in listOf(0, 1, null)) {
            var signIn = false
            val start = CloudSave.bring(context, "Game", { question ->
                assertEquals(context.getString(com.droiddeck.launcher.R.string.deck_library_sign_in_button), question.answers.first())
                choice
            }, { signIn = true }) { _, _ -> Answer.Failed("logon_failed: eresult=15 AccessDenied") }
            assertFalse(start)
            assertEquals(choice == 0, signIn)
        }
    }

    @Test fun `without the cloud the player decides whether to play`() {
        assertTrue(bring(listOf(Answer.Failed("connection")), 0))
        calls.clear()
        assertFalse(bring(listOf(Answer.Failed("connection")), 1))
    }

    @Test fun `what the engine says is understood`() {
        fun parse(text: String) = SteamCloud.parse(JSONObject(text))
        assertEquals(Answer.Done(2, 1, 3), parse("""{"ok":true,"downloaded":2,"uploaded":1,"left":3,"pending":[]}"""))
        assertEquals(Answer.Done(0, 0, 0, 2), parse("""{"ok":true,"downloaded":0,"dropped":2,"uploaded":0,"left":0}"""))
        assertEquals(Answer.Elsewhere("PC", true), parse("""{"ok":true,"downloaded":2,"pending":[{"operation":1,"machine":"PC","time":5}]}"""))
        assertEquals(Answer.Elsewhere("PC", false), parse("""{"ok":true,"pending":[{"operation":3,"machine":"PC","time":5}]}"""))
        assertEquals(differs, parse("""{"ok":true,"conflict":{"local":{"files":1,"time":1797085287},"cloud":{"files":1,"time":1797390575,"machine":"PC"}}}"""))
        assertEquals(Answer.Failed("connection"), parse("""{"ok":false,"error":"connection"}"""))
    }

    @Test fun `the folders are those the game writes to, and a shared game's own folder is none`() {
        val folder = File(SteamFiles.steamapps(context), "common/Game").apply { mkdirs() }
        val roots = SteamCloud.roots(context, BlackLaunch.Installed("7", "Game", folder, "1"), "76561197960265770")
        val user = SteamFiles.userFolder(context, "7")
        assertEquals(File(user, "Saved Games"), roots["winsavedgames"])
        assertEquals(File(SteamFiles.steamapps(context), "compatdata/7/pfx/drive_c/ProgramData"), roots["winprogramdata"])
        assertEquals(folder, roots["gameinstall"])
        assertTrue(roots[""]!!.path.endsWith("userdata/42/7/remote"))
    }

    @Test fun `closing the game answers a question nobody picked`() {
        val game = BlackHost.Game("7", "Game", File("x.log"), false, "Black")
        var answer: Int? = 9
        val waiting = thread { answer = game.ask(BlackHost.Question("a", "b", listOf("c"))) }
        while (game.question == null) Thread.sleep(5)
        game.quit()
        waiting.join(TimeUnit.SECONDS.toMillis(5))
        assertNull(answer)
        assertNull(game.ask(BlackHost.Question("a", "b", listOf("c"))))
    }

    @Test fun `a pick reaches whoever asked`() {
        val game = BlackHost.Game("7", "Game", File("x.log"), false, "Black")
        var answer: Int? = null
        val waiting = thread { answer = game.ask(BlackHost.Question("a", "b", listOf("c", "d"))) }
        while (game.question == null) Thread.sleep(5)
        game.question!!.pick(1)
        waiting.join(TimeUnit.SECONDS.toMillis(5))
        assertEquals(1, answer)
        assertNull(game.question)
    }
}
