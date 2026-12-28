package ai.tasksense.core.fusion

import ai.tasksense.core.recognition.*
import java.time.Instant

enum class MatchDecision { NEW, STRONG, POSSIBLE, REVIEW, AMBIGUOUS }
enum class LinkRelation { SAME_AS, UPDATES, CANCELS, RELATED_TO, POSSIBLE_MATCH }
enum class LinkReview { AUTO_APPROVED, USER_APPROVED, PENDING, REJECTED, DETACHED }
enum class CanonicalState { ACTIVE, CANCELLED, CONFLICT, ARCHIVED, MERGED }
data class MatchTarget(val entityId:String,val basis:String,val score:Double,
    val reliableIdentity:Boolean=false,val conflict:Boolean=false,val requiresReview:Boolean=true)
data class FusionProposal(val decision:MatchDecision,val relation:LinkRelation,val targets:List<MatchTarget>,
    val version:String="fusion-1.0")
data class FusionMember(val candidateId:String,val result:RecognitionResult,val approvedAt:Instant,val userOverride:Boolean=false,
    val explicitCompletion:Boolean=false)
data class ParcelTimeline(val candidateId:String,val sourcePackage:String,val businessAt:Instant,
    val status:LogisticsStatus,val conflict:Boolean=false)
data class CanonicalEntity(
    val id:String,val type:EntityType,val state:CanonicalState,val event:RecognizedEvent,
    val members:List<FusionMember>,val revision:Int=0,
    val timeline:List<ParcelTimeline> = emptyList(),val conflicts:List<String> = emptyList(),
    val pickupRequired:Boolean=false,
)
data class EntityLinkEvidence(val result:RecognitionResult,val matchBasis:String,val score:Double,
    val conflicting:Boolean,val reviewedBy:String,val expectedRevision:Int=0,val approvedState:CanonicalState?=null)

data class EntityLink(val id:String,val entityId:String,val candidateId:String,val candidateVersion:Int,
    val relation:LinkRelation,val review:LinkReview,val active:Boolean,val evidence:EntityLinkEvidence)
data class EntityHistory(val operationId:String,val action:String,val entityIds:List<String>,
    val before:List<CanonicalEntity>,val after:List<CanonicalEntity>)
data class OrderReference(val platform:String?,val number:String)
