package ai.tasksense.core

import java.time.Instant

enum class SourceKind { SYSTEM_NOTIFICATION, DEBUG_FIXTURE, USER_INPUT, MANUAL, IMAGE_IMPORT }
enum class CaptureAction { POSTED, REMOVED }
enum class ObservationChange { ADDED, UPDATED, REMOVED }
enum class ContentState { READABLE, MISSING_BODY, GROUP_SUMMARY }
enum class SensitiveLevel { METADATA_ONLY, REDACTED_FIXTURE }
enum class ProcessingState { OBSERVED_ONLY }
enum class ListenerState { NOT_CONNECTED, CONNECTED, DISCONNECTED }
data class MessagePart(val text: String?, val sentAt: Instant? = null)
data class RawNotification(
    val packageName: String,
    val notificationKey: String,
    val postedAt: Instant,
    val receivedAt: Instant,
    val timezone: String,
    val title: String? = null,
    val text: String? = null,
    val bigText: String? = null,
    val messages: List<MessagePart> = emptyList(),
    val textLines: List<String> = emptyList(),
    val isGroupSummary: Boolean = false,
    val action: CaptureAction = CaptureAction.POSTED,
    val kind: SourceKind = SourceKind.SYSTEM_NOTIFICATION,
    val fixtureLabel: String? = null,
    val sourceVersion: String? = null,
    val oversized: Boolean = false,
    val messageContext: ai.tasksense.core.recognition.MessageContext = ai.tasksense.core.recognition.MessageContext(),
)
data class FieldAvailability(
    val title: Boolean, val text: Boolean, val bigText: Boolean,
    val messageCount: Int, val textLineCount: Int, val readableCharacters: Int,
    val bodyCharacters: Int = 0,
)
data class SourceObservation(
    val schemaVersion: String = "0.1",
    val observationId: String,
    val sourceKind: SourceKind,
    val sourcePackage: String,
    val sourceVersion: String?,
    val sourceMessageId: String,
    val postedAt: Instant,
    val receivedAt: Instant,
    val timezone: String,
    val messageTimes: List<Instant>,
    val titlePreview: String?,
    val bodyPreview: String?,
    val fingerprint: String,
    val revision: Int,
    val change: ObservationChange,
    val contentState: ContentState,
    val fieldAvailability: FieldAvailability,
    val sensitiveLevel: SensitiveLevel,
    val processingState: ProcessingState = ProcessingState.OBSERVED_ONLY,
    val fixtureLabel: String? = null,
)
data class CapturePolicy(val enabled: Boolean = false, val allowedPackages: Set<String> = emptySet())
enum class Rejection { PAUSED, SELF, NOT_ALLOWED, SENSITIVE, OVERSIZED, DUPLICATE, UNKNOWN_REMOVAL }
sealed interface NormalizationResult {
    data class Accepted(val observation: SourceObservation) : NormalizationResult
    data class Rejected(val reason: Rejection) : NormalizationResult
}
/** Port only. Phase 0 does not implement semantic extraction or entity fusion. */
interface ObservationSink { fun enqueue(input: RawNotification): Boolean }
interface SourceAdapter { val kind: SourceKind }
enum class EventType { TASK, MEETING, PARCEL, ORDER, OTHER, UNKNOWN }
typealias ExtractedEvent = ai.tasksense.core.recognition.RecognitionResult
typealias EventExtractor = ai.tasksense.core.recognition.UnderstandingEngine
data class FusionProposal(val observationIds: List<String>, val candidateEntityId: String?, val requiresConfirmation: Boolean = true)
interface EntityFusion { suspend fun propose(events: List<ExtractedEvent>): List<FusionProposal> }

/** One current card per source notification; retained versions remain observations, not entities. */
fun List<SourceObservation>.distinctByLastSourceMessage(): List<SourceObservation> =
    asReversed().distinctBy { it.sourceMessageId }
