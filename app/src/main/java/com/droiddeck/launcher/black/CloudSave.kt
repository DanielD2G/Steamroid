package com.droiddeck.launcher.black

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.format.DateUtils
import android.widget.Toast
import com.droiddeck.launcher.R
import com.droiddeck.launcher.stores.steam.SteamStore
import com.droiddeck.launcher.steam.SteamCloud
import com.droiddeck.launcher.steam.SteamCloud.Answer
import com.droiddeck.launcher.steam.SteamCloud.Pick

/** Brings the save from Steam's cloud before a game opens and takes it back after, asking the player when needed. */
internal object CloudSave {
    /** False when the player would rather not play. [first] is the answer of an [ask] whose result still has to be dealt with. */
    fun bring(context: Context, game: BlackLaunch.Installed, steamId: String, shown: BlackHost.Game, first: Answer? = null): Boolean {
        var known = first
        return bring(context, shown.title, shown::ask, { shown.signInRequested = true }) { pick, anyway ->
            (known?.also { known = null } ?: ask(context, game, steamId, pick, anyway)).also {
                if (it is Answer.Failed && SteamStore.isSignInError(it.why)) BlackHost.refused(context, shown.appId)
            }
        }
    }

    fun ask(context: Context, game: BlackLaunch.Installed, steamId: String, pick: Pick = Pick.ASK, anyway: Boolean = false): Answer =
        synchronized(this) { SteamCloud.opening(context, game, steamId, pick, anyway) }

    /** True when the files here are the ones a game that is already loading may go on with. */
    internal fun unchanged(answer: Answer): Boolean = answer is Answer.Done && answer.downloaded == 0 && answer.dropped == 0

    internal fun bring(context: Context, title: String, ask: (BlackHost.Question) -> Int?, signIn: () -> Unit = {}, sync: (Pick, Boolean) -> Answer): Boolean {
        fun text(id: Int, vararg args: Any) = context.getString(id, *args)
        fun anyway(heading: Int, why: String): Boolean =
            ask(BlackHost.Question(text(heading), why, listOf(text(R.string.cloud_play_anyway), text(R.string.common_cancel)))) == 0
        var pick = Pick.ASK
        var accepted = false
        while (true) when (val answer = sync(pick, accepted)) {
            is Answer.Done -> return true
            is Answer.Failed -> {
                if (!SteamStore.isSignInError(answer.why)) return anyway(R.string.cloud_failed, text(R.string.cloud_failed_text))
                val options = listOf(text(R.string.deck_library_sign_in_button), text(R.string.common_cancel))
                if (ask(BlackHost.Question(text(R.string.cloud_failed), text(R.string.black_sign_in_again), options)) == 0) signIn()
                return false
            }
            is Answer.Elsewhere -> {
                val machine = answer.machine.ifEmpty { text(R.string.cloud_another_device) }
                if (!anyway(R.string.cloud_elsewhere, text(if (answer.playing) R.string.cloud_playing else R.string.cloud_not_uploaded, title, machine))) return false
                accepted = true
            }
            is Answer.Differs -> {
                val (here, there, machine) = answer.conflict
                pick = when (ask(BlackHost.Question(text(R.string.cloud_differs),
                    text(R.string.cloud_differs_text, title, time(context, here), time(context, there), machine.ifEmpty { text(R.string.cloud_another_device) }),
                    listOf(text(R.string.cloud_use_cloud), text(R.string.cloud_use_device), text(R.string.common_cancel))))) {
                    0 -> Pick.CLOUD
                    1 -> Pick.LOCAL
                    else -> return false
                }
            }
        }
    }

    internal fun needsRetry(answer: Answer): Boolean =
        answer is Answer.Failed || answer is Answer.Done && answer.left > 0

    @Synchronized
    fun send(context: Context, game: BlackLaunch.Installed, steamId: String, title: String) {
        runCatching { CloudUploadJob.schedule(context, game.app, steamId) }
            .onFailure { android.util.Log.w("SteamCloud", "Could not queue upload for ${game.app}", it) }
        val result = SteamCloud.closed(context, game, steamId)
        if (!needsRetry(result)) CloudUploadJob.cancel(context, game.app)
        if (result is Answer.Done && result.left == 0) return
        val message = when {
            result is Answer.Failed && SteamStore.isSignInError(result.why) -> R.string.cloud_sign_in_to_upload
            needsRetry(result) -> R.string.cloud_not_sent
            else -> R.string.cloud_pending_conflict
        }
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context, context.getString(message, title), Toast.LENGTH_LONG).show()
        }
    }

    private fun time(context: Context, seconds: Long): String = DateUtils.formatDateTime(context, seconds * 1000,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)
}
