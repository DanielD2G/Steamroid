package com.droiddeck.launcher.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun DownloadsPage(s: FrontEndState, a: FrontEndActions, modifier: Modifier) {
    val scroll = rememberScrollState()
    val top = DeckTopBarHeight
    Column(modifier.underTopBar(scroll).pageScroll(scroll, top = top, bottom = DeckFooterHeight).padding(bottom = 24.dp + DeckFooterHeight)) {
        DownloadQueueView(s, a, DeckSide, top)
    }
}
