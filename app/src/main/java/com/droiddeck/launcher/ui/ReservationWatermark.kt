package com.droiddeck.launcher.ui

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.Context
import androidx.core.content.ContextCompat
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import java.util.WeakHashMap
import com.droiddeck.launcher.FrontEndActivity

/** Says over every screen which task has the device, and only while one has it: see docs/device-reservations.md. */
object ReservationWatermark {
    private val activities = WeakHashMap<Activity, Unit>()
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var reservation: JSONObject? = null
    private var expire: Runnable? = null

    internal fun reload(context: Context) {
        readReservation(context)
        val current = synchronized(activities) { activities.keys.toList() }
        current.forEach(::update)
    }

    private fun readReservation(context: Context) {
        val state = runCatching { DeviceReservation.read(context) }.getOrNull()
        reservation = state?.display()
        expire?.let { handler.removeCallbacks(it) }
        val app = context.applicationContext
        if (app.packageName == DeviceReservation.STANDARD &&
            (android.os.Build.VERSION.SDK_INT < 28 || Application.getProcessName() == app.packageName)) {
            runCatching { ReservationRefresh.notify(app, state) }
        }
        val now = SystemClock.elapsedRealtime()
        val data = reservation
        listOfNotNull(state?.deadline, data?.optLong("hidden")).map { it * 1000 - now }
            .filter { it > 0 }.minOrNull()?.let { delay ->
            expire = Runnable { reload(app) }.also { handler.postDelayed(it, delay) }
        }
    }

    fun install(app: Application) {
        ContextCompat.registerReceiver(
            app,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = reload(context)
            },
            IntentFilter(DeviceReservation.CHANGED),
            android.Manifest.permission.DUMP,
            null,
            ContextCompat.RECEIVER_EXPORTED,
        )
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                synchronized(activities) { activities[activity] = Unit }
                update(activity)
            }

            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) {
                readReservation(activity)
                update(activity)
            }
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) { synchronized(activities) { activities.remove(activity) } }
        })
    }

    private fun update(activity: Activity) {
        val decor = activity.window.decorView as? ViewGroup ?: return
        decor.findViewWithTag<View>(TAG)?.let(decor::removeView)
        val now = SystemClock.elapsedRealtime() / 1000
        val lease = reservation?.takeIf { it.optLong("until") > now && it.optLong("hidden") <= now } ?: return
        val density = activity.resources.displayMetrics.density
        val margin = (8 * density).toInt()
        val bottom = if (activity is FrontEndActivity || activity is com.danielg.droiddeck.black.BlackActivity) margin + (deckFooterHeight(activity.resources.configuration.smallestScreenWidthDp).value * density).toInt() else margin
        decor.addView(
            MarkView(activity, lease).apply { tag = TAG },
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END,
            ).apply { setMargins(margin, margin, margin, bottom) },
        )
    }

    internal const val TAG = "reservation-watermark"

    internal fun countdown(seconds: Long) = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

    internal fun label(lease: JSONObject, now: Long): String {
        val waiting = lease.optInt("waiting").takeIf { it > 0 }?.let { " | $it waiting" }.orEmpty()
        if (lease.optBoolean("forever")) return "PERSONAL • Until released$waiting"
        val holder = if (lease.optBoolean("human")) "PERSONAL" else "RESERVED"
        val remaining = (lease.optLong("until") - now).coerceAtLeast(0)
        return "$holder ${countdown(remaining)} | ${lease.optString("owner")}$waiting"
    }

    private class MarkView(context: Context, private val lease: JSONObject) : View(context) {
        private val tick = object : Runnable {
            override fun run() {
                if (lease.optLong("until") <= SystemClock.elapsedRealtime() / 1000) {
                    (context as? Activity)?.let(::update)
                    return
                }
                requestLayout()
                invalidate()
                postDelayed(this, 1000)
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            postDelayed(tick, 1000)
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(tick)
            super.onDetachedFromWindow()
        }

        private var shown = ""
        private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xE6FFFFFF.toInt()
            typeface = Typeface.MONOSPACE
            textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, 9f, context.resources.displayMetrics,
            )
            setShadowLayer(1.5f * context.resources.displayMetrics.density, 0f, 0f, 0xFF000000.toInt())
            textAlign = Paint.Align.RIGHT
        }
        private val backdrop = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66303030 }

        init {
            isClickable = false
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            setLayerType(LAYER_TYPE_SOFTWARE, null)
        }

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val pad = paddingForShadow() * 2
            val limit = if (MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED) Float.MAX_VALUE
                else (MeasureSpec.getSize(widthSpec) - pad).coerceAtLeast(0).toFloat()
            shown = TextUtils.ellipsize(label(lease, SystemClock.elapsedRealtime() / 1000), paint, limit, TextUtils.TruncateAt.END).toString()
            setMeasuredDimension(paint.measureText(shown).toInt() + pad, paint.fontSpacing.toInt() + pad)
        }

        override fun onDraw(canvas: Canvas) {
            val pad = paddingForShadow()
            val radius = 3f * resources.displayMetrics.density
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, backdrop)
            canvas.drawText(shown, width - pad.toFloat(), pad - paint.ascent(), paint)
        }

        override fun onTouchEvent(event: android.view.MotionEvent) = false

        private fun paddingForShadow() = (3 * resources.displayMetrics.density).toInt()
    }
}
