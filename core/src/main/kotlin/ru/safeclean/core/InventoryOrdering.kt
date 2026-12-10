package ru.safeclean.core

import java.text.Collator
import java.util.Locale

enum class InventorySort { SIZE, MODIFIED, NAME }

fun List<InventoryEntry>.sortedForResults(
    sort: InventorySort = InventorySort.SIZE,
    ascending: Boolean = false,
): List<InventoryEntry> {
    val collation = Collator.getInstance(Locale.forLanguageTag("ru-RU")).apply { strength = Collator.SECONDARY }
    val byName = Comparator<InventoryEntry> { first, second -> collation.compare(first.name, second.name) }
    val byMetadata = when (sort) {
        InventorySort.SIZE -> { entry: InventoryEntry -> entry.sizeBytes?.takeIf { !entry.isDirectory && it >= 0 } }
        InventorySort.MODIFIED -> { entry: InventoryEntry -> entry.modifiedMillis?.takeIf { it > 0 } }
        InventorySort.NAME -> null
    }
    val ordering = if (byMetadata == null) {
        if (ascending) byName else byName.reversed()
    } else {
        val metadataOrdering = if (ascending) naturalOrder<Long>() else reverseOrder()
        compareBy(nullsLast(metadataOrdering), byMetadata).then(byName)
    }
    return sortedWith(ordering.thenBy { it.observationKey })
}
