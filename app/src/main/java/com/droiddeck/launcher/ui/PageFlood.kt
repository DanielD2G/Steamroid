package com.droiddeck.launcher.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter

internal class Origin(val bounds: Rect, val corner: Float, val owner: String? = null, val art: Any? = null) {
    fun translate(by: Offset) = Origin(bounds.translate(by), corner, owner, art)
    fun ownedBy(key: String) = Origin(bounds, corner, key, art)
}

internal enum class PageExit {
    Drain,
    Hop,
    Sink,
}

internal enum class PageLeave { Ordinary, Link }

internal fun pageExit(owner: String?, incoming: String, leave: PageLeave): PageExit = when {
    owner != null && incoming == owner -> PageExit.Drain
    leave == PageLeave.Link -> PageExit.Hop
    else -> PageExit.Sink
}

private fun Painter?.ready(): Boolean = this == null || intrinsicSize.let { it.isSpecified && it.width > 0f && it.height > 0f }
