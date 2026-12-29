package com.droiddeck.launcher.stores.download

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/** How fast downloads go, a point each second, for the graph of the Downloads page. */
internal object DownloadPace {
    /** Bytes per second. */
    data class Point(val network: Long, val disk: Long)

    const val POINTS = 60
    private const val STEP_MS = 1000L
    /** After this long without a download, the next one starts its own graph. */
    private const val APART_MS = 30_000L

    var points by mutableStateOf<List<Point>>(emptyList())
        private set
    var peak by mutableStateOf(0L)
        private set

    private var at = 0L
    private var written = -1L

    fun take(entries: List<DownloadEntry>, now: Long = SystemClock.elapsedRealtime(), writtenBytes: () -> Long = ::storageWritten) {
        val running = entries.filter { it.state == DownloadState.RUNNING }
        if (running.isEmpty()) return
        val passed = now - at
        if (at != 0L && passed < STEP_MS) return
        val total = writtenBytes()
        if (at == 0L || passed > APART_MS) { points = emptyList(); peak = 0; written = -1 }
        val disk = if (written < 0 || total < written) 0 else (total - written) * 1000 / passed
        at = now
        written = total
        val network = running.filter { it.stage == DownloadStage.DOWNLOAD }.sumOf { it.speedBps }
        points = (points + Point(network, disk)).takeLast(POINTS)
        peak = maxOf(peak, network)
    }

    internal fun reset() { points = emptyList(); peak = 0; at = 0; written = -1 }

    /** What this process has written to the storage, or -1 when the kernel does not say. */
    private fun storageWritten(): Long = runCatching {
        File("/proc/self/io").useLines { lines -> lines.first { it.startsWith("write_bytes:") }.substringAfter(':').trim().toLong() }
    }.getOrDefault(-1L)
}
