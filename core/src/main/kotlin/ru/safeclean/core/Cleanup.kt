package ru.safeclean.core

enum class CleanupOutcome {
    WAITING, APPLYING, SUCCESS, CANCELLED, DENIED, PROTECTED, CHANGED, CONFLICT, UNAVAILABLE,
    UNCERTAIN, STATE_OBSERVED
}

fun selectedForCleanup(findings: List<Finding>, selected: Set<ObjectId>): List<Finding> {
    val selectedFindings = findings.filter { it.entry.id in selected }
    val selectedKeys = selectedFindings.mapTo(mutableSetOf()) { it.entry.observationKey }
    val keeperKeys = findings.mapNotNullTo(mutableSetOf()) { it.duplicate?.keeper?.observationKey }
    return selectedFindings.filter { finding ->
        if (finding.level == SafetyLevel.PROTECTED || finding.entry.isDirectory ||
            finding.entry.observationKey in keeperKeys) return@filter false
        if (finding.category == Category.EXACT_COPY) {
            val keeper = finding.duplicate?.keeper ?: return@filter false
            keeper.id !in selected && keeper.observationKey !in selectedKeys
        } else {
            finding.category in manualCleanupCategories && finding.cleanupSnapshot != null
        }
    }
}

val manualCleanupCategories = setOf(Category.PREVIEW_CACHE, Category.DOWNLOAD, Category.OLD_APK,
    Category.LARGE, Category.PACKAGE_REMNANT)

fun validateCopy(
    finding: Finding, observations: List<InventoryEntry>, exclusions: List<Exclusion>, currentPair: FilePair?,
): CleanupOutcome? {
    if (ProtectionIndex(observations, exclusions).reason(finding.entry) != null) return CleanupOutcome.PROTECTED
    val evidence = finding.duplicate ?: return CleanupOutcome.UNAVAILABLE
    return if (matchesCopy(evidence, currentPair)) null else CleanupOutcome.CHANGED
}

fun matchesCopy(evidence: DuplicateEvidence, currentPair: FilePair?): Boolean =
    currentPair != null && currentPair.candidate == evidence.candidateFile && currentPair.keeper == evidence.keeperFile &&
        (evidence.candidateStamp == null || currentPair.candidateStamp == evidence.candidateStamp) &&
        (evidence.keeperStamp == null || currentPair.keeperStamp == evidence.keeperStamp)

fun recoverCleanup(status: CleanupOutcome, verified: Boolean): CleanupOutcome = when (status) {
    CleanupOutcome.WAITING -> CleanupOutcome.CANCELLED
    CleanupOutcome.APPLYING, CleanupOutcome.UNCERTAIN ->
        if (verified) CleanupOutcome.STATE_OBSERVED else CleanupOutcome.UNCERTAIN
    else -> status
}
