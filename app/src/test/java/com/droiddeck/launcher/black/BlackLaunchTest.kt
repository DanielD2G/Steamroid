package com.droiddeck.launcher.black

import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.steam.SteamFiles
import com.droiddeck.launcher.steam.SteamLaunch.Option
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class BlackLaunchTest {
    @get:Rule val temporary = TemporaryFolder()
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var folder: File

    @Before fun files() {
        folder = temporary.newFolder("Game")
        File(folder, "Bin").mkdirs()
        File(folder, "Bin/Game.exe").writeText("x")
    }

    private fun game(app: String = "7") = BlackLaunch.Installed(app, "Game", folder, "1")

    @Test fun `a program is found as it is written on disk`() {
        assertEquals("Bin/Game.exe", BlackLaunch.onDisk(folder, "bin\\GAME.EXE"))
        assertEquals("Bin/Game.exe", BlackLaunch.onDisk(folder, "./Bin//Game.exe"))
        for (missing in listOf("", "Bin", "Bin/other.exe", "../Game/Bin/Game.exe", "Bin/Game.exe/x")) assertNull(missing, BlackLaunch.onDisk(folder, missing))
    }

    @Test fun `the first of Steam's options that is installed is the one that starts`() {
        val options = listOf(Option("gone.exe", "-a", ""), Option("bin/game.exe", "-b", ""), Option("Bin/Game.exe", "-c", ""))
        assertEquals("Bin/Game.exe" to "-b", BlackLaunch.program(game(), options))
        assertEquals("gone.exe", assertThrows(IOException::class.java) { BlackLaunch.program(game(), options.take(1)) }.message)
    }

    @Test fun `arguments a game cannot take are left out`() {
        val options = listOf(Option("bin/game.exe", "/steampowered", ""))
        assertEquals("", BlackLaunch.program(game("1145350"), options).second)
        assertEquals("-nolauncher", BlackLaunch.program(game("2215430"), options).second)
        assertEquals("/steampowered", BlackLaunch.program(game(), options).second)
    }

    @Test fun `Black starts in the game's folder with its switches and none of the app's`() {
        val process = BlackLaunch.process(context, File("/versions/black"), folder, "Bin/Game.exe", mapOf("BLACK_GAME_EXE" to "Bin/Game.exe"), null)
        assertEquals(listOf("/system/bin/linker64", "/versions/black", "${folder.path}/Bin/Game.exe"), process.command())
        assertEquals(folder, process.directory())
        val env = process.environment()
        assertEquals(listOf("BLACK_GAME_EXE"), env.keys.filter { it.startsWith("BLACK_") || it.startsWith("LD_") })
        assertEquals(listOf(context.filesDir.path, context.cacheDir.path), listOf(env["HOME"], env["TMPDIR"]))
    }

    @Test fun `a game that Steam only opens through its publisher's launcher opens its own program`() {
        File(folder, "REDprelauncher.exe").writeText("x")
        val options = listOf(Option("redprelauncher.exe", "--for-the-launcher", ""))
        assertEquals("REDprelauncher.exe" to "--for-the-launcher", BlackLaunch.program(game("1091500"), options))
        File(folder, "Bin/x64").mkdirs()
        File(folder, "Bin/x64/Cyberpunk2077.exe").writeText("x")
        assertEquals("Bin/x64/Cyberpunk2077.exe" to "", BlackLaunch.program(game("1091500"), options))
        assertEquals("REDprelauncher.exe", BlackLaunch.program(game(), options).first)
    }

    @Test fun `switches can be changed but not what says which game it is`() {
        val env = BlackLaunch.environment(context, game(), "Bin/Game.exe", "-x", mapOf("BLACK_SURVEY" to "0", "BLACK_STEAM_PID" to "1"), 42, null)
        assertEquals(listOf("0", "1", "42", "Bin/Game.exe", "-x", folder.path, "7", "7", "18446744073709551615"), listOf("BLACK_SURVEY", "BLACK_LOCAL_GPU",
            "BLACK_STEAM_PID", "BLACK_GAME_EXE", "BLACK_GAME_ARGS", "BLACK_GAME_ROOT", "SteamAppId", "SteamGameId", "BLACK_MAX_BLOCKS").map(env::get))
        assertNull(env["BLACK_CRT_DIR"])
        assertEquals(File(context.filesDir, "steam").path, env["BLACK_STEAM_ROOT"])
    }

    @Test fun `a game added by hand opens its own program without Steam`() {
        val game = BlackLaunch.added("2309737967", "Game", folder, File(folder, "Bin/Game.exe"), "-windowed")!!
        assertEquals("Bin/Game.exe" to "-windowed", game.own)
        val env = BlackLaunch.environment(context, game, game.own!!.first, game.own!!.second, emptyMap(), null, null)
        assertEquals(listOf(folder.path, "Bin/Game.exe", "-windowed", SteamFiles.saves(context, "2309737967").path),
            listOf("BLACK_GAME_ROOT", "BLACK_GAME_EXE", "BLACK_GAME_ARGS", "BLACK_SAVE_DIR").map(env::get))
        assertEquals(emptyList<String>(), listOf("BLACK_STEAM_ROOT", "BLACK_STEAM_PID", "SteamAppId", "SteamGameId").filter(env::containsKey))
    }

    @Test fun `a game added by hand needs its program inside its folder`() {
        assertNull(BlackLaunch.added("9", "Game", folder, File(folder, "gone.exe"), ""))
        assertNull(BlackLaunch.added("9", "Game", File(folder, "Bin").apply { mkdirs() }, File(folder, "Game.exe").apply { writeText("x") }, ""))
    }

    @Test fun `only a game Steam finished installing opens`() {
        val apps = SteamFiles.steamapps(context)
        File(apps, "common/Game").mkdirs()
        fun manifest(state: String) = SteamFiles.manifest(context, "7").writeText(
            "\"AppState\"\n{\n\"appid\" \"7\"\n\"name\" \"A Game\"\n\"StateFlags\" \"$state\"\n\"installdir\" \"Game\"\n\"buildid\" \"9\"\n}\n")
        assertNull(BlackLaunch.installed(context, "7"))
        manifest("1026")
        assertNull(BlackLaunch.installed(context, "7"))
        manifest("4")
        BlackLaunch.installed(context, "7")!!.let { assertEquals(listOf("A Game", "9", File(apps, "common/Game").path), listOf(it.name, it.build, it.folder.path)) }
    }

    @Test fun `a game on a card is found as well`() {
        val card = temporary.newFolder("card")
        SessionPrefs.setSteamLibraries(context, """[{"id":"1","path":"${card.path}","label":"Card"}]""")
        File(card, "steamapps/common/Far").mkdirs()
        File(card, "steamapps/appmanifest_8.acf").writeText("\"AppState\"\n{\n\"name\" \"Far\"\n\"StateFlags\" \"4\"\n\"installdir\" \"Far\"\n\"buildid\" \"3\"\n}")
        assertEquals(File(card, "steamapps/common/Far"), BlackLaunch.installed(context, "8")?.folder)
    }

    @Test fun `logs that take too much room go before their turn`() {
        val logs = temporary.newFolder("large")
        repeat(4) { i -> java.io.RandomAccessFile(File(logs, "20260101-00000$i-7.log"), "rw").use { it.setLength(100L shl 20) } }
        BlackLaunch.newLog(logs, "7")
        assertEquals(listOf("20260101-000002-7.log", "20260101-000003-7.log"), logs.list()!!.sorted())
    }

    @Test fun `old logs make room and the reason is the last one given`() {
        val logs = temporary.newFolder("logs")
        repeat(15) { File(logs, "20260101-0000%02d-7.log".format(it)).writeText("x") }
        val next = BlackLaunch.newLog(logs, "7")
        assertEquals(11, logs.list()!!.size)
        assertEquals("20260101-000004-7.log", logs.list()!!.min())
        assertEquals("", BlackLaunch.reason(next))
        next.writeText("stopped: first\n" + "y".repeat(70_000) + "\nstopped: a thing  \nlast words\n")
        assertEquals("stopped: a thing", BlackLaunch.reason(next))
    }
}
