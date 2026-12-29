package com.droiddeck.launcher.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.droiddeck.launcher.R
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.stores.CatalogItem
import com.droiddeck.launcher.stores.InstalledStoreGame
import com.droiddeck.launcher.stores.Store
import java.net.URI
import java.net.URLEncoder

internal data class GameResource(
    @StringRes val label: Int,
    val url: String,
    @StringRes val detail: Int? = null,
    val labelArg: String? = null,
)

internal fun safeHttpUrl(raw: String?): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase()
    if ((scheme != "https" && scheme != "http") || uri.host.isNullOrBlank()) return null
    return trimmed
}

private fun specificStoreUrl(raw: String?): String? {
    val safe = safeHttpUrl(raw) ?: return null
    return safe
}

private fun resolveStore(
    game: Library.SteamGame?,
    store: Store?,
    item: CatalogItem?,
    listed: CatalogItem?,
    installed: InstalledStoreGame?,
): Store? {
    if (store != null) return store
    if (item != null) return item.store
    if (listed != null) return listed.store
    if (installed != null) return installed.sidecar.store
    if (game != null) {
        if (Library.fromSteamClient(game)) return Store.STEAM
        return Store.byId(game.source)
    }
    return null
}

internal fun storePageUrl(
    game: Library.SteamGame?,
    store: Store? = null,
    storeId: String? = null,
    item: CatalogItem? = null,
    listed: CatalogItem? = null,
    installed: InstalledStoreGame? = null,
): String? {
    val resolvedStore = resolveStore(game, store, item, listed, installed) ?: return null
    val resolvedId = (storeId ?: item?.id ?: listed?.id ?: installed?.sidecar?.id ?: game?.storeId)?.trim().orEmpty()
    // Shelf/search items carry canonical store page URLs merged by StoreFront.markOwned.
    specificStoreUrl(listed?.storeUrl)?.let { return it }
    specificStoreUrl(item?.storeUrl)?.let { return it }
    return when (resolvedStore) {
        Store.STEAM -> {
            val appId = game?.takeIf { Library.fromSteamClient(it) && it.appId > 0 }?.appId
                ?: resolvedId.toIntOrNull()?.takeIf { it > 0 }
            appId?.let { "https://store.steampowered.com/app/$it/" }
        }
    }?.let(::specificStoreUrl)
}

internal fun storePageLink(
    game: Library.SteamGame?,
    store: Store? = null,
    storeId: String? = null,
    item: CatalogItem? = null,
    listed: CatalogItem? = null,
    installed: InstalledStoreGame? = null,
): GameResource? {
    val resolvedStore = resolveStore(game, store, item, listed, installed) ?: return null
    val url = storePageUrl(game, store, storeId, item, listed, installed) ?: return null
    return GameResource(R.string.stores_view_on, url, labelArg = resolvedStore.shortLabel)
}

internal fun gameResources(
    title: String,
    game: Library.SteamGame?,
    store: Store? = null,
    storeId: String? = null,
    item: CatalogItem? = null,
    listed: CatalogItem? = null,
    installed: InstalledStoreGame? = null,
): List<GameResource> {
    val storeLink = storePageLink(game, store, storeId, item, listed, installed)
    if (title.isBlank()) return listOfNotNull(storeLink)
    val query = URLEncoder.encode(title.trim(), "UTF-8").replace("+", "%20")
    val steamId = game?.takeIf { Library.fromSteamClient(it) && it.appId > 0 }?.appId
        ?: storeId?.takeIf { store == Store.STEAM }?.toIntOrNull()?.takeIf { it > 0 }
    return buildList {
        if (storeLink != null) add(storeLink)
        add(GameResource(R.string.game_resource_pcgw, "https://www.pcgamingwiki.com/w/index.php?search=$query"))
        add(GameResource(R.string.game_resource_guides, "https://gamefaqs.gamespot.com/search?game=$query"))
        if (steamId != null) {
            add(GameResource(R.string.game_resource_steam_cloud, "https://store.steampowered.com/account/remotestorageapp/?appid=$steamId", R.string.game_resource_steam_cloud_detail))
        }
        add(GameResource(R.string.game_resource_search, "https://www.google.com/search?q=$query"))
    }
}

/** Where to read more about the game. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GameLinks(links: List<GameResource>, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    CompositionLocalProvider(LocalGameButtons provides true) {
        FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (link in links) {
                val label = if (link.labelArg != null) stringResource(link.label, link.labelArg) else stringResource(link.label)
                val description = listOfNotNull(label, link.detail?.let { stringResource(it) }, stringResource(R.string.game_resources_browser)).joinToString(". ")
                SecondaryButton(label, modifier = Modifier.semantics { contentDescription = description }) { openUrl(ctx, link.url) }
            }
        }
    }
}
