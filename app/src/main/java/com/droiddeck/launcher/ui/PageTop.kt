package com.droiddeck.launcher.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates

/** The top bar of a page that starts with a game's art and logo: it says nothing until they scroll away, then whose page it is. */
internal class PageTop {
    class Name(val text: String, val shown: () -> Float)

    var name by mutableStateOf<Name?>(null)
}

internal val LocalPageTop = compositionLocalOf<PageTop?> { null }

@Composable
internal fun NameInTopBar(text: String, shown: () -> Float) {
    val top = LocalPageTop.current ?: return
    val now by rememberUpdatedState(shown)
    DisposableEffect(top, text) {
        val mine = PageTop.Name(text) { now() }
        top.name = mine
        onDispose { if (top.name === mine) top.name = null }
    }
}

/**
 * How a game's page scrolls. The header leaves whole and its tabs stay under the top bar, so what is set below always
 * has the game's name and the tab over it. [under] is what the bottom bar hides. Distances are in pixels.
 */
@OptIn(ExperimentalFoundationApi::class)
internal class GamePageScroll(val state: ScrollState, private val bar: Float, private val margin: Float, private val under: Float = 0f) : BringIntoViewSpec {
    enum class Part { HEADER, TABS, PANEL }

    var part = Part.HEADER
    /** What scrolls. */
    var page: LayoutCoordinates? = null
    /** Where the tabs are in the page, before anything scrolls. */
    var tabsAt by mutableFloatStateOf(Float.MAX_VALUE)
    var tabsHeight by mutableIntStateOf(0)
    /** Where the game's logo ends in the page. */
    var titleEnd by mutableFloatStateOf(Float.MAX_VALUE)

    /** The scroll that takes the tabs to the bar. */
    val pin: Float get() = (tabsAt - bar).coerceAtLeast(0f)

    fun tabsShift(): Int = (state.value - pin).toInt().coerceAtLeast(0)

    /** From 0 to 1 over the last [over] pixels before the tabs reach the bar. */
    fun nearPin(over: Float): Float = ((state.value - (pin - over)) / over).coerceIn(0f, 1f)

    /** From 0 to 1 over the last [over] pixels of the logo that go under the bar. */
    fun titleGone(over: Float): Float = ((state.value - (titleEnd - bar - over)) / over).coerceIn(0f, 1f)

    /** Where [c] starts in the page, which scrolling does not change. */
    fun placeOf(c: LayoutCoordinates): Float? = page?.takeIf { it.isAttached }?.localPositionOf(c, Offset.Zero)?.y

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val at = state.value.toFloat()
        val bottom = containerSize - under - margin
        fun into(top: Float) = when {
            offset < top || size > bottom - top -> offset - top
            offset + size > bottom -> offset + size - bottom
            else -> 0f
        }
        return when (part) {
            Part.HEADER -> maxOf(-at, offset + size - bottom)
            // On a low screen the header is most of the page, so it comes back in two steps.
            Part.TABS -> if (pin > containerSize * 0.5f && at > pin * 0.5f) pin * 0.5f - at else into(bar)
            Part.PANEL -> {
                // What comes next stays in sight, so the page moves a row at a time.
                val top = bar + tabsHeight + margin
                val free = (bottom - top - size).coerceAtLeast(0f)
                val above = minOf((bottom - top) * 0.5f, free)
                val below = minOf((bottom - top) * 0.25f, free - above)
                maxOf(if (offset - above < top || size > bottom - top) offset - above - top else (offset + size + below - bottom).coerceAtLeast(0f), pin - at)
            }
        }
    }
}

internal val LocalGamePageScroll = compositionLocalOf<GamePageScroll?> { null }
