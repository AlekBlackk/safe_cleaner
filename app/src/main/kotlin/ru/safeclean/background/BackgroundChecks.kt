package ru.safeclean.background

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

internal data class BackgroundStatus(
    val enabled: Boolean,
    val notifications: Boolean,
    val completedAt: Long,
    val partial: Boolean,
    val unavailable: Boolean,
)

internal class BackgroundChecks(context: Context) {
    private val app = context.applicationContext
    internal val preferences = app.getSharedPreferences("background_checks", Context.MODE_PRIVATE)
    private val notifications = BackgroundNotifications(app)

    fun status() = BackgroundStatus(
        enabled = preferences.getBoolean("enabled", false),
        notifications = preferences.getBoolean("notifications", false),
        completedAt = preferences.getLong("completed_at", 0L),
        partial = preferences.getBoolean("partial", false),
        unavailable = preferences.getBoolean("unavailable", false),
    )

    fun setEnabled(enabled: Boolean) = synchronized(lock) {
        if (status().enabled != enabled) {
            preferences.edit().putBoolean("enabled", enabled)
                .putLong("generation", preferences.getLong("generation", 0) + 1).apply()
        }
        reconcile()
        if (!enabled) notifications.cancel()
    }

    fun reconcile() = synchronized(lock) {
        val work = WorkManager.getInstance(app)
        if (status().enabled) {
            val constraints = Constraints.Builder()
                .setRequiresBatteryNotLow(true)
                .setRequiresStorageNotLow(true)
                .build()
            val request = PeriodicWorkRequestBuilder<BackgroundCheckWorker>(1, TimeUnit.DAYS)
                .setConstraints(constraints)
                .build()
            work.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        } else {
            work.cancelUniqueWork(WORK_NAME)
        }
    }

    fun setNotifications(enabled: Boolean) = synchronized(lock) {
        preferences.edit().putBoolean("notifications", enabled).apply()
        if (enabled) notifications.createChannel() else notifications.cancel()
    }

    fun activeGeneration(): Long? =
        synchronized(lock) { preferences.getLong("generation", 0).takeIf { status().enabled } }

    fun unavailable(generation: Long, stopped: () -> Boolean) = synchronized(lock) {
        if (!stopped() && activeGeneration() == generation) {
            preferences.edit().putBoolean("unavailable", true).apply()
        }
    }

    fun complete(generation: Long, findings: Set<String>, partial: Boolean, stopped: () -> Boolean) =
        synchronized(lock) {
            if (stopped() || activeGeneration() != generation) return@synchronized
            val changes = compareFindings(preferences.getStringSet("findings", emptySet()).orEmpty(), findings, partial)
            // Persist first so an interrupted process cannot repost an already announced set.
            val saved = preferences.edit().putStringSet("findings", changes.known)
                .putLong("completed_at", System.currentTimeMillis())
                .putBoolean("partial", partial).putBoolean("unavailable", false).commit()
            if (saved && !stopped() && changes.added > 0 && status().notifications) notifications.post()
        }

    companion object {
        internal const val WORK_NAME = "background-file-check"
        private val lock = Any()
    }
}
