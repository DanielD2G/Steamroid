package com.droiddeck.launcher

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class NoRecreateTest {
    // recreate() keeps the window, and Compose content set on it afterwards never recomposes.
    @Test fun activitiesNeverRecreateThemselves() {
        for (name in listOf("droiddeck/launcher/FrontEndActivity.kt", "danielg/droiddeck/black/BlackActivity.java")) {
            val calls = File("src/main/java/com/$name").readLines().withIndex()
                .filter { (_, line) -> Regex("""\brecreate\(\)""").containsMatchIn(line.substringBefore("//")) }
            assertEquals(name, emptyList<Int>(), calls.map { it.index + 1 })
        }
    }
}
