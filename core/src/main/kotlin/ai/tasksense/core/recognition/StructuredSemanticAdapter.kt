package ai.tasksense.core.recognition

import ai.tasksense.core.PrivacyGuard
import ai.tasksense.core.RawNotification

/** Local-runtime port only. No network client, credentials, downloads, or concrete model are shipped. */
fun interface LocalSemanticBackend {
    fun infer(request: SemanticRequest): SemanticProposal?
}

data class SemanticRequest(val text: String, val anchor: String, val timezone: String)
data class TextSpan(val start: Int, val endExclusive: Int)

/** Constrained decoder DTO: evidence is an input span, never a generated identity or clock value. */
data class SemanticProposal(
    val schema: String = "1.0",
    val classification: Classification,
    val type: EntityType? = null,
    val intent: EventIntent? = null,
    val title: TextSpan? = null,
    val evidence: List<TextSpan> = emptyList(),
    val timeExpression: TextSpan? = null,
    val action:SemanticAction?=null,
    val score:Double?=null,
    val objectSpan:TextSpan?=null,
    val materialSpans:List<TextSpan>?=emptyList(),
)

class StructuredSemanticAdapter(
    private val backend: LocalSemanticBackend,
    private val enabled: () -> Boolean = { false },
) : SemanticModel {
    override fun infer(input: AnalysisInput): RecognitionResult? {
        if (!enabled()) return null
        val text = input.text?.takeIf { it.isNotBlank() && it.length <= 4096 } ?: return null
        val base = RuleBasedExtractor().recognize(input)
        if (!SemanticOutputValidator.mayUseModel(base)) return null
        // Even a local optional backend gets no package, notification IDs, sender, account or tracking IDs.
        val minimal = PrivacyGuard.redactFixture(text)?.take(512) ?: return null
        val request = SemanticRequest(minimal, input.anchor.toString(), input.timezone)
        val proposal = try { backend.infer(request) } catch (_: Exception) { return null } ?: return null
        if (!enabled() || proposal.schema != "1.0" || proposal.evidence.size !in 1..4) return null
        fun extract(span: TextSpan?, limit: Int): String? {
            if (span == null || span.start < 0 || span.endExclusive > minimal.length ||
                span.endExclusive <= span.start || span.endExclusive - span.start > limit) return null
            return minimal.substring(span.start, span.endExclusive).takeIf(String::isNotBlank)
        }
        val evidence = proposal.evidence.map { extract(it, 80) ?: return null }
        if (proposal.classification in setOf(Classification.CHAT, Classification.UNKNOWN)) {
            if (proposal.type != null || proposal.intent != null || proposal.title != null || proposal.timeExpression != null) return null
            return base.copy(classification = proposal.classification, event = null, evidence = evidence.map { Evidence("semantic", it) },
                parserVersion = "semantic-adapter-1.0", reasons = listOf(RecognitionReason.SEMANTIC_PROPOSAL))
        }
        val type = proposal.type?.takeIf { it in setOf(EntityType.TASK, EntityType.MEETING) } ?: return null
        val intent = proposal.intent?.takeIf { it != EventIntent.UNKNOWN } ?: return null
        val expected = when (intent) {
            EventIntent.CREATE -> Classification.valueOf(type.name)
            EventIntent.CANCEL -> Classification.CANCEL
            else -> Classification.UPDATE
        }
        if (expected != proposal.classification) return null
        val title = extract(proposal.title, 120) ?: return null
        val time = proposal.timeExpression?.let {
            val expression = extract(it, 80) ?: return null
            ChineseTimeParser.parse(expression, input.anchor, input.timezone) ?: return null
        }
        // Do not manufacture civil time: only the local parser can resolve explicit evidence.
        val event = RecognizedEvent(type, intent, title,
            task = if (type == EntityType.TASK) TaskFields(deadline = time) else null,
            meeting = if (type == EntityType.MEETING) MeetingFields(scheduledTime = time) else null)
        val candidate = base.copy(classification = expected, event = event, parserVersion = "semantic-adapter-1.0",
            reasons = listOf(RecognitionReason.SEMANTIC_PROPOSAL), evidence = evidence.map { Evidence("semantic", it) })
        return candidate.takeIf { SemanticOutputValidator.valid(it, input, base) }
    }
}

