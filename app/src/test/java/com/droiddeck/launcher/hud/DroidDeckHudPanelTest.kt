package com.droiddeck.launcher.hud

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import com.droiddeck.launcher.session.SessionPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.time.Duration
import java.util.Base64
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DroidDeckHudPanelTest {
    @Test fun totalIncludesOnlyTheFramesActuallyGenerated() {
        val view = DroidDeckHudView(RuntimeEnvironment.getApplication())
        val stats = FrameStats()
        for (i in 1..180) stats.add(16_666_667L, i * 16_666_667L)
        view.setFrameStats(stats)
        view.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS +
            mapOf("hudSize" to "full", "fpsDecimal" to "0", "showFPS" to "1")))
        view.generatedFps = 52
        view.showForTest(SNAPSHOT, "BLACK", 3_000_000_000L)
        val lines = view.linesForTest()
        for (row in listOf("FPS112", "NATIVE60", "GEN52")) assertTrue(lines.toString(), lines.any { row in it })
        view.generatedFps = null
        view.showForTest(SNAPSHOT, "BLACK", 3_000_000_000L)
        assertTrue(view.linesForTest().none { "NATIVE" in it || "GEN" in it })
    }

    @Test fun minimalIsTheSizeTheHudStartsWith() {
        assertEquals(DroidDeckHudSize.MINIMAL, DroidDeckHudSize.from(DroidDeckHudConfig.DEFAULTS["hudSize"]))
    }

    @Test fun samplingTracksVisibleRowsAndTheCollapsedTab() {
        val app = RuntimeEnvironment.getApplication()
        val hud = DroidDeckHudView(app)
        fun configure(vararg changes: Pair<String, String>) {
            hud.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS + changes))
        }
        configure()
        assertTrue("showLow1" in hud.enabledRows)
        assertFalse("showCPUUsage" in hud.enabledRows)
        assertFalse("showBatteryTime" in hud.enabledRows)
        configure("hudSize" to "mega", "showLow1" to "0")
        assertFalse("showLow1" in hud.enabledRows)
        assertTrue("showCPUUsage" in hud.enabledRows)
        assertTrue("showPerCore" in hud.enabledRows)
        configure("hudDock" to "left")
        assertTrue(hud.enabledRows.isEmpty())
        configure("showBatteryTime" to "1")
        assertTrue("showBatteryTime" in hud.enabledRows)
    }

    @Test fun theHudStartsUnlocked() {
        assertEquals("0", DroidDeckHudConfig.DEFAULTS["hudLocked"])
    }

    @Test fun aLongPressCollapsesTheHudUnlessTheUserChoseToLockWithIt() {
        assertEquals("collapse", DroidDeckHudConfig.DEFAULTS["hudHold"])
        for ((hold, locked) in listOf("collapse" to "1", "collapse" to "0", "lock" to "1", "lock" to "0")) {
            val app = RuntimeEnvironment.getApplication()
            val hud = DroidDeckHudView(app)
            val parent = FrameLayout(app)
            parent.addView(hud, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
            hud.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS + ("hudHold" to hold) + ("hudLocked" to locked)))
            hud.showForTest(SNAPSHOT, "DXVK", 0L)
            val exactly = View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.EXACTLY)
            parent.measure(exactly, exactly)
            parent.layout(0, 0, 2000, 2000)
            val holds = ArrayList<Pair<Float, Float>>()
            val locks = ArrayList<Boolean>()
            hud.setOnHoldListener { x, y -> holds += x to y }
            hud.setOnLockChangedListener { locks += it }
            val down = SystemClock.uptimeMillis()
            MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, 30f, 20f, 0).also { hud.dispatchTouchEvent(it); it.recycle() }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ViewConfiguration.getLongPressTimeout() + 300L))
            MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, 30f, 20f, 0).also { hud.dispatchTouchEvent(it); it.recycle() }
            shadowOf(Looper.getMainLooper()).idle()
            if (hold == "collapse") {
                assertEquals("$hold/$locked collapses from where the press began", listOf(30f to 20f), holds)
                assertTrue("$hold/$locked leaves the lock alone", locks.isEmpty())
            } else {
                assertTrue("$hold/$locked does not collapse", holds.isEmpty())
                assertEquals("$hold/$locked toggles the lock", listOf(locked != "1"), locks)
            }
        }
    }

    @Test fun releasingTheFingerThatCollapsedTheHudDoesNotExpandItAgain() {
        val app = RuntimeEnvironment.getApplication()
        val hud = DroidDeckHudView(app)
        val parent = FrameLayout(app)
        parent.addView(hud, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        val config = DroidDeckHudConfig.DEFAULTS + ("hudSize" to "full")
        hud.applyConfig(DroidDeckHudConfig.encode(config))
        hud.showForTest(SNAPSHOT, "DXVK", 0L)
        val exactly = View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.EXACTLY)
        parent.measure(exactly, exactly)
        parent.layout(0, 0, 2000, 2000)
        val docks = ArrayList<String>()
        hud.setOnDockChangedListener { docks += it }
        hud.setOnHoldListener { _, _ -> hud.applyConfig(DroidDeckHudConfig.encode(config + ("hudDock" to "float"))) }
        val down = SystemClock.uptimeMillis()
        MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, 30f, 20f, 0).also { hud.dispatchTouchEvent(it); it.recycle() }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ViewConfiguration.getLongPressTimeout() + 300L))
        assertEquals(DroidDeckHudDock.FLOAT, hud.dock)
        MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, 30f, 20f, 0).also { hud.dispatchTouchEvent(it); it.recycle() }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("the release of the collapsing press is not a tap on the tab: $docks", docks.isEmpty())
        val next = SystemClock.uptimeMillis()
        MotionEvent.obtain(next, next, MotionEvent.ACTION_DOWN, 5f, 5f, 0).also { hud.dispatchTouchEvent(it); it.recycle() }
        MotionEvent.obtain(next, next + 40, MotionEvent.ACTION_UP, 5f, 5f, 0).also { hud.dispatchTouchEvent(it); it.recycle() }
        assertEquals("a later tap on the tab expands it", listOf("none"), docks)
    }

    @Test fun aFloatingTabIsATabWithoutAnEdge() {
        assertEquals(DroidDeckHudDock.FLOAT, DroidDeckHudDock.from("float"))
        val hud = DroidDeckHudView(RuntimeEnvironment.getApplication())
        hud.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS + ("hudSize" to "full") + ("hudDock" to "float")))
        hud.showForTest(SNAPSHOT, "DXVK", 0L)
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        hud.measure(unspecified, unspecified)
        assertTrue("a tab, not the panel: ${hud.measuredWidth}x${hud.measuredHeight}", hud.measuredWidth < 400 && hud.measuredHeight < 200)
    }

    @Test fun theGpuMemoryRowOnlyShowsWhereItCanBeRead() {
        val s = SNAPSHOT
        val unread = HudMetrics.Snapshot(s.cpuPercent, s.gpuPercent, s.cpuClockMhz, s.gpuClockMhz, s.cpuTempC, s.gpuTempC,
            s.ramUsedBytes, s.ramTotalBytes, s.ramPercent, null, s.battery, s.perCorePercent, s.perCoreClockMhz,
            s.swapUsedBytes, s.swapTotalBytes, s.netDownBps, s.netUpBps)
        for (size in DroidDeckHudSize.values().filter { "showVram" in it.rows }) {
            val app = RuntimeEnvironment.getApplication()
            val parent = FrameLayout(app)
            val view = DroidDeckHudView(app)
            parent.addView(view)
            parent.layout(0, 0, 4000, 1080)
            view.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS + mapOf("hudSize" to size.token, "showVram" to "1")))
            view.showForTest(s, "DX12", 0L)
            assertTrue("$size", view.linesForTest().any { "VRAM" in it })
            view.showForTest(unread, "DX12", 0L)
            assertFalse("$size", view.linesForTest().any { "VRAM" in it })
        }
    }

    @Test fun lowMetricsCanBeHiddenIndependentlyInEveryLayoutThatShowsThem() {
        val metrics = listOf("showLow1" to "1%", "showLow01" to "0.1%", "showLow001" to "0.01%")
        for (size in DroidDeckHudSize.values().filter { it != DroidDeckHudSize.PILL }) {
            for (mask in 0..7) {
                val app = RuntimeEnvironment.getApplication()
                val parent = FrameLayout(app)
                val view = DroidDeckHudView(app)
                parent.addView(view)
                parent.layout(0, 0, 4000, 1080)
                val settings = metrics.mapIndexed { index, (key, _) ->
                    key to if (mask and (1 shl index) != 0) "1" else "0"
                }.toMap()
                view.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS +
                    DroidDeckHudConfig.ORDER.associateWith { "0" } + settings + mapOf(
                    "hudSize" to size.token, "showFPSGraph" to "0", "showClock" to "0")))
                view.showForTest(SNAPSHOT, "DXVK", 0L)
                val lines = view.linesForTest().joinToString(" ")
                for ((index, metric) in metrics.withIndex()) {
                    val supported = metrics[index].first in size.rows
                    val expected = supported && mask and (1 shl index) != 0
                    val label = Regex("(?<![0-9.])${Regex.escape(metric.second)}")
                    assertEquals("$size, mask=$mask, ${metric.second}: $lines", expected, label.containsMatchIn(lines))
                }
            }
        }
    }

    @Test fun sideStripOffersOnlyTheOnePercentLow() {
        val readings = DroidDeckHudSize.SIDE_STRIP.rows
        assertEquals(listOf("showLow1"), readings.filter { it.startsWith("showLow") })
    }

    @Test fun sideStripFitsOneSideOfAWideScreenAndUsesItsOwnReadingOrder() {
        val app = RuntimeEnvironment.getApplication()
        val view = DroidDeckHudView(app)
        val config = DroidDeckHudConfig.DEFAULTS + mapOf(
            "hudSize" to "side_strip",
            "hudOrder" to "strip:showCPUUsage|showRAM;side_strip:showRAM|showFPS|showFPSGraph",
            "showClock" to "0",
        )
        view.applyConfig(DroidDeckHudConfig.encode(config))
        view.showForTest(SNAPSHOT, "DXVK", 0L)

        val density = app.resources.displayMetrics.density
        val height = (360 * density).toInt()
        val width = height * 21 / 9
        val sideMargin = (width - height * 16 / 9) / 2
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST),
        )

        assertTrue("HUD fits in one side margin", view.measuredWidth <= sideMargin)
        assertTrue("HUD is taller than it is wide", view.measuredHeight > view.measuredWidth)
        assertTrue("RAM is first", view.linesForTest().first().startsWith("RAM"))
        assertTrue("FPS is second", view.linesForTest()[1].startsWith("FPS"))
        assertTrue("The graph is inside the column", view.graphForTest()!!.right < view.measuredWidth)
    }

    @Test fun everySizeDrawsTheDPanelWithEverythingInsideIt() {
        val stats = FrameStats()
        var now = 1_000_000_000L
        repeat(2_000) { i ->
            val frametime = if (i == 1_700) 25_600_000L else 2_850_000L
            now += frametime
            stats.add(frametime, now)
        }
        val snapshot = SNAPSHOT
        for (size in DroidDeckHudSize.values()) {
            if (size == DroidDeckHudSize.STRIP) continue
            val view = DroidDeckHudView(RuntimeEnvironment.getApplication())
            view.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS + ("hudSize" to size.token)))
            view.setFrameStats(stats)
            view.showForTest(snapshot, "DXVK", now)
            val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            view.measure(unspecified, unspecified)
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))

            val png = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            println("DROIDDECKHUD-${size.token.uppercase()}-PNG ${Base64.getEncoder().encodeToString(png.toByteArray())}")

            val panel = view.panelForTest()!!
            assertTrue("$size panel inside the view",
                panel.left > 0f && panel.top > 0f && panel.right < view.width && panel.bottom < view.height)
            view.graphForTest()?.let { graph ->
                val r = view.panelRadiusForTest()
                val d = maxOf(panel.top + r - graph.top, graph.bottom - (panel.bottom - r), 0f)
                val edge = panel.right - r + sqrt(r * r - d * d)
                assertTrue("$size graph clears the round side", graph.right <= edge)
            }
        }
    }

    @Test fun aSwitchTurnsItsRowOff() {
        fun full(vararg settings: Pair<String, String>): List<String> {
            val values = LinkedHashMap(DroidDeckHudConfig.DEFAULTS)
            values["hudSize"] = DroidDeckHudSize.FULL.token
            for ((key, value) in settings) values[key] = value
            val view = DroidDeckHudView(RuntimeEnvironment.getApplication())
            view.applyConfig(DroidDeckHudConfig.encode(values))
            view.showForTest(SNAPSHOT, "DXVK", 0L)
            return view.linesForTest()
        }
        assertTrue(full().toString(), full().any { "RAM67%" in it })
        val noRam = full("showRAM" to "0")
        assertFalse(noRam.toString(), noRam.any { "RAM67%" in it })
        assertTrue(noRam.toString(), noRam.any { "FPS0.0" in it })
    }

    @Test fun theSavedOrderDecidesTheRowOrder() {
        fun only(order: String): List<String> {
            val off = DroidDeckHudConfig.ORDER.associateWith { "0" }
            val view = DroidDeckHudView(RuntimeEnvironment.getApplication())
            view.applyConfig(DroidDeckHudConfig.encode(
                DroidDeckHudConfig.DEFAULTS + off + mapOf(
                    "hudSize" to DroidDeckHudSize.FULL.token,
                    "showPower" to "1", "showFPS" to "1", "showRAM" to "1",
                    "showFPSGraph" to "0", "showClock" to "0", "hudOrder" to order,
                )))
            view.showForTest(SNAPSHOT, "DXVK", 0L)
            return view.linesForTest().filter { !it.startsWith("DroidDeck") }
        }
        val powerFirst = only("full:showPower|showFPS|showRAM")
        assertEquals(powerFirst.toString(), listOf("PWR", "FPS", "RAM"), powerFirst.map { it.take(3) })
        val ramFirst = only("full:showRAM|showFPS|showPower")
        assertEquals(ramFirst.toString(), listOf("RAM", "FPS", "PWR"), ramFirst.map { it.take(3) })
    }

    @Test fun optionalLowsCanBeSavedAndResetToOff() {
        val app = RuntimeEnvironment.getApplication()
        val defaults = DroidDeckHudConfig.load(app)
        assertEquals("1", defaults["showFPS"])
        assertEquals("1", defaults["showLow1"])
        assertEquals("0", defaults["showLow01"])
        assertEquals("0", defaults["showLow001"])

        val switches = mapOf("showLow01" to true, "showLow001" to true)
        DroidDeckHudConfig.choose(app, switches, emptyList())
        val saved = DroidDeckHudConfig.load(app)
        for (key in switches.keys) assertEquals("1", saved[key])

        DroidDeckHudConfig.reset(app)
        val reset = DroidDeckHudConfig.load(app)
        for (key in switches.keys) assertEquals("0", reset[key])
    }

    @Test fun aSaveKeepsTheLegacyOrderForTheOtherSizes() {
        val app = RuntimeEnvironment.getApplication()
        SessionPrefs.setDroidDeckHudConfig(app, "hudSize=strip,hudOrder=showRAM|showFPS")
        val saved = DroidDeckHudConfig.choose(app, emptyMap(), listOf("showFPS", "showRAM"))
        assertEquals(listOf("showRAM", "showFPS"), DroidDeckHudConfig.storedOrder(saved, DroidDeckHudSize.FULL))
        assertEquals(listOf("showFPS", "showRAM"), DroidDeckHudConfig.storedOrder(saved, DroidDeckHudSize.STRIP))
    }

    @Test fun thePillHeroIsWhicheverRowTheUserPutsFirst() {
        fun pill(order: String): List<String> {
            val off = DroidDeckHudConfig.ORDER.associateWith { "0" }
            val view = DroidDeckHudView(RuntimeEnvironment.getApplication())
            view.applyConfig(DroidDeckHudConfig.encode(
                DroidDeckHudConfig.DEFAULTS + off + mapOf(
                    "hudSize" to DroidDeckHudSize.PILL.token,
                    "showFPS" to "1", "showRAM" to "1", "showPower" to "1",
                    "showFPSGraph" to "0", "showClock" to "0",
                    "hudOrder" to order,
                )))
            view.showForTest(SNAPSHOT, "DXVK", 0L)
            return view.linesForTest()
        }
        val fpsFirst = pill("pill:showFPS|showRAM|showPower")
        assertTrue(fpsFirst.toString(), fpsFirst.any { it.trim() == "0.0fps" })
        val fpsLast = pill("pill:showRAM|showPower|showFPS")
        assertTrue(fpsLast.toString(), fpsLast.any { it.trim().startsWith("FPS") })
        assertFalse(fpsLast.toString(), fpsLast.any { it.trim() == "0.0fps" })
    }

    @Test fun stripIsOneLineAcrossTheParentWithTheClockOnTheRight() {
        val app = RuntimeEnvironment.getApplication()
        val parent = FrameLayout(app)
        val view = DroidDeckHudView(app)
        parent.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        parent.measure(View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        parent.layout(0, 0, 2400, 1080)
        view.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS + ("hudSize" to DroidDeckHudSize.STRIP.token) +
            ("showBattery" to "1")))
        view.showForTest(SNAPSHOT, "DXVK", 0L)
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        view.measure(unspecified, unspecified)

        assertTrue(view.isStrip)
        assertEquals(2400, view.measuredWidth)
        val lines = view.linesForTest()
        assertEquals(lines.toString(), 1, lines.size)
        val line = lines.single()
        listOf("DXVK", "fps", "1%", "GPU", "CPU", "RAM", "BAT 79%").forEach { assertTrue(line, it in line) }
        assertFalse(line, "0.1%" in line)
        assertFalse(line, "0.01%" in line)
        assertTrue(line, line.indexOf("DXVK") < line.indexOf("GPU") && line.indexOf("GPU") < line.indexOf("BAT"))

        val bitmap = Bitmap.createBitmap(view.measuredWidth, view.measuredHeight, Bitmap.Config.ARGB_8888)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        view.draw(Canvas(bitmap))
        val png = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("DROIDDECKHUD-STRIP-PNG ${Base64.getEncoder().encodeToString(png.toByteArray())}")
    }

    @Test fun stripLeavesOffWhatNoLongerFitsBeforeTheClock() {
        val app = RuntimeEnvironment.getApplication()
        val parent = FrameLayout(app)
        val view = DroidDeckHudView(app)
        parent.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        parent.measure(View.MeasureSpec.makeMeasureSpec(700, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY))
        parent.layout(0, 0, 700, 400)
        view.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS + ("hudSize" to DroidDeckHudSize.STRIP.token)))
        view.showForTest(SNAPSHOT, "DXVK", 0L)
        val line = view.linesForTest().single()
        assertTrue(line, "fps" in line)
        assertFalse(line, "BAT" in line)
    }

    @Test fun stripRecordsInLogicalCoordinatesBeforeTheBufferRotates() {
        val node = hudNode(3040, 72)
        assertEquals(3040, node.width)
        assertEquals(72, node.height)
        val canvas = node.beginRecording()
        try {
            assertEquals(3040, canvas.width)
            assertEquals(72, canvas.height)
            canvas.drawColor(Color.CYAN)
        } finally {
            node.endRecording()
        }
        assertTrue(node.hasDisplayList())
        node.discardDisplayList()
    }

    private val hudStyles = DroidDeckHudSize.values().map { it to DroidDeckHudDock.NONE } +
        DroidDeckHudDock.values().filter { it != DroidDeckHudDock.NONE }.map { DroidDeckHudSize.STRIP to it }

    private fun DroidDeckHudView.layoutContent() {
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        measure(unspecified, unspecified)
        layout(0, 0, measuredWidth, measuredHeight)
    }

    @Test fun everyStyleCanPublishWhenStationaryAndFallsBackDuringADragOrPreview() {
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup()
        try {
            val host = activity.get()
            val hud = DroidDeckHudView(host)
            val parent = FrameLayout(host)
            parent.addView(hud)
            host.setContentView(parent)
            parent.layout(0, 0, 2400, 1080)
            for ((size, dock) in hudStyles) {
                val style = "$size/$dock"
                hud.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS +
                    mapOf("hudSize" to size.token, "hudDock" to dock.token)))
                hud.showForTest(SNAPSHOT, "BLACK", 1_000_000_000L)
                hud.layoutContent()
                assertEquals(style, size == DroidDeckHudSize.STRIP && dock == DroidDeckHudDock.NONE, hud.isStrip)
                assertTrue(style, hud.canPublishHud)
                hud.setDockPreview(DroidDeckHudDock.RIGHT, 0.5f)
                assertFalse(style, hud.canPublishHud)
                hud.setDockPreview(DroidDeckHudDock.NONE, 0f)
                assertTrue(style, hud.canPublishHud)

                val down = SystemClock.uptimeMillis()
                fun touch(action: Int, dx: Float, elapsed: Long) {
                    MotionEvent.obtain(down, down + elapsed, action, 5f + dx, 5f, 0).also {
                        hud.dispatchTouchEvent(it)
                        it.recycle()
                    }
                }
                touch(MotionEvent.ACTION_DOWN, 0f, 0)
                touch(MotionEvent.ACTION_MOVE, 64f, 40)
                assertTrue(style, hud.isDragging)
                assertFalse(style, hud.canPublishHud)
                hud.settling = true
                touch(MotionEvent.ACTION_UP, 64f, 80)
                assertFalse(style, hud.isDragging)
                assertFalse(style, hud.canPublishHud)
                hud.settling = false
                assertTrue(style, hud.canPublishHud)
                hud.translationX = 0f
            }
            hud.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS +
                DroidDeckHudConfig.ORDER.associateWith { "0" }))
            assertTrue(hud.linesForTest().isEmpty())
            assertFalse("the old bounds cannot publish an empty panel", hud.canPublishHud)
            hud.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS))
            hud.layoutContent()
            assertTrue(hud.canPublishHud)
            parent.visibility = View.INVISIBLE
            assertFalse(hud.canPublishHud)
            parent.removeView(hud)
            assertFalse(hud.canPublishHud)
        } finally {
            activity.pause().stop().destroy()
        }
    }

    @Test fun stripUsesTheViewWhileTransformedHiddenOrAfterFailure() {
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup()
        try {
            val host = activity.get()
            val hud = DroidDeckHudView(host)
            val parent = FrameLayout(host)
            parent.addView(hud)
            host.setContentView(parent)
            parent.layout(0, 0, 2400, 1080)
            fun configure(dock: String) {
                hud.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS +
                    mapOf("hudSize" to "strip", "hudDock" to dock)))
                hud.showForTest(SNAPSHOT, "BLACK", 1_000_000_000L)
                hud.layout(0, 0, 2400, 72)
            }
            configure("none")
            assertTrue(hud.canPublishHud)
            hud.scaleX = 0.85f
            assertFalse(hud.canPublishHud)
            hud.scaleX = 1f
            hud.alpha = 0.8f
            assertFalse(hud.canPublishHud)
            hud.alpha = 1f
            hud.visibility = View.GONE
            assertFalse(hud.canPublishHud)
            hud.visibility = View.VISIBLE
            configure("left")
            assertFalse(hud.isStrip)
            assertTrue(hud.canPublishHud)
            configure("none")
            assertTrue(hud.canPublishHud)
            hud.releaseHudSurface(failed = true)
            configure("none")
            assertFalse(hud.canPublishHud)
            val bitmap = Bitmap.createBitmap(2400, 72, Bitmap.Config.ARGB_8888)
            hud.draw(Canvas(bitmap))
            assertTrue((0 until bitmap.width).any { bitmap.getPixel(it, 36) != 0 })
            // A replacement window after unlocking can try the surface again.
            val keyguard = shadowOf(host.getSystemService(android.app.KeyguardManager::class.java))
            keyguard.setKeyguardLocked(true)
            host.window.decorView.dispatchWindowVisibilityChanged(View.GONE)
            activity.pause().stop()
            assertFalse(hud.canPublishHud)
            keyguard.setKeyguardLocked(false)
            activity.restart().start().resume().visible()
            host.window.decorView.dispatchWindowVisibilityChanged(View.VISIBLE)
            configure("none")
            assertTrue(hud.canPublishHud)
        } finally {
            activity.pause().stop().destroy()
        }
    }

    @Test fun readingsThatFitKeepEveryPanelAndTabLaidOut() {
        val app = RuntimeEnvironment.getApplication()
        val parent = FrameLayout(app)
        val hud = DroidDeckHudView(app)
        parent.addView(hud)
        parent.layout(0, 0, 2400, 1080)
        for ((size, dock) in hudStyles) {
            val style = "$size/$dock"
            val stats = FrameStats()
            hud.setFrameStats(stats)
            hud.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS +
                mapOf("hudSize" to size.token, "hudDock" to dock.token, "showClock" to "0")))
            var now = 1_000_000_000L
            fun refresh(delta: Long) {
                repeat(120) { now += delta; stats.add(delta, now) }
                hud.showForTest(SNAPSHOT, "BLACK", now)
            }
            refresh(10_000_000L)
            hud.layoutContent()
            assertTrue(style, hud.linesForTest().any { "100.0" in it })
            val width = hud.contentWidth
            refresh(25_000_000L)
            assertTrue(style, hud.linesForTest().any { "40.0" in it })
            assertFalse(style, hud.isLayoutRequested)
            assertEquals(style, width, hud.contentWidth, 0f)
            refresh(10_000_000L)
            assertFalse(style, hud.isLayoutRequested)
            assertEquals(style, width, hud.contentWidth, 0f)
        }
    }

    @Test fun aTabGrowsForExtraDigitsAndGivesBackTheSpaceAfterAStyleChange() {
        val hud = DroidDeckHudView(RuntimeEnvironment.getApplication())
        val settings = DroidDeckHudConfig.DEFAULTS + ("hudDock" to "left")
        hud.applyConfig(DroidDeckHudConfig.encode(settings))
        hud.showForTest(SNAPSHOT, "BLACK", 0L)
        hud.layoutContent()
        val small = hud.width
        hud.generatedFps = 120
        hud.showForTest(SNAPSHOT, "BLACK", 0L)
        assertTrue(hud.isLayoutRequested)
        hud.layoutContent()
        assertTrue(hud.width > small)
        hud.generatedFps = null
        hud.showForTest(SNAPSHOT, "BLACK", 0L)
        assertFalse(hud.isLayoutRequested)
        hud.applyConfig(DroidDeckHudConfig.encode(settings + ("hudDock" to "float")))
        hud.layoutContent()
        assertEquals(small, hud.width)
    }

    @Test fun resizingTheWindowUpdatesTheStripAndDockWithoutAnotherReading() {
        val app = RuntimeEnvironment.getApplication()
        val root = FrameLayout(app)
        val host = DroidDeckHudHost(app, object : GameFrameSource {
            override val engine = "Black"
            override fun poll(stats: FrameStats) = false
        })
        host.attach(root, 0)
        val hud = root.getChildAt(0) as DroidDeckHudView
        hud.visibility = View.VISIBLE
        fun resize(w: Int) {
            val width = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
            val height = View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY)
            root.measure(width, height)
            root.layout(0, 0, w, 1000)
        }
        resize(2400)
        val config = DroidDeckHudConfig.DEFAULTS + ("hudSize" to "strip")
        hud.applyConfig(DroidDeckHudConfig.encode(config))
        hud.showForTest(SNAPSHOT, "BLACK", 1_000_000_000L)
        resize(2400)
        assertEquals(2400, hud.width)
        resize(2000)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(2000f, hud.contentWidth, 0f)
        resize(2000)
        assertEquals(2000, hud.width)
        hud.applyConfig(DroidDeckHudConfig.encode(config + ("hudDock" to "right")))
        resize(2000)
        assertEquals(2000f, hud.x + hud.width, 0.1f)
        resize(2400)
        assertEquals(2400f, hud.x + hud.width, 0.1f)
    }

    @Test fun stripReadingsChangeWithoutRelayingOutTheGame() {
        val app = RuntimeEnvironment.getApplication()
        val parent = FrameLayout(app)
        val hud = DroidDeckHudView(app)
        parent.addView(hud)
        parent.layout(0, 0, 2400, 1080)
        val stats = FrameStats()
        hud.setFrameStats(stats)
        hud.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS +
            mapOf("hudSize" to "strip", "showFPS" to "1", "showFPSGraph" to "1")))
        var now = 1_000_000_000L
        fun refresh(delta: Long) {
            repeat(120) { now += delta; stats.add(delta, now) }
            hud.showForTest(SNAPSHOT, "BLACK", now)
        }
        refresh(25_000_000L)
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        hud.measure(unspecified, unspecified)
        hud.layout(0, 0, hud.measuredWidth, hud.measuredHeight)
        val before = hud.linesForTest()
        refresh(10_000_000L)
        assertFalse(hud.isLayoutRequested)
        assertTrue(before != hud.linesForTest())
        assertEquals(2400, hud.width)
        assertTrue(hud.graphForTest() != null)
        parent.layout(0, 0, 2000, 1080)
        refresh(10_000_000L)
        assertTrue(hud.isLayoutRequested)
        hud.measure(unspecified, unspecified)
        assertEquals(2000, hud.measuredWidth)
    }

    @Test fun layerAndViewDrawTheSamePixelsAfterSwitchingStyles() {
        val app = RuntimeEnvironment.getApplication()
        val hud = DroidDeckHudView(app)
        val parent = FrameLayout(app)
        parent.addView(hud)
        parent.layout(0, 0, 2400, 1080)
        val stats = FrameStats()
        repeat(240) { stats.add(25_000_000L, (it + 1) * 25_000_000L) }
        hud.setFrameStats(stats)
        for ((size, dock) in hudStyles) {
            val style = "$size/$dock"
            val settings = DroidDeckHudConfig.DEFAULTS + mapOf(
                "hudSize" to size.token, "hudDock" to dock.token, "hudOpacity" to "45",
                "hudColor" to "soft", "hudOutline" to "75", "hudOutlineAccent" to "0",
                "showClock" to "0", "showSession" to "0")
            hud.applyConfig(DroidDeckHudConfig.encode(settings))
            hud.showForTest(SNAPSHOT, "BLACK", 6_000_000_000L)
            hud.layoutContent()
            val layer = Bitmap.createBitmap(hud.width, hud.height, Bitmap.Config.ARGB_8888)
            val view = Bitmap.createBitmap(hud.width, hud.height, Bitmap.Config.ARGB_8888)
            hud.drawHudContents(Canvas(layer))
            hud.draw(Canvas(view))
            assertTrue(style, layer.sameAs(view))
            assertTrue(style, Color.alpha(layer.getPixel(hud.width / 2, hud.height / 2)) > 0)
            if (dock != DroidDeckHudDock.NONE) {
                val square = dock == DroidDeckHudDock.LEFT || dock == DroidDeckHudDock.TOP
                assertEquals("$style top left corner", square, Color.alpha(layer.getPixel(2, 2)) > 0)
            } else if (!hud.isStrip) {
                val panel = requireNotNull(hud.panelForTest())
                val x = panel.left.toInt()
                val y = panel.centerY().toInt()
                assertTrue("$style outline glow", Color.alpha(layer.getPixel(x - 3, y)) > 0)
                assertEquals("$style outline", Color.rgb(200, 200, 200), layer.getPixel(x + 2, y))
            }
            hud.applyConfig(DroidDeckHudConfig.encode(settings + ("hudOpacity" to "100")))
            hud.layoutContent()
            layer.eraseColor(Color.TRANSPARENT)
            hud.drawHudContents(Canvas(layer))
            assertFalse("$style changing opacity replaces the cached background", layer.sameAs(view))
        }
    }

    @Test fun stripGraphClearsThePreviousTraceWhenFrameHistoryChanges() {
        val app = RuntimeEnvironment.getApplication()
        val parent = FrameLayout(app)
        val view = DroidDeckHudView(app)
        parent.addView(view)
        parent.layout(0, 0, 2400, 1080)
        val stats = FrameStats()
        var now = 1_000_000_000L
        repeat(300) { now += 25_000_000L; stats.add(25_000_000L, now) }
        view.setFrameStats(stats)
        view.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS +
            ("hudSize" to "strip") + ("showFPSGraph" to "1") + ("hudOpacity" to "100")))
        view.showForTest(SNAPSHOT, "DXVK", now)
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        view.measure(unspecified, unspecified)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        fun render() = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
            view.draw(Canvas(it))
        }
        val graph = requireNotNull(view.graphForTest())
        val x = (graph.left + graph.width() * 0.75f).toInt()
        val y = graph.centerY().toInt()
        val before = render()
        stats.reset()
        val after = render()
        assertTrue("the graph initially crosses its midpoint", before.getPixel(x, y) != after.getPixel(x, y))
        assertEquals("the previous trace is cleared to the strip background",
            after.getPixel(x, graph.top.toInt() + 2), after.getPixel(x, y))
    }

    @Test fun stripFollowsTheHudScaleInHeightAndKeepsTheFullWidth() {
        val app = RuntimeEnvironment.getApplication()
        val parent = FrameLayout(app)
        val view = DroidDeckHudView(app)
        parent.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        parent.measure(View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        parent.layout(0, 0, 2400, 1080)
        fun at(scale: Int): Pair<Float, Float> {
            view.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS + ("hudSize" to DroidDeckHudSize.STRIP.token) +
                ("hudScale" to scale.toString())))
            view.showForTest(SNAPSHOT, "DXVK", 0L)
            val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            view.measure(unspecified, unspecified)
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            val bitmap = Bitmap.createBitmap(view.measuredWidth, view.measuredHeight, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val png = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            println("DROIDDECKHUD-STRIP$scale-PNG ${Base64.getEncoder().encodeToString(png.toByteArray())}")
            return Pair(view.contentWidth, view.contentHeight)
        }
        val small = at(70); val big = at(150)
        assertEquals(2400f, small.first); assertEquals(2400f, big.first)
        assertEquals(big.second / small.second, 150f / 70f, 0.01f)
    }

    @Test fun pillShowsEachBatteryPartOnItsOwnSwitch() {
        fun pill(vararg settings: Pair<String, String>): String {
            val view = DroidDeckHudView(RuntimeEnvironment.getApplication())
            view.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS + ("hudSize" to DroidDeckHudSize.PILL.token) + settings))
            view.showForTest(SNAPSHOT, "DXVK", 0L)
            return view.linesForTest().toString()
        }
        val defaults = pill()
        assertTrue(defaults, defaults.contains("BAT.T"))
        assertTrue(defaults, defaults.contains("PWR"))
        assertFalse(defaults, defaults.contains("BAT79%"))
        val levelOn = pill("showBattery" to "1")
        assertTrue(levelOn, levelOn.contains("BAT79%"))
        val tempOff = pill("showBatteryTemp" to "0")
        assertFalse(tempOff, tempOff.contains("BAT.T"))
        assertTrue(tempOff, tempOff.contains("PWR"))
        val powerOff = pill("showPower" to "0")
        assertFalse(powerOff, powerOff.contains("PWR"))
        assertTrue(powerOff, powerOff.contains("BAT.T"))
    }

    @Test fun aLockedHudLetsTouchesThroughOnlyWhereAControlTakesThem() {
        val app = RuntimeEnvironment.getApplication()
        var reached = 0
        val under = View(app).apply {
            setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) reached++; true }
        }
        val hud = DroidDeckHudView(app)
        val parent = FrameLayout(app)
        parent.addView(under, FrameLayout.LayoutParams(2000, 2000))
        parent.addView(hud, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        var control = false
        hud.passesTouchAt = { _, _ -> control }
        val locks = ArrayList<Boolean>()
        hud.setOnLockChangedListener { locks += it }
        hud.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS + ("hudLocked" to "0") + ("hudHold" to "lock")))
        hud.showForTest(SNAPSHOT, "DXVK", 0L)
        val exactly = View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.EXACTLY)
        parent.measure(exactly, exactly)
        parent.layout(0, 0, 2000, 2000)
        assertTrue(hud.width > 0 && hud.height > 0)
        fun touch(holdMs: Long = 50L) {
            val x = hud.width / 2f; val y = hud.height / 2f
            val down = SystemClock.uptimeMillis()
            MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0).also { parent.dispatchTouchEvent(it); it.recycle() }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(holdMs))
            MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0).also { parent.dispatchTouchEvent(it); it.recycle() }
            shadowOf(Looper.getMainLooper()).idle()
        }
        control = true
        touch()
        assertEquals("an unlocked HUD keeps the touch (tap, drag, long press)", 0, reached)
        hud.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS + ("hudLocked" to "1") + ("hudHold" to "lock")))
        touch()
        assertEquals("a locked HUD passes it to the control under it", 1, reached)
        control = false
        touch()
        assertEquals("a locked HUD keeps a touch no control takes", 1, reached)
        touch(holdMs = ViewConfiguration.getLongPressTimeout() + 300L)
        assertEquals("a long press there unlocks it", listOf(false), locks)
    }

    @Test fun aDockedHudIsJustTheFpsTabAndATapBringsItBack() {
        val app = RuntimeEnvironment.getApplication()
        val hud = DroidDeckHudView(app)
        hud.applyConfig(DroidDeckHudConfig.encode(DroidDeckHudConfig.DEFAULTS + ("hudSize" to "full") + ("hudDock" to "left")))
        hud.showForTest(SNAPSHOT, "DXVK", 0L)
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        hud.measure(unspecified, unspecified)
        hud.layout(0, 0, hud.measuredWidth, hud.measuredHeight)
        assertEquals(DroidDeckHudDock.LEFT, hud.dock)
        assertTrue("a tab, not the panel: ${hud.width}x${hud.height}", hud.width < 400 && hud.height < 200)
        val docks = ArrayList<String>()
        hud.setOnDockChangedListener { docks += it }
        val down = SystemClock.uptimeMillis()
        MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, 5f, 5f, 0).also { hud.dispatchTouchEvent(it); it.recycle() }
        MotionEvent.obtain(down, down + 40, MotionEvent.ACTION_UP, 5f, 5f, 0).also { hud.dispatchTouchEvent(it); it.recycle() }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("a locked, docked HUD still answers a tap", listOf("none"), docks)
    }

    internal companion object {
        val SNAPSHOT = HudMetrics.Snapshot(64, 52, 3302, 1050, 89, 79, 10_800_000_000L, 16_000_000_000L, 67f,
            1_800_000_000L, HudMetrics.Battery(16f, false, 79, 34, null),
            intArrayOf(91, 91, 48, 50, 48, 19, 17, 73), intArrayOf(2265, 2265, 3148, 3148, 3148, 2956, 2956, 3302),
            2_700_000_000L, 6_400_000_000L, 31_000L, 9_000L)
    }
}
