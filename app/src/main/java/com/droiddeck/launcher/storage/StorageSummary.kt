package com.droiddeck.launcher.storage

import org.json.JSONObject
import java.io.File

/** What the Storage overview shows, kept on disk so the page opens at once while a fresh scan of every folder runs behind it. */
class StorageSummary(
    val at: Long, val total: Long, val free: Long, val buckets: Map<Bucket, Long>, val safe: Long,
    val games: Int, val gamesOnSd: Int, val saves: Long, val workshop: Long, val shaders: Long,
    val storeGames: Int, val logBytes: Long,
    /** How many of [games] DroidDeck keeps, which take next to nothing here. */
    val gamesShared: Int = 0,
) {
    val used: Long get() = buckets.values.sum()

    fun toJson(): String = JSONObject().apply {
        put("v", VERSION)
        put("at", at); put("total", total); put("free", free); put("safe", safe)
        put("buckets", JSONObject().apply { buckets.forEach { (b, v) -> put(b.name, v) } })
        put("games", games); put("gamesOnSd", gamesOnSd); put("saves", saves); put("workshop", workshop); put("shaders", shaders)
        put("storeGames", storeGames); put("logBytes", logBytes); put("gamesShared", gamesShared)
    }.toString()

    companion object {
        private const val VERSION = 3

        fun of(r: StorageReport) = StorageSummary(
            r.at, r.total, r.free, r.buckets, StorageState.safeBytes(r), r.games.size, r.gamesOnSd,
            r.saves, r.workshop, r.shaders, r.storeGames.size, r.logBytes, r.games.count { it.shared },
        )

        /** A summary another version wrote, or a damaged file, reads as none, so the page measures as before. */
        fun fromJson(text: String): StorageSummary? = runCatching {
            val o = JSONObject(text)
            if (o.optInt("v") != VERSION) return null
            val b = o.getJSONObject("buckets")
            StorageSummary(
                o.getLong("at"), o.getLong("total"), o.getLong("free"), Bucket.entries.associateWith { b.optLong(it.name) }, o.getLong("safe"),
                o.getInt("games"), o.getInt("gamesOnSd"), o.getLong("saves"), o.getLong("workshop"), o.getLong("shaders"),
                o.getInt("storeGames"), o.getLong("logBytes"), o.optInt("gamesShared"),
            )
        }.getOrNull()

        fun file(filesDir: File) = File(filesDir, "storage-summary.json")
    }
}
