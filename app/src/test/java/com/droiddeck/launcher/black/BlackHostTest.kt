package com.droiddeck.launcher.black

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class BlackHostTest {
    private fun game() = BlackHost.Game("7", "Game", File("x.log"), false, "Black")

    @Test fun `a crash is told and a game the player closed is not`() {
        assertNull(game().failure(0, "ignored"))
        assertEquals("", game().failure(139, ""))
        assertEquals("stopped: x", game().failure(1, "stopped: x"))
        assertNull(game().also { it.quit() }.failure(143, ""))
    }

    @Test fun `a program that starts after the player closed the game is not kept`() {
        val process = ProcessBuilder("sleep", "30").start()
        try {
            assertEquals(true, game().follow(process))
            assertEquals(false, game().also { it.quit() }.follow(process))
        } finally {
            process.destroyForcibly()
        }
    }
}
