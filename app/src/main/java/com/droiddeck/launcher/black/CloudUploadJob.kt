package com.droiddeck.launcher.black

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import android.util.Log
import com.droiddeck.launcher.steam.SteamCloud
import com.droiddeck.launcher.steam.SteamLogin
import kotlin.concurrent.thread

class CloudUploadJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = params.extras.getString("app") ?: return false
        val account = params.extras.getString("account") ?: return false
        thread(name = "steam-cloud-$app") {
            val retry = runCatching {
                synchronized(CloudSave) {
                    if (BlackHost.playing) return@synchronized true
                    if (SteamLogin.account(this)?.id != account) return@synchronized false
                    val game = BlackLaunch.installed(this, app) ?: return@synchronized false
                    CloudSave.needsRetry(SteamCloud.closed(this, game, account))
                }
            }.getOrElse { Log.w("SteamCloud", "Retry failed for $app", it); true }
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = true

    companion object {
        internal fun schedule(context: Context, app: String, account: String) {
            val extras = PersistableBundle().apply {
                putString("app", app)
                putString("account", account)
            }
            val info = JobInfo.Builder(app.toUInt().toInt(), ComponentName(context, CloudUploadJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(30_000L)
                .setExtras(extras)
                .build()
            if (context.getSystemService(JobScheduler::class.java).schedule(info) != JobScheduler.RESULT_SUCCESS)
                Log.w("SteamCloud", "Could not schedule upload for $app")
        }

        internal fun cancel(context: Context, app: String) {
            context.getSystemService(JobScheduler::class.java).cancel(app.toUInt().toInt())
        }
    }
}
