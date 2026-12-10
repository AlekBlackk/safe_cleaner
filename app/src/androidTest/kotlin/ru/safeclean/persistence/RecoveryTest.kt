package ru.safeclean.persistence

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.safeclean.core.BackingFile
import ru.safeclean.core.CleanupOutcome
import ru.safeclean.core.FileStamp
import ru.safeclean.core.SourceKind
import ru.safeclean.storage.CleanupKind
import ru.safeclean.storage.CleanupOperations
import ru.safeclean.storage.FileTrashEvidence
import ru.safeclean.storage.MediaEvidence
import ru.safeclean.storage.MediaRow
import ru.safeclean.storage.isRestorableTrash
import java.util.UUID

class RecoveryTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun migrationPreservesRulesAndExclusions() {
        val name = "migration-fixture-${UUID.randomUUID()}.db"
        try {
            context.openOrCreateDatabase(name, 0, null).use(::writeLegacyFixture)
            openFixture(name) { database ->
                    val rules = database.policy().latestRules()
                    assertEquals(2, database.openHelper.readableDatabase.version)
                    assertEquals(1, rules.version)
                    assertEquals(120, rules.oldDays)
                    assertEquals("content://fixture/retained", database.policy().exclusions().single().uri)
                    assertEquals(emptyList<SafeCleanDatabase.Action>(), database.cleanup().history())
                }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun recoveringAnApplyingActionWithUnavailableProviderKeepsUncertainResult() {
        val name = "recovery-fixture-${UUID.randomUUID()}.db"
        try {
            openFixture(name) { database ->
                database.cleanup().record(listOf(action(CleanupOutcome.WAITING), action(CleanupOutcome.APPLYING)))
            }
            openFixture(name) { database ->
                val operations = CleanupOperations(context, database.cleanup())
                operations.reconcile()
                operations.reconcile()
                val history = operations.history()
                assertEquals(listOf("UNCERTAIN", "CANCELLED"), history.map { it.status })
                assertNull(history.first().expiresMillis)
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun verifiedTrashRecoveredAfterInterruptionCanBeRestoredUntilExpiry() {
        val observed = action(CleanupOutcome.STATE_OBSERVED).apply {
            expiresMillis = 2000L
        }
        assertTrue(observed.isRestorableTrash(now = 1000L))
        assertFalse(observed.isRestorableTrash(now = 2000L))
        observed.status = CleanupOutcome.UNCERTAIN.name
        assertFalse(observed.isRestorableTrash(now = 1000L))
        observed.kind = "RESTORE"
        observed.status = CleanupOutcome.STATE_OBSERVED.name
        assertFalse(observed.isRestorableTrash(now = 1000L))
    }

    @Test
    fun clearFinishedHistoryRetainsActiveTrashAndUnresolvedActions() {
        val dbName = "clear-history-fixture-${UUID.randomUUID()}.db"
        try {
            openFixture(dbName) { database ->
                val denied = SafeCleanDatabase.Action().apply {
                    kind = CleanupKind.TRASH_FILE.name
                    source = SourceKind.SHARED_STORAGE.name
                    uri = "file:///storage/emulated/0/Download/denied.txt"
                    name = "denied.txt"
                    status = CleanupOutcome.DENIED.name
                    sizeBytes = 12
                }
                val activeTrash = SafeCleanDatabase.Action().apply {
                    kind = CleanupKind.TRASH_FILE.name
                    source = SourceKind.SHARED_STORAGE.name
                    uri = "file:///storage/emulated/0/Download/active.txt"
                    name = "active.txt"
                    status = CleanupOutcome.SUCCESS.name
                    sizeBytes = 12
                    evidence = FileTrashEvidence(
                        volume = "primary",
                        scopeUri = "file:///storage/emulated/0",
                        relativePath = "Download/active.txt",
                        trashName = "2.trash",
                        sha256 = "b".repeat(64),
                        stamp = FileStamp(BackingFile(1L, 42L), 12L, 1_000_000_000L, 1_000_000_000L),
                    ).encode()
                }
                val uncertain = SafeCleanDatabase.Action().apply {
                    kind = CleanupKind.DELETE_FILE.name
                    source = SourceKind.SHARED_STORAGE.name
                    uri = "file:///storage/emulated/0/Download/uncertain.txt"
                    name = "uncertain.txt"
                    status = CleanupOutcome.UNCERTAIN.name
                    sizeBytes = 12
                }
                database.cleanup().record(listOf(denied, activeTrash, uncertain))
                val operations = CleanupOperations(context, database.cleanup())
                operations.clearFinishedHistory()
                val remaining = operations.history()
                assertEquals(listOf("uncertain.txt", "active.txt"), remaining.map { it.name })
                assertEquals(listOf("UNCERTAIN", "SUCCESS"), remaining.map { it.status })
            }
        } finally {
            context.deleteDatabase(dbName)
        }
    }

    private fun openFixture(name: String, check: (SafeCleanDatabase) -> Unit) {
        val database = Room.databaseBuilder(context, SafeCleanDatabase::class.java, name)
            .addMigrations(SafeCleanDatabase.MIGRATION_1_2).build()
        try {
            check(database)
        } finally {
            database.close()
        }
    }

    private fun action(outcome: CleanupOutcome) = SafeCleanDatabase.Action().apply {
        kind = "TRASH"
        source = "MEDIA_STORE"
        uri = "content://media/fixture-volume/images/media/1"
        name = "fixture.png"
        status = outcome.name
        evidence = MediaEvidence(
            MediaRow("fixture", 1, 2, false, name, "Pictures/", "fixture-volume", "image/png", 1, 0, null),
            "fixture",
        ).encode()
    }

    private fun writeLegacyFixture(database: SQLiteDatabase) {
        database.execSQL("CREATE TABLE exclusions (source TEXT NOT NULL, uri TEXT NOT NULL, canonicalKey TEXT, directory INTEGER NOT NULL, PRIMARY KEY(source, uri))")
        database.execSQL("CREATE TABLE rules (version INTEGER PRIMARY KEY NOT NULL, oldDays INTEGER NOT NULL, largeBytes INTEGER NOT NULL)")
        database.execSQL("INSERT INTO exclusions VALUES ('SAF', 'content://fixture/retained', NULL, 0)")
        database.execSQL("INSERT INTO rules VALUES (1, 120, 104857600)")
        database.version = 1
    }
}
