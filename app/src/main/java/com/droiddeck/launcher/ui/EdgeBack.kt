package com.droiddeck.launcher.ui

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.Window
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.graphics.ColorUtils
import kotlin.math.abs

/**
 * Going back with a swipe in from either side. Some tablets, Lenovo's among them, turn Android's own gesture off over
 * anything declared as a game. Where Android does take the swipe, it cancels the touches here and only its Back counts.
 */
internal class EdgeBack private constructor(private val window: Window, private val base: Window.Callback, private val onBack: () -> Unit) : Window.Callback by base {
    private enum class Phase { IDLE, WATCHING, TAKEN }

    private val view get() = window.decorView
    private val density = window.context.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(window.context).scaledTouchSlop * 2
    private val arrow = Arrow(density)
    private var phase = Phase.IDLE
    private var fromLeft = true
    private var startX = 0f
    private var startY = 0f
    private var armed = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                fromLeft = startX <= EDGE_DP * density
                phase = if (event.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN) && (fromLeft || startX >= view.width - EDGE_DP * density)) Phase.WATCHING else Phase.IDLE
                armed = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (phase == Phase.WATCHING) phase = Phase.IDLE
            MotionEvent.ACTION_MOVE -> if (phase != Phase.IDLE) {
                val inward = if (fromLeft) event.x - startX else startX - event.x
                val along = abs(event.y - startY)
                if (phase == Phase.WATCHING) {
                    if (along > slop && along > inward) phase = Phase.IDLE
                    else if (inward > slop) {
                        phase = Phase.TAKEN
                        val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                        base.dispatchTouchEvent(cancel)
                        cancel.recycle()
                        arrow.show(this.view, fromLeft, startY)
                    }
                }
                if (phase == Phase.TAKEN) {
                    val far = inward >= FIRE_DP * density
                    if (far != armed) {
                        armed = far
                        arrow.arm(far)
                        if (far) view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE else HapticFeedbackConstants.CLOCK_TICK)
                    }
                    arrow.pull(inward / (FIRE_DP * density))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (phase == Phase.TAKEN) {
                phase = Phase.IDLE
                val go = armed && event.actionMasked == MotionEvent.ACTION_UP
                arrow.leave()
                if (go) onBack()
                return true
            }
        }
        return phase == Phase.TAKEN || base.dispatchTouchEvent(event)
    }

    // Kotlin does not delegate an interface's default methods.
    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>?, menu: Menu?, deviceId: Int) = base.onProvideKeyboardShortcuts(data, menu, deviceId)
    override fun onPointerCaptureChanged(hasCapture: Boolean) = base.onPointerCaptureChanged(hasCapture)

    /** The round arrow that comes out of the side and turns white once letting go would go back. */
    private class Arrow(private val density: Float) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = 2.6f * density }
        private val chevron = Path()
        private var host: View? = null
        private var left = true
        private var y = 0f
        private var out = 0f
        private var lit = 0f
        private var leaving: ValueAnimator? = null
        private var lighting: ValueAnimator? = null

        fun show(view: View, fromLeft: Boolean, at: Float) {
            leaving?.cancel()
            host?.overlay?.remove(this)
            host = view
            left = fromLeft
            y = at.coerceIn(RADIUS * 2 * density, (view.height - RADIUS * 2 * density).coerceAtLeast(RADIUS * 2 * density))
            out = 0f
            lit = 0f
            setBounds(0, 0, view.width, view.height)
            view.overlay.add(this)
        }

        fun pull(fraction: Float) {
            // Past the point where it goes back it only gives a little.
            out = if (fraction <= 1f) fraction.coerceAtLeast(0f) else 1f + 0.25f * (1f - 1f / fraction)
            host?.invalidate()
        }

        fun arm(on: Boolean) {
            lighting?.cancel()
            lighting = ValueAnimator.ofFloat(lit, if (on) 1f else 0f).apply { duration = Motion.ms(110).toLong(); addUpdateListener { lit = it.animatedValue as Float; host?.invalidate() }; start() }
        }

        fun leave() {
            lighting?.cancel()
            leaving = ValueAnimator.ofFloat(out, 0f).apply {
                duration = Motion.ms(170).toLong()
                addUpdateListener { out = it.animatedValue as Float; host?.invalidate() }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) { host?.overlay?.remove(this@Arrow); host = null }
                })
                start()
            }
        }

        override fun draw(canvas: Canvas) {
            val r = RADIUS * density * (0.8f + 0.2f * out.coerceAtMost(1f) + 0.08f * lit)
            val inset = -r + (r * 2 + 14 * density) * out
            val x = if (left) inset else bounds.width() - inset
            val alpha = (out * 2f).coerceIn(0f, 1f)
            paint.color = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(MENU, WHITE, lit), (alpha * 245).toInt())
            canvas.drawCircle(x, y, r, paint)
            line.color = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(WHITE, PAGE, lit), (alpha * 255).toInt())
            val a = r * 0.34f
            chevron.rewind()
            chevron.moveTo(x + a * 0.55f, y - a)
            chevron.lineTo(x - a * 0.45f, y)
            chevron.lineTo(x + a * 0.55f, y + a)
            canvas.drawPath(chevron, line)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(filter: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT

        private companion object {
            const val RADIUS = 22f
            const val MENU = 0xFF23262E.toInt()
            const val PAGE = 0xFF0E141B.toInt()
            const val WHITE = 0xFFFFFFFF.toInt()
        }
    }

    companion object {
        const val EDGE_DP = 24
        private const val FIRE_DP = 56

        /** Call once, when the window has its content. */
        @JvmStatic fun install(window: Window, onBack: Runnable) {
            val base = window.callback ?: return
            if (base is EdgeBack) return
            window.callback = EdgeBack(window, base) { onBack.run() }
            if (Build.VERSION.SDK_INT < 29) return
            // Android shows its bars on a swipe from a side that is not excluded.
            val edge = (EDGE_DP * window.context.resources.displayMetrics.density).toInt()
            val exclude = { view: View -> view.systemGestureExclusionRects = listOf(Rect(0, 0, edge, view.height), Rect(view.width - edge, 0, view.width, view.height)) }
            window.decorView.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ -> exclude(view) }
            exclude(window.decorView)
        }
    }
}

/** The same swipe inside a dialog, which is a window of its own. */
@Composable
internal fun EdgeBackInDialog() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    val owner = LocalOnBackPressedDispatcherOwner.current ?: return
    DisposableEffect(window) {
        EdgeBack.install(window) { owner.onBackPressedDispatcher.onBackPressed() }
        onDispose { }
    }
}
