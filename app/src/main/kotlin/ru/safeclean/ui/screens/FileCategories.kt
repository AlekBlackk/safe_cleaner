package ru.safeclean.ui.screens

import ru.safeclean.core.Category
import ru.safeclean.core.Finding

internal fun fileDisplayCategories(findings: Collection<Finding>): Map<String, Category> {
    val duplicateMembers = buildSet {
        for (finding in findings) {
            val duplicate = finding.duplicate ?: continue
            add(finding.entry.observationKey)
            add(duplicate.keeper.observationKey)
        }
    }
    return findings.associate { finding ->
        val key = finding.entry.observationKey
        val category = when {
            key in duplicateMembers -> Category.EXACT_COPY
            finding.category == Category.PROTECTED || finding.category == Category.KEEPER -> Category.UNKNOWN
            else -> finding.category
        }
        key to category
    }
}
