package ai.tasksense.core

import java.security.MessageDigest
import java.util.UUID

/** Single-worker, memory-only notification version tracking. No entity merging. */
class NotificationNormalizer(private val ownPackage: String, private val capacity: Int = 256) {
    init { require(capacity > 0) }
    private data class Version(val fingerprint: String, val observation: SourceObservation)
    private val versions = object : LinkedHashMap<String, Version>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Version>?): Boolean = size > capacity
    }
    fun clear() = versions.clear()
    fun forgetPackage(packageName: String) { versions.entries.removeAll { it.value.observation.sourcePackage == packageName } }
    fun normalize(raw: RawNotification, policy: CapturePolicy): NormalizationResult {
        if (raw.packageName == ownPackage) return NormalizationResult.Rejected(Rejection.SELF)
        if (raw.kind == SourceKind.SYSTEM_NOTIFICATION) {
            if (!policy.enabled) return NormalizationResult.Rejected(Rejection.PAUSED)
            if (raw.packageName !in policy.allowedPackages) return NormalizationResult.Rejected(Rejection.NOT_ALLOWED)
        }
        if (raw.oversized) return NormalizationResult.Rejected(Rejection.OVERSIZED)
        if (PrivacyGuard.isSensitive(raw)) return NormalizationResult.Rejected(Rejection.SENSITIVE)
        val family = hash(listOf(raw.kind.name, raw.packageName, raw.notificationKey))
        val previous = versions[family]
        if (raw.action == CaptureAction.REMOVED) {
            if (previous == null) return NormalizationResult.Rejected(Rejection.UNKNOWN_REMOVAL)
            versions.remove(family)
            return NormalizationResult.Accepted(previous.observation.copy(
                observationId = UUID.randomUUID().toString(), receivedAt = raw.receivedAt,
                revision = previous.observation.revision + 1, change = ObservationChange.REMOVED,
            ))
        }
        val fingerprint = hash(listOf(raw.title.orEmpty(), raw.text.orEmpty(), raw.bigText.orEmpty(),
            raw.isGroupSummary.toString()) + raw.messages.flatMap { listOf(it.text.orEmpty(), it.sentAt?.toString().orEmpty()) } +
            listOf("TEXT_LINES") + raw.textLines)
        if (previous?.fingerprint == fingerprint) return NormalizationResult.Rejected(Rejection.DUPLICATE)
        val body = raw.messages.mapNotNull { it.text?.takeIf(String::isNotBlank) }.takeIf { it.isNotEmpty() }?.joinToString("\n")
            ?: raw.bigText?.takeIf(String::isNotBlank)
            ?: raw.text?.takeIf(String::isNotBlank)
            ?: raw.textLines.takeIf { it.isNotEmpty() }?.joinToString("\n")
        val real = raw.kind != SourceKind.DEBUG_FIXTURE
        val observation = SourceObservation(
            observationId = UUID.randomUUID().toString(), sourceKind = raw.kind,
            sourcePackage = raw.packageName, sourceVersion = raw.sourceVersion,
            sourceMessageId = family, postedAt = raw.postedAt, receivedAt = raw.receivedAt,
            timezone = raw.timezone, messageTimes = raw.messages.mapNotNull { it.sentAt },
            titlePreview = if (real) null else PrivacyGuard.redactFixture(raw.title),
            bodyPreview = if (real) null else PrivacyGuard.redactFixture(body),
            fingerprint = fingerprint, revision = (previous?.observation?.revision ?: 0) + 1,
            change = if (previous == null) ObservationChange.ADDED else ObservationChange.UPDATED,
            contentState = when {
                raw.isGroupSummary -> ContentState.GROUP_SUMMARY
                body.isNullOrBlank() -> ContentState.MISSING_BODY
                else -> ContentState.READABLE
            },
            fieldAvailability = FieldAvailability(!raw.title.isNullOrBlank(), !raw.text.isNullOrBlank(),
                !raw.bigText.isNullOrBlank(), raw.messages.size, raw.textLines.size,
                (raw.title?.length ?: 0) + (body?.length ?: 0), body?.length ?: 0),
            sensitiveLevel = if (real) SensitiveLevel.METADATA_ONLY else SensitiveLevel.REDACTED_FIXTURE,
            fixtureLabel = if (real) null else raw.fixtureLabel,
        )
        versions[family] = Version(fingerprint, observation)
        return NormalizationResult.Accepted(observation)
    }
    private fun hash(parts: List<String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        parts.forEach { digest.update((it.length.toString() + ":" + it).toByteArray(Charsets.UTF_8)) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
