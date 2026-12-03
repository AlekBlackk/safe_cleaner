package ru.safeclean.storage

import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import ru.safeclean.core.AccessScope
import ru.safeclean.core.SkipReason
import ru.safeclean.core.SourceKind

class InventoryProviderTest {
    @Test
    fun keepsReadableSiblingWhenOtherDocumentsFail() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scope = AccessScope(SourceKind.SAF, "content://ru.safeclean.app.test.inventory/tree/root")
        val result = InventoryScanner(context).scan(listOf(scope), CancellationSignal())

        assertFalse(result.cancelled)
        assertEquals(setOf("root", "nested", "readable.txt"), result.entries.map { it.name }.toSet())
        val skips = result.skips.associate { DocumentsContract.getDocumentId(Uri.parse(it.uri)) to it.reason }
        assertEquals(
            mapOf("nested" to SkipReason.READ_FAILURE, "loading.txt" to SkipReason.INCOMPLETE),
            skips,
        )
    }
}
