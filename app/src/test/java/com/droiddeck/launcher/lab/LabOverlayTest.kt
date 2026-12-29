package com.droiddeck.launcher.lab

import android.app.Application
import com.droiddeck.launcher.BuildInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class LabOverlayTest {
    private lateinit var app: Application
    private lateinit var root: File
    private val injected = mutableListOf<File>()
    private val originalInject = LabOverlay.injectDex
    private val originalResources = LabOverlay.openResources

    @Before fun prepare() {
        app = RuntimeEnvironment.getApplication()
        app.applicationInfo.sourceDir = "/data/app/~~test==/com.droiddeck.launcher-test==/base.apk"
        root = LabOverlay.root(app).apply { deleteRecursively(); mkdirs() }
        LabOverlay.injectDex = { _, apk -> injected += apk }
        LabOverlay.openResources = { null }
    }

    @After fun restore() {
        LabOverlay.injectDex = originalInject
        LabOverlay.openResources = originalResources
        root.deleteRecursively()
    }

    private fun stage(dir: String, commit: String = BuildInfo.COMMIT, apk: String = app.applicationInfo.sourceDir) =
        File(root, dir).apply {
            mkdirs()
            File(this, "overlay.apk").writeText("dex")
            File(this, "overlay.json").writeText("""{"label":"feat/x @ abc1234","baseCommit":"$commit","baseApk":"$apk"}""")
        }

    private fun send(commit: String = BuildInfo.COMMIT, sha256: String = DEX_SHA256): LabOverlay.Info {
        LabOverlay.incoming(app).apply { parentFile!!.mkdirs() }.writeText("dex")
        return LabOverlay.accept(
            app, """{"label":"feat/z @ 0123456","baseCommit":"$commit","baseApk":"${app.applicationInfo.sourceDir}"}""", sha256,
        )
    }

    @Test fun aBuildSentOverAdbReplacesTheOneWaiting() {
        stage("next")
        assertEquals("feat/z @ 0123456", send().label)
        LabOverlay.load(app, mainProcess = true)
        assertEquals("feat/z @ 0123456", LabOverlay.active?.label)
    }

    @Test fun aDamagedOrForeignBuildSentOverAdbIsNotStaged() {
        assertThrows(IllegalStateException::class.java) { send(sha256 = "00") }
        assertThrows(IllegalStateException::class.java) { send(commit = "0000000") }
        assertFalse(File(root, "next").exists())
    }

    @Test fun classesSavedByAnEarlierStartDoNotHideTheBuild() {
        val images = File(app.cacheDir, "oat_primary")
        val image = File(images, "arm64/base.art").apply { parentFile!!.mkdirs(); writeText("classes") }
        stage("active")
        LabOverlay.load(app, mainProcess = true)
        assertNull(LabOverlay.active)
        assertEquals(LabOverlay.SKIPPED_APP_IMAGE, LabOverlay.skipped)
        assertFalse(image.exists())
        LabOverlay.load(app, mainProcess = true)
        assertNotNull(LabOverlay.active)
        assertTrue(images.isFile)
        File(root, "active").deleteRecursively()
        LabOverlay.load(app, mainProcess = true)
        assertFalse(images.exists())
    }

    @Test fun theBuildIdentityComesFromTheGeneratedResource() {
        assertTrue(BuildInfo.COMMIT.matches(Regex("[0-9a-f]{40}")))
        assertTrue(BuildInfo.LABEL.isNotEmpty())
    }

    @Test fun aBuildForThisInstallIsLoaded() {
        stage("active")
        LabOverlay.load(app, mainProcess = true)
        assertEquals("feat/x @ abc1234", LabOverlay.active?.label)
        assertEquals(listOf(File(root, "active/overlay.apk")), injected)
        assertEquals(1, LabOverlay.failedStarts(root))
    }

    @Test fun aStagedBuildIsPromotedAtStart() {
        stage("next")
        File(root, "starts").writeText("2")
        LabOverlay.load(app, mainProcess = true)
        assertFalse(File(root, "next").exists())
        assertNotNull(LabOverlay.active)
        assertEquals(1, LabOverlay.failedStarts(root))
    }

    @Test fun aBuildForAnotherInstallIsTurnedOff() {
        stage("active", commit = "0000000")
        LabOverlay.load(app, mainProcess = true)
        assertNull(LabOverlay.active)
        assertTrue(injected.isEmpty())
        assertFalse(File(root, "active").exists())
        assertEquals("OTHER_INSTALL", LabOverlay.skipped)
    }

    @Test fun aBuildForAnEarlierInstallOfTheSameCommitIsTurnedOff() {
        stage("active", apk = "/data/app/old/base.apk")
        LabOverlay.load(app, mainProcess = true)
        assertNull(LabOverlay.active)
        assertEquals("OTHER_INSTALL", LabOverlay.skipped)
    }

    @Test fun aBuildThatKeepsFailingToStartIsTurnedOff() {
        stage("active")
        File(root, "starts").writeText("2")
        LabOverlay.load(app, mainProcess = true)
        assertNull(LabOverlay.active)
        assertEquals("DID_NOT_START", LabOverlay.skipped)
    }

    @Test fun otherProcessesLoadWithoutCountingStarts() {
        stage("active")
        LabOverlay.load(app, mainProcess = false)
        assertNotNull(LabOverlay.active)
        assertEquals(0, LabOverlay.failedStarts(root))
    }

    @Test fun noBuildMeansNothingIsLoaded() {
        LabOverlay.load(app, mainProcess = true)
        assertNull(LabOverlay.active)
        assertTrue(injected.isEmpty())
    }

    @Test fun aNewBuildReplacesTheOneInUse() {
        stage("active", commit = "0000000")
        stage("next")
        LabOverlay.load(app, mainProcess = true)
        assertNotNull(LabOverlay.active)
        assertEquals(listOf("active", "starts"), root.list()!!.sorted())
    }

    private companion object {
        const val DEX_SHA256 = "9d0fbf9349f646f1435072f2b0212084752ef4601bd6b012fbbe61b6c5e03930"
    }
}
