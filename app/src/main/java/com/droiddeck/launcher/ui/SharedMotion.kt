package com.droiddeck.launcher.ui

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.sin


internal class Flight(
    val from: Rect,
    val to: Density.() -> Offset?,
    val color: Color? = null,
    val onHalf: () -> Unit = {},
    val onLand: () -> Unit = {},
) {
    val id = SystemClock.uptimeMillis() * 1000 + (next++ % 1000)

    private companion object { var next = 0L }
}

@Composable
internal fun FlightDot(f: Flight, origin: Offset, onDone: () -> Unit) {
    val pal = LocalPalette.current
    val color = f.color ?: pal.signal
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        t.animateTo(1f, Motion.tw(150, easing = FastOutSlowInEasing))
        coroutineScope {
            launch { delay(Motion.ms(150).toLong()); f.onHalf() }
            t.animateTo(2f, Motion.tw(300, easing = FastOutSlowInEasing))
        }
        f.onLand()
        onDone()
    }
    Canvas(Modifier.fillMaxSize()) {
        val r = 7.dp.toPx()
        val from = f.from.translate(-origin)
        val a = from.center
        val b = (f.to(this) ?: return@Canvas) - origin
        val v = t.value
        if (v < 1f) {
            val w = lerp(from.width, 2 * r, (v * 1.4f).coerceAtMost(1f))
            val h = lerp(from.height, 2 * r, ((v - 0.25f) / 0.75f).coerceIn(0f, 1f))
            val k = 1f - 0.15f * sin(PI * v).toFloat()
            drawRoundRect(color, Offset(a.x - w * k / 2, a.y - h * k / 2), Size(w * k, h * k), CornerRadius(minOf(w, h) * k / 2))
        } else {
            val p = v - 1f
            val c = Offset((a.x + b.x) / 2, minOf(a.y, b.y) - 80.dp.toPx())
            val q = 1f - p
            val pos = Offset(q * q * a.x + 2 * q * p * c.x + p * p * b.x, q * q * a.y + 2 * q * p * c.y + p * p * b.y)
            val d = Offset(2 * q * (c.x - a.x) + 2 * p * (b.x - c.x), 2 * q * (c.y - a.y) + 2 * p * (b.y - c.y))
            val stretch = sin(PI * p).toFloat()
            val angle = atan2(d.y, d.x) * 180f / PI.toFloat()
            rotate(angle, pos) {
                val w = 2 * r * (1f + 0.5f * stretch)
                val h = 2 * r * (1f - 0.25f * stretch)
                drawOval(color, Offset(pos.x - w / 2, pos.y - h / 2), Size(w, h))
            }
        }
    }
}
