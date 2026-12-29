package com.droiddeck.launcher.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.droiddeck.launcher.R
import com.droiddeck.launcher.black.BlackHost
import com.droiddeck.launcher.session.GameSettings
import com.droiddeck.launcher.stores.Store
import com.droiddeck.launcher.stores.download.DownloadEntry
import com.droiddeck.launcher.stores.download.DownloadStage
import com.droiddeck.launcher.stores.download.DownloadState
import com.droiddeck.launcher.black.BlackLoadingScreen
import com.droiddeck.launcher.black.BlackMenu
import com.droiddeck.launcher.black.BlackReleases
import com.droiddeck.launcher.black.Patch
import com.droiddeck.launcher.black.GameUpscaler
import com.droiddeck.launcher.black.PictureChoice
import com.droiddeck.launcher.black.QuestionScreen
import com.droiddeck.launcher.black.Running
import com.droiddeck.launcher.hud.GamePicture
import com.droiddeck.launcher.session.GameLaunch
import com.droiddeck.launcher.session.FrameEngine
import com.droiddeck.launcher.session.PictureScaler

/** The launcher as a whole: rail and page, opened on each tab through FrontEndState.navigate. */
@Composable
private fun Launcher(tab: String, games: List<com.droiddeck.launcher.frontend.Library.SteamGame> = sampleGames) =
    PreviewHost { FrontEndScreen(sampleState(games = games, navigate = tab), sampleActions) }

/** The side menu over Home, as Start opens it. */
@Composable
private fun DeckMenuOpen() {
    LaunchedEffect(Unit) { DeckNav.menuOpen = true }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { DeckNav.menuOpen = false } }
    Launcher("home")
}

@Composable
private fun SettingsAt(section: SettingsSection) {
    remember { SetupTabs.openSection = section }
    Launcher("setup")
}

