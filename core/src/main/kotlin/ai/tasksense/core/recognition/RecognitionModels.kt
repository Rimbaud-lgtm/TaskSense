package ai.tasksense.core.recognition

import ai.tasksense.core.SourceKind
import java.time.*

enum class Classification { CHAT, TASK, MEETING, PARCEL, ORDER, UPDATE, CANCEL, UNKNOWN }
enum class EntityType { TASK, MEETING, PARCEL, ORDER }
enum class EventIntent { CREATE, UPDATE, CANCEL, COMPLETE, UNKNOWN }
enum class TimePrecision { EXACT, DATE_ONLY, TIME_ONLY, UNKNOWN }
enum class ReviewState { PENDING, CONFIRMED, IGNORED }
enum class SourceTimeBasis { MESSAGE_SENT_AT, NOTIFICATION_POSTED_AT, USER_PROVIDED_TIME }
enum class RecognitionReason {
    RULE_BASELINE, NO_BODY, GROUP_SUMMARY, PRIVACY_EXCLUDED, UNTRUSTED_INSTRUCTION,
    CHAT_CONTEXT, QUESTION, HISTORICAL, AMBIGUOUS_ACTION, AMBIGUOUS_TIME,
    MISSING_TIME, MISSING_OWNER, INCOMPLETE_TRACKING, MISSING_CONTEXT, UNSUPPORTED_FORMAT, SEMANTIC_PROPOSAL
}
data class AnalysisInput(
    val observationId: String, val sourceMessageId: String,
    val sourcePackage: String, val sourceKind: SourceKind,
    val notificationPostedAt: Instant, val receivedAt: Instant, val timezone: String,
    val text: String?, val title: String? = null, val messageSentAt: Instant? = null,
    val isGroupSummary: Boolean = false,
) { val anchor: Instant get() = messageSentAt ?: notificationPostedAt }
data class TemporalField(
    val date: LocalDate? = null, val time: LocalTime? = null,
    val timezone: String, val precision: TimePrecision = TimePrecision.UNKNOWN,
    val instant: Instant? = null, val originalExpression: String? = null,
)
data class Evidence(val field: String, val excerpt: String)
data class TaskFields(
    val requirements: String? = null, val deadline: TemporalField? = null,
    val responsibleParty: String? = null, val materials: List<String> = emptyList(),
)
data class MeetingFields(
    val scheduledTime: TemporalField? = null, val location: String? = null,
    val organizer: String? = null,
)
enum class LogisticsStatus { UNKNOWN, SHIPPED, IN_TRANSIT, OUT_FOR_DELIVERY, AT_STATION, READY_FOR_PICKUP, SIGNED, COLLECTED }
data class ParcelFields(
    val carrier: String? = null, val trackingNumber: String? = null,
    val trackingTail: String? = null, val productName: String? = null,
    val status: LogisticsStatus = LogisticsStatus.UNKNOWN,
    val pickupCode: String? = null, val pickupLocation: String? = null,
    val orderReferences: List<ai.tasksense.core.fusion.OrderReference>? = null,
)
data class OrderFields(val orderNumber: String? = null, val productName: String? = null, val status: String? = null)
data class RecognizedEvent(
    val type: EntityType, val intent: EventIntent, val title: String,
    val task: TaskFields? = null, val meeting: MeetingFields? = null,
    val parcel: ParcelFields? = null, val order: OrderFields? = null,
    val requiresConfirmation: Boolean = true,
    val schedule: ai.tasksense.core.manual.ScheduleDetails? = null,
)
data class RecognitionResult(
    val schemaVersion: String = "1.0", val parserVersion: String = "rules-1.0",
    val observationId: String, val sourceMessageId: String,
    val sourcePackage: String, val sourceKind: SourceKind,
    val originalMessageTime: Instant, val receivedAt: Instant, val timezone: String,
    val timeBasis: SourceTimeBasis = SourceTimeBasis.NOTIFICATION_POSTED_AT,
    val classification: Classification, val event: RecognizedEvent? = null,
    val reasons: List<RecognitionReason> = emptyList(), val evidence: List<Evidence> = emptyList(),
    val externalIds: Map<String,String>? = null, val businessTime: Instant? = null,
    val semantic: SemanticEvidence? = null,
)
interface UnderstandingEngine { fun recognize(input: AnalysisInput): RecognitionResult }
interface SemanticModel { fun infer(input: AnalysisInput): RecognitionResult? }

object ReviewPolicy {
    fun canCreateEntity(result: RecognitionResult): Boolean = result.event?.let {
        result.classification in setOf(Classification.TASK, Classification.MEETING, Classification.PARCEL, Classification.ORDER) &&
            it.intent == EventIntent.CREATE && result.classification.name == it.type.name && it.title.isNotBlank() && it.title.length <= 120
    } ?: false
    fun validateCorrection(result: RecognitionResult): Boolean =
        result.event?.title?.length?.let { it in 1..120 } ?: (result.classification in setOf(Classification.CHAT, Classification.UNKNOWN))
}
