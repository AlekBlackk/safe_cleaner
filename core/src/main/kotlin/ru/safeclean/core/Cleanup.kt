package ru.safeclean.core

import java.util.Locale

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

fun chooseDuplicateKeeper(report: AnalysisResult, inventory: InventoryResult, selected: ObjectId): AnalysisResult? {
    if (inventory.cancelled) return null
    val newKeeper = report.findings.singleOrNull { it.entry.id == selected } ?: return null
    if (newKeeper.category != Category.EXACT_COPY || newKeeper.level != SafetyLevel.REVIEW) return null
    val evidence = newKeeper.duplicate ?: return null
    val oldKeeper = report.findings.singleOrNull { it.entry == evidence.keeper } ?: return null
    if (oldKeeper.category != Category.KEEPER || oldKeeper.duplicate != null) return null

    val protection = ProtectionIndex(inventory.entries, emptyList())
    if (protection.exactCopyReason(oldKeeper.entry) != null || protection.exactCopyReason(newKeeper.entry) != null)
        return null
    if (!evidence.hasIndependentStamps(newKeeper.entry)) return null

    // Both sides of the new pair must still have the same verified anchor stamp.
    // Equal inodes across two former siblings would make the new pair unsafe.
    val reversed = evidence.copy(
        keeper = newKeeper.entry, candidateFile = evidence.keeperFile, keeperFile = evidence.candidateFile,
        candidateStamp = evidence.keeperStamp, keeperStamp = evidence.candidateStamp,
    )
    val findings = report.findings.map { finding ->
        when (finding) {
            newKeeper -> finding.copy(
                category = Category.KEEPER, level = SafetyLevel.PROTECTED, duplicate = null, cleanupSnapshot = null,
                explanation = "Сохраняемая копия группы точных дубликатов.",
            )
            oldKeeper -> finding.asExactCopy(reversed)
            else -> {
                val sibling = finding.duplicate
                if (sibling == null || sibling.keeper.observationKey != oldKeeper.entry.observationKey) return@map finding
                if (sibling.keeper != oldKeeper.entry || sibling.sha256 != evidence.sha256 ||
                    sibling.sizeBytes != evidence.sizeBytes || sibling.keeperStamp != evidence.keeperStamp ||
                    !sibling.hasIndependentStamps(finding.entry)) return null
                val rebased = sibling.copy(
                    keeper = newKeeper.entry, keeperFile = evidence.candidateFile, keeperStamp = evidence.candidateStamp,
                )
                if (!rebased.hasIndependentStamps(finding.entry)) return null
                if (finding.category == Category.EXACT_COPY && finding.level == SafetyLevel.REVIEW)
                    finding.asExactCopy(rebased)
                else finding.copy(duplicate = rebased)
            }
        }
    }
    return report.copy(findings = findings)
}

internal fun Finding.asExactCopy(evidence: DuplicateEvidence): Finding = copy(
    category = Category.EXACT_COPY, level = SafetyLevel.REVIEW, duplicate = evidence, similarTo = null,
    cleanupSnapshot = null, temporaryBeforeDuplicate = category == Category.TEMPORARY || temporaryBeforeDuplicate,
    explanation = "Размер и SHA-256 совпадают с отдельным файлом «${evidence.keeper.name}». Одна копия защищена.",
)

private fun DuplicateEvidence.hasIndependentStamps(candidate: InventoryEntry): Boolean =
    candidate.sizeBytes == sizeBytes && keeper.sizeBytes == sizeBytes &&
        candidateStamp?.identity == candidateFile && candidateStamp?.size == sizeBytes &&
        keeperStamp?.identity == keeperFile && keeperStamp?.size == sizeBytes &&
        identityRelation(candidate, keeper, candidateFile, keeperFile) == IdentityRelation.INDEPENDENT

val manualCleanupCategories = setOf(Category.PREVIEW_CACHE, Category.DOWNLOAD, Category.OLD_APK,
    Category.LARGE, Category.PACKAGE_REMNANT, Category.TEMPORARY, Category.MANUAL_FILE)

private val temporaryFileExtensions = setOf("tmp", "temp", "part", "crdownload")
private val backupNamePart = Regex("backup|back-up|резерв|(?:^|[ ._-])bak(?:[ ._-]|$)")

internal fun looksLikeBackupArchive(entry: InventoryEntry): Boolean {
    val name = entry.name.lowercase(Locale.ROOT)
    if (name.substringAfterLast('.', "") !in setOf("zip", "7z", "rar", "tar", "gz", "tgz", "bz2", "xz")) return false
    val stem = name.substringBeforeLast('.').removeSuffix(".tar")
    return backupNamePart.containsMatchIn(stem) ||
        stem.substringAfterLast('.', "") in setOf("tachibk", "db", "sqlite", "sqlite3", "sav", "kdbx")
}

fun hasDirectReviewFormat(entry: InventoryEntry): Boolean {
    val name = entry.name.lowercase(Locale.ROOT)
    return when (name.substringAfterLast('.', "")) {
        "apk" -> entry.mimeType == "application/vnd.android.package-archive"
        "zip" -> entry.mimeType == "application/zip" && !looksLikeBackupArchive(entry)
        else -> false
    }
}

fun hasTemporaryReviewLocation(entry: InventoryEntry): Boolean =
    entry.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in temporaryFileExtensions &&
        entry.relativePath.orEmpty().lowercase(Locale.ROOT).split('/')
            .any { it in setOf("download", "downloads", "tmp", "temp", "cache") }

fun isDirectDeletionCandidate(finding: Finding): Boolean {
    val entry = finding.entry
    if (entry.id.kind != SourceKind.SHARED_STORAGE || entry.isDirectory || finding.level == SafetyLevel.PROTECTED ||
        finding.category !in setOf(Category.TEMPORARY, Category.MANUAL_FILE, Category.OLD_APK,
            Category.DOWNLOAD, Category.LARGE, Category.EXACT_COPY)) return false
    if (finding.category == Category.EXACT_COPY) {
        val evidence = finding.duplicate ?: return false
        return evidence.hasIndependentStamps(entry) &&
            ProtectionIndex(listOf(entry), emptyList()).exactCopyReason(entry) == null
    }
    return hasDirectReviewFormat(entry) ||
        finding.category == Category.TEMPORARY && hasTemporaryReviewLocation(entry)
}

fun validateCopy(
    finding: Finding, observations: List<InventoryEntry>, exclusions: List<Exclusion>, currentPair: FilePair?,
): CleanupOutcome? {
    val protection = ProtectionIndex(observations, exclusions)
    if (finding.level == SafetyLevel.PROTECTED || protection.exactCopyReason(finding.entry) != null)
        return CleanupOutcome.PROTECTED
    val evidence = finding.duplicate ?: return CleanupOutcome.UNAVAILABLE
    if (protection.isTrash(evidence.keeper)) return CleanupOutcome.PROTECTED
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
