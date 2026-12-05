package id.sodium.android.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import id.sodium.android.MainActivity
import id.sodium.android.R
import id.sodium.android.model.Service

/**
 * Sends OS notifications when an enabled service gains new unread messages.
 *
 * Call [createChannel] once from Application.onCreate (it is idempotent, so
 * repeated calls are safe).
 */
object UnreadNotifier {

    const val CHANNEL_ID = "sodium_unread"
    const val CHANNEL_NAME = "Unread messages"

    fun createChannel(context: Context) {
        // NotificationChannel only exists from API 26 (minSdk is 24);
        // without this guard the app would crash on older devices.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Notifies when an enabled service has new unread messages"
        }
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(channel)
    }

    /**
     * Pure Kotlin decision rule, unit-testable without Android.
     * Notify only when notifications are enabled, the POST_NOTIFICATIONS
     * permission is granted, the app is in the background, and the unread
     * count has grown to a positive value.
     */
    fun shouldNotify(
        previous: Int,
        current: Int,
        isBackground: Boolean,
        notificationsEnabled: Boolean,
        hasPermission: Boolean,
        isMuted: Boolean = false,
    ): Boolean =
        notificationsEnabled && hasPermission && isBackground && current > previous && current > 0 && !isMuted

    fun notify(context: Context, service: Service, count: Int) {
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra("service_id", service.id)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            service.id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(service.name)
            .setContentText("$count pesan belum dibaca")
            .setNumber(count)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(pendingIntent)
            .build()
        // The caller checks the POST_NOTIFICATIONS permission first
        // (MainViewModel.shouldNotify), but the permission can still be
        // revoked between that check and this call — dropping the
        // notification is correct, crashing is not.
        try {
            NotificationManagerCompat.from(context).notify(service.id.hashCode(), notification)
        } catch (_: SecurityException) {
            // Permission revoked mid-flight; ignore.
        }
    }

    fun cancel(context: Context, serviceId: String) {
        NotificationManagerCompat.from(context).cancel(serviceId.hashCode())
    }
}
