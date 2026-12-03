package ru.safeclean.background

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import ru.safeclean.app.MainActivity
import ru.safeclean.app.R

internal class BackgroundNotifications(private val app: Context) {
    private val manager get() = app.getSystemService(NotificationManager::class.java)

    fun permissionGranted(): Boolean = Build.VERSION.SDK_INT < 33 ||
        app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun allowed(): Boolean = permissionGranted() && manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    fun createChannel() {
        manager.createNotificationChannel(NotificationChannel(CHANNEL,
            "Рекомендации фоновой проверки", NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun post() {
        createChannel()
        if (!allowed()) return
        val launch = Intent(app, MainActivity::class.java).setAction(OPEN_RECOMMENDATIONS)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val intent = PendingIntent.getActivity(app, 0, launch,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_scan_notification)
            .setContentTitle("Новые рекомендации SafeClean")
            .setContentText("Откройте SafeClean и запустите проверку, чтобы просмотреть файлы.")
            .setContentIntent(intent)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(ID, notification)
        } catch (_: SecurityException) {
            // Android can revoke permission between the check and delivery.
        }
    }

    fun cancel() = manager.cancel(ID)

    companion object {
        const val OPEN_RECOMMENDATIONS = "ru.safeclean.app.OPEN_RECOMMENDATIONS"
        private const val CHANNEL = "background_recommendations"
        private const val ID = 1
    }
}
