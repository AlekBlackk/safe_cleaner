package ru.safeclean.ui.screens

import ru.safeclean.core.AnalysisResult
import ru.safeclean.core.Category
import ru.safeclean.core.Finding
import ru.safeclean.core.InventoryResult

internal data class OverviewAccessIssue(
    val title: String,
    val subtitle: String,
    val isWarning: Boolean,
)

internal data class OverviewCategoryHighlight(
    val category: Category,
    val count: Int,
    val knownBytes: Long?,
)

internal data class OverviewFindingsSummary(
    val totalFiles: Int,
    val highlightedFiles: Int,
    val highlightedBytes: Long?,
    val topCategories: List<OverviewCategoryHighlight>,
    val isPartial: Boolean,
    val cancelled: Boolean,
)

internal fun overviewAccessIssue(state: InventoryState): OverviewAccessIssue? = when {
    state.unavailableTrees.isNotEmpty() -> OverviewAccessIssue(
        title = "Есть папки без доступа",
        subtitle = "Проверьте разрешения в настройках источников",
        isWarning = true,
    )
    !state.fullStorageAccess && !state.mediaEnabled && state.trees.isEmpty() -> OverviewAccessIssue(
        title = "Доступ не настроен",
        subtitle = "Разрешения запросятся при первой проверке или в источниках",
        isWarning = false,
    )
    !state.fullStorageAccess && state.mediaEnabled && !state.fullMediaAccess -> OverviewAccessIssue(
        title = "Ограниченный доступ к медиатеке",
        subtitle = "Часть фото и видео не видна при проверке",
        isWarning = true,
    )
    else -> null
}

internal fun buildOverviewFindingsSummary(
    state: InventoryState,
    maxCategories: Int = 3,
): OverviewFindingsSummary? {
    val result = state.result
    if (result == null || state.running) return null
    return buildOverviewFindingsSummary(result, state.analysis, maxCategories)
}

internal fun buildOverviewFindingsSummary(
    result: InventoryResult,
    analysis: AnalysisResult?,
    maxCategories: Int = 3,
): OverviewFindingsSummary {
    val entries = analysis?.findings.orEmpty().filterNot { it.entry.isDirectory }
    val categories = fileDisplayCategories(entries)
    val highlighted = entries.filter { categories.getValue(it.entry.observationKey) != Category.UNKNOWN }
    val topCategories = highlighted
        .groupBy { categories.getValue(it.entry.observationKey) }
        .map { (category, findings) ->
            OverviewCategoryHighlight(
                category = category,
                count = findings.size,
                knownBytes = findings.sumKnownBytes(),
            )
        }
        .sortedWith(
            compareByDescending<OverviewCategoryHighlight> { it.knownBytes ?: -1L }
                .thenByDescending { it.count }
                .thenBy { it.category.ordinal },
        )
        .take(maxCategories)

    val totalFiles = if (analysis != null) {
        entries.size
    } else {
        result.uniqueEntries.count { !it.isDirectory }
    }

    return OverviewFindingsSummary(
        totalFiles = totalFiles,
        highlightedFiles = highlighted.size,
        highlightedBytes = highlighted.sumKnownBytes(),
        topCategories = topCategories,
        isPartial = result.cancelled || result.skips.isNotEmpty(),
        cancelled = result.cancelled,
    )
}

internal fun encodeOverviewSummary(summary: OverviewFindingsSummary): String {
    val categories = summary.topCategories.joinToString(",") { item ->
        "${item.category.name}:${item.count}:${item.knownBytes ?: -1L}"
    }
    val bytes = summary.highlightedBytes ?: -1L
    val partial = if (summary.isPartial) 1 else 0
    val cancelled = if (summary.cancelled) 1 else 0
    return "v1|${summary.totalFiles}|${summary.highlightedFiles}|$bytes|$partial|$cancelled|$categories"
}

internal fun decodeOverviewSummary(raw: String?): OverviewFindingsSummary? {
    if (raw.isNullOrBlank()) return null
    val parts = raw.split('|')
    if (parts.size != 7 || parts[0] != "v1") return null
    val totalFiles = parts[1].toIntOrNull()?.takeIf { it >= 0 } ?: return null
    val highlightedFiles = parts[2].toIntOrNull()?.takeIf { it in 0..totalFiles } ?: return null
    val rawBytes = parts[3].toLongOrNull() ?: return null
    if (rawBytes < -1L) return null
    val highlightedBytes = rawBytes.takeIf { it >= 0L }
    val isPartial = when (parts[4]) {
        "0" -> false
        "1" -> true
        else -> return null
    }
    val cancelled = when (parts[5]) {
        "0" -> false
        "1" -> true
        else -> return null
    }
    val seenCategories = hashSetOf<Category>()
    val categories = if (parts[6].isEmpty()) {
        emptyList()
    } else {
        val tokens = parts[6].split(',')
        if (tokens.size > 10) return null
        tokens.map { token ->
            val fields = token.split(':')
            if (fields.size != 3) return null
            val category = runCatching { Category.valueOf(fields[0]) }.getOrNull() ?: return null
            if (category == Category.UNKNOWN || category == Category.PROTECTED || category == Category.KEEPER) {
                return null
            }
            if (!seenCategories.add(category)) return null
            val count = fields[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
            val itemBytes = fields[2].toLongOrNull() ?: return null
            if (itemBytes < -1L) return null
            OverviewCategoryHighlight(category, count, itemBytes.takeIf { it >= 0L })
        }
    }
    if (categories.sumOf { it.count.toLong() } > highlightedFiles) return null
    return OverviewFindingsSummary(
        totalFiles = totalFiles,
        highlightedFiles = highlightedFiles,
        highlightedBytes = highlightedBytes,
        topCategories = categories,
        isPartial = isPartial,
        cancelled = cancelled,
    )
}

private fun List<Finding>.sumKnownBytes(): Long? =
    mapNotNull { it.entry.sizeBytes }.takeIf { it.isNotEmpty() }?.sum()
