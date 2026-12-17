package com.stlyz.jaenal

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Keeps the process alive while shells are running.
 *
 * A terminal that dies every time the user answers a message is not a terminal,
 * and Android is free to kill a cached process at any moment. A foreground
 * service raises the process priority, so the PTYs keep running and the tabs are
 * still there when the user comes back.
 *
 * This is a detach, not persistence: the shells live in memory, so a killed
 * process or a reboot still loses them.
 */
class SessionService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CLOSE_ALL) {
            SessionRegistry.stopAll()
            stopSelf()
            return START_NOT_STICKY
        }
        val count = SessionRegistry.count
        if (count == 0) {
            // Nothing to keep alive: release the notification instead of leaving
            // an empty one in the shade.
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, build(count))
        running = true
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app off the recents list is the whole point: the shells
        // stay up and the notification is the way back in.
    }

    private fun ensureChannel() {
        val manager =
            getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.service_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.service_channel_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun build(count: Int): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val closeAll = PendingIntent.getService(
            this,
            1,
            Intent(this, SessionService::class.java).setAction(ACTION_CLOSE_ALL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_terminal)
            .setContentTitle(getString(R.string.service_title))
            .setContentText(getString(R.string.service_running, count))
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.service_close_all), closeAll)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "jaenal.sessions"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_CLOSE_ALL = "com.stlyz.jaenal.CLOSE_ALL"

        /** True while a notification is holding the process up. */
        @Volatile
        private var running = false

        /**
         * Called when the app leaves the screen. Only then is a foreground
         * notification worth its space: while the user is typing, the Activity
         * itself already keeps the process alive.
         */
        fun start(context: Context) {
            if (SessionRegistry.count == 0) return
            runCatching {
                val intent = Intent(context, SessionService::class.java)
                ContextCompat.startForegroundService(context, intent)
            }
        }

        /** Drops the notification when the app is on screen again. */
        fun hide(context: Context) {
            runCatching { context.stopService(Intent(context, SessionService::class.java)) }
        }

        /**
         * Brings the count in line with the registry, or stops the service when
         * the last session is gone. A no-op while the app is in front, so tab
         * changes in the foreground never post a notification.
         */
        fun sync(context: Context) {
            if (SessionRegistry.count == 0) {
                hide(context)
            } else if (running) {
                start(context)
            }
        }
    }
}
