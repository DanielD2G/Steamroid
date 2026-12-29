package com.droiddeck.launcher.hud

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.graphics.PathParser
import com.droiddeck.launcher.R

internal class SteamroidHudMark(context: Context) {
    private val body = PathParser.createPathFromPathData(context.getString(R.string.steamroid_path_s))
    private val play = PathParser.createPathFromPathData(context.getString(R.string.steamroid_path_play))
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun widthFor(height: Float) = height
    fun inkLeftFor(height: Float) = height * 4.5f / 56f
    fun inkRightFor(height: Float) = height * 51.5f / 56f

    fun draw(canvas: Canvas, left: Float, top: Float, height: Float, bodyColor: Int, accent: Int) {
        val saved = canvas.save()
        canvas.translate(left, top)
        canvas.scale(height / 56f, height / 56f)
        paint.color = bodyColor
        canvas.drawPath(body, paint)
        paint.color = accent
        canvas.drawPath(play, paint)
        canvas.restoreToCount(saved)
    }
}
