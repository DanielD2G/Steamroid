package com.droiddeck.launcher.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

/** Whether what a wide page puts side by side goes one under the other. */
internal val DeckStacked: Boolean @Composable get() = LocalNarrowPane.current || LocalConfiguration.current.screenWidthDp < 700

internal val CardHeight: Dp @Composable get() = if (DeckRoomy) 64.dp else 56.dp

/** How wide Steam's own pictures of a game are for their height. */
internal const val GAME_PICTURE = 2.14f

/**
 * What every list of games or people is made of: a picture, a name and a line about it, with what can be done at the end of it.
 * [mark] is the line of colour beside the picture and [lit] keeps the card white while its menu is open.
 */
@Composable
internal fun PictureCard(
    title: String, detail: String?, id: String, modifier: Modifier = Modifier, shape: Float = GAME_PICTURE, lit: Boolean = false, faint: Boolean = false,
    mark: Color? = null, titleInk: Color = DeckColors.white, detailInk: Color = DeckColors.dim,
    onClick: () -> Unit, actions: (@Composable RowScope.() -> Unit)? = null, picture: @Composable BoxScope.() -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    val on = rememberHot(src) || lit
    val fill by animateColorAsState(if (on) DeckColors.white else Color.Transparent, Motion.tw(110), label = "cardFill")
    val height = CardHeight
    val roomy = DeckRoomy
    Row(modifier.fillMaxWidth().card().height(IntrinsicSize.Min).heightIn(min = height), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).fillMaxHeight().background(fill).paneItem("card:$id").testTag(id)
                .hoverable(src).clickable(src, null, role = Role.Button, onClick = onClick).controllerConfirm(onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val fade = if (faint && !on) 0.55f else 1f
            Box(Modifier.widthIn(min = height * shape).fillMaxHeight().aspectRatio(shape, matchHeightConstraintsFirst = true).alpha(fade).background(artBrush(hueOf(title))), content = picture)
            if (mark != null) Box(Modifier.width(3.dp).fillMaxHeight().alpha(fade).background(mark))
            Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = if (roomy) 16.sp else 14.sp, lineHeight = if (roomy) 21.sp else 18.sp, fontWeight = FontWeight.SemiBold, color = if (on) DeckColors.page else titleInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (detail != null) Text(detail, fontSize = if (roomy) 13.sp else 12.sp, lineHeight = if (roomy) 17.sp else 16.sp, color = if (on) DeckColors.page.copy(alpha = 0.7f) else detailInk, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (actions != null) Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions)
    }
}

/** Wide pictures of a game: what the device has, then what Steam publishes under each name it uses. */
internal fun wideArt(cover: Any?, appId: String, hero: Boolean): List<Any> {
    val steam = appId.toIntOrNull()?.let { "https://shared.steamstatic.com/store_item_assets/steam/apps/$it/" }
    return listOfNotNull(steam?.takeIf { hero }?.plus("library_hero.jpg"), cover?.takeIf { it != "" }, steam?.plus("header.jpg")).distinct()
}

/** The first of [models] that can be shown. */
@Composable
internal fun FirstArt(models: List<Any>, modifier: Modifier, alignment: Alignment = Alignment.Center, scale: ContentScale = ContentScale.Crop) {
    var at by remember(models) { mutableIntStateOf(0) }
    models.getOrNull(at)?.let { AsyncImage(it, null, modifier, contentScale = scale, alignment = alignment, onError = { at++ }) }
}

/** A fact with its name over it, as Steam writes them beside Play. */
@Composable
internal fun Stat(label: String, value: String, modifier: Modifier = Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(headingUppercase(label), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp, color = DeckColors.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(value, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = DeckColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
}
