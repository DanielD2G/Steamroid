package com.droiddeck.launcher.black

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.danielg.droiddeck.black.BlackActivity
import com.droiddeck.launcher.R

/** Keeps the app in the foreground while a game runs, so Android does not end Black or Steam behind it. */
class GameService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    /** The player swiped the app away, so nothing brings back a game that waits. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        BlackHost.current?.takeIf { it.paused }?.quit()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.black_game_channel), NotificationManager.IMPORTANCE_LOW))
        val notification = notification(this, intent?.getStringExtra(NAME).orEmpty(), paused = false)
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(ID, notification)
        // The game may have ended before Android got here.
        if (BlackHost.current?.ended != false) stopSelf()
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "game"
        private const val ID = 4107
        private const val NAME = "name"

        private fun notification(context: Context, name: String, paused: Boolean): Notification {
            val open = PendingIntent.getActivity(context, 0, Intent(context, BlackActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            return Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_session).setContentTitle(name)
                .setContentText(context.getString(if (paused) R.string.black_game_paused else R.string.black_game_running))
                .setContentIntent(open).setOngoing(true).build()
        }

        /** Tells whether the open game runs or waits for the player. */
        fun show(context: Context, name: String, paused: Boolean) =
            context.getSystemService(NotificationManager::class.java).notify(ID, notification(context, name, paused))

        fun start(context: Context, name: String) {
            try {
                context.startForegroundService(Intent(context, GameService::class.java).putExtra(NAME, name))
            } catch (e: IllegalStateException) {
                Log.w("GameService", "the game runs without it", e)
            }
        }

        fun stop(context: Context) { context.stopService(Intent(context, GameService::class.java)) }
    }
}
