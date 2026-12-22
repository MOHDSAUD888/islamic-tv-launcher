package com.gathin.friendglobe.launcher

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.gathin.friendglobe.MainActivity
import com.gathin.friendglobe.R

/**
 * Ongoing low-importance notification shown while the launcher icon is hidden so the user
 * always has a one-tap recovery path back to a visible icon.
 */
object IconVisibilityNotification {

    private const val TAG = "IconVisibilityNotif"

    const val CHANNEL_ID = "friendglobe_visibility"
    const val NOTIFICATION_ID = 4030
    private const val REQ_OPEN_APP = 4031
    private const val REQ_SHOW_ICON = 4032

    fun createChannel(context: Context) {
        val appContext = context.applicationContext
        val nm = appContext.getSystemService(NotificationManager::class.java) ?: return
        try {
            val channel = NotificationChannel(
                CHANNEL_ID,
                appContext.getString(R.string.icon_hidden_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = appContext.getString(R.string.icon_hidden_channel_description)
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create notification channel $CHANNEL_ID", e)
        }
    }

    fun canPostNotifications(context: Context): Boolean {
        val appContext = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return try {
            val nm = appContext.getSystemService(NotificationManager::class.java) ?: return false
            if (!nm.areNotificationsEnabled()) return false
            val channel = nm.getNotificationChannel(CHANNEL_ID)
            channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
        } catch (e: Exception) {
            Log.w(TAG, "Could not verify notification status", e)
            false
        }
    }

    fun show(context: Context): Boolean {
        val appContext = context.applicationContext
        createChannel(appContext)
        if (!canPostNotifications(appContext)) {
            Log.w(TAG, "Cannot post visibility recovery notification (permission or channel disabled)")
            return false
        }
        val nm = appContext.getSystemService(NotificationManager::class.java) ?: return false
        return try {
            val openIntent = PendingIntent.getActivity(
                appContext,
                REQ_OPEN_APP,
                Intent(appContext, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val showIconIntent = PendingIntent.getBroadcast(
                appContext,
                REQ_SHOW_ICON,
                Intent(appContext, ShowIconReceiver::class.java).apply {
                    action = ShowIconReceiver.ACTION_SHOW_ICON
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val bodyText = appContext.getString(R.string.icon_hidden_notif_text)
            val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tile_icon_visibility)
                .setContentTitle(appContext.getString(R.string.icon_hidden_notif_title))
                .setContentText(bodyText)
                .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(openIntent)
                .addAction(
                    R.drawable.ic_tile_icon_visibility,
                    appContext.getString(R.string.action_show_app_icon),
                    showIconIntent
                )
                .build()
            nm.notify(NOTIFICATION_ID, notification)
            true
        } catch (e: SecurityException) {
            Log.e(TAG, "SecurityException posting visibility notification", e)
            false
        } catch (e: Exception) {
            Log.e(TAG, "Failed to post visibility notification", e)
            false
        }
    }

    fun cancel(context: Context) {
        val appContext = context.applicationContext
        val nm = appContext.getSystemService(NotificationManager::class.java) ?: return
        try {
            nm.cancel(NOTIFICATION_ID)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to cancel visibility notification", e)
        }
    }
}
