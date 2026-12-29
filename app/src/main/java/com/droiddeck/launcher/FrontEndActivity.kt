package com.droiddeck.launcher

import androidx.compose.foundation.layout.fillMaxSize
import android.Manifest
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import java.io.File
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.droiddeck.launcher.black.SharedGames
import com.droiddeck.launcher.session.LibraryRefresh
import com.droiddeck.launcher.ui.LibraryPlaces
import com.droiddeck.launcher.ui.LibraryActions
import com.droiddeck.launcher.black.BlackLogs
import com.droiddeck.launcher.black.BlackHost
import com.droiddeck.launcher.ui.exposeTestTags
import com.droiddeck.launcher.session.GameSaves
import com.droiddeck.launcher.session.FullscreenMode
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.session.LaunchCoordinator
import com.droiddeck.launcher.session.LaunchTicket
import com.droiddeck.launcher.core.DownloadSource
import com.droiddeck.launcher.ui.FrontEndScreen
import com.droiddeck.launcher.ui.FrontEndState
import com.droiddeck.launcher.ui.FrontEndActions
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.frontend.GameFiles
import com.droiddeck.launcher.frontend.GameLaunchIntent
import com.droiddeck.launcher.ui.DroidDeckTheme
import com.droiddeck.launcher.files.InAppFilePicker
import com.droiddeck.launcher.session.GameStorage
import com.droiddeck.launcher.session.SteamLibraries

class FrontEndActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(newBase)
        com.droiddeck.launcher.core.AppLanguage.applyTo(this, newBase)
    }

    private val ui = Handler(Looper.getMainLooper())
    private val libraryRefresh by lazy { LibraryRefresh(window) }

    private var showResetSettings by mutableStateOf(false)
    private var saveBusy: String? = null
    private var onSavePicked: ((File) -> Unit)? = null
    private var launcherOrientation by mutableStateOf(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER)
    private var launcherFullscreenMode by mutableStateOf(FullscreenMode.ALWAYS)
    private var controllerHaptics by mutableStateOf(true)
    private var uiSounds by mutableStateOf(true)
    private var downloadSource by mutableStateOf(DownloadSource.MODE_AUTO)
    private var downloadMirror by mutableStateOf("")
    private var downloadPrefix by mutableStateOf("")
    private var downloadProxy by mutableStateOf("")
    private var animationsEnabled by mutableStateOf(true)
    private var launcherIcon by mutableStateOf(LauncherIcon.DARK)
    private var gameStoresSpeedTier by mutableStateOf("fast")
    private var navRequest by mutableStateOf<String?>(null)
    private val launchCoordinator = LaunchCoordinator<Intent, com.droiddeck.launcher.frontend.GameRequest>()
    private var preparingGames by mutableStateOf(emptySet<String>())
    private var storesSort by mutableStateOf(SessionPrefs.STORES_SORTS.first())
    private var pendingLogExport: File? = null
    private val mediaRefresh = Runnable {
        refresh()
        refreshAddedGames()
    }
    private val mediaReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            usbScan++
            ui.removeCallbacks(mediaRefresh)
            ui.postDelayed(mediaRefresh, MEDIA_SETTLE_MS)
        }
    }

    private val pickSaveZip = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val then = onSavePicked.also { onSavePicked = null } ?: return@registerForActivityResult
        if (r.resultCode == RESULT_OK) InAppFilePicker.pickedFile(r.data)?.let(then)
    }
    private val pickSaveDir = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val then = onSavePicked.also { onSavePicked = null } ?: return@registerForActivityResult
        if (r.resultCode == RESULT_OK) InAppFilePicker.pickedFile(r.data)?.let(then)
    }
    private val pickLogExport = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val log = pendingLogExport.also { pendingLogExport = null } ?: return@registerForActivityResult
        if (uri != null) {
            BlackLogs.pack(this, log) { zip ->
                if (zip == null) {
                    android.widget.Toast.makeText(this, R.string.setup_log_export_failed, android.widget.Toast.LENGTH_LONG).show()
                } else Thread({
                    val saved = runCatching {
                        contentResolver.openOutputStream(uri)?.use { output -> zip.inputStream().buffered().use { it.copyTo(output) } }
                            ?: error("Could not open destination")
                    }.isSuccess
                    ui.post {
                        android.widget.Toast.makeText(this,
                            if (saved) R.string.setup_log_export_saved else R.string.setup_log_export_failed,
                            android.widget.Toast.LENGTH_LONG).show()
                    }
                }, "save-log").start()
            }
        }
    }

    private fun importSaves(name: String, game: () -> GameSaves.Game) {
        if (BlackHost.playing) {
            android.widget.Toast.makeText(this, R.string.main_saves_close_session, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        onSavePicked = { zip ->
            saveAction(getString(R.string.main_saves_importing, name)) {
                val (written, backup) = GameSaves.import(this, game(), zip)
                val kind = GameSaves.layoutOf(zip)?.label(this) ?: getString(R.string.saves_zip)
                resources.getQuantityString(
                    if (backup != null) R.plurals.main_saves_imported_backup else R.plurals.main_saves_imported,
                    written, written, kind, name,
                )
            }
        }
        pickSaveZip.launch(InAppFilePicker.buildIntent(this, listOf("zip"), getString(R.string.main_saves_pick_zip, name), GameSaves.savesDir().parentFile?.parentFile?.path))
    }

    private fun exportSaves(name: String, layout: GameSaves.Layout, game: () -> GameSaves.Game) {
        onSavePicked = { dir ->
            saveAction(getString(R.string.main_saves_exporting, name)) {
                val (zip, count) = GameSaves.export(this, game(), layout, dir)
                resources.getQuantityString(R.plurals.main_saves_exported, count, count, layout.label(this), zip.path.removePrefix("/storage/emulated/0/"))
            }
        }
        GameSaves.savesDir().mkdirs()
        pickSaveDir.launch(InAppFilePicker.buildDirIntent(this, getString(R.string.main_saves_pick_folder, name, layout.label(this)), GameSaves.savesDir().path))
    }
    private fun addGameExe(path: String) {
        val exe = java.io.File(path)
        Thread({
            val result = try { com.droiddeck.launcher.frontend.AddedGames.addExe(this, exe) } catch (e: Exception) {
                Log.w(TAG, "add game: ${e.message}"); com.droiddeck.launcher.frontend.AddedGames.AddResult.NotFound
            }
            val game = when (result) {
                is com.droiddeck.launcher.frontend.AddedGames.AddResult.Added -> result.game
                is com.droiddeck.launcher.frontend.AddedGames.AddResult.Existing -> result.game
                is com.droiddeck.launcher.frontend.AddedGames.AddResult.Switched -> result.game
                else -> null
            }
            ui.post {
                if (game == null) {
                    if (result is com.droiddeck.launcher.frontend.AddedGames.AddResult.Unreachable)
                        android.widget.Toast.makeText(this, R.string.games_add_unreachable, android.widget.Toast.LENGTH_LONG).show()
                    return@post
                }
                updateAddedGames(listOf(game.folder.path), then = { fetchAddedGameArt() })
                navRequest = "app:${game.appId.toInt()}"
            }
        }, "add-game-exe").start()
    }
    private var addedGamesArt by mutableStateOf(true)
    @Volatile private var artFetchRunning = false
    private var sgdbUserKey by mutableStateOf(false)
    private var appScale by mutableStateOf(com.droiddeck.launcher.core.AppUiPrefs.DEFAULT_SCALE)
    private var gameStorage by mutableStateOf("")
    private var slowUsb by mutableStateOf<com.droiddeck.launcher.session.UsbLink.SlowDrive?>(null)
    private var usbScan = 0
    private var slowUsbNever by mutableStateOf(false)

    private fun showSlowUsb(drive: com.droiddeck.launcher.session.UsbLink.SlowDrive?) {
        val off = slowUsbNever
        if (off) SessionPrefs.setSlowUsbWarningOff(this)
        slowUsbNever = false
        slowUsb = drive.takeUnless { off }
    }
    private var storageOptions by mutableStateOf<List<GameStorage.Option>>(emptyList())
    private var storageFat32 by mutableStateOf(false)
    private val pickGameStorage = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) InAppFilePicker.pickedPath(r.data)?.let { path -> setGameStorage(path, GameStorage.labelFor(this, path)) }
    }
    private var steamLibraries by mutableStateOf<List<SteamLibraries.Entry>>(emptyList())
    private var foundSteamLibraries by mutableStateOf<List<SteamLibraries.Found>>(emptyList())
    private var allFilesAccessMissing by mutableStateOf(false)
    private var steamLibraryScan = 0
    private val pickSteamLibrary = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val path = if (r.resultCode == RESULT_OK) InAppFilePicker.pickedPath(r.data) else null
        if (path != null) addSteamLibrary(path)
    }

    private var sharedGames by mutableStateOf<Boolean?>(null)
    private val pickSharedFolder = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val picked = r.data?.data?.takeIf { r.resultCode == RESULT_OK } ?: return@registerForActivityResult
        if (SharedGames.accept(this, picked)) syncSharedGames()
        else android.widget.Toast.makeText(this, R.string.shared_games_wrong_folder, android.widget.Toast.LENGTH_LONG).show()
    }

    private fun pickSharedGames() {
        SharedGames.pickIntent(this)?.let(pickSharedFolder::launch)
    }

    private var sharedGamesOffer: android.app.AlertDialog? = null

    private fun refreshSharedGames() {
        sharedGames = if (SharedGames.source(this) == null) null else SharedGames.linked(this)
        if (!SharedGames.shouldOffer(this)) return
        if (sharedGamesOffer?.isShowing == true) return
        sharedGamesOffer = android.app.AlertDialog.Builder(this)
            .setTitle(R.string.shared_games_title)
            .setMessage(R.string.shared_games_offer)
            .setPositiveButton(R.string.shared_games_link) { _, _ -> pickSharedGames() }
            .setNegativeButton(R.string.shared_games_later) { _, _ -> SharedGames.offered(this) }
            .setOnCancelListener { SharedGames.offered(this) }
            .show()
    }

    private fun syncSharedGames() {
        sharedGames = SharedGames.linked(this)
        if (BlackHost.playing) {
            android.widget.Toast.makeText(this, R.string.shared_games_restart, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        Thread({
            val said = try {
                val games = SharedGames.sync(this, relink = true)?.games.orEmpty()
                if (games.isEmpty()) getString(R.string.shared_games_none) else getString(R.string.shared_games_done, games.joinToString())
            } catch (e: Exception) {
                android.util.Log.e("SharedGames", "sync failed", e)
                getString(R.string.shared_games_failed, e.message.orEmpty())
            }
            ui.post {
                android.widget.Toast.makeText(this, said, android.widget.Toast.LENGTH_LONG).show()
                refresh()
            }
        }, "shared-games").start()
    }

    private fun addSteamLibrary(path: String) {
        Thread({
            val result = SteamLibraries.add(this, path)
            val fat32 = result is SteamLibraries.AddResult.Added && GameStorage.isFat32(result.entry.path)
            ui.post {
                steamLibraries = SteamLibraries.list(this)
                refreshFoundSteamLibraries()
                refresh()
                when {
                    result is SteamLibraries.AddResult.Refused ->
                        android.widget.Toast.makeText(this, getString(R.string.main_storage_not_usable, result.reason), android.widget.Toast.LENGTH_LONG).show()
                    result is SteamLibraries.AddResult.Added && result.entry.path != path ->
                        android.widget.Toast.makeText(this, getString(R.string.libraries_used_inner, result.entry.label), android.widget.Toast.LENGTH_LONG).show()
                }
                if (fat32) android.widget.Toast.makeText(this, R.string.main_storage_fat32, android.widget.Toast.LENGTH_LONG).show()
            }
        }, "steam-library-add").start()
    }

    /** What the library settings show; the storage list comes from outside the app's own files, so it can be slow. */
    private fun refreshLibraryPlaces() {
        gameStorage = SessionPrefs.gameStorage(this)
        steamLibraries = SteamLibraries.list(this)
        refreshFoundSteamLibraries()
        Thread({
            val options = GameStorage.options(this)
            val fat32 = GameStorage.effective(this)?.path?.let(GameStorage::isFat32) == true
            ui.post { storageOptions = options; storageFat32 = fat32 }
        }, "game-storage").start()
    }

    private fun refreshFoundSteamLibraries() {
        allFilesAccessMissing = com.droiddeck.launcher.files.AllFilesAccess.missing()
        val scan = ++steamLibraryScan
        Thread({
            val found = SteamLibraries.found(this)
            ui.post { if (scan == steamLibraryScan) foundSteamLibraries = found }
        }, "steam-library-scan").start()
    }
    @Volatile private var libraryScanGeneration = 0
    private var steamGames by mutableStateOf<List<Library.SteamGame>>(emptyList())
    private var agentCommands by mutableStateOf(false)

    private var shortcutPicker by mutableStateOf(false)
    private var shortcutLibraryScanning by mutableStateOf(false)
    private var gameLinkReading = false
    private fun pickGameExport(game: Library.SteamGame) {
        onSavePicked = { folder ->
            saveAction(getString(R.string.game_frontend_files)) {
                getString(R.string.game_file_exported, GameFiles.export(this, folder, game).path)
            }
        }
        pickSaveDir.launch(InAppFilePicker.buildDirIntent(this, getString(R.string.game_file_folder)))
    }

    private fun switchLauncherIcon(style: String): Boolean {
        val before = LauncherIcon.current(this)
        LauncherIcon.set(this, style)
        launcherIcon = LauncherIcon.current(this)
        if (launcherIcon == before) return false
        restartLauncher()
        return true
    }

    // recreate() leaves this activity's window drawing nothing and ignoring input on some devices (#2668).
    private fun restartLauncher() {
        LauncherHandoff.put(Bundle().also(::saveLauncherState))
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(LauncherIcon.activity(this))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            .putExtra(com.droiddeck.launcher.stores.download.StoreDownloadService.EXTRA_NAV, "setup:launcher")
            .putExtra(EXTRA_RESTARTED, true))
        finishAndRemoveTask()
    }

    private fun readGameIntent(request: Intent, fresh: Boolean = true) {
        request.getStringExtra(com.droiddeck.launcher.stores.download.StoreDownloadService.EXTRA_NAV)?.let { navRequest = it; request.removeExtra(com.droiddeck.launcher.stores.download.StoreDownloadService.EXTRA_NAV) }
        request.data?.takeIf { it.scheme == "droiddeck" && it.host == "settings" }?.let { uri ->
            val section = uri.pathSegments.firstOrNull()
            navRequest = when (section) {
                "storage" -> section
                else -> "settings:" + (com.droiddeck.launcher.ui.SettingsSection.of(section) ?: com.droiddeck.launcher.ui.SettingsSection.OVERVIEW).key
            }
            request.data = null
            gameLinkReading = false
            return
        }
        shortcutPicker = request.action == Intent.ACTION_CREATE_SHORTCUT
        if (shortcutPicker) {
            steamGames = emptyList()
            shortcutLibraryScanning = true
        } else shortcutLibraryScanning = false
        gameLinkReading = false
        if (GameLaunchIntent.accepts(request.action)) {
            val ticket = launchCoordinator.beginLink(request)
            gameLinkReading = true
            val copy = Intent(request)
            Thread({
                val game = GameLaunchIntent.read(this, copy)
                ui.post {
                    if (intent === request && !isDestroyed) {
                        gameLinkReading = false
                        if (!launchCoordinator.resolve(ticket, game)) {
                            clearGameLinkIntent(request)
                            return@post
                        }
                        if (game == null) {
                            launchCoordinator.consume(ticket)
                            android.widget.Toast.makeText(this, R.string.game_link_invalid, android.widget.Toast.LENGTH_LONG).show()
                        } else {
                            handleGameLink(steamGames, scanned = false, ticket = ticket)
                            refresh()
                        }
                    }
                }
            }, "game-launch-file").start()
        }
    }

    private fun beginUiLaunch(): LaunchTicket {
        val dropped = launchCoordinator.pendingLink()
        val ticket = launchCoordinator.beginLaunch()
        dropped?.let { if (intent === it.owner) clearGameLinkIntent(it.owner) }
        return ticket
    }

    private fun clearGameLinkIntent(link: Intent) {
        link.data = null
        link.action = Intent.ACTION_MAIN
        link.removeExtra(GameLaunchIntent.EXTRA_APP_ID)
    }

    private fun launchGame(
        game: Library.SteamGame,
        onHandled: () -> Unit = {},
        onSettled: () -> Unit = {},
        ticket: LaunchTicket? = null,
    ) {
        val request = ticket ?: beginUiLaunch()
        if (!launchCoordinator.isCurrent(request)) {
            onHandled()
            return
        }
        onHandled()
        startGame(game)
        onSettled()
    }

    private fun startGame(game: Library.SteamGame) {
        if (game.library != Library.ADDED && com.droiddeck.launcher.steam.SteamLogin.account(this) == null) {
            com.droiddeck.launcher.steam.SteamSignInActivity.open(this, game.gameIdString)
            return
        }
        com.droiddeck.launcher.ui.LaunchCurtain.raise(game)
        com.droiddeck.launcher.ui.UiSounds.play(com.droiddeck.launcher.ui.UiSounds.Cue.LAUNCH)
        BlackHost.play(this, game) { why ->
            ui.post {
                com.droiddeck.launcher.ui.LaunchCurtain.drop()
                android.widget.Toast.makeText(this, why, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun handleGameLink(games: List<Library.SteamGame>, scanned: Boolean = true, ticket: LaunchTicket? = null) {
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return
        val link = launchCoordinator.pendingLink() ?: return
        if (ticket != null && link.ticket !== ticket) return
        val request = link.request ?: return
        if (launchCoordinator.isHandling(link.ticket)) return
        if (ticket == null && !link.ownedBy(intent)) {
            // A refresh may only finish the link that belongs to the intent this activity shows.
            launchCoordinator.consume(link.ticket)
            return
        }
        val game = request.find(games, byTitle = scanned)
        if (!scanned && game == null) return
        val linkIntent = link.owner
        fun consume() {
            if (!launchCoordinator.consume(link.ticket)) return
            if (intent === linkIntent) clearGameLinkIntent(linkIntent)
        }
        if (game == null) {
            consume()
            android.widget.Toast.makeText(this,
                if (request.program != null) R.string.game_link_program_unknown else R.string.game_link_missing,
                android.widget.Toast.LENGTH_LONG).show()
        } else {
            if (!launchCoordinator.beginHandling(link.ticket)) return
            launchGame(game, onSettled = ::consume, ticket = link.ticket)
        }
    }

    private fun chooseGameShortcut(game: Library.SteamGame) {
        setResult(RESULT_OK, com.droiddeck.launcher.frontend.GameShortcuts.result(this, game))
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.AppTheme)
        super.onCreate(savedInstanceState)
        com.droiddeck.launcher.ui.EdgeBack.install(window) { if (com.droiddeck.launcher.ui.LaunchCurtain.art == null) onBackPressedDispatcher.onBackPressed() }
        val handoff = if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_RESTARTED, false)) LauncherHandoff.take() else null
        val saved = savedInstanceState ?: handoff
        pendingLogExport = saved?.getString(KEY_PENDING_LOG_EXPORT)?.let(::File)
        if (GameLaunchIntent.accepts(intent.action) &&
            GameLaunchIntent.replayed(intent, savedInstanceState != null, savedInstanceState?.getString(STATE_PROCESS), PROCESS))
            clearGameLinkIntent(intent)
        readGameIntent(intent, fresh = savedInstanceState == null)
        // A Lab build is usually the agent's work, so the app comes back where the agent is.
        appScale = com.droiddeck.launcher.core.AppUiPrefs.scale(this)
        steamGames = if (shortcutPicker) emptyList() else com.droiddeck.launcher.frontend.LibraryCache.load(this)
        launcherOrientation = com.droiddeck.launcher.core.AppUiPrefs.orientation(this)
        requestedOrientation = launcherOrientation
        launcherFullscreenMode = SessionPrefs.launcherFullscreenMode(this)
        applyLauncherFullscreen()
        controllerHaptics = SessionPrefs.controllerHaptics(this)
        uiSounds = SessionPrefs.uiSounds(this)
        com.droiddeck.launcher.ui.UiSounds.enabled = uiSounds
        com.droiddeck.launcher.ui.UiSounds.prepare(this)
        downloadSource = DownloadSource.mode(this)
        downloadMirror = DownloadSource.mirror(this)
        downloadPrefix = DownloadSource.custom(this)
        downloadProxy = DownloadSource.proxyHostPort(this)
        DownloadSource.probe()
        animationsEnabled = SessionPrefs.animationsEnabled(this)
        LauncherIcon.repair(this, intent?.component)
        launcherIcon = LauncherIcon.current(this)
        gameStoresSpeedTier = SessionPrefs.gameStoresSpeedTier(this)
        storesSort = SessionPrefs.storesSort(this)
        applyLauncherFullscreen()
        setContent {
            DroidDeckTheme(appScale = appScale) {
            com.droiddeck.launcher.ui.FocusGlideHost(androidx.compose.ui.Modifier.fillMaxSize().exposeTestTags()) {
                slowUsb?.let { drive ->
                    com.droiddeck.launcher.ui.SlowUsbDialog(drive, slowUsbNever, { slowUsbNever = it }) {
                        com.droiddeck.launcher.session.UsbLink.markShown(this, drive)
                        showSlowUsb(null)
                        checkUsbLink()
                    }
                }
                androidx.compose.runtime.key(Unit) {
                FrontEndScreen(
                    FrontEndState(
                        shortcutPicker = shortcutPicker,
                        preparingGames = preparingGames,
                        shortcutLibraryScanning = shortcutLibraryScanning,
                        offlineAccount = com.droiddeck.launcher.steam.SteamProfile.current?.name, agentCommands = agentCommands,
                        steamGames = steamGames,
                        language = com.droiddeck.launcher.core.AppLanguage.chosen(this),
                        appScale = appScale,
                        launcherOrientation = launcherOrientation,
                        launcherFullscreenMode = launcherFullscreenMode,
                        controllerHaptics = controllerHaptics,
                        uiSounds = uiSounds,
                        downloadSource = downloadSource,
                        downloadMirror = downloadMirror,
                        downloadPrefix = downloadPrefix,
                        downloadProxy = downloadProxy,
                        animationsEnabled = animationsEnabled,
                        launcherIcon = launcherIcon,
                        gameStoresSpeedTier = gameStoresSpeedTier,
                        navigate = navRequest,
                        addedGamesArt = addedGamesArt,
                        sgdbUserKey = sgdbUserKey,
                        storesSort = storesSort,
                        storeDownloadsActive = com.droiddeck.launcher.stores.StoresState.activeDownloads,
                        steamUpdates = com.droiddeck.launcher.steam.SteamUpdates.available.collectAsState().value,
                        steamUnfinished = com.droiddeck.launcher.steam.SteamUpdates.unfinished.collectAsState().value,
                        library = LibraryPlaces(gameStorage, storageOptions, storageFat32, steamLibraries, foundSteamLibraries, sharedGames, allFilesAccessMissing),
                    ),
                    FrontEndActions(
                        onSteamGame = { g ->
                            if (shortcutPicker) chooseGameShortcut(g)
                            else if (g.launchKey !in preparingGames) {
                                preparingGames = preparingGames + g.launchKey
                                prepareAndLaunch(g, g.launchKey)
                            }
                        },
                        onStoreGame = { store, id ->
                            val key = "${store.id}:$id"
                            if (key !in preparingGames) {
                                preparingGames = preparingGames + key
                                val ticket = beginUiLaunch()
                                val app = applicationContext
                                Thread({
                                    val g = runCatching { com.droiddeck.launcher.stores.StoreLaunch.installedGame(app, store, id) }.getOrNull()
                                    runOnUiThread {
                                        if (g != null && launchCoordinator.isCurrent(ticket) && !isFinishing && !isDestroyed) {
                                            prepareAndLaunch(g, key, ticket)
                                        } else {
                                            preparingGames = preparingGames - key
                                            if (g == null && launchCoordinator.isCurrent(ticket) && !isFinishing && !isDestroyed) android.widget.Toast.makeText(this, R.string.stores_launch_not_registered, android.widget.Toast.LENGTH_LONG).show()
                                        }
                                    }
                                }, "store-play").start()
                            }
                        },
                        onGameShortcut = { g -> com.droiddeck.launcher.frontend.GameShortcuts.pin(this, g) },
                        onExportGameFile = { g -> pickGameExport(g) },
                        onAddGameExe = { path -> addGameExe(path) },
                        onAddedGamesChanged = { folders ->
                            val known = steamGames.mapNotNull { it.gameFiles?.path }.toSet()
                            updateAddedGames(folders, then = { if (folders.any { it !in known }) fetchAddedGameArt() })
                        },
                        onSteamGameArtChanged = { appId -> refreshSteamGameArt(appId) },
                        onAddedGameRemoved = { folder, name -> removeAddedGame(folder, name) },
                        onGameRemoved = { g -> removeGame(g) },
                        onAddedGamesArt = { on -> SessionPrefs.setAddedGamesArt(this, on); addedGamesArt = on; if (on) refreshAddedGames() },
                        onSgdbKey = { key ->
                            Thread({
                                com.droiddeck.launcher.frontend.SteamGridDb.setUserKey(this, key)
                                ui.post { sgdbUserKey = key.isNotBlank(); refreshAddedGames() }
                            }, "sgdb-key").start()
                        },
                        onCopyGameLink = { g ->
                            val link = com.droiddeck.launcher.frontend.GameLaunchLink.uri(g.gameIdString)
                            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(g.name, link))
                            android.widget.Toast.makeText(this, R.string.game_link_copied, android.widget.Toast.LENGTH_SHORT).show()
                        },
                        onSaveImport = { sg -> importSaves(sg.name) { GameSaves.game(this@FrontEndActivity, sg) } },
                        onSaveExport = { sg, layout -> exportSaves(sg.name, layout) { GameSaves.game(this@FrontEndActivity, sg) } },
                        onBrowseFiles = { dir ->
                            startActivity(Intent(this, com.droiddeck.launcher.files.FileManagerActivity::class.java)
                                .putExtra(com.droiddeck.launcher.files.FileManagerActivity.EXTRA_START_DIR, dir.absolutePath))
                        },
                        onAgentCommands = {
                            com.droiddeck.launcher.agent.AgentAccess.setCommandsEnabled(this, !com.droiddeck.launcher.agent.AgentAccess.commandsEnabled(this))
                            agentCommands = com.droiddeck.launcher.agent.AgentAccess.commandsEnabled(this)
                        },
                        onShareLog = { log ->
                            val picked = log ?: BlackLogs.list(this).firstOrNull()
                            if (picked == null) android.widget.Toast.makeText(this, R.string.main_no_logs_yet, android.widget.Toast.LENGTH_LONG).show()
                            else BlackLogs.pack(this, picked) { zip ->
                                if (zip == null) android.widget.Toast.makeText(this, R.string.setup_log_export_failed, android.widget.Toast.LENGTH_LONG).show()
                                else startActivity(BlackLogs.shareIntent(this, zip))
                            }
                        },
                        onSaveLog = { log ->
                            pendingLogExport = log
                            pickLogExport.launch("Steamroid-${log.nameWithoutExtension}.zip")
                        },
                        onDeleteLog = { log, done ->
                            if (!BlackLogs.delete(log)) android.widget.Toast.makeText(this, R.string.setup_log_delete_failed, android.widget.Toast.LENGTH_SHORT).show()
                            done()
                        },
                        onClearLogs = { done ->
                            val cleared = BlackLogs.clear(this)
                            android.widget.Toast.makeText(this,
                                if (cleared == 0) getString(R.string.main_no_logs_to_clear) else resources.getQuantityString(R.plurals.main_logs_cleared, cleared, cleared),
                                android.widget.Toast.LENGTH_SHORT).show()
                            done()
                        },
                        onResetSettings = {
                            if (BlackHost.playing) android.widget.Toast.makeText(this, R.string.setup_reset_settings_session_running, android.widget.Toast.LENGTH_LONG).show()
                            else showResetSettings = true
                        },
                        onLauncherIcon = { style -> switchLauncherIcon(style) },
                        onLanguage = { tag ->
                            if (tag != com.droiddeck.launcher.core.AppLanguage.chosen(this)) {
                                com.droiddeck.launcher.core.AppLanguage.setChosen(this, tag)
                                restartLauncher()
                            }
                        },
                        onAppScale = { percent ->
                            com.droiddeck.launcher.core.AppUiPrefs.setScale(this, percent)
                            appScale = com.droiddeck.launcher.core.AppUiPrefs.scale(this)
                        },
                        onLauncherOrientation = { value ->
                            com.droiddeck.launcher.core.AppUiPrefs.setOrientation(this, value)
                            launcherOrientation = value
                            requestedOrientation = value
                        },
                        onUiSounds = { on -> SessionPrefs.setUiSounds(this, on); uiSounds = on; com.droiddeck.launcher.ui.UiSounds.enabled = on },
                        onControllerHaptics = { on -> SessionPrefs.setControllerHaptics(this, on); controllerHaptics = on },
                        onLauncherFullscreenMode = { mode ->
                            SessionPrefs.setLauncherFullscreenMode(this, mode)
                            launcherFullscreenMode = mode
                            applyLauncherFullscreen()
                        },
                        onGameStoresSpeedTier = { tier -> SessionPrefs.setGameStoresSpeedTier(this, tier); gameStoresSpeedTier = tier },
                        onNavigated = { navRequest = null },
                        onStoresSort = { sort -> SessionPrefs.setStoresSort(this, sort); storesSort = sort },
                        onLibraryChanged = { refreshAddedGames(); refresh() },
                        onAnimationsEnabled = { on ->
                            SessionPrefs.setAnimationsEnabled(this, on)
                            animationsEnabled = on
                            com.droiddeck.launcher.ui.Motion.refresh(this)
                        },
                        onDownloadSource = { mode ->
                            DownloadSource.setMode(this, mode)
                            downloadSource = mode
                        },
                        onDownloadMirror = { host ->
                            DownloadSource.setMirror(this, host)
                            downloadMirror = host
                        },
                        onDownloadPrefix = { prefix ->
                            DownloadSource.setCustom(this, prefix)
                            downloadPrefix = DownloadSource.custom(this)
                        },
                        onDownloadProxy = { value ->
                            DownloadSource.setProxy(this, value)
                            downloadProxy = DownloadSource.proxyHostPort(this)
                        },
                        library = LibraryActions(
                            onGameStorage = ::setGameStorage,
                            onPickGameStorage = { pickGameStorage.launch(InAppFilePicker.buildDirIntent(this, getString(R.string.main_pick_game_storage), gameStorage.ifEmpty { null })) },
                            onAddLibrary = { pickSteamLibrary.launch(InAppFilePicker.buildDirIntent(this, getString(R.string.libraries_pick), null)) },
                            onAddFound = ::addSteamLibrary,
                            onShared = { if (SharedGames.linked(this)) syncSharedGames() else pickSharedGames() },
                            onAllowAllFiles = { com.droiddeck.launcher.files.AllFilesAccess.open(this) },
                            onRename = { id, label -> SteamLibraries.rename(this, id, label); steamLibraries = SteamLibraries.list(this) },
                            onRemove = { id -> SteamLibraries.remove(this, id); steamLibraries = SteamLibraries.list(this); refreshFoundSteamLibraries(); refresh() },
                        ),
                    ),
                )
                }
                if (showResetSettings) com.droiddeck.launcher.ui.ResetSettingsDialog(
                    onConfirm = { gameProfiles -> resetSettings(gameProfiles) },
                    onDismiss = { showResetSettings = false },
                )
            }
        }
        }

        // From Android 11, shared storage outside the app's own folders is all-files access, which the file picker asks for when a shared drive is opened.
        if (Build.VERSION.SDK_INT < 30 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        Thread({ com.droiddeck.launcher.stores.StoreAccounts.encryptAll(this) }, "store-credentials").start()
        Thread({
            com.droiddeck.launcher.frontend.GamesFolderMigration.run(this)
            BlackLogs.forgetShared(this)
        }, "tidy-up").start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // It supersedes anything this activity has not dispatched yet.
        launchCoordinator.cancelAll()
        readGameIntent(intent)
        refresh()
    }

    // A restarted launcher starts before the old one stops, so each clears the hooks only if they are still its own.
    private val libraryHook: () -> Unit = {
        refreshAddedGames()
        refresh()
        checkSteamUpdates(force = com.droiddeck.launcher.steam.SteamUpdates.available.value.isNotEmpty())
    }

    private fun checkSteamUpdates(force: Boolean = false) {
        val app = applicationContext
        Thread({ runCatching { com.droiddeck.launcher.steam.SteamUpdates.check(app, force) } }, "steam-updates").start()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        libraryRefresh.focus(hasFocus && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
        if (!hasFocus) {
            triggerKeys.cancel()
            stopRightStickScroll()
        }
        if (hasFocus) {
            applyLauncherFullscreen()
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        applyLauncherFullscreen(newConfig)
    }

    private fun applyLauncherFullscreen(config: android.content.res.Configuration = resources.configuration) {
        val launcherFullscreen = launcherFullscreenMode.hidesSystemBars(config.orientation)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (launcherFullscreen) {
            (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
        } else {
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (launcherFullscreen) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                }
            }
        }
    }

    private var touchDownX = 0f
    private var touchDownY = 0f
    private var touchDragged = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                com.droiddeck.launcher.ui.ScreenTaps.count++
                touchDownX = event.rawX
                touchDownY = event.rawY
                touchDragged = false
            }
            // A drag that wanders back to where it began is still a drag, not a tap.
            MotionEvent.ACTION_MOVE -> if (!touchDragged &&
                kotlin.math.hypot(event.rawX - touchDownX, event.rawY - touchDownY) > ViewConfiguration.get(this).scaledTouchSlop
            ) touchDragged = true
            MotionEvent.ACTION_CANCEL -> touchDragged = true
        }
        val handled = super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP) leaveTextFieldOnOutsideTap(event)
        return handled
    }

    private fun leaveTextFieldOnOutsideTap(event: MotionEvent) {
        val field = currentFocus as? EditText ?: return
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        if (touchDragged || kotlin.math.hypot(event.rawX - touchDownX, event.rawY - touchDownY) > slop) return
        com.droiddeck.launcher.ui.releaseTextField(field, IntArray(2).also(field::getLocationOnScreen), event.rawX, event.rawY)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!triggerKeys.synthesizing && triggerKeys.nativeKey(event)) return true
        val confirm = event.keyCode == KeyEvent.KEYCODE_BUTTON_A
        if (confirm && event.action != KeyEvent.ACTION_DOWN) com.droiddeck.launcher.ui.HeldKeys.confirm = false
        com.droiddeck.launcher.ui.PadPress.offer(event)
        // The launch is under way and has its own screen next.
        if (com.droiddeck.launcher.ui.LaunchCurtain.art != null) return true
        com.droiddeck.launcher.ui.UiSounds.onKey(event)
        // Left alone, the guide button makes Android go to its own home screen.
        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_START || event.keyCode == KeyEvent.KEYCODE_MENU || event.keyCode == KeyEvent.KEYCODE_BUTTON_MODE) {
            val menu = com.droiddeck.launcher.ui.DeckNav.menuKey
            if (menu != null) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    if (controllerHaptics) com.droiddeck.launcher.ui.ControllerHaptics.onKey(this, event)
                    menu()
                }
                return true
            }
        }
        if (event.action == KeyEvent.ACTION_DOWN) com.droiddeck.launcher.ui.MainTabSteps.otherKeys++
        if (controllerHaptics) com.droiddeck.launcher.ui.ControllerHaptics.onKey(this, event)
        if (confirm && event.action == KeyEvent.ACTION_DOWN) com.droiddeck.launcher.ui.HeldKeys.confirm = true
        return try {
            super.dispatchKeyEvent(event) || com.droiddeck.launcher.ui.PageBumpers.handle(event)
        } catch (e: IllegalStateException) {
            if (e.message?.contains("active focus target") != true) throw e
            android.util.Log.w("MainActivity", "key ${event.keyCode} dropped: ${e.message}")
            true
        }
    }

    private val triggerKeys = com.droiddeck.launcher.input.TriggerKeys { dispatchKeyEvent(it) }

    internal fun onMenuMotion(event: MotionEvent) = triggerKeys.onMotion(event)

    private val rightStickLayouts = HashMap<Int, Boolean>()
    private val rightStickScrollHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var rightStickScrollDeviceId = -1
    private var rightStickScrollDeflection = 0f
    private var rightStickScrollScheduled = false
    private var rightStickNextDispatchAt = 0L
    private val rightStickScrollTick = object : Runnable {
        override fun run() {
            val deviceId = rightStickScrollDeviceId
            if (!hasWindowFocus() ||
                deviceId == -1 ||
                android.view.InputDevice.getDevice(deviceId) == null ||
                kotlin.math.abs(rightStickScrollDeflection) < 0.55f) {
                stopRightStickScroll()
                return
            }
            rightStickScrollScheduled = false
            dispatchRightStickScroll(rightStickScrollDeflection, deviceId)
            rightStickNextDispatchAt = android.os.SystemClock.uptimeMillis() + 130L
            rightStickScrollHandler.postDelayed(this, 130L)
            rightStickScrollScheduled = true
        }
    }

    private fun stopRightStickScroll() {
        rightStickScrollHandler.removeCallbacks(rightStickScrollTick)
        rightStickScrollDeviceId = -1
        rightStickScrollDeflection = 0f
        rightStickScrollScheduled = false
    }

    private fun dispatchRightStickScroll(value: Float, deviceId: Int) {
        if (com.droiddeck.launcher.ui.SteamBrowser.host != null) return com.droiddeck.launcher.ui.SteamBrowser.scroll(value * 0.35f)
        val now = android.os.SystemClock.uptimeMillis()
        val root = window.decorView
        if (root.width <= 0 || root.height <= 0) return
        val properties = android.view.MotionEvent.PointerProperties().apply {
            id = 0
            toolType = android.view.MotionEvent.TOOL_TYPE_MOUSE
        }
        val coordinates = android.view.MotionEvent.PointerCoords().apply {
            x = root.width * 0.65f
            y = root.height * 0.5f
            setAxisValue(android.view.MotionEvent.AXIS_VSCROLL, -value * 3f)
        }
        val scroll = android.view.MotionEvent.obtain(
            now, now, android.view.MotionEvent.ACTION_SCROLL, 1,
            arrayOf(properties), arrayOf(coordinates), 0, 0, 1f, 1f,
            deviceId, 0, android.view.InputDevice.SOURCE_MOUSE, 0,
        )
        try {
            super.dispatchGenericMotionEvent(scroll)
        } finally {
            scroll.recycle()
        }
    }

    private fun scrollPageWithRightStick(event: android.view.MotionEvent) {
        if (event.actionMasked != android.view.MotionEvent.ACTION_MOVE ||
            !com.droiddeck.launcher.input.Sticks.fromController(event)) return
        val device = event.device ?: return
        val rxRy = com.droiddeck.launcher.input.Sticks.rightIsRxRy(event, device, rightStickLayouts)
            ?: run {
                if (rightStickScrollDeviceId == event.deviceId) stopRightStickScroll()
                return
            }
        val axis = if (rxRy) android.view.MotionEvent.AXIS_RY else android.view.MotionEvent.AXIS_RZ
        val value = event.getAxisValue(axis)
        if (kotlin.math.abs(value) < 0.55f) {
            if (rightStickScrollDeviceId == event.deviceId) stopRightStickScroll()
            return
        }
        rightStickScrollDeviceId = event.deviceId
        rightStickScrollDeflection = value
        if (!rightStickScrollScheduled) {
            val delay = (rightStickNextDispatchAt - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L)
            rightStickScrollHandler.postDelayed(rightStickScrollTick, delay)
            rightStickScrollScheduled = true
        }
    }

    override fun dispatchGenericMotionEvent(event: android.view.MotionEvent): Boolean {
        triggerKeys.onMotion(event)
        scrollPageWithRightStick(event)
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onPause() {
        libraryRefresh.focus(false)
        stopRightStickScroll()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (hasWindowFocus()) libraryRefresh.focus(true)
        refreshLibraryPlaces()
        refreshSharedGames()
        launcherOrientation = com.droiddeck.launcher.core.AppUiPrefs.orientation(this)
        requestedOrientation = launcherOrientation
        com.droiddeck.launcher.stores.StoresState.refresh(this)
        com.droiddeck.launcher.stores.StoresState.libraryListener = libraryHook
        checkSteamUpdates()
        com.droiddeck.launcher.ui.Motion.refresh(this)
        refresh()
        refreshAddedGames()
    }

    override fun onStart() {
        super.onStart()
        com.droiddeck.launcher.steam.SteamPeople.watch(this)
        com.droiddeck.launcher.steam.SteamWarm.stay()
        registerReceiver(mediaReceiver, android.content.IntentFilter().apply {
            for (action in listOf(Intent.ACTION_MEDIA_MOUNTED, Intent.ACTION_MEDIA_UNMOUNTED, Intent.ACTION_MEDIA_REMOVED,
                Intent.ACTION_MEDIA_EJECT, Intent.ACTION_MEDIA_BAD_REMOVAL)) addAction(action)
            addDataScheme("file")
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        saveLauncherState(outState)
    }

    private fun saveLauncherState(outState: Bundle) {
        outState.putString(STATE_PROCESS, PROCESS)
        pendingLogExport?.let { outState.putString(KEY_PENDING_LOG_EXPORT, it.absolutePath) }
        if (slowUsbNever) SessionPrefs.setSlowUsbWarningOff(this)
    }

    private fun prepareAndLaunch(g: Library.SteamGame, key: String, ticket: LaunchTicket? = null) {
        val request = ticket ?: beginUiLaunch()
        if (!launchCoordinator.isCurrent(request)) {
            preparingGames = preparingGames - key
            return
        }
        launchGame(g, onHandled = { preparingGames = preparingGames - key }, ticket = request)
    }

    override fun onDestroy() {
        triggerKeys.cancel()
        launchCoordinator.cancelAll()
        com.droiddeck.launcher.ui.SteamBrowser.close(this)
        super.onDestroy()
    }

    override fun onStop() {
        com.droiddeck.launcher.steam.SteamPeople.rest()
        // A game wants the memory.
        if (BlackHost.playing) com.droiddeck.launcher.ui.SteamBrowser.close(this) else com.droiddeck.launcher.ui.SteamBrowser.hangUp()
        com.droiddeck.launcher.steam.SteamWarm.rest()
        unregisterReceiver(mediaReceiver)
        ui.removeCallbacks(mediaRefresh)
        if (com.droiddeck.launcher.stores.StoresState.libraryListener === libraryHook) com.droiddeck.launcher.stores.StoresState.libraryListener = null
        com.droiddeck.launcher.ui.LaunchCurtain.drop()
        super.onStop()
    }

    private fun saveAction(label: String, work: () -> String) {
        if (saveBusy != null) return
        saveBusy = label
        Thread({
            val message = runCatching(work).getOrElse { e -> getString(R.string.main_action_failed, label, e.message ?: e.javaClass.simpleName) }
            ui.post {
                saveBusy = null
                android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
            }
        }, "game-saves-action").start()
    }

    private fun updateAddedGames(folders: List<String>, then: () -> Unit = {}) {
        if (folders.isEmpty()) return
        Thread({
            val fresh = folders.mapNotNull { f ->
                com.droiddeck.launcher.frontend.AddedGames.single(this, f)?.let { com.droiddeck.launcher.frontend.Library.addedGame(this, it) }
            }
            ui.post {
                val paths = folders.toSet()
                steamGames = (steamGames.filterNot { it.library == Library.ADDED && it.gameFiles?.path in paths } + fresh).distinctBy { it.gameId }
                then()
            }
        }, "added-games-update").start()
    }

    private val steamArtRefreshes = HashMap<Int, Int>()

    private fun refreshSteamGameArt(appId: Int) {
        val version = (steamArtRefreshes[appId] ?: 0) + 1
        steamArtRefreshes[appId] = version
        Thread({
            val fresh = com.droiddeck.launcher.frontend.Library.steamGames(this).firstOrNull { it.appId == appId } ?: return@Thread
            ui.post {
                if (steamArtRefreshes[appId] != version) return@post
                steamGames = steamGames.map { if (it.appId == appId && it.library != Library.ADDED) fresh else it }
            }
        }, "steam-art-update").start()
    }

    private fun removeGame(g: Library.SteamGame) {
        val folder = g.gameFiles ?: return
        when (com.droiddeck.launcher.frontend.GameRemoval.kind(g)) {
            com.droiddeck.launcher.frontend.GameRemoval.Kind.SHORTCUT -> removeAddedGame(folder.path, g.name)
            com.droiddeck.launcher.frontend.GameRemoval.Kind.STORE -> {
                val installed = com.droiddeck.launcher.frontend.GameRemoval.storeGame(g)
                if (installed != null) {
                    com.droiddeck.launcher.stores.StoresState.uninstall(this, installed) { refreshAddedGames(); refresh() }
                    return
                }
                if (g.library == Library.ADDED) {
                    removeAddedGame(folder.path, g.name)
                    return
                }
                val target = com.droiddeck.launcher.frontend.GameRemoval.steamFiles(g) ?: return
                if (Library.fromSteamClient(g)) {
                    com.droiddeck.launcher.stores.steam.SteamStore.uninstall(this, g.appId, target.manifest, fallback = { com.droiddeck.launcher.frontend.GameRemoval.delete(target) }) { refreshAddedGames(); refresh() }
                    return
                }
                Thread({
                    com.droiddeck.launcher.frontend.GameRemoval.delete(target)
                    ui.post { refreshAddedGames(); refresh() }
                }, "game-remove").start()
            }
        }
    }

    private fun removeAddedGame(folder: String, name: String) {
        steamGames = steamGames.filterNot { it.library == Library.ADDED && it.gameFiles?.path == folder }
        Thread({ com.droiddeck.launcher.frontend.AddedGames.remove(this, java.io.File(folder), name) }, "added-game-remove").start()
    }

    private fun refreshAddedGames() {
        checkUsbLink()
        sgdbKeyKnown()
        fetchAddedGameArt()
    }

    private fun sgdbKeyKnown() {
        Thread({
            val set = com.droiddeck.launcher.frontend.SteamGridDb.userKey(this).isNotEmpty()
            ui.post { sgdbUserKey = set }
        }, "sgdb-key-state").start()
    }

    private fun fetchAddedGameArt() {
        if (SessionPrefs.addedGamesArt(this) && !artFetchRunning) {
            artFetchRunning = true
            Thread({
                try {
                    val games = com.droiddeck.launcher.frontend.AddedGames.scan(this)
                    if (com.droiddeck.launcher.frontend.AddedGameArt.fetchMissing(this, games)) ui.post { refresh() }
                } finally {
                    artFetchRunning = false
                }
            }, "added-art").start()
        }
    }

    private fun setGameStorage(path: String, label: String) {
        if (path.isNotEmpty() && path != SessionPrefs.GAME_STORAGE_OFF) {
            val problem = GameStorage.prepare(this, path)
            if (problem != null) {
                android.widget.Toast.makeText(this, getString(R.string.main_storage_not_usable, problem), android.widget.Toast.LENGTH_LONG).show()
                return
            }
        }
        SessionPrefs.setGameStorage(this, path, label)
        gameStorage = path
        storageFat32 = GameStorage.effective(this)?.path?.let(GameStorage::isFat32) == true
        if (storageFat32) android.widget.Toast.makeText(this, R.string.main_storage_fat32, android.widget.Toast.LENGTH_LONG).show()
        checkUsbLink()
        refreshFoundSteamLibraries()
    }

    private fun checkUsbLink() {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) { ui.post { checkUsbLink() }; return }
        val scan = ++usbScan
        Thread({
            val drive = runCatching { com.droiddeck.launcher.session.UsbLink.slowLibrary(this) }.getOrNull()
            ui.post {
                if (scan != usbScan || isFinishing) return@post
                val due = drive?.takeIf { com.droiddeck.launcher.session.UsbLink.stillDue(this, it) }
                if (due == null) { if (slowUsb != null) showSlowUsb(null) } else if (slowUsb?.key != due.key) showSlowUsb(due)
            }
        }, "usb-link").start()
    }

    private fun refresh() {
        addedGamesArt = SessionPrefs.addedGamesArt(this)
        com.droiddeck.launcher.steam.SteamProfile.refresh(this)
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) com.droiddeck.launcher.steam.SteamPeople.watch(this)
        agentCommands = com.droiddeck.launcher.agent.AgentAccess.commandsEnabled(this)
        val scanGeneration = ++libraryScanGeneration
        val artRefreshesAtStart = HashMap(steamArtRefreshes)
        if (shortcutPicker) shortcutLibraryScanning = true
        Thread({
            val quick = runCatching { Library.steamGames(this) }.getOrNull()
            val claimed = quick?.let { runCatching { Library.claimedFolders(it) }.getOrDefault(emptySet()) }.orEmpty()
            if (quick != null) ui.post {
                if (scanGeneration == libraryScanGeneration && steamGames.isNotEmpty()) {
                    val before = steamGames.map { it.gameId }.toSet()
                    val fresh = quick.filter { it.gameId !in before }
                    if (fresh.isNotEmpty()) {
                        steamGames = (quick + steamGames.filter { it.library == Library.ADDED && it.gameFiles?.absolutePath.let { path -> path == null || path !in claimed } }).distinctBy { it.gameId }
                    }
                }
            }
            val all = Library.launchableGames(this).distinctBy { it.gameId }
            if (scanGeneration == libraryScanGeneration) com.droiddeck.launcher.frontend.LibraryCache.save(this, all)
            ui.post {
                if (scanGeneration == libraryScanGeneration) {
                    val current = steamGames.filter { it.library != Library.ADDED }.associateBy { it.appId }
                    steamGames = all.map { g ->
                        val newer = current[g.appId]
                        if (newer != null && g.library != Library.ADDED && steamArtRefreshes[g.appId] != artRefreshesAtStart[g.appId]) g.withArt(newer.art, newer.hero, newer.icon, newer.logo) else g
                    }
                    shortcutLibraryScanning = false
                    com.droiddeck.launcher.frontend.SteamNews.load(this, all)
                    com.droiddeck.launcher.frontend.SteamFeatured.load(this)
                    handleGameLink(all)
                }
            }
            runCatching { com.droiddeck.launcher.frontend.SteamLibraryArt.fetchMissing(this, all) { app -> ui.post { refreshSteamGameArt(app) } } }
        }, "library").start()
    }

    private fun resetSettings(gameProfiles: Boolean) {
        if (BlackHost.playing) return
        val scopes = steamGames.map { it.profileKey }
        Thread({
            val ok = com.droiddeck.launcher.session.SettingsReset.resetAll(this, gameProfiles, scopes)
            ui.post {
                if (isDestroyed) return@post
                com.droiddeck.launcher.core.AppLanguage.setChosen(this, com.droiddeck.launcher.core.AppLanguage.SYSTEM)
                if (!ok) android.widget.Toast.makeText(this, R.string.setup_reset_settings_partial, android.widget.Toast.LENGTH_LONG).show()
                com.droiddeck.launcher.ui.Motion.refresh(this)
                com.droiddeck.launcher.ui.DeveloperTools.load(this)
                if (!switchLauncherIcon(LauncherIcon.DARK)) restartLauncher()
            }
        }, "reset-settings").start()
    }

    companion object {
        private val PROCESS = java.util.UUID.randomUUID().toString()
        private const val STATE_PROCESS = "process"
        private const val EXTRA_RESTARTED = "com.droiddeck.launcher.extra.RESTARTED"
        private const val KEY_PENDING_LOG_EXPORT = "pending_log_export"
        private const val TAG = "MainActivity"
        private const val MEDIA_SETTLE_MS = 1500L
    }
}

