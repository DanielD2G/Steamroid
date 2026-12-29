package com.droiddeck.launcher.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import com.droiddeck.launcher.R

@Composable
internal fun SteamroidMark(size: Dp) {
    Image(painterResource(R.drawable.steamroid_mark), contentDescription = null, modifier = Modifier.size(size))
}

@Composable
internal fun Wordmark(height: Dp, modifier: Modifier = Modifier, ink: Color = MaterialTheme.colorScheme.onBackground) {
    Text(stringResource(R.string.app_name), modifier, color = ink, fontWeight = FontWeight.Bold,
        fontSize = with(LocalDensity.current) { height.toSp() }, maxLines = 1)
}
