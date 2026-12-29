package com.droiddeck.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.droiddeck.launcher.R
import com.droiddeck.launcher.steam.SteamProfile
import com.droiddeck.launcher.stores.Store
import com.droiddeck.launcher.stores.StoresState

/** The account's picture in Steam; its initial until there is one. */
@Composable
internal fun Avatar(profile: SteamProfile.Profile?, size: Dp, modifier: Modifier = Modifier, shape: Shape = Shape12) {
    Box(modifier.size(size).clip(shape).background(if (profile == null) Brush0 else artBrush(hueOf(profile.name))), contentAlignment = Alignment.Center) {
        if (profile == null) Icon(Icons.Filled.Person, null, tint = DeckColors.white, modifier = Modifier.size(size * 0.7f))
        else {
            Text(profile.name.take(1).uppercase(), fontSize = (size.value * 0.48f).sp, fontWeight = FontWeight.Bold, color = DeckColors.white)
            if (profile.avatar != null) AsyncImage(profile.avatar, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

private val Brush0 = androidx.compose.ui.graphics.SolidColor(DeckColors.raised)

@Composable
internal fun AccountButton(size: Dp, onProfile: () -> Unit) {
    val profile = SteamProfile.current
    val ctx = LocalContext.current
    val src = remember { MutableInteractionSource() }
    val hot = rememberHot(src)
    val label = profile?.name ?: stringResource(R.string.deck_library_sign_in_button)
    val press = { if (profile == null) StoresState.signIn(ctx, Store.STEAM) else onProfile() }
    Avatar(profile, size, Modifier.testTag("deck-account").hoverable(src).clickable(src, null, role = Role.Button, onClick = press).controllerConfirm(onClick = press)
        .semantics { contentDescription = label }.border(2.dp, if (hot) DeckColors.white else Color.Transparent, Shape12))
}

@Composable
internal fun SignOutDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    ConfirmDialog(stringResource(R.string.account_sign_out_title), stringResource(R.string.account_sign_out_body), stringResource(R.string.account_sign_out),
        onConfirm = { StoresState.signOut(ctx, Store.STEAM) }, onDismiss = onClose)
}
