package com.droiddeck.launcher.ui

import androidx.compose.runtime.getValue
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private fun sectionIcon(section: SettingsSection): ImageVector = when (section) {
    SettingsSection.OVERVIEW -> Icons.Filled.Settings
    SettingsSection.DISPLAY -> Icons.Filled.Monitor
    SettingsSection.CONTROLLER -> Icons.Filled.VideogameAsset
    SettingsSection.STORAGE -> Icons.Filled.SdStorage
    SettingsSection.DOWNLOADS -> Icons.Filled.Download
    SettingsSection.LAUNCHER -> Icons.Filled.Palette
    SettingsSection.DEVELOPER -> Icons.Filled.Code
}

/** The section list stays beside its page, and becomes a row above it on narrow screens. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DeckSettingsLayout(
    section: SettingsSection, focus: List<FocusRequester>, attention: Boolean, searching: Boolean, onPick: (SettingsSection) -> Unit, onStep: (Int) -> Unit,
    search: @Composable (Modifier) -> Unit, content: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().bumpers(onPrevious = { onStep(-1) }, onNext = { onStep(1) })) {
        val beside = maxWidth >= 640.dp
        val menuWidth = if (maxWidth >= 900.dp) 250.dp else 208.dp
        val here = remember { GlideBlock() }
        val glide = remember { GlideBlock() }
        val blocks = Modifier.glideBlock(here, Color.White.copy(alpha = 0.12f)).glideBlock(glide, DeckColors.white)
        val items: @Composable () -> Unit = {
            for (s in SettingsSection.entries) SectionItem(
                s, s == section, beside, here, glide, attention && s == SettingsSection.OVERVIEW,
                Modifier.focusRequester(focus[s.ordinal]).then(if (s == section) Modifier.paneEntry() else Modifier),
            ) { onPick(s) }
        }
        val entry = Modifier.focusProperties { enter = { focus[section.ordinal] } }.focusGroup()
        if (beside) Row(Modifier.fillMaxSize()) {
            Column(Modifier.width(menuWidth).fillMaxHeight().background(DeckColors.menu)) {
                search(Modifier.fillMaxWidth().padding(start = DeckSide - 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp))
                Column(Modifier.weight(1f).then(entry).pageScroll(rememberScrollState(), bottom = DeckFooterHeight).then(blocks).padding(bottom = 12.dp + DeckFooterHeight)) { items() }
            }
            content(Modifier.weight(1f).fillMaxHeight().padding(start = 24.dp, end = DeckSide))
        } else Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().background(DeckColors.menu).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                TabScroll(here, Modifier.weight(1f).then(entry), blocks) { items() }
                if (!searching) search(Modifier.width(44.dp))
            }
            if (searching) search(Modifier.fillMaxWidth().padding(horizontal = DeckSide).padding(top = 6.dp))
            content(Modifier.weight(1f).fillMaxWidth().padding(horizontal = DeckSide))
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SectionItem(section: SettingsSection, on: Boolean, wide: Boolean, here: GlideBlock, glide: GlideBlock, attention: Boolean, modifier: Modifier, onPick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    val reveal = remember { BringIntoViewRequester() }
    LaunchedEffect(on) { if (on) reveal.bringIntoView() }
    val fg by androidx.compose.animation.animateColorAsState(if (hot) DeckColors.page else if (on) DeckColors.white else DeckColors.text, Motion.tw(110), label = "sectionInk")
    Row(
        modifier.bringIntoViewRequester(reveal).testTag("settings-${section.key}").then(if (wide) Modifier.fillMaxWidth() else Modifier).glideSpot(here, section, on).glideSpot(glide, section, hot)
            .heightIn(min = if (wide) 46.dp else 40.dp)
            .onFocusChanged { if (it.isFocused && !on) onPick() }
            .hoverable(src).clickable(src, null, role = Role.Tab, onClick = onPick).padding(start = if (wide) DeckSide else 12.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (wide) 14.dp else 8.dp),
    ) {
        Icon(sectionIcon(section), null, tint = fg, modifier = Modifier.size(19.dp))
        Text(stringResource(section.title), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = if (wide) Modifier.weight(1f) else Modifier)
        if (attention) Box(Modifier.size(8.dp).clip(CircleShape).background(AttentionAmber))
    }
}
