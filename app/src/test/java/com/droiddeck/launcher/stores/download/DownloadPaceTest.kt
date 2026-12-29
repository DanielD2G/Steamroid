package com.droiddeck.launcher.stores.download

import com.droiddeck.launcher.stores.Store
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class DownloadPaceTest {
    private var written = 0L

    @Before fun fresh() = DownloadPace.reset()

    private fun take(now: Long, speed: Long, state: DownloadState = DownloadState.RUNNING) =
        DownloadPace.take(listOf(DownloadEntry(Store.STEAM, "1", "a", state = state, stage = DownloadStage.DOWNLOAD, speedBps = speed)), now) { written }

    @Test fun `a point a second, with what was written since the last`() {
        take(1_000, 100)
        written = 500; take(1_500, 900)
        written = 4_000; take(3_000, 300)
        assertEquals(listOf(DownloadPace.Point(100, 0), DownloadPace.Point(300, 2_000)), DownloadPace.points)
        assertEquals(300, DownloadPace.peak)
    }

    @Test fun `it keeps a minute and starts again after a long rest`() {
        for (i in 1L..100L) take(i * 1_000, i)
        assertEquals(DownloadPace.POINTS, DownloadPace.points.size)
        assertEquals(100, DownloadPace.points.last().network)
        take(100_500, 5, DownloadState.PAUSED)
        assertEquals(100, DownloadPace.points.last().network)
        take(200_000, 7)
        assertEquals(listOf(DownloadPace.Point(7, 0)), DownloadPace.points)
        assertEquals(7, DownloadPace.peak)
    }
}
