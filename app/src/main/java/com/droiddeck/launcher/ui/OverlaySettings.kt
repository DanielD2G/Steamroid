package com.droiddeck.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.droiddeck.launcher.R
import com.droiddeck.launcher.gpu.GpuInfo
import com.droiddeck.launcher.hud.DroidDeckHudConfig
import com.droiddeck.launcher.hud.DroidDeckHudSize
import com.droiddeck.launcher.hud.DroidDeckHudView
import com.droiddeck.launcher.hud.FrameStats
import com.droiddeck.launcher.hud.DroidDeckHudHost.Companion.cleanGpuName

/** How the performance overlay looks in every game, with the overlay itself above to see each change. */
@Composable
internal fun OverlaySettings(host: MenuHost) {
    val context = LocalContext.current
    var cfg by remember { mutableStateOf<Map<String, String>>(DroidDeckHudConfig.load(context)) }
    fun set(key: String, value: String) { cfg = DroidDeckHudConfig.set(context, key, value) }
    fun on(key: String) = cfg[key] == "1"
    @Composable fun toggle(key: String, label: Int) = ToggleRow(host, key, stringResource(label), null, on(key)) { set(key, if (it) "1" else "0") }
    @Composable fun choice(key: String, label: Int, now: String, options: List<Pair<String, String>>) = ChoiceRow(host, key, stringResource(label), null, options, now) { set(key, it) }
    @Composable fun number(key: String, label: Int, fallback: Int, values: IntProgression, unit: String) {
        val now = cfg[key]?.toIntOrNull() ?: fallback
        choice(key, label, now.toString(), (values.toList() + now).distinct().sorted().map { it.toString() to "$it$unit" })
    }
    val size = DroidDeckHudSize.from(cfg["hudSize"])

    SettingsGroup(stringResource(R.string.overlay_look)) {
        OverlaySample(cfg)
        val rows = DroidDeckHudSize.rowsFor(size, cfg)
        var editing by remember { mutableStateOf(false) }
        ActionRow(stringResource(R.string.hud_group_metrics), stringResource(R.string.overlay_readings_hint), stringResource(R.string.overlay_readings_pick), { editing = true }, modifier = Modifier.testTag("setting-hud-readings"))
        if (editing) HudReadingsDialog(
            visible = rows, initialOrder = rows, initialOn = rows.associateWith { on(it) }, onDismiss = { editing = false },
            onSave = { switches, order -> cfg = DroidDeckHudConfig.choose(context, switches, order) }, onReset = { cfg = DroidDeckHudConfig.clearOrder(context) },
        )
        number("hudScale", R.string.hud_scale, 100, 50..150 step 10, "%")
        number("hudOpacity", R.string.drawer_hud_opacity, 80, 0..100 step 10, "%")
        choice("hudColor", R.string.drawer_hud_color, cfg["hudColor"] ?: "mid", listOf("soft" to stringResource(R.string.hud_color_soft), "mid" to stringResource(R.string.hud_color_mid), "vivid" to stringResource(R.string.hud_color_vivid)))
        number("hudOutline", R.string.hud_outline, 40, 0..100 step 20, "%")
        choice("hudOutlineAccent", R.string.hud_outline_color, if (cfg["hudOutlineAccent"] == "0") "0" else "1", listOf("0" to stringResource(R.string.hud_outline_gray), "1" to stringResource(R.string.hud_outline_theme)))
        toggle("fpsDecimal", R.string.hud_metric_decimal)
        toggle("showClock", R.string.hud_metric_clock)
        toggle("showFPSGraph", R.string.hud_metric_graph)
    }
    SettingsGroup(stringResource(R.string.overlay_touch)) {
        toggle("hudLocked", R.string.hud_locked)
        toggle("hudSnap", R.string.hud_snap)
        choice("hudHold", R.string.hud_hold, if (cfg["hudHold"] == DroidDeckHudConfig.HOLD_LOCKS) DroidDeckHudConfig.HOLD_LOCKS else "collapse",
            listOf("collapse" to stringResource(R.string.hud_hold_collapse), DroidDeckHudConfig.HOLD_LOCKS to stringResource(R.string.hud_hold_lock)))
    }
    SettingsGroup(stringResource(R.string.hud_group_temps)) {
        choice("tempUnit", R.string.hud_temp_unit, if (cfg["tempUnit"].equals("f", true)) "f" else "c", listOf("c" to "°C", "f" to "°F"))
        val bands = if (cfg["tempBands"] == "0") "0" else if (cfg["tempAuto"] == "0") "2" else "1"
        ChoiceRow(host, "tempBands", stringResource(R.string.hud_temp_bands), null, listOf("0" to stringResource(R.string.hud_temp_bands_off), "1" to stringResource(R.string.hud_temp_bands_auto), "2" to stringResource(R.string.hud_temp_bands_manual)), bands) {
            set("tempBands", if (it == "0") "0" else "1")
            set("tempAuto", if (it == "2") "0" else "1")
        }
        if (bands == "2") {
            number("tempRedCpu", R.string.hud_temp_red_cpu, 90, 50..110 step 5, "°C")
            number("tempRedGpu", R.string.hud_temp_red_gpu, 90, 50..110 step 5, "°C")
            number("tempRedBat", R.string.hud_temp_red_battery, 48, 35..60 step 5, "°C")
        }
        ActionRow(stringResource(R.string.hud_reset), null, stringResource(R.string.hud_reset_button), { cfg = DroidDeckHudConfig.reset(context) })
    }
}

private const val SAMPLE_MS = 500L
private const val SAMPLE_FRAMES = 30

/** The overlay as a game at 60 FPS shows it. */
@Composable
private fun OverlaySample(cfg: Map<String, String>) {
    val stats = remember { FrameStats() }
    Box(
        Modifier.fillMaxWidth().heightIn(min = 110.dp).background(Brush.linearGradient(listOf(Color(0xFF2B4C68), Color(0xFF16202B), Color(0xFF3B2A44)))).padding(16.dp).testTag("overlay-sample"),
        contentAlignment = Alignment.CenterStart,
    ) {
        AndroidView(
            factory = { context ->
                object : DroidDeckHudView(context) {
                    private var now = 0L
                    private val feed = object : Runnable {
                        override fun run() {
                            for (i in 0 until SAMPLE_FRAMES) {
                                val took = 16_666_667L + (if (i % 9 == 4) 3_400_000L else if (i % 2 == 0) 350_000L else -350_000L)
                                now += took
                                stats.add(took, now)
                            }
                            onFrames()
                            postDelayed(this, SAMPLE_MS)
                        }
                    }
                    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(feed) }
                    override fun onDetachedFromWindow() { removeCallbacks(feed); super.onDetachedFromWindow() }
                    override fun onTouchEvent(event: android.view.MotionEvent) = false
                }.apply {
                    setFrameStats(stats)
                    setGpuModel(cleanGpuName(GpuInfo.detect().displayName(context)))
                    setEngineLabel("BLACK")
                }
            },
            update = { it.applyConfig(DroidDeckHudConfig.encode(cfg + ("hudDock" to "none"))) },
        )
    }
}