@DroidDeckPreviews @Composable private fun HomePreview() = Launcher("home")
@DroidDeckPreviews @Composable private fun HomeEmptyPreview() = Launcher("home", games = emptyList())
@DroidDeckPreviews @Composable private fun DeckMenuPreview() = DeckMenuOpen()
@DroidDeckPreviews @Composable private fun LibraryPreview() = Launcher("games")
@DroidDeckPreviews @Composable private fun DownloadsPreview() = Launcher("downloads")
@DroidDeckPreviews @Composable private fun SettingsPreview() = Launcher("setup")
/** The menu over a game that Black runs, with the performance HUD it sets up. */
@Composable private fun BlackMenuPreview(supported: Boolean = true, upscaler: GameUpscaler? = null, replaces: Boolean? = null) = PreviewHost {
    val context = androidx.compose.ui.platform.LocalContext.current
    remember { context.sendStickyBroadcast(android.content.Intent(android.content.Intent.ACTION_BATTERY_CHANGED).putExtra("level", 82).putExtra("scale", 100)) }
    val game = sampleGames[1]
    val picture = GamePicture(1520 to 952, 3040 to 1904, PictureScaler.FSR1, GamePicture.Frames.ON, 0, 0, 0)
    coil.compose.AsyncImage(game.hero, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
    BlackMenu(true, game.name, StageArt.of(game), if (supported) Running(60, 120, picture, upscaler) else Running(118, 118, null), if (supported) 60 else 0, true, supported, "minimal",
        PictureChoice(50, FrameEngine.ZEROFG).takeIf { supported && replaces == null }, replaces, controller = true)
}

private fun upscaler(state: GameUpscaler.State) = GameUpscaler(GameUpscaler.Library.XESS, state, 853 to 533, 1280 to 800)

@DroidDeckPreviews @Composable private fun BlackMenuOverGamePreview() = BlackMenuPreview()

/** A game with its own scaling, over general settings that have none. */
@Composable private fun GameScaled(menu: String? = null) {
    val context = androidx.compose.ui.platform.LocalContext.current
    remember {
        GameSettings(context, sampleGames[1].profileKey).run { scaler = PictureScaler.FSR1; sharpness = 50 }
    }
    GameSettingsTab(menu)
}

/** A download running, one waiting and one finished. */
private fun sampleDownloads() {
    com.droiddeck.launcher.stores.download.DownloadPace.reset()
    val running = DownloadEntry(Store.STEAM, "0", "", state = DownloadState.RUNNING, stage = DownloadStage.DOWNLOAD)
    var written = 0L
    for (i in 1..48) {
        written += 24_000_000L + (Math.sin(i / 3.0) * 14_000_000).toLong()
        val network = 34_000_000L + (Math.sin(i / 5.0) * 16_000_000).toLong() - (i * 7919 % 9) * 1_500_000L
        com.droiddeck.launcher.stores.download.DownloadPace.take(listOf(running.copy(speedBps = network)), now = i * 1000L) { written }
    }
    fun entry(i: Int, state: DownloadState, stage: DownloadStage, done: Long = 0, speed: Long = 0) = sampleGames[i].let {
        DownloadEntry(Store.STEAM, "${it.appId}", it.name, it.hero?.path, state, stage, done, 11_000_000_000, speed, if (speed > 0) (11_000_000_000 - done) / speed else -1, queuePosition = 1, location = "Internal")
    }
    com.droiddeck.launcher.stores.StoresState.publishDownloads(listOf(
        entry(1, DownloadState.RUNNING, DownloadStage.DOWNLOAD, 4_200_000_000, com.droiddeck.launcher.stores.download.DownloadPace.points.last().network), entry(4, DownloadState.QUEUED, DownloadStage.MANIFEST), entry(6, DownloadState.INSTALLED, DownloadStage.DONE),
    ))
}

private fun samplePeople(status: com.droiddeck.launcher.steam.SteamPeople.Status = com.droiddeck.launcher.steam.SteamPeople.Status.ONLINE) {
    fun person(i: Int, name: String, state: Int, app: Int = 0, game: String = "", seen: Long = 0, relation: Int = 3) =
        com.droiddeck.launcher.steam.SteamPeople.Person(76561197960265729L + i, name, null, state, app, game, seen, relation)
    val now = System.currentTimeMillis() / 1000
    com.droiddeck.launcher.steam.SteamProfile.sample(com.droiddeck.launcher.steam.SteamProfile.Profile("76561197960265729", "Player one", null))
    com.droiddeck.launcher.steam.SteamPeople.sample(listOf(
        person(1, "Newcomer", 1, relation = 2), person(2, "Ada", 1, 1145350, "Hades II"), person(3, "A friend with quite a long name to cut", 1, 367520, "Hollow Knight: Silksong"),
        person(4, "Grace", 1), person(5, "Linus", 3),
    ) + (6..16).map { person(it, "Friend $it", 0, seen = now - it * it * 3_600L) }, com.droiddeck.launcher.steam.SteamPeople.Wallet(502, 1), status)
    com.droiddeck.launcher.steam.SteamFacts.sample(27, com.droiddeck.launcher.steam.SteamFacts.Badge("Years of Service", "https://community.fastly.steamstatic.com/public/images/badges/02_years/steamyears10_54.png"),
        com.droiddeck.launcher.steam.SteamFacts.Time(312, 148, 251_340, 1_260, listOf(
            com.droiddeck.launcher.steam.SteamFacts.Played(1145360, "Hades", 5_430, 960, now - 7_200), com.droiddeck.launcher.steam.SteamFacts.Played(413150, "Stardew Valley", 380, 0, now - 900_000))))
}

/** The loading screen of a game. */
@Composable private fun GameLoading(stage: GameLaunch.Stage, percent: Int = -1, error: String? = null) = PreviewHost {
    BlackLoadingScreen(
        "Ghost of Tsushima DIRECTOR'S CUT", stage, percent, "The first start can take a few minutes. The next ones are quicker.", error, null, {}, {}, {},
        sampleGames.first { it.name == "Hades" }.takeIf { it.hero != null }?.let(StageArt::of),
    )
}

@DroidDeckPreviews @Composable private fun GameLoadingPreview() = GameLoading(GameLaunch.Stage.LOADING, 60)

/** The Black versions with one picked, one with its own screen, and the last game played. */
@Composable
private fun BlackVersions() = PreviewHost {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalNarrowPane provides (maxWidth < NarrowPaneWidth)) {
            Column(Modifier.padding(16.dp)) {
                val rows = listOf(
                    VersionRow("bundled", "Black (included)", "7f224e3 · 14.9 MB", removable = false),
                    VersionRow("n2-cpu", "n2-cpu", "ec2c90f+ · 15.0 MB · Dec 22, 2:03 PM · with its own screen", removable = true),
                    VersionRow("shader-cache-rewrite-second-try", "shader-cache-rewrite-second-try", "1a2b3c4 · 15.1 MB · Dec 21, 9:40 AM", removable = true),
                )
                BlackVersionsGroup(
                    BlackVersionsState(rows, emptyMap(), "n2-cpu", missing = null, lastGame = R.string.black_version_last to "Hades II · n2-cpu · ec2c90f+"),
                    busy = false, onAdd = {}, onSelect = {}, onRename = { _, _ -> }, onRemove = {},
                    catalog = listOf(BlackReleases.Release("v0.1.0-rc1", true, 7159306, "", "")),
                    downloading = null, progress = 0f, onBrowse = {}, onInstall = {},
                )
            }
        }
    }
}

