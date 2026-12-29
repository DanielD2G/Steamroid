package com.droiddeck.launcher.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class StorageSummaryTest {
    @Test fun whatIsShownComesBackAsItWas() {
        val buckets = Bucket.entries.associateWith { it.ordinal * 1000L }
        val back = StorageSummary.fromJson(StorageSummary(1, 2, 3, buckets, 4, 5, 6, 7, 8, 9, 10, 11).toJson())!!
        assertEquals(buckets, back.buckets)
        assertEquals(listOf<Number>(1L, 2L, 3L, 4L, 5, 6, 7L, 8L, 9L, 10, 11L),
            with(back) { listOf(at, total, free, safe, games, gamesOnSd, saves, workshop, shaders, storeGames, logBytes) })
        assertEquals(10_000L, back.used)
    }

    @Test fun gamesKeptByAnotherAppAreCountedAndOptional() {
        val summary = StorageSummary(1, 2, 3, emptyMap(), 4, 5, 6, 7, 8, 9, 10, 11, gamesShared = 3)
        assertEquals(3, StorageSummary.fromJson(summary.toJson())!!.gamesShared)
        val older = org.json.JSONObject(summary.toJson()).apply { remove("gamesShared") }
        assertEquals(0, StorageSummary.fromJson(older.toString())!!.gamesShared)
    }

    @Test fun anOtherVersionOrDamagedFileReadsAsNone() {
        assertNull(StorageSummary.fromJson("{\"v\":0}"))
        assertNull(StorageSummary.fromJson("not json"))
    }
}
