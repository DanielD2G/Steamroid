package com.droiddeck.launcher.stores

import android.content.Context
import android.util.Log
import com.droiddeck.launcher.frontend.AddedGames
import com.droiddeck.launcher.frontend.LibraryCache
import com.droiddeck.launcher.frontend.Library
import java.io.File
import java.nio.file.Files

object StoreInstalls {
    private const val TAG = "StoreInstalls"

    fun begin(folder: File, store: Store, id: String, title: String, cover: String?, hero: String?) {
        val before = StoreGameSidecar.read(folder)
        if (before?.isInstalled == true || before?.state == StoreGameSidecar.STATE_UPDATING) return
        StoreGameSidecar(store, id, title, exe = "", cover = cover, hero = hero, state = StoreGameSidecar.STATE_INSTALLING).write(folder)
    }

    fun complete(context: Context, folder: File, sidecar: StoreGameSidecar, onStep: ((Int, Int) -> Unit)? = null) {
        val app = context.applicationContext
        onStep?.invoke(0, STEPS)
        val before = StoreGameSidecar.read(folder)
        val finished = sidecar.copy(state = StoreGameSidecar.STATE_INSTALLED, launcher = null, logo = sidecar.logo ?: before?.logo)
        finished.write(folder)
        if (StoreGameSidecar.read(folder)?.isInstalled != true) throw java.io.IOException("the install record could not be written in ${folder.name}")
        onStep?.invoke(1, STEPS)
        try { StoreArt.fetchInto(folder, finished) } catch (e: Exception) { Log.w(TAG, "art for ${folder.name}: ${e.message}") }
        onStep?.invoke(2, STEPS)
        register(app)
        onStep?.invoke(STEPS, STEPS)
    }

    private const val STEPS = 3

    fun register(context: Context) {
        val app = context.applicationContext
        try {
            val games = AddedGames.scan(app)
            LibraryCache.save(app, Library.launchableGames(app, added = games))
        } catch (e: Exception) {
            Log.w(TAG, "registration: ${e.message}")
        }
    }

    fun uninstall(context: Context, game: InstalledStoreGame, progress: (Float) -> Unit = {}, removed: () -> Unit = {}) {
        val app = context.applicationContext
        val files = game.folder.walkBottomUp().onEnter { !Files.isSymbolicLink(it.toPath()) }.toList()
        val step = (files.size / 100).coerceAtLeast(1)
        files.forEachIndexed { i, f ->
            f.delete()
            if (i % step == 0) progress((i + 1).toFloat() / files.size)
        }
        deleteTree(game.folder)
        progress(1f)
        deleteTree(StoreInstallRoot.scratchDir(app, game.sidecar.store, game.sidecar.id))
        removed()
        register(app)
        StoresState.logLine("uninstalled \"${game.sidecar.title}\"")
    }

    private val discarding = HashMap<String, Int>()

    fun isDiscarding(folder: File): Boolean = synchronized(discarding) { folder.absolutePath in discarding }

    internal fun beginDiscard(folder: File) { synchronized(discarding) { discarding.merge(folder.absolutePath, 1, Int::plus) } }

    internal fun endDiscard(folder: File) {
        synchronized(discarding) {
            discarding.computeIfPresent(folder.absolutePath) { _, n -> (n - 1).takeIf { it > 0 } }
            (discarding as Object).notifyAll()
        }
    }

    fun awaitDiscard(folder: File) {
        synchronized(discarding) { while (folder.absolutePath in discarding) (discarding as Object).wait() }
    }

    private val started = ThreadLocal<MutableList<Thread>?>()

    fun collectingDiscards(into: MutableList<Thread> = ArrayList(), block: () -> Unit): List<Thread> {
        val previous = started.get()
        started.set(into)
        try {
            block()
        } finally {
            started.set(previous)
            previous?.addAll(into)
        }
        return into
    }

    /** [ready] runs on the cleanup thread first, and may wait for whatever is still writing the folder. */
    fun discard(context: Context, folder: File, caches: List<File>, ready: () -> Boolean = { true }) {
        val app = context.applicationContext
        inBackground(folder) { if (ready()) discardNow(app, folder, caches) }
    }

    private fun inBackground(folder: File, work: () -> Unit) {
        beginDiscard(folder)
        val worker = Thread({
            try {
                work()
            } finally {
                endDiscard(folder)
            }
        }, "store-cancel-clean")
        started.get()?.add(worker)
        worker.start()
    }

    @androidx.annotation.VisibleForTesting
    internal var beforeDiscard: (File) -> Unit = {}

    private fun discardNow(app: Context, folder: File, caches: List<File>) {
        beforeDiscard(folder)
        val sidecar = StoreGameSidecar.read(folder)
        val keep = sidecar?.isInstalled == true || sidecar?.state == StoreGameSidecar.STATE_UPDATING
        caches.forEach { deleteTree(it) }
        if (!keep) deleteTree(folder)
        StoresState.logLine(if (keep) "removed update caches for ${folder.name}; verified file swaps are retained" else "removed ${folder.name}")
        StoresState.notifyLibraryChanged(app)
    }

    fun deleteTree(dir: File) {
        if (Files.isSymbolicLink(dir.toPath())) {
            dir.delete()
            return
        }
        dir.listFiles()?.forEach { if (it.isDirectory) deleteTree(it) else it.delete() }
        dir.delete()
    }
}
