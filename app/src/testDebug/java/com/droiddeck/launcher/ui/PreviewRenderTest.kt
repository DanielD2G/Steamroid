package com.droiddeck.launcher.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.media.ImageReader
import android.view.Gravity
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Draws every preview case with Robolectric's native graphics and saves it as a PNG under app/build/preview-renders/,
 * so UI changes can be looked at without a device. Fails on a preview that throws or draws a single flat colour.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
internal abstract class PreviewRenders(private val case: PreviewCase, private val size: String) {
    private val language: String? = System.getProperty("previewLang")

    /** Set before the activity exists, so that the dialogs speak it too. */
    @get:Rule(order = 0) val speaks = object : ExternalResource() {
        override fun before() { language?.let { RuntimeEnvironment.setQualifiers("+$it") } }
    }
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun render() {
        compose.mainClock.autoAdvance = false
        compose.setContent { case.content() }
        // The clock is paused, so step it while waiting: navigation and the loads that make a case ready run in frames.
        compose.waitUntil(timeoutMillis = 15_000) { compose.mainClock.advanceTimeByFrame(); case.ready() }
        // Entrance animations settle well within this.
        settle()
        case.scrolled?.let { (tag, dp) ->
            compose.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, dp * compose.density.density) }
            settle()
        }
        for (tag in if (size == "tall") case.tallClicks else case.clicks) {
            compose.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
            settle()
        }
        compose.runOnIdle { save() }
    }

    private fun settle() {
        // A menu opens in a window of its own, which is measured and placed before it starts moving.
        repeat(3) {
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
        }
    }

    private fun save() {
        // A dialog or a menu has its own window, over the ones before it.
        val views = WindowInspector.getGlobalWindowViews()
        val view = views.first()
        assertTrue("${case.name}: empty bounds", view.width > 0 && view.height > 0)
        // Fades and blurs are layers of their own, which only a hardware canvas has.
        val scene = RenderNode("preview").apply { setPosition(0, 0, view.width, view.height) }
        val canvas = scene.beginRecording()
        for (window in views) {
            val at = window.layoutParams as? WindowManager.LayoutParams
            canvas.save()
            if (window !== view && at != null) {
                if (at.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0) canvas.drawColor(Color.argb((at.dimAmount * 255).toInt(), 0, 0, 0))
                // The system centres a dialog, and a menu says where it goes.
                if (at.gravity == Gravity.CENTER) canvas.translate((view.width - window.width) / 2f, (view.height - window.height) / 2f)
                else canvas.translate(at.x.toFloat(), at.y.toFloat())
            }
            window.draw(canvas)
            canvas.restore()
        }
        scene.endRecording()
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        ImageReader.newInstance(view.width, view.height, PixelFormat.RGBA_8888, 1).use { reader ->
            val renderer = HardwareRenderer()
            renderer.setSurface(reader.surface)
            renderer.setContentRoot(scene)
            renderer.createRenderRequest().syncAndDraw()
            reader.acquireNextImage().use { image.copyPixelsFromBuffer(it.planes[0].buffer) }
            renderer.destroy()
        }
        val pixels = IntArray(image.width * image.height)
        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        assertTrue("${case.name}: drew one flat colour", pixels.any { it != pixels.first() })
        val out = File("build/preview-renders/${listOfNotNull(size, language).joinToString("-")}/${case.name}.png")
        out.parentFile?.mkdirs()
        out.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }
}

/** One class for each size, so they run side by side. `-Ppreviews=<regex>` draws only the cases whose whole name matches. */
private fun cases(): List<Array<Any>> {
    val only = System.getProperty("previews")?.let(::Regex)
    return previewCases.filter { only == null || only.matches(it.name) }.map { arrayOf(it) }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
internal class HandheldPreviewRenderTest(case: PreviewCase) : PreviewRenders(case, "handheld") {
    companion object {
        @JvmStatic @Parameters(name = "{0}")
        fun all() = cases()
    }
}

/** The Lenovo tablet the project is tried on, 3040x1904 at 440 dpi, with fewer pixels to each dp so it fits in memory. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "sw692dp-w1105dp-h692dp-land-xhdpi")
internal class TabletPreviewRenderTest(case: PreviewCase) : PreviewRenders(case, "tablet") {
    companion object {
        @JvmStatic @Parameters(name = "{0}")
        fun all() = cases()
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w540dp-h960dp-port-xhdpi")
internal class PortraitPreviewRenderTest(case: PreviewCase) : PreviewRenders(case, "portrait") {
    companion object {
        @JvmStatic @Parameters(name = "{0}")
        fun all() = cases()
    }
}

/** A 21:9 phone held upright, where side panels and two-column rows run out of width first. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h960dp-port-xhdpi")
internal class TallPreviewRenderTest(case: PreviewCase) : PreviewRenders(case, "tall") {
    companion object {
        @JvmStatic @Parameters(name = "{0}")
        fun all() = cases()
    }
}
