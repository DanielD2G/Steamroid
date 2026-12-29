package com.droiddeck.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.session.SessionPrefs

/**
 * Debug-only support for Compose previews: the production theme around a screen, and sample state and no-op actions so
 * production composables render without a device or a network. See docs/compose-previews.md.
 */

/** The sizes the previews come in. The Duo's top screen is 1920x1080 at xhdpi, i.e. 960x540 dp. */
@Preview(name = "Handheld", widthDp = 960, heightDp = 540, device = "spec:width=960dp,height=540dp,dpi=320,orientation=landscape")
@Preview(name = "Portrait", widthDp = 540, heightDp = 960, device = "spec:width=540dp,height=960dp,dpi=320")
internal annotation class DroidDeckPreviews

@Composable
internal fun PreviewHost(content: @Composable () -> Unit) {
    DroidDeckTheme {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() }
    }
}

/**
 * A case the render test draws: a name for its PNG and the preview's content. [ready] is what the test waits for before
 * drawing, for a screen that loads something off the main thread first. It then moves the list named in [scrolled]
 * by that many dp and presses the nodes tagged [clicks] in order, or [tallClicks] on the phone where a page puts them elsewhere.
 */
internal class PreviewCase(
    val name: String, val ready: () -> Boolean = { true }, val clicks: List<String> = emptyList(), val tallClicks: List<String> = clicks, val scrolled: Pair<String, Float>? = null,
    val content: @Composable () -> Unit,
) {
    override fun toString() = name
}

/** A folder that a game's page can measure and offer to remove. */
private val previewFiles: java.io.File? = System.getProperty("java.io.tmpdir")?.let { java.io.File(it, "steamroid-preview") }?.takeIf { it.isDirectory || it.mkdirs() }
    ?.also { runCatching { java.io.RandomAccessFile(java.io.File(it, "game.bin"), "rw").use { file -> file.setLength(11_000_000_000) } } }

internal val sampleGames: List<Library.SteamGame> = listOf(
    "Portal 2" to 620, "Hades" to 1145360, "Celeste" to 504230, "Stardew Valley" to 413150, "Hollow Knight" to 367520,
    "Balatro" to 2379780, "Dead Cells" to 588650, "Terraria" to 105600, "Vampire Survivors" to 1794680, "Slay the Spire" to 646570,
).mapIndexed { i, (name, appId) ->
    Library.SteamGame(appId, name, art = previewArt(appId, "library_600x900.jpg"), library = "internal", lastPlayed = 1_700_000_000L - i * 86_400L,
        gameFiles = previewFiles, installedAt = 0L, hero = previewArt(appId, "library_hero.jpg"), logo = previewArt(appId, "logo.png"))
}

/** What the account owns and this device does not have. */
internal fun sampleOwned(on: Boolean = true) {
    val state = com.droiddeck.launcher.stores.StoresState
    val steam = com.droiddeck.launcher.stores.Store.STEAM
    if (!on) { state.accounts.remove(steam); state.library.remove(steam); return }
    state.accounts[steam] = "player"
    state.library[steam] = listOf("Hades II" to 1145350, "Sekiro: Shadows Die Twice" to 814380, "Elden Ring" to 1245620, "art of rally" to 550320, "Cuphead" to 268910, "Disco Elysium" to 632470).map { (name, appId) ->
        com.droiddeck.launcher.stores.CatalogItem(steam, "$appId", name, previewArt(appId, "library_hero.jpg")?.path, previewArt(appId, "library_600x900.jpg")?.path,
            owned = true, sizeBytes = 11_000_000_000, logoUrl = previewArt(appId, "logo.png")?.path)
    }
}

/** Real pictures for a look on this machine: -PpreviewArt=<folder with one folder per app id>. The repository has none. */
private fun previewArt(appId: Int, name: String): java.io.File? = System.getProperty("previewArt")?.let { java.io.File(it, "$appId/$name") }?.takeIf { it.isFile }

internal fun sampleState(
    games: List<Library.SteamGame> = sampleGames,
    navigate: String? = null,
    storesSort: String = SessionPrefs.STORES_SORTS.first(),
): FrontEndState = FrontEndState(
    storeDownloadsActive = com.droiddeck.launcher.stores.StoresState.activeDownloads,offlineAccount = null, steamGames = games, navigate = navigate, storesSort = storesSort, steamUpdates = setOf(1145360, 413150))

internal val sampleActions = FrontEndActions(onSteamGame = {})

internal fun samplePosts() {
    com.droiddeck.launcher.frontend.SteamNews.posts = sampleGames.take(5).mapIndexed { i, g ->
        com.droiddeck.launcher.frontend.SteamNews.Post("$i", g.appId, "${g.name}: update ${i + 1}", "", g.hero?.path.orEmpty(), 1_700_000_000L - i * 86_400L,
            "Hello [b]there[/b].\n\n[h2]Fixes[/h2][list][*]The first one[*]The second one[/list]")
    }
}
