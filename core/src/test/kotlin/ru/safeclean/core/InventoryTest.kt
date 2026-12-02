package ru.safeclean.core

import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class InventoryTest {
    private val tree = AccessScope(SourceKind.SAF, "tree")
    private fun id(name: String) = ObjectId(SourceKind.SAF, name)
    private fun entry(name: String, directory: Boolean = false) = InventoryEntry(
        id(name), tree, emptyList(), name, null, null, null, directory, null, null, null,
    )

    @Test fun overlappingTreesAndMediaAreNeverIndependentOnUriOrMetadataAlone() {
        val document = entry("a").copy(canonicalKey = "local:primary:Pictures/a")
        val media = document.copy(id = ObjectId(SourceKind.MEDIA_STORE, "media/19"))
        assertEquals(IdentityRelation.SAME, identityRelation(document, media))
        val unknown = media.copy(canonicalKey = null)
        assertEquals(IdentityRelation.UNKNOWN, identityRelation(document, unknown))
        val file = BackingFile(5, 70)
        assertEquals(IdentityRelation.SAME, identityRelation(document, unknown, file, file))
        assertEquals(IdentityRelation.UNKNOWN, identityRelation(document, unknown, file, BackingFile(6, 9)))
        assertEquals(IdentityRelation.INDEPENDENT, identityRelation(document, unknown, file, BackingFile(5, 71)))
    }

    @Test fun partialMetadataCannotProveDisappearance() {
        assertEquals(SkipReason.INCOMPLETE, documentMetadataSkip(incomplete = true, hasRow = false))
        assertEquals(SkipReason.INCOMPLETE, documentMetadataSkip(incomplete = true, hasRow = true))
        assertEquals(SkipReason.DISAPPEARED, documentMetadataSkip(incomplete = false, hasRow = false))
        assertNull(documentMetadataSkip(incomplete = false, hasRow = true))
    }

    @Test fun twoLocatorsProduceOneDisplayedObjectAndBothRemainAvailable() {
        val saf = entry("a").copy(canonicalKey = "local:primary:Pictures/a")
        val media = saf.copy(id = ObjectId(SourceKind.MEDIA_STORE, "media/19"))
        val other = entry("a second file").copy(name = "a")
        val result = InventoryResult(listOf(saf, media, other), emptyList(), false)
        assertEquals(listOf(saf, other), result.uniqueEntries)
        assertEquals(listOf(saf, media, other), result.entries)
    }

    @Test fun revokedRootProducesOnlyItsAccessError() {
        val skips = mutableListOf<InventorySkip>()
        val seen = mutableListOf<InventoryEntry>()
        walkDocuments(id("root"), {}, { node, _ ->
            readInventoryPart(tree, node.uri, skips, {}) { throw SecurityException() }
        }, { _, _ -> fail("revoked directory must not be listed") }, seen::add)
        assertTrue(seen.isEmpty())
        assertEquals(listOf(InventorySkip(tree, "root", SkipReason.ACCESS_DENIED)), skips)
    }

    @Test fun disappearingChildAndBrokenSubdirectoryKeepReadableRowsAndAncestors() {
        val skips = mutableListOf<InventorySkip>()
        val seen = mutableListOf<InventoryEntry>()
        walkDocuments(id("root"), {}, { node, parents ->
            readInventoryPart(tree, node.uri, skips, {}) {
                if (node.uri == "gone") throw FileNotFoundException()
                entry(node.uri, node.uri in listOf("root", "nested")).copy(ancestors = parents)
            }
        }, { parent, emit ->
            readInventoryPart(tree, parent.uri, skips, {}) {
                if (parent.uri == "root") listOf("nested", "gone", "ok").forEach { emit(id(it)) }
                else {
                    emit(id("read before failure"))
                    throw IOException()
                }
            }
        }, seen::add)
        assertEquals(listOf("root", "nested", "ok", "read before failure"), seen.map { it.name })
        assertEquals(listOf(id("root"), id("nested")), seen.last().ancestors)
        assertEquals(listOf(InventorySkip(tree, "gone", SkipReason.DISAPPEARED),
            InventorySkip(tree, "nested", SkipReason.READ_FAILURE)), skips)
    }

    @Test fun cancellationInterruptsEnumerationWithPartialObservations() {
        val seen = mutableListOf<InventoryEntry>()
        val skips = mutableListOf<InventorySkip>()
        val cancel = { if (seen.size == 2) throw CancellationException() }
        assertThrows(CancellationException::class.java) {
            readInventoryPart(tree, "root", skips, cancel) {
                walkDocuments(id("root"), cancel, { node, _ -> entry(node.uri, node.uri == "root") },
                    { _, emit -> (1..10).forEach { emit(id(it.toString())) } }, seen::add)
            }
        }
        assertEquals(listOf("root", "1"), seen.map { it.name })
        assertTrue(skips.isEmpty())
    }
}
