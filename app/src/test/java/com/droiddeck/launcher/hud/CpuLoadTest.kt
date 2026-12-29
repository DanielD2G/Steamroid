package com.droiddeck.launcher.hud

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CpuLoadTest {
    @get:Rule val folder = TemporaryFolder()
    private var now = 0L
    private val stat get() = File(folder.root, "stat")
    private val load by lazy { CpuLoad(File(folder.root, "cpu"), stat) { now } }

    private fun cores(vararg lines: String) = stat.writeText("cpu  1 1 1 1 1 1 1 1 0 0\n" + lines.joinToString("") { "$it\n" } + "intr 5\n")
    private fun idle(core: Int, vararg us: Long) = us.forEachIndexed { state, time ->
        File(folder.root, "cpu/cpu$core/cpuidle/state$state/time").apply { parentFile!!.mkdirs() }.writeText("$time\n")
    }

    @Test fun `the first read has nothing to compare with`() {
        cores("cpu0 10 0 0 90 0 0 0 0 0 0")
        assertNull(load.read())
        assertNull("no time went by", load.read())
    }

    @Test fun `waiting for the disk is not work, and guests count once`() {
        cores("cpu0 0 0 0 0 0 0 0 0 0 0", "cpu1 0 0 0 0 0 0 0 0 0 0")
        load.read()
        cores("cpu0 20 0 5 50 25 0 0 0 20 0", "cpu1 100 0 0 0 0 0 0 0 0 0")
        val shown = load.read()!!
        assertArrayEquals(intArrayOf(25, 100), shown.perCore)
        assertEquals(62, shown.percent)
    }

    @Test fun `idle times stand in for a hidden stat`() {
        idle(0, 0, 0)
        load.read()
        now = 1_000_000
        idle(0, 300_000, 450_000)
        assertEquals(25, load.read()!!.perCore[0])
        now = 2_000_000
        idle(0, 900_000, 2_000_000)
        assertEquals("counters that run ahead do not go below nothing", 0, load.read()!!.perCore[0])
    }

    @Test fun `a pause starts over, and a core that comes back waits for the next read`() {
        cores("cpu0 0 0 0 0 0 0 0 0 0 0")
        load.read()
        load.pause()
        cores("cpu0 50 0 0 50 0 0 0 0 0 0")
        assertNull(load.read())
        cores("cpu0 100 0 0 50 0 0 0 0 0 0", "cpu1 900 0 0 0 0 0 0 0 0 0")
        val shown = load.read()
        assertNotNull(shown)
        assertArrayEquals(intArrayOf(100, 0), shown!!.perCore)
        assertEquals(100, shown.percent)
    }
}
