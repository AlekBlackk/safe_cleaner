package ru.safeclean.storage

import android.content.pm.PackageManager
import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import ru.safeclean.core.AccessScope
import ru.safeclean.core.InventorySkip
import ru.safeclean.core.SkipReason
import ru.safeclean.core.SourceKind

class InventoryProviderTest {
    @Test
    fun deniedAudioIsExcludedEvenIfProviderWouldReturnSystemSounds() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        assumeTrue(context.checkSelfPermission(mediaReadPermission(collection)) != PackageManager.PERMISSION_GRANTED)
        val scope = AccessScope(SourceKind.MEDIA_STORE, collection.toString())
        val result = InventoryScanner(context).scan(listOf(scope), CancellationSignal())

        assertTrue(result.entries.isEmpty())
        assertEquals(listOf(InventorySkip(scope, scope.uri, SkipReason.ACCESS_DENIED)), result.skips)
    }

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
