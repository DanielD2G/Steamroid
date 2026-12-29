package com.droiddeck.launcher.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import coil.request.ImageRequest
import com.droiddeck.launcher.R
import com.droiddeck.launcher.stores.CatalogItem
import com.droiddeck.launcher.stores.Store
import com.droiddeck.launcher.stores.download.DownloadEntry
import com.droiddeck.launcher.stores.download.DownloadStage
import com.droiddeck.launcher.stores.download.DownloadState

internal val LocalShowSection = androidx.compose.runtime.staticCompositionLocalOf<(String) -> Unit> { {} }

internal class IdleFrameGate {
    private var next = Long.MIN_VALUE
    private var shown = Long.MIN_VALUE

    fun due(nanos: Long): Boolean {
        if (nanos == shown) return true
        // Allow sub-ms vsync jitter; carry the phase on panels whose refresh isn't a multiple of 60.
        if (nanos + VSYNC_TOLERANCE_NS < next) return false
        next = if (next == Long.MIN_VALUE || nanos - next >= FRAME_NS) nanos + FRAME_NS else next + FRAME_NS
        shown = nanos
        return true
    }

    private companion object {
        const val FRAME_NS = 1_000_000_000L / 60
        const val VSYNC_TOLERANCE_NS = 500_000L
    }
}

internal fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

internal fun Context.finishTask() {
    findActivity()?.finishAndRemoveTask()
}

internal fun openStoreUrl(ctx: android.content.Context, item: CatalogItem) = openUrl(ctx, item.storeUrl)

/** Steam's own pages open inside the launcher, and the rest in the browser of the device. */
internal fun openUrl(ctx: android.content.Context, url: String) {
    if (url.isBlank()) return
    val activity = ctx.findActivity()
    if (activity != null && com.droiddeck.launcher.steam.SteamWeb.isSteam(url)) {
        SteamBrowser.visit(activity, url)
        RailRequest.key = DeckNav.WEB
        return
    }
    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

internal fun launchStoreGame(store: Store, id: String, s: FrontEndState, a: FrontEndActions) {
    val game = GameRef(null, store, id).game(s.steamGames)
    if (game != null) a.onSteamGame(game) else a.onStoreGame(store, id)
}

@Composable
internal fun cardArtRequest(url: Any?, cover: Any?): coil.request.ImageRequest? {
    val ctx = LocalContext.current
    val under = (cover as? String)?.takeIf { it != url }
    return remember(url, under) {
        url?.let { coil.request.ImageRequest.Builder(ctx).data(it).apply { if (under != null) placeholderMemoryCacheKey(under) }.build() }
    }
}

/** What the download is doing and how far that is, from 0 to 1; below 0 while nobody knows. */
@Composable
internal fun downloadStep(d: DownloadEntry): Pair<String, Float> = when {
    d.state == DownloadState.PAUSED -> stringResource(R.string.stores_dl_paused) to d.stageFraction
    d.state == DownloadState.QUEUED -> stringResource(R.string.stores_dl_queued) to d.stageFraction
    d.streaming -> stringResource(R.string.stores_stage_installing) to d.installFraction
    else -> activeStageLabel(d) to d.stageFraction
}

@Composable
internal fun downloadLabel(d: DownloadEntry): String {
    val (step, done) = downloadStep(d)
    return if (d.state == DownloadState.PAUSED || d.state == DownloadState.QUEUED || done < 0f) step else stringResource(R.string.stores_dl_active_percent, step, (done * 100).toInt())
}

@Composable
internal fun steadyProgress(d: DownloadEntry): Float {
    val best = androidx.compose.runtime.remember(d.key) { floatArrayOf(0f) }
    best[0] = maxOf(best[0], d.overallFraction)
    return best[0]
}

@Composable
internal fun activeStageLabel(d: DownloadEntry): String = when (d.stage) {
    DownloadStage.MANIFEST -> when {
        d.verb == com.droiddeck.launcher.stores.download.DownloadVerb.COPY -> stringResource(R.string.stores_stage_preparing_copy)
        d.stageItemsTotal > 0 -> stringResource(R.string.stores_stage_checking)
        else -> stringResource(R.string.stores_stage_manifest)
    }
    DownloadStage.DOWNLOAD -> stringResource(if (d.verb == com.droiddeck.launcher.stores.download.DownloadVerb.COPY) R.string.stores_stage_copying else R.string.stores_stage_downloading)
    DownloadStage.VERIFY -> stringResource(R.string.stores_stage_verifying)
    DownloadStage.INSTALL -> stringResource(R.string.stores_stage_installing)
    DownloadStage.DONE -> stringResource(R.string.stores_stage_done)
}
