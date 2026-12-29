package com.droiddeck.launcher.storage

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.droiddeck.launcher.R
import com.droiddeck.launcher.files.FileOps
import com.droiddeck.launcher.stores.StoreGameSidecar
import java.io.File
import com.droiddeck.launcher.black.BlackHost
import com.droiddeck.launcher.black.BlackLogs
import com.droiddeck.launcher.core.OldLinux
import com.droiddeck.launcher.steam.SteamFiles

enum class CleanItem { LOGS, SHADERS, OLD_LINUX }

object StorageState {
    private const val TAG = "StorageState"
    const val LOW_SPACE_BYTES = 10L * 1024 * 1024 * 1024
    private const val FRESH_MS = 5L * 60 * 1000

    var report by mutableStateOf<StorageReport?>(null)
        private set
    var scanning by mutableStateOf(false)
        private set
    var cleaning by mutableStateOf(false)
        private set
    var storeBatch by mutableStateOf(false)
        private set
    val busy: Boolean get() = cleaning || storeBatch
    private var refreshAgain = false
    val storeSizes = androidx.compose.runtime.mutableStateMapOf<String, Long>()
    private var measuringStores = false

    private fun sizeKey(usage: StoreGameUsage): String = with(usage.game) {
        "${folder.path}|${sidecar.installVersion}|${sidecar.installedAt}|${StoreGameSidecar.file(folder).lastModified()}"
    }

    fun storeBytes(usage: StoreGameUsage): Long = if (usage.bytes >= 0) usage.bytes else storeSizes[sizeKey(usage)] ?: -1L

    private fun measureStoreGames(app: Context) {
        val current = report ?: return
        if (measuringStores) return
        val wanted = current.storeGames.filter { it.bytes < 0 && sizeKey(it) !in storeSizes }.map { sizeKey(it) to it.game.folder }
        if (wanted.isEmpty()) return
        measuringStores = true
        Thread({
            val started = android.os.SystemClock.elapsedRealtime()
            for ((key, folder) in wanted) {
                val bytes = runCatching { StorageScan.measure(folder) }.getOrDefault(0L)
                main.post { storeSizes[key] = bytes }
            }
            Log.i(TAG, "measured ${wanted.size} store games on removable storage in ${android.os.SystemClock.elapsedRealtime() - started} ms")
            main.post {
                measuringStores = false
                measureStoreGames(app)
            }
        }, "storage-store-sizes").start()
    }

    /** Game bytes, workshop bytes and when they were measured, by [StorageScan.sizeKey]. */
    private val cardSizes = java.util.concurrent.ConcurrentHashMap<String, LongArray>()
    /** The report generation in which a card folder could not be read; the next report tries it again. */
    private val cardFailures = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private var cardGeneration = 0
    private var cardsPublishedAt = 0L
    private var measuringCards = false

    // The manifest does not change when files inside the install folder do, so each report measures sizes that were
    // already old when it was published again, once.
    private fun cardSizeWanted(key: String): Boolean =
        cardFailures[key] != cardGeneration && cardSizes[key].let { it == null || it[2] <= cardsPublishedAt - FRESH_MS }

    private fun measureCardGames() {
        val current = report ?: return
        if (measuringCards) return
        val wanted = current.games.mapNotNull { g -> g.sizeKey?.takeIf { cardSizeWanted(it) }?.let { it to g } }
        if (wanted.isEmpty()) return
        measuringCards = true
        val generation = cardGeneration
        Thread({
            val started = android.os.SystemClock.elapsedRealtime()
            for ((key, g) in wanted) {
                val game = g.gameDir.let { if (it == null) 0L else StorageScan.measureFolder(it) }
                val workshop = g.workshopDir.let { if (it == null) 0L else StorageScan.measureFolder(it) }
                if (game == null || workshop == null) {
                    cardFailures[key] = generation
                    continue
                }
                cardSizes[key] = longArrayOf(game, workshop, System.currentTimeMillis())
                main.post { fillCardSizes() }
            }
            Log.i(TAG, "measured ${wanted.size} Steam games on removable storage in ${android.os.SystemClock.elapsedRealtime() - started} ms")
            main.post {
                measuringCards = false
                measureCardGames()
            }
        }, "storage-card-sizes").start()
    }

    private fun fillCardSizes() {
        val current = report ?: return
        val games = current.games.map { g ->
            g.sizeKey?.let { cardSizes[it] }?.takeIf { it[0] != g.game || it[1] != g.workshop }?.let { g.withSizes(it[0], it[1]) } ?: g
        }
        if (games.indices.all { games[it] === current.games[it] }) return
        report = current.withGames(games.sortedByDescending { it.total })
    }

