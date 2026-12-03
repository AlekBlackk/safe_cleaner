package ru.safeclean.core

enum class CleanupOutcome {
    WAITING, APPLYING, SUCCESS, CANCELLED, DENIED, PROTECTED, CHANGED, CONFLICT, UNAVAILABLE, UNCERTAIN
}

fun selectedCopies(findings: List<Finding>, selected: Set<ObjectId>): List<Finding> =
    findings.filter { finding ->
        val keeper = finding.duplicate?.keeper
        finding.entry.id in selected && finding.category == Category.EXACT_COPY &&
            finding.level != SafetyLevel.PROTECTED && !finding.entry.isDirectory &&
            keeper != null && findings.none { it.entry.id in selected && it.entry.observationKey == keeper.observationKey }
    }

fun selectedForCleanup(findings: List<Finding>, selected: Set<ObjectId>): List<Finding> =
    selectedCopies(findings, selected) + findings.filter {
        it.entry.id in selected && it.level != SafetyLevel.PROTECTED && !it.entry.isDirectory &&
            it.category in manualCleanupCategories && it.cleanupSnapshot != null &&
            findings.none { candidate -> candidate.duplicate?.keeper?.observationKey == it.entry.observationKey }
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
        if (verified) CleanupOutcome.SUCCESS else CleanupOutcome.UNCERTAIN
    else -> status
}
