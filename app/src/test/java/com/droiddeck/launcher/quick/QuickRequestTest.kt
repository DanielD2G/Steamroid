package com.droiddeck.launcher.quick

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class QuickRequestTest {
    private val id = "0123456789abcdef"
    private fun request(vararg fields: Pair<String, Any?>) =
        QuickRequest.parse(JSONObject(mapOf("id" to id, "app" to "2215430") + fields).toString())
    private fun refusal(vararg fields: Pair<String, Any?>): String =
        assertThrows(fields.toList().toString(), QuickRequest.Invalid::class.java) { request(*fields) }.message!!

    @Test fun `a full request is read`() {
        assertEquals(
            QuickRequest(id, "2215430", "n2-cpu", mapOf("BLACK_SURVEY" to "0", "BLACK_X" to "a b;\$(c)'\""), "-w \"two words\""),
            request("black" to "n2-cpu", "env" to JSONObject(mapOf("BLACK_SURVEY" to "0", "BLACK_X" to "a b;\$(c)'\"")),
                "args" to " -w \"two words\" "))
    }

    @Test fun `only Steam app ids are accepted`() {
        for (app in listOf("", "0", "012", "-1", "1 2", "4294967296", "99999999999", "1;reboot", "../1", "steam://run/1", "1\n2", "١٢"))
            assertTrue(app, "app id" in refusal("app" to app))
        refusal("app" to 12)
        assertThrows(QuickRequest.Invalid::class.java) { QuickRequest.parse("""{"id":"$id"}""") }
        assertEquals("4294967295", request("app" to "4294967295").app)
    }

    @Test fun `only free BLACK variables are accepted`() {
        for (name in listOf("PATH", "LD_PRELOAD", "black_x", "BLACK_", "BLACK_x", "XBLACK_A", "BLACK_A B", "BLACK_A=B", "BLACK_A\n"))
            assertTrue(name, "only BLACK_*" in refusal("env" to JSONObject(mapOf(name to "1"))))
        for (name in listOf("BLACK_STEAM_ROOT", "BLACK_GAME_ROOT", "BLACK_GAME_EXE", "BLACK_GAME_ARGS", "BLACK_PRESENT_FD", "BLACK_LAB_DIR"))
            assertTrue(name, "set by the launcher" in refusal("env" to JSONObject(mapOf(name to "1"))))
        refusal("env" to JSONObject(mapOf("BLACK_A" to 1)))
        refusal("env" to "BLACK_A=1")
        refusal("env" to JSONObject((0..64).associate { "BLACK_A$it" to "1" }))
    }

    @Test fun `hostile text is refused`() {
        for (text in listOf("a\nb", "a\u0000b", "\u001b[2J", "x".repeat(4097))) {
            refusal("args" to text)
            refusal("env" to JSONObject(mapOf("BLACK_A" to text)))
        }
        for (black in listOf("", "../black", "/data/x", "a/b", "a\nb", "-x", "x".repeat(41))) refusal("black" to black)
        for (bad in listOf("", "xyz", "0123", "../01234567", "0123456789ABCDEF")) refusal("id" to bad)
        refusal("url" to "steam://run/1")
        for (text in listOf("", "[]", "null", "{")) assertThrows(QuickRequest.Invalid::class.java) { QuickRequest.parse(text) }
    }
}
