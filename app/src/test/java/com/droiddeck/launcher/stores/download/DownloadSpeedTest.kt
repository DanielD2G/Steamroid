package com.droiddeck.launcher.stores.download

import com.droiddeck.launcher.stores.Store
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DownloadSpeedTest {
    @After fun cleanRows() { DownloadQueue.dismissFinished() }

    @Test fun `what a resumed download already had is not speed`() {
        val seen = CompletableFuture<Long>()
        val entry = DownloadEntry(Store.STEAM, "speed", "speed")
        DownloadQueue.enqueue(RuntimeEnvironment.getApplication(), entry) {
            object : DownloadQueue.DownloadJob {
                override fun run(handle: DownloadQueue.JobHandle): String? {
                    handle.progress(0, 8L shl 30)
                    Thread.sleep(300)
                    handle.progress(4L shl 30, 8L shl 30, found = true)
                    Thread.sleep(300)
                    handle.progress((4L shl 30) + 3_000_000, 8L shl 30)
                    seen.complete(DownloadQueue.entry(entry.key)?.speedBps ?: -1)
                    return null
                }
                override fun cancel(deleteFiles: Boolean) {}
            }
        }
        val speed = seen.get(10, TimeUnit.SECONDS)
        assertTrue("$speed", speed in 1..10_000_000)
    }
}
