package com.droiddeck.launcher

import java.util.Properties

/** What identifies this build. Kept out of BuildConfig, where every commit would recompile the app. */
object BuildInfo {
    private val values = Properties().apply {
        BuildInfo::class.java.getResourceAsStream("/droiddeck-build.properties")?.use { load(it) }
    }

    val LABEL: String = values.getProperty("label", "")
    val COMMIT: String = values.getProperty("commit", "")
    val BLACK_COMMIT: String = values.getProperty("black", "")
}
