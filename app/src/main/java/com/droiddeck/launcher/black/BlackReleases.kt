package com.droiddeck.launcher.black

import com.droiddeck.launcher.core.Downloader
import com.droiddeck.launcher.core.Hashes
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray

internal object BlackReleases {
    private const val REPO = "DanielD2G/black"
    data class Release(val tag: String, val preview: Boolean, val bytes: Long, val url: String, val sha256: String)

    suspend fun list() = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()
        val body = Downloader.downloadDirect("https://api.github.com/repos/$REPO/releases?per_page=100") { !job.isActive }
        job.ensureActive()
        parse(body ?: throw IOException(Downloader.lastFailure()))
    }

    fun parse(body: String): List<Release> = buildList {
        val releases = JSONArray(body)
        for (i in 0 until releases.length()) {
            val row = releases.optJSONObject(i) ?: continue
            val tag = row.optString("tag_name")
            if (row.optBoolean("draft") || !BlackVersions.validName(tag) || ' ' in tag) continue
            val assets = row.optJSONArray("assets") ?: continue
            val name = "black-$tag-android-arm64.zip"
            for (j in 0 until assets.length()) {
                val asset = assets.optJSONObject(j) ?: continue
                if (asset.optString("name") != name || asset.optString("state") != "uploaded") continue
                val hash = Hashes.githubSha256(asset.optString("digest")) ?: continue
                val size = asset.optLong("size")
                if (size !in 1L..(512L shl 20)) continue
                add(Release(tag, row.optBoolean("prerelease"), size, "https://github.com/$REPO/releases/download/$tag/$name", hash))
                break
            }
        }
    }

    suspend fun install(release: Release, cache: File, store: BlackVersions, progress: (Float) -> Unit) =
        withContext(Dispatchers.IO) {
            val job = currentCoroutineContext()
            val dir = kotlin.io.path.createTempDirectory(cache.toPath(), "black-").toFile()
            try {
                val zip = File(dir, "${release.tag}.zip")
                val ok = Downloader.downloadFile(release.url, zip, false, release.sha256, { !job.isActive }, progress)
                job.ensureActive()
                if (!ok || zip.length() != release.bytes) throw IOException(Downloader.lastFailure())
                zip.inputStream().use { store.add(it, zip.name, release.sha256) }
            } finally {
                dir.deleteRecursively()
            }
        }
}