    private fun scan(app: Context): StorageReport = StorageScan.scan(app, cardSizes)

    /** The last scan's overview from disk, shown until this run's first scan lands. */
    var saved by mutableStateOf<StorageSummary?>(null)
        private set

    private fun publish(app: Context, result: StorageReport) {
        report = result
        val summary = StorageSummary.of(result)
        saved = summary
        Thread({
            runCatching { StorageSummary.file(app.filesDir).writeText(summary.toJson()) }.onFailure { Log.w(TAG, "could not keep the storage summary", it) }
        }, "storage-summary").start()
        val live = result.storeGames.mapTo(HashSet()) { sizeKey(it) }
        storeSizes.keys.retainAll(live)
        measureStoreGames(app)
        val cards = result.games.mapNotNullTo(HashSet()) { it.sizeKey }
        cardSizes.keys.retainAll(cards)
        cardFailures.keys.retainAll(cards)
        cardGeneration++
        cardsPublishedAt = System.currentTimeMillis()
        fillCardSizes()
        measureCardGames()
    }
    var lastFreed by mutableStateOf<Long?>(null)
    var progress by mutableStateOf<String?>(null)
        private set
    var lastError by mutableStateOf<String?>(null)

    var openRequests by mutableIntStateOf(0)
        private set
    var openPending = false

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var appContext: Context? = null

    fun refresh(context: Context, force: Boolean = false) {
        val current = report
        if (current == null && saved == null) {
            saved = runCatching { StorageSummary.fromJson(StorageSummary.file(context.applicationContext.filesDir).readText()) }.getOrNull()
        }
        if (scanning || cleaning) {
            if (force) refreshAgain = true
            return
        }
        if (!force && current != null && System.currentTimeMillis() - current.at < FRESH_MS) return
        refreshAgain = false
        val app = context.applicationContext
        scanning = true
        Thread({
            val result = runCatching { scan(app) }
                .onFailure { Log.w(TAG, "storage scan failed", it) }.getOrNull()
            main.post {
                if (result != null) publish(app, result)
                scanning = false
                if (refreshAgain) refresh(app, force = true)
            }
        }, "storage-scan").start()
    }

    fun freeBytes(context: Context): Long = runCatching { StatFs(context.filesDir.path).availableBytes }.getOrDefault(Long.MAX_VALUE)

    fun bytes(report: StorageReport, item: CleanItem): Long = when (item) {
        CleanItem.LOGS -> report.logBytes
        CleanItem.SHADERS -> report.shaders
        CleanItem.OLD_LINUX -> report.linux
    }

    /** What nobody misses once it is gone. */
    fun safe(report: StorageReport): Set<CleanItem> =
        if (report.linuxHoldsGames) setOf(CleanItem.LOGS) else setOf(CleanItem.LOGS, CleanItem.OLD_LINUX)

    fun safeBytes(report: StorageReport): Long = safe(report).sumOf { bytes(report, it) }

    fun clean(context: Context, items: Set<CleanItem>, onDone: (Long?) -> Unit) {
        if (busy || BlackHost.playing) { onDone(null); return }
        val app = context.applicationContext
        appContext = app
        cleaning = true
        Thread({
            val before = freeBytes(app)
            val fresh = runCatching { scan(app) }.onFailure { Log.w(TAG, "storage scan before cleanup failed", it) }.getOrNull()
            if (fresh != null && !BlackHost.playing) {
                for (item in items) runCatching { cleanItem(app, fresh, item) }.onFailure { Log.w(TAG, "could not clean $item", it) }
            }
            val freed = if (fresh == null) null else (freeBytes(app) - before).coerceAtLeast(0)
            Log.i(TAG, "cleaned ${items.joinToString()} and freed $freed bytes")
            finish(app, freed, onDone)
        }, "storage-clean").start()
    }

    private fun act(
        context: Context, name: String, action: (Context, StorageReport) -> Boolean, onDone: (Long?) -> Unit = {},
        volume: File? = null, measure: Boolean = true,
    ) {
        if (busy || BlackHost.playing) { onDone(null); return }
        val app = context.applicationContext
        appContext = app
        cleaning = true
        lastError = null
        Thread({
            val free = { volume?.let { v -> runCatching { StatFs(v.path).availableBytes }.getOrDefault(0L) } ?: freeBytes(app) }
            val before = free()
            val fresh = runCatching { scan(app) }.getOrNull()
            val done = fresh != null && !BlackHost.playing &&
                runCatching { action(app, fresh) }.onFailure { Log.w(TAG, "$name failed", it); main.post { lastError = it.message } }.getOrDefault(false)
            val freed = if (done && measure) (free() - before).coerceAtLeast(0) else null
            Log.i(TAG, "$name: freed $freed bytes")
            main.post { progress = null }
            finish(app, freed, onDone)
        }, "storage-$name").start()
    }

