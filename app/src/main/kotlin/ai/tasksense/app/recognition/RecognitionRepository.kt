package ai.tasksense.app.recognition

import ai.tasksense.core.SourceObservation
import ai.tasksense.core.recognition.*
import ai.tasksense.app.fusion.FusionRepository
import androidx.room.withTransaction
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.UUID

data class CandidateView(val id:String,val result:RecognitionResult,val state:ReviewState,val createdAt:Long)
data class ReviewView(val action:String,val time:Long)
enum class DirectKind { ADDED, MOVED, MAYBE_MOVED, MAYBE_CANCELLED }
/** What a message changed without asking first. The notice about it offers the way back. */
data class DirectChange(val kind:DirectKind,val entityId:String,val candidateId:String,
    /** The time before a move. For a possible move: the time it might move to. */
    val time:TemporalField?=null)
data class CandidateNotice(val candidateId:String,val familyKey:String,val revision:Int)
class RecognitionRepository(private val database:EventDatabase,private val protector:PayloadProtector,scope:CoroutineScope,
    reader:ai.tasksense.core.fusion.FollowUpReader?=null) {
    private class AdmissionRevoked:RuntimeException()
    private val dao=database.events()
    internal val operations=Mutex()
    val fusion=FusionRepository(database,protector,scope,operations,reader)
    private val _error=MutableStateFlow<String?>(null)
    val error=_error.asStateFlow()
    private val _loaded=MutableStateFlow(false)
    val loaded=_loaded.asStateFlow()
    private val _autoCreated=MutableSharedFlow<String>(replay=32,extraBufferCapacity=64)
    val autoCreated=_autoCreated.asSharedFlow()
    private val _candidateNotices=MutableSharedFlow<CandidateNotice>(replay=32,extraBufferCapacity=64)
    val candidateNotices=_candidateNotices.asSharedFlow()
    private val _direct=MutableSharedFlow<DirectChange>(replay=32,extraBufferCapacity=64)
    val direct=_direct.asSharedFlow()
    fun freshNoticeIds()=_candidateNotices.replayCache.map{it.candidateId}.toSet()
    /** New tasks and meetings, and messages that change or cancel something. Whether a target exists is checked later. */
    fun noticeworthy(result:RecognitionResult)=result.event!=null&&(result.classification in setOf(Classification.TASK,Classification.MEETING)&&result.event?.intent==EventIntent.CREATE||
        result.classification in setOf(Classification.UPDATE,Classification.CANCEL)&&result.event?.type in setOf(EntityType.TASK,EntityType.MEETING)&&result.event?.intent in setOf(EventIntent.UPDATE,EventIntent.CANCEL))
    fun noticeFamily(result:RecognitionResult):String {
        val event=result.event;val temporal=event?.task?.deadline?:event?.meeting?.scheduledTime
        val day=temporal?.date?:result.originalMessageTime.atZone(runCatching{java.time.ZoneId.of(result.timezone)}.getOrDefault(java.time.ZoneId.of("UTC"))).toLocalDate()
        return ai.tasksense.core.reminder.ReminderPolicy.digest("${result.sourceKind}|${result.sourcePackage}|${result.sourceMessageId}|${result.classification}|${event?.title}|$day|${temporal?.originalExpression}")
    }
    private val decodedCandidates=DecodedPayloadCache {bytes:ByteArray->ResultCodec.decode(protector.decrypt(bytes))}
    val candidates:StateFlow<List<CandidateView>> = dao.observeCandidates().map{rows->
        decodedCandidates.retain(rows.map{it.id}.toSet())
        rows.mapNotNull{row->
            runCatching{CandidateView(row.id,decodedCandidates.read(row.id,row.cipherPayload),
                ReviewState.valueOf(row.reviewState),row.createdAt)}.getOrElse{
                _error.value="本地识别记录无法解密，请检查数据或清空记录";null
            }
        }.also{_loaded.value=true}
    }.catch{_error.value="识别记录读取失败，请检查本地存储";_loaded.value=true;emit(emptyList())}
        .flowOn(Dispatchers.IO).stateIn(scope,SharingStarted.Eagerly,emptyList())
    suspend fun accept(observation:SourceObservation,result:RecognitionResult,valid:()->Boolean)=
        accept(observation,result,{AutoCreateDecision(false)},null,valid)
    suspend fun accept(observation:SourceObservation,result:RecognitionResult,
        autoDecision:suspend ()->AutoCreateDecision,text:String?=null,valid:()->Boolean)=operations.withLock{
        if(!valid())return@withLock
        if(dao.candidate(observation.observationId)!=null)return@withLock
        val encrypted=protector.encrypt(ResultCodec.encode(result))
        val now=Instant.now().toEpochMilli()
        var createdEntity:String?=null;var change:DirectChange?=null;var direct=false
        try { database.withTransaction{
            if(!valid())return@withTransaction
            dao.saveObservation(StoredObservation(observation.observationId,observation.sourcePackage,
                observation.sourceKind.name,result.originalMessageTime.toEpochMilli(),observation.receivedAt.toEpochMilli(),
                observation.timezone,observation.revision,
                "title=${observation.fieldAvailability.title};text=${observation.fieldAvailability.text};messages=${observation.fieldAvailability.messageCount}"))
            dao.saveCandidate(StoredCandidate(observation.observationId,observation.observationId,observation.sourceKind.name,
                result.classification.name,ReviewState.PENDING.name,now,encrypted))
            dao.appendHistory(StoredReview(UUID.randomUUID().toString(),observation.observationId,"CREATED",now,encrypted))
            if(!valid())throw AdmissionRevoked()
            fusion.proposeLocked(observation.observationId)
            val decision=autoDecision()
            direct=AutoCreateRule.DIRECT_ADD in decision.rules
            if(direct)change=fusion.directLocked(observation.observationId,decision,text)
            else if(decision.allowed)createdEntity=fusion.autoCreateLocked(observation.observationId,decision)
            if(!valid())throw AdmissionRevoked()
        };if(direct)change?.let{_direct.tryEmit(it)}
        else if(createdEntity!=null)_autoCreated.tryEmit(createdEntity!!)
        else if(noticeworthy(result)){
            val event=result.event!!
            val temporal=event.task?.deadline?:event.meeting?.scheduledTime
            val family=noticeFamily(result)
            _candidateNotices.tryEmit(CandidateNotice(observation.observationId,family,observation.revision))
        }}catch(_:AdmissionRevoked){ /* Transaction rolls back observation, candidate and fusion together. */ }
    }
    suspend fun confirm(id:String)=operations.withLock{
        fusion.confirmCandidateLocked(id)
    }
    suspend fun ignore(id:String)=operations.withLock{
        database.withTransaction{
            val row=dao.candidate(id)?:return@withTransaction
            if(row.reviewState==ReviewState.IGNORED.name)return@withTransaction
            fusion.detachCandidateLocked(id);dao.saveCandidate(row.copy(reviewState=ReviewState.IGNORED.name))
            dao.appendHistory(StoredReview(UUID.randomUUID().toString(),id,"IGNORED",Instant.now().toEpochMilli(),row.cipherPayload))
        }
    }
    suspend fun unconfirm(id:String)=operations.withLock{
        database.withTransaction{
            val row=dao.candidate(id)?:return@withTransaction
            fusion.detachCandidateLocked(id);dao.saveCandidate(row.copy(reviewState=ReviewState.PENDING.name))
            dao.appendHistory(StoredReview(UUID.randomUUID().toString(),id,"UNCONFIRMED",Instant.now().toEpochMilli(),row.cipherPayload))
        }
    }
    suspend fun correct(id:String,result:RecognitionResult)=operations.withLock{
        require(ReviewPolicy.validateCorrection(result))
        database.withTransaction{
            val old=dao.candidate(id)?:return@withTransaction
            val original=ResultCodec.decode(protector.decrypt(old.cipherPayload))
            require(result.observationId==id && result.sourcePackage==original.sourcePackage &&
                result.sourceKind==original.sourceKind && result.originalMessageTime==original.originalMessageTime)
            val encrypted=protector.encrypt(ResultCodec.encode(result.copy(parserVersion="manual-correction",
                event=result.event?.copy(requiresConfirmation=true))))
            fusion.detachCandidateLocked(id)
            dao.saveCandidate(old.copy(classification=result.classification.name,reviewState=ReviewState.PENDING.name,cipherPayload=encrypted,revision=old.revision+1))
            dao.appendHistory(StoredReview(UUID.randomUUID().toString(),id,"CORRECTED",Instant.now().toEpochMilli(),encrypted))
        }
        fusion.proposeLocked(id)
    }
    suspend fun history(id:String):List<ReviewView> = dao.history(id).map{ReviewView(it.action,it.createdAt)}
    suspend fun candidateView(id:String):CandidateView?=dao.candidate(id)?.let{CandidateView(it.id,
        ResultCodec.decode(protector.decrypt(it.cipherPayload)),ReviewState.valueOf(it.reviewState),it.createdAt)}
    suspend fun expire(days:Int)=operations.withLock{
        require(days in setOf(1,7,30))
        database.withTransaction{dao.expireUnconfirmed(Instant.now().minusSeconds(days*86400L).toEpochMilli());dao.removeOrphanObservations()}
    }
    suspend fun removeRealPending()=operations.withLock{database.withTransaction{dao.removeUnreviewedRealLinks();dao.removeRealPending();dao.removeOrphanObservations()}}
    suspend fun clear()=operations.withLock{database.withTransaction{database.reminders().clearPlans();database.reminders().clearSettings();database.reminders().clearReceipts();dao.clearRelations();dao.clearEntityHistory();dao.clearLinks();dao.clearCanonical();dao.clearHistory();dao.clearCandidates();dao.clearObservations()}
        (protector as? CachingPayloadProtector)?.forget()}
}
