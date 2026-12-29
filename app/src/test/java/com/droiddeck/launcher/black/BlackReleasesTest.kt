package com.droiddeck.launcher.black

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BlackReleasesTest {
    private val tag = "v0.1.0-rc1"
    private val hash = "d1c36930ca1a5ececf5d6843056b0eee820d4e0b5b34775712dca71e7ec42c44"
    private val release = """{"tag_name":"$tag","prerelease":true,"draft":false,"assets":[
        {"name":"black-$tag-android-arm64.zip","state":"uploaded","size":7159306,"digest":"sha256:$hash"}
    ]}"""

    @Test fun includesReleaseCandidatesAndStableBuilds() {
        val stable = release.replace(tag, "v0.1.0").replace("true", "false")
        val rows = BlackReleases.parse("[$stable,$release]")
        assertEquals(listOf(false, true), rows.map { it.preview })
        assertEquals(hash, rows.last().sha256)
        assertEquals("https://github.com/DanielD2G/black/releases/download/$tag/black-$tag-android-arm64.zip", rows.last().url)
    }

    @Test fun ignoresDraftsAndUnusableAssets() {
        for (bad in listOf("false" to "true", "arm64" to "x64", hash to "bad", "uploaded" to "open",
            "7159306" to "0", tag to "../bad")) {
            assertTrue(BlackReleases.parse("[${release.replace(bad.first, bad.second)}]").isEmpty())
        }
    }
}