@DroidDeckPreviews @Composable private fun BlackVersionsPreview() = BlackVersions()

/** The patches of a game, with one of each kind of result. */
@Composable
private fun BlackPatches() = PreviewHost {
    val upscale = "The game draws 44% fewer pixels and FSR 1 brings the picture back to size. It does nothing in games with a fixed resolution of their own."
    PatchesPage(StageArt.of(sampleGames[1]), Patch.State.entries.mapIndexed { i, state ->
        PatchRow(Patch("p$i", 1, "Draw at 75% and upscale", upscale, i % 2 == 1, emptySet(), emptyMap(), "", emptyList()), state, i < 2, listOf(Patch.Fps(111, 165), Patch.Fps(165, 165)).getOrNull(i))
    }) {}
}

@DroidDeckPreviews @Composable private fun BlackPatchesPreview() = BlackPatches()

/** What can be set for one game, over the general settings. */
@Composable
private fun GameSettingsTab(menu: String? = null) = PreviewHost {
    val host = rememberMenuHost()
    LaunchedEffect(Unit) { host.open = menu }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalNarrowPane provides (maxWidth < NarrowPaneWidth)) { Column(Modifier.padding(horizontal = 16.dp)) { GameSettingsPanel(host, sampleGames[1]) } }
    }
}

@DroidDeckPreviews @Composable private fun GameSettingsPreview() = GameSettingsTab()

/** Every preview above, for the render test. Add a case when adding a preview. */
internal val previewCases: List<PreviewCase> = listOf(
    PreviewCase("home") { remember { samplePosts() }; Launcher("home") },
    PreviewCase("home-news") { remember { samplePosts() }; Launcher("news:0") },
    PreviewCase("home-empty") { Launcher("home", games = emptyList()) },
    PreviewCase("menu") { DeckMenuOpen() },
    PreviewCase("game-page") { Launcher("app:1145360") },
    PreviewCase("game-page-scrolled", scrolled = "deck-game" to 330f) { Launcher("app:1145360") },
    PreviewCase("game-page-end", scrolled = "deck-game" to 5000f) { Launcher("app:1145360") },
    PreviewCase("game-about", clicks = listOf("tab-0")) { Launcher("app:1145360") },
    PreviewCase("game-more", clicks = listOf("game-more")) { Launcher("app:1145360") },
    PreviewCase("game-scaler", scrolled = "deck-game" to 420f, clicks = listOf("setting-picture-scaler")) { Launcher("app:1145360") },
    PreviewCase("game-patches", clicks = listOf("game-patches")) { Launcher("app:1145360") },
    PreviewCase("settings-controller") { SettingsAt(SettingsSection.CONTROLLER) },
    PreviewCase("settings-display") { SettingsAt(SettingsSection.DISPLAY) },
    PreviewCase("settings-storage") { SettingsAt(SettingsSection.STORAGE) },
    PreviewCase("settings-downloads") { SettingsAt(SettingsSection.DOWNLOADS) },
    PreviewCase("settings-launcher") { SettingsAt(SettingsSection.LAUNCHER) },
    PreviewCase("settings-developer") { SettingsAt(SettingsSection.DEVELOPER) },
    PreviewCase("library") { Launcher("games") },
    PreviewCase("library-empty") { Launcher("games", games = emptyList()) },
    PreviewCase("downloads") { Launcher("downloads") },
    PreviewCase("settings") { Launcher("setup") },
    PreviewCase("black-patches") { BlackPatches() },
    PreviewCase("black-menu") { BlackMenuPreview() },
    PreviewCase("game-loading-opening") { GameLoading(GameLaunch.Stage.OPENING, 40) },
    PreviewCase("game-loading-black") { GameLoading(GameLaunch.Stage.LOADING, 60) },
    PreviewCase("game-question") { PreviewHost { QuestionScreen(BlackHost.Question("Your saves are different",
        "This device has a newer save than Steam's cloud. Which one do you want to keep?", listOf("Use this device's", "Use the cloud's", "Do not start"))) } },
    PreviewCase("steam-sign-in") { PreviewHost { com.droiddeck.launcher.steam.SteamSignInScreen(com.droiddeck.launcher.steam.SteamSignIn.State.Scan("https://s.team/q/1/0000000000000000000", false), {}, { _, _ -> }, { _, _ -> }, {}) } },
    PreviewCase("game-loading-stopped") { GameLoading(GameLaunch.Stage.LOADING, error = "stopped: missing call ID3D12Device14") },
    PreviewCase("black-menu-unsupported") { BlackMenuPreview(supported = false) },
    PreviewCase("black-menu-upscaler-none") { BlackMenuPreview(replaces = false) },
    PreviewCase("black-menu-upscaler-found") { BlackMenuPreview(upscaler = upscaler(GameUpscaler.State.OWN), replaces = false) },
    PreviewCase("black-menu-upscaler-replaced") { BlackMenuPreview(upscaler = upscaler(GameUpscaler.State.REPLACED), replaces = true) },
    PreviewCase("black-menu-upscaler-kept") { BlackMenuPreview(upscaler = upscaler(GameUpscaler.State.NO_DEPTH), replaces = true) },
    PreviewCase("black-versions") { BlackVersions() },
    PreviewCase("game-settings") { GameSettingsTab() },
    PreviewCase("game-settings-scaled") { GameScaled() },
    PreviewCase("game-settings-scaler-menu") { GameScaled("picture-scaler") },
    PreviewCase("game-settings-quality-menu") { GameScaled("picture-quality") },
    PreviewCase("friends") { remember { samplePeople() }; Launcher("friends") },
    PreviewCase("friends-offline") { remember { samplePeople(com.droiddeck.launcher.steam.SteamPeople.Status.OFFLINE) }; Launcher("friends") },
    PreviewCase("friends-menu", clicks = listOf("friend-76561197960265731")) { remember { samplePeople() }; Launcher("friends") },
    PreviewCase("profile") { remember { samplePeople() }; Launcher("profile") },
    PreviewCase("profile-status", clicks = listOf("setting-status")) { remember { samplePeople() }; Launcher("profile") },
    PreviewCase("downloads-busy") { Busy { Launcher("downloads") } },
    PreviewCase("downloads-panel", clicks = listOf("deck-downloads")) { Busy { Launcher("home") } },
    PreviewCase("downloads-cancel", clicks = listOf("download-cancel")) { Busy { Launcher("downloads") } },
    PreviewCase("game-updating") { Busy { Launcher("app:1145360") } },
    PreviewCase("game-available") { Owned { Launcher("app:steamstore:1145350") } },
    PreviewCase("game-installing") { Owned { Busy(hades2(DownloadState.RUNNING)) { Launcher("app:steamstore:1145350") } } },
    PreviewCase("game-failed") { Owned { Busy(hades2(DownloadState.FAILED, "Not enough free space: need 11 GB, only 6.2 GB free")) { Launcher("app:steamstore:1145350") } } },
    PreviewCase("game-install-where") { InstallWhere() },
    PreviewCase("game-remove", clicks = listOf("game:remove"), tallClicks = listOf("game-more", "game:remove")) { Launcher("app:1145360") },
    PreviewCase("library-available") { Owned { remember { LibraryView.tab = LibraryTab.AVAILABLE }; Launcher("games") } },
)