    /** A game shared with DroidDeck has only empty files here. */
    fun canPack(game: GameUsage) = game.gameDir != null && !game.shared

    fun packGame(context: Context, game: GameUsage) { if (canPack(game)) gamePack(context, game, pack = true) }

    fun unpackGame(context: Context, game: GameUsage) = gamePack(context, game, pack = false)

    private fun gamePack(context: Context, game: GameUsage, pack: Boolean) {
        val dir = game.gameDir ?: return
        act(context, (if (pack) "pack-" else "unpack-") + game.appId, { app, fresh ->
            val current = fresh.games.firstOrNull { it.appId == game.appId && it.gameDir == dir } ?: return@act false
            val build = GamePack.build(dir, current.appId)
            val step = if (pack) R.string.storage_compressing else R.string.storage_uncompressing
            val shown = { pct: Int -> main.post { progress = app.getString(step, current.name, pct) }; Unit }
            val stop = { BlackHost.playing }
            try {
                if (pack) GamePack.pack(dir, build, stop, { place ->
                    !BlackHost.playing && run { place(); true }
                }, shown) > 0
                else GamePack.unpack(dir, build, stop, shown)
            } catch (e: GamePack.NoSpace) {
                main.post { lastError = app.getString(R.string.storage_unpack_no_space, format(e.needed)) }
                false
            } finally {
                // A run that stopped partway keeps its archive, and so its size key, with other files in the folder.
                current.sizeKey?.let { cardSizes.remove(it) }
            }
        }, volume = dir, measure = pack)
    }

    /** Forgets what a game that is gone left here. What Steam's cloud has comes back when the game is played again. */
    fun removeLeftover(context: Context, leftover: Leftover) = act(context, "leftover-${leftover.app}", { app, fresh ->
        val now = fresh.leftovers?.firstOrNull { it.app == leftover.app } ?: return@act false
        // Without the record of the last sync, the missing files are not taken for saves the player deleted.
        SteamFiles.cloudRecords(app, now.app).forEach { check(it.delete()) { "cannot delete $it" } }
        now.folders.forEach { check(FileOps.delete(it)) { "cannot delete $it" } }
        true
    })

    fun uninstallStoreGames(context: Context, games: List<StoreGameUsage>) {
        if (busy || BlackHost.playing || games.isEmpty()) return
        storeBatch = true
        uninstallNext(context.applicationContext, games)
    }

    private fun uninstallNext(app: Context, games: List<StoreGameUsage>) {
        val rest = games.dropWhile { com.droiddeck.launcher.stores.download.DownloadQueue.isActive(it.game.key) }
        val next = rest.firstOrNull()
        if (next == null || BlackHost.playing) {
            storeBatch = false
            com.droiddeck.launcher.stores.StoresState.notifyLibraryChanged(app)
            refresh(app, force = true)
            return
        }
        com.droiddeck.launcher.stores.StoresState.uninstall(app, next.game) { uninstallNext(app, rest.drop(1)) }
    }

    private fun finish(app: Context, freed: Long?, onDone: (Long?) -> Unit) {
        val rescanned = runCatching { scan(app) }.getOrNull()
        main.post {
            if (rescanned != null) publish(app, rescanned)
            cleaning = false
            lastFreed = freed
            onDone(freed)
            if (refreshAgain) refresh(app, force = true)
        }
    }

    private fun cleanItem(app: Context, report: StorageReport, item: CleanItem) {
        when (item) {
            CleanItem.LOGS -> report.logs.forEach(BlackLogs::delete)
            CleanItem.SHADERS -> FileOps.delete(SteamFiles.shaders(app))
            CleanItem.OLD_LINUX -> FileOps.delete(OldLinux.root(app))
        }
    }

    fun format(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024 * 1024)
        return when {
            gb >= 100 -> String.format(java.util.Locale.US, "%.0f GB", gb)
            gb >= 10 -> String.format(java.util.Locale.US, "%.1f GB", gb)
            gb >= 0.995 -> String.format(java.util.Locale.US, "%.2f GB", gb)
            bytes >= 1024L * 1024 -> String.format(java.util.Locale.US, "%.0f MB", bytes / (1024.0 * 1024))
            else -> "0 MB"
        }
    }
}
