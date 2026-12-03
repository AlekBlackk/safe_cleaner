package ru.safeclean.background

import android.content.Context
import android.content.SharedPreferences
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BackgroundWorkTest {
    @Test
    fun optInSchedulesOneConstrainedJobAndNoAccessDoesNotCountAsCompletion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val checks = BackgroundChecks(context)
        val sources = context.getSharedPreferences("scan_sources", Context.MODE_PRIVATE)
        val oldTrees = sources.getStringSet("trees", emptySet()).orEmpty().toSet()
        val oldMedia = sources.getBoolean("media", false)
        val oldStatus = checks.status()
        val oldGeneration = checks.preferences.getLong("generation", 0)
        try {
            sources.edit().putStringSet("trees", setOf("content://fixture/revoked"))
                .putBoolean("media", false).commit()
            checks.preferences.edit().putBoolean("enabled", false)
                .putLong("completed_at", 0).putBoolean("unavailable", false).commit()
            WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
            val work = WorkManager.getInstance(context)
            fun jobs() = work.getWorkInfosForUniqueWork(BackgroundChecks.WORK_NAME).get(10, TimeUnit.SECONDS)

            checks.reconcile().result.get(10, TimeUnit.SECONDS)
            assertTrue(jobs().isEmpty())
            checks.setEnabled(true)
            checks.reconcile().result.get(10, TimeUnit.SECONDS)
            val scheduled = jobs().single()
            assertEquals(WorkInfo.State.ENQUEUED, scheduled.state)
            assertEquals(TimeUnit.DAYS.toMillis(1), scheduled.periodicityInfo?.repeatIntervalMillis)
            assertTrue(scheduled.constraints.requiresBatteryNotLow())
            assertTrue(scheduled.constraints.requiresStorageNotLow())
            assertFalse(checks.status().unavailable)

            val observed = CountDownLatch(1)
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == "unavailable" && checks.status().unavailable) observed.countDown()
            }
            checks.preferences.registerOnSharedPreferenceChangeListener(listener)
            try {
                checkNotNull(WorkManagerTestInitHelper.getTestDriver(context)).setAllConstraintsMet(scheduled.id)
                assertTrue("The worker should record the missing source", observed.await(10, TimeUnit.SECONDS))
            } finally {
                checks.preferences.unregisterOnSharedPreferenceChangeListener(listener)
            }
            assertEquals(0L, checks.status().completedAt)

            checks.setEnabled(false)
            checks.reconcile().result.get(10, TimeUnit.SECONDS)
            assertTrue(jobs().none { !it.state.isFinished })
        } finally {
            sources.edit().putStringSet("trees", oldTrees).putBoolean("media", oldMedia).commit()
            checks.preferences.edit().putBoolean("enabled", oldStatus.enabled)
                .putLong("generation", oldGeneration).putLong("completed_at", oldStatus.completedAt)
                .putBoolean("unavailable", oldStatus.unavailable).commit()
            WorkManagerTestInitHelper.closeWorkDatabase()
        }
    }
}