object SemanticOutputValidator {
    private val blocked = setOf(RecognitionReason.PRIVACY_EXCLUDED, RecognitionReason.UNTRUSTED_INSTRUCTION,
        RecognitionReason.NO_BODY, RecognitionReason.GROUP_SUMMARY, RecognitionReason.HISTORICAL,
        RecognitionReason.QUESTION, RecognitionReason.CHAT_CONTEXT, RecognitionReason.MISSING_CONTEXT, RecognitionReason.UNSUPPORTED_FORMAT)

    fun mayUseModel(base: RecognitionResult): Boolean = base.reasons.none { it in blocked } &&
        base.event?.type !in setOf(EntityType.PARCEL, EntityType.ORDER)

    fun valid(candidate: RecognitionResult, input: AnalysisInput, base: RecognitionResult): Boolean {
        if (candidate.schemaVersion != "1.0" || candidate.observationId != input.observationId ||
            candidate.sourceMessageId != input.sourceMessageId || candidate.sourcePackage != input.sourcePackage ||
            candidate.sourceKind != input.sourceKind || candidate.originalMessageTime != input.anchor ||
            candidate.receivedAt != input.receivedAt || candidate.timezone != input.timezone ||
            candidate.timeBasis != base.timeBasis || candidate.externalIds != base.externalIds ||
            candidate.businessTime != base.businessTime || candidate.parserVersion.length > 64 ||
            candidate.evidence.size !in 1..8 || candidate.evidence.any { it.field.length !in 1..40 || it.excerpt.length !in 1..80 }) return false
        val source = input.text.orEmpty()
        val sanitized = PrivacyGuard.redactFixture(source).orEmpty()
        if (candidate.evidence.any { !source.contains(it.excerpt) && !sanitized.contains(it.excerpt) }) return false
        if (candidate.classification in setOf(Classification.CHAT, Classification.UNKNOWN)) return candidate.event == null
        val event = candidate.event ?: return false
        if (event.title.isBlank() || event.title.length > 120 || event.type !in setOf(EntityType.TASK, EntityType.MEETING)) return false
        val classification = when (event.intent) {
            EventIntent.CREATE -> Classification.valueOf(event.type.name)
            EventIntent.CANCEL -> Classification.CANCEL
            EventIntent.UPDATE, EventIntent.COMPLETE -> Classification.UPDATE
            EventIntent.UNKNOWN -> return false
        }
        if (candidate.classification != classification || (base.event != null &&
            (event.type != base.event.type || event.intent != base.event.intent))) return false
        if (event.parcel != null || event.order != null ||
            (event.type == EntityType.TASK && (event.task == null || event.meeting != null)) ||
            (event.type == EntityType.MEETING && (event.meeting == null || event.task != null))) return false
        val values = listOfNotNull(event.title, event.task?.requirements, event.task?.responsibleParty,
            event.meeting?.location, event.meeting?.organizer) + event.task?.materials.orEmpty()
        if (event.task?.materials.orEmpty().size > 8 || values.any { it.length > 120 || (!source.contains(it) && !sanitized.contains(it)) }) return false
        if (PrivacyGuard.isSensitive(RawNotification(input.sourcePackage, "validation", input.anchor, input.receivedAt,
                input.timezone, text = values.joinToString(" ") + candidate.evidence.joinToString(" ") { it.excerpt }))) return false
        val time = event.task?.deadline ?: event.meeting?.scheduledTime
        if (time != null) {
            val expression = time.originalExpression ?: return false
            // Exact adapter expressions are revalidated against original text, rather than trusting a model Instant.
            if (time.timezone != input.timezone || expression.length > 80) return false
            val reparsed = ChineseTimeParser.parse(source, input.anchor, input.timezone)
            if (reparsed == null || time.instant != reparsed.instant || time.date != reparsed.date ||
                time.time != reparsed.time || time.precision != reparsed.precision) return false
        }
        return true
    }
}