private fun hades2(state: DownloadState, error: String? = null) =
    DownloadEntry(Store.STEAM, "1145350", "Hades II", null, state, DownloadStage.DOWNLOAD, 4_200_000_000, 11_000_000_000, 38_000_000, 640, error = error, location = "Internal")

/** A page with downloads behind it: [only] that one, or the sample ones. */
@Composable
private fun Busy(only: DownloadEntry? = null, content: @Composable () -> Unit) {
    val state = com.droiddeck.launcher.stores.StoresState
    remember { if (only == null) sampleDownloads() else state.publishDownloads(listOf(only)) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { state.publishDownloads(emptyList()) } }
    content()
}

/** Where to put a game: here, on a card that is short of room, or in a folder. */
@Composable
private fun InstallWhere() {
    fun place(label: String, free: Long, card: Boolean = false, folder: Boolean = false) = java.io.File("/$label").let {
        com.droiddeck.launcher.stores.steam.SteamClient.Target(com.droiddeck.launcher.stores.steam.SteamLibraryFolders.Library("/$label", it, label, main = !card && !folder), it, label, free, removable = card, folder = folder)
    }
    Launcher("app:1145360")
    PreviewHost { InstallWhereDialog("Hades II", listOf(place("Internal", 121_000_000_000), place("SD card", 6_200_000_000, card = true), place("Games", 480_000_000_000, folder = true)), 11_000_000_000, {}) {} }
}

/** A page with a store library behind it, which the other cases do not have. */
@Composable
private fun Owned(content: @Composable () -> Unit) {
    remember { sampleOwned() }
    // The page reads the accounts of the device, which has none.
    val account = com.droiddeck.launcher.stores.StoresState.accounts[Store.STEAM]
    LaunchedEffect(account) { if (account == null) sampleOwned() }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { sampleOwned(false); LibraryView.tab = LibraryTab.INSTALLED } }
    content()
}
