package ru.safeclean.background

import ru.safeclean.core.Finding
import ru.safeclean.core.SafetyLevel
import java.security.MessageDigest
import java.util.Base64

internal data class FindingChanges(val added: Int, val known: Set<String>)

internal fun compareFindings(previous: Set<String>, current: Set<String>, partial: Boolean) =
    FindingChanges((current - previous).size, if (partial) previous + current else current)

internal fun Finding.notificationKey(): String? {
    if (level == SafetyLevel.PROTECTED) return null
    // Keep comparison local and independent of cursor ordering, provider aliases and display text.
    // MediaStore reports whole seconds while SAF may report milliseconds.
    val version = duplicate?.sha256 ?: entry.modifiedMillis?.div(1000)?.toString()
    val fields = listOf(category.name, entry.observationKey, entry.sizeBytes?.toString(), version)
    val encoded = fields.joinToString("") { value -> if (value == null) "-1:" else "${value.length}:$value" }
    val hash = MessageDigest.getInstance("SHA-256").digest(encoded.toByteArray(Charsets.UTF_8))
    return Base64.getEncoder().withoutPadding().encodeToString(hash)
}
