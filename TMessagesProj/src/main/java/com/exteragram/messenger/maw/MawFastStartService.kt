package com.exteragram.messenger.maw

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.LaunchActivity

/**
 * The service that keeps the app process alive for [MawFastStart].
 *
 * It does no work of its own: its only job is to hold the process out of the "cached" oom slot, which is the first
 * one the system reaps. While it runs, the next launch of the app is a warm start - `Application.onCreate` is not
 * called, the 11 dex files are not loaded again, the theme tables and the config are already in memory.
 *
 * Two ways to survive in the background, picked by [MawFastStart]:
 *  - the app is exempt from battery optimisation: a plain started service is enough, no notification at all;
 *  - the app is not exempt: since Android 8 a background service is stopped about a minute after the app leaves
 *    the foreground, so the only way to keep the process warm is a foreground service - with a silent, minimal,
 *    ongoing notification on an IMPORTANCE_MIN channel, which the user can hide.
 */
class MawFastStartService : Service() {

    companion object {
        private const val CHANNEL_ID = "maw_fast_start"
        private const val NOTIF_ID = 0x4d41

        @Volatile
        var running: Boolean = false
            private set

        /** True while the service is held in the foreground by its notification, i.e. while the app is not exempt. */
        @Volatile
        var foreground: Boolean = false
            private set
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (MawFastStart.needsForeground(this)) {
            try {
                val notification = buildNotification()
                if (Build.VERSION.SDK_INT >= 34) {
                    startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                } else {
                    startForeground(NOTIF_ID, notification)
                }
                foreground = true
            } catch (t: Throwable) {
                // Without the notification the service is a plain background one and will be stopped by the
                // system - the process then just behaves as it did before the feature existed
                FileLog.e("MawFastStartService: startForeground failed", t)
            }
        }
        // Not sticky on purpose: if the system killed the process there is nothing warm left to preserve, and
        // silently re-running the whole application startup in the background would cost battery and network
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // The task was swiped away; android:stopWithTask="false" keeps us here so the process stays warm
        super.onTaskRemoved(rootIntent)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        MawFastStart.onTrimMemory(level)
    }

    @Suppress("DEPRECATION")
    override fun onLowMemory() {
        super.onLowMemory()
        MawFastStart.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
    }

    override fun onDestroy() {
        running = false
        foreground = false
        super.onDestroy()
    }

    private fun buildNotification(): android.app.Notification {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    LocaleController.getString(R.string.MawFastStartChannel),
                    NotificationManager.IMPORTANCE_MIN
                ).apply {
                    description = LocaleController.getString(R.string.MawFastStartChannelInfo)
                    setShowBadge(false)
                    enableLights(false)
                    enableVibration(false)
                    setSound(null, null)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
                }
                manager.createNotificationChannel(channel)
            }
        }

        val launch = Intent(this, LaunchActivity::class.java)
            .setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        val contentIntent = PendingIntent.getActivity(
            this, 0, launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.msg_notifications)
            .setContentTitle(LocaleController.getString(R.string.MawFastStartTitle))
            .setContentText(LocaleController.getString(R.string.MawFastStartText))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(contentIntent)
        if (Build.VERSION.SDK_INT < 26) {
            builder.setDefaults(0)
        }
        return builder.build()
    }
}
