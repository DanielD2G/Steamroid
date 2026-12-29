package com.droiddeck.launcher.hud

import android.graphics.Color
import android.graphics.HardwareBufferRenderer
import android.graphics.PorterDuff
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.hardware.SyncFence
import android.view.SurfaceControl
import android.view.SurfaceControl.BUFFER_TRANSFORM_IDENTITY
import android.view.SurfaceControl.BUFFER_TRANSFORM_ROTATE_90
import android.view.SurfaceControl.BUFFER_TRANSFORM_ROTATE_180
import android.view.SurfaceControl.BUFFER_TRANSFORM_ROTATE_270
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi

/** Render ahead, then post after a game latch. No waits on either the game or UI thread. */
@RequiresApi(34)
internal class HudSurface private constructor(
    private val hud: DroidDeckHudView,
    private val parent: SurfaceControl,
    private val hint: Int,
    private val bufferWidth: Int,
    private val bufferHeight: Int,
) : ViewTreeObserver.OnPreDrawListener {
    private val width = hud.width
    private val height = hud.height
    private val position = IntArray(2).also(hud::getLocationInWindow)
    private val current = IntArray(2)
    private val layer = SurfaceControl.Builder().setName("Steamroid HUD").setHidden(true).build()
    private val executor = hud.context.mainExecutor
    private val slots = mutableListOf<Slot>()
    private var closed = false
    var attached = false
        private set
    private var retry = false
    private val stalled = Runnable {
        if (!closed) {
            if (pending == null && slots.any { it.available() }) render() else fail()
        }
    }
    private var pending: Slot? = null
    private val timeout = Runnable { publish() }
    private val inverse = when (hint) {
        BUFFER_TRANSFORM_ROTATE_90 -> BUFFER_TRANSFORM_ROTATE_270
        BUFFER_TRANSFORM_ROTATE_270 -> BUFFER_TRANSFORM_ROTATE_90
        else -> hint
    }

    init { hud.viewTreeObserver.addOnPreDrawListener(this) }

    private inner class Slot : AutoCloseable {
        val buffer = HardwareBuffer.create(bufferWidth, bufferHeight, HardwareBuffer.RGBA_8888, 1, USAGE)
        val node = hudNode(width, height)
        val renderer = HardwareBufferRenderer(buffer).apply { setContentRoot(node) }
        var drawing = false
        var posted = false
        var fence: SyncFence? = null
        fun available() = !drawing && !posted && fence?.signalTime != SyncFence.SIGNAL_TIME_PENDING

        override fun close() {
            fence?.close()
            fence = null
            renderer.close()
            buffer.close()
            node.discardDisplayList()
        }
    }

    private fun matches(): Boolean {
        if (!hud.canPublishHud || width != hud.width || height != hud.height || !parent.isValid) return false
        hud.getLocationInWindow(current)
        return position.contentEquals(current) && gameLayer(hud) === parent &&
            transform(hud) == hint
    }

    override fun onPreDraw(): Boolean {
        if (!matches()) {
            hud.releaseHudSurface()
            hud.invalidate()
        }
        return true
    }

    // Keep only the newest reading if a buffer is still being rendered or scanned out.
    private fun defer(): Boolean {
        if (!retry) hud.postDelayed(stalled, 150)
        retry = true
        return true
    }

    fun render(): Boolean {
        if (closed || !hud.canPublishHud) return false
        if (pending != null) return defer()
        return try {
            val slot = slots.firstOrNull { it.available() } ?: if (slots.size < 3) {
                Slot().also { slots.add(it) }
            } else return defer()
            if (retry) hud.removeCallbacks(stalled)
            retry = false
            slot.fence?.close()
            slot.fence = null
            val canvas = slot.node.beginRecording()
            try {
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                hud.drawHudContents(canvas)
            } finally {
                slot.node.endRecording()
            }
            slot.drawing = true
            pending = slot
            try {
                slot.renderer.obtainRenderRequest().setBufferTransform(hint).draw(executor) { result ->
                    slot.drawing = false
                    slot.fence = result.fence
                    if (closed) slot.close()
                    else if (result.status != HardwareBufferRenderer.RenderResult.SUCCESS) fail()
                    else hud.postDelayed(timeout, 48)
                }
            } catch (failure: RuntimeException) {
                slot.drawing = false
                throw failure
            }
            true
        } catch (_: RuntimeException) {
            fail()
            false
        }
    }

    fun publish() {
        if (closed) return
        val slot = pending
        if (slot == null) {
            // A release callback can precede its fence. Even a graphless
            // panel gets another chance on the next game frame.
            if (retry && slots.any { it.available() }) render()
            return
        }
        if (slot.drawing) return
        if (!matches()) {
            hud.releaseHudSurface()
            hud.invalidate()
            return
        }
        hud.removeCallbacks(timeout)
        pending = null
        try {
            SurfaceControl.Transaction().use {
                if (!attached) {
                    // Above the game's buffer, inside its SurfaceView and under the activity menu.
                    it.reparent(layer, parent).setLayer(layer, 1)
                        .setPosition(layer, position[0].toFloat(), position[1].toFloat())
                        .setVisibility(layer, true)
                }
                slot.posted = true
                it.setBufferTransform(layer, inverse).setBuffer(layer, slot.buffer, slot.fence) { release ->
                    executor.execute {
                        if (closed) release.close()
                        else {
                            slot.fence = release
                            slot.posted = false
                            if (retry) render()
                        }
                    }
                }.apply()
                // Until the first buffer is posted the view paints the HUD normally.
                if (!attached) hud.invalidate()
                attached = true
                slot.fence?.close()
                slot.fence = null
            }
            if (retry) render()
        } catch (_: RuntimeException) {
            fail()
        }
    }

    private fun fail() {
        hud.releaseHudSurface(failed = true)
        hud.invalidate()
    }

    fun close() {
        if (closed) return
        closed = true
        hud.viewTreeObserver.removeOnPreDrawListener(this)
        hud.removeCallbacks(timeout)
        hud.removeCallbacks(stalled)
        if (attached && layer.isValid) {
            try {
                SurfaceControl.Transaction().use { it.reparent(layer, null).apply() }
            } catch (_: RuntimeException) {
                // The SurfaceView can have disappeared first.
            }
        }
        layer.release()
        for (slot in slots) if (!slot.drawing) slot.close()
    }

    companion object {
        private const val USAGE = HardwareBuffer.USAGE_COMPOSER_OVERLAY or
            HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT

        private fun transform(hud: DroidDeckHudView): Int? = try {
            hud.rootSurfaceControl?.bufferTransformHint
        } catch (_: RuntimeException) {
            null // The window is being replaced.
        }

        private fun gameLayer(hud: DroidDeckHudView): SurfaceControl? = try {
            hud.gameSurface?.surfaceControl?.takeIf { it.isValid }
        } catch (_: RuntimeException) {
            null
        }

        fun create(hud: DroidDeckHudView): HudSurface? {
            val parent = gameLayer(hud) ?: return null
            val hint = transform(hud) ?: return null
            val swap = when (hint) {
                BUFFER_TRANSFORM_ROTATE_90, BUFFER_TRANSFORM_ROTATE_270 -> true
                BUFFER_TRANSFORM_IDENTITY, BUFFER_TRANSFORM_ROTATE_180 -> false
                else -> return null
            }
            val w = if (swap) hud.height else hud.width
            val h = if (swap) hud.width else hud.height
            return try {
                if (!HardwareBuffer.isSupported(w, h, HardwareBuffer.RGBA_8888, 1, USAGE)) return null
                HudSurface(hud, parent, hint, w, h)
            } catch (_: RuntimeException) {
                null
            }
        }
    }
}

@RequiresApi(29)
internal fun hudNode(width: Int, height: Int) = RenderNode("Steamroid HUD").also {
    it.setPosition(0, 0, width, height)
}
