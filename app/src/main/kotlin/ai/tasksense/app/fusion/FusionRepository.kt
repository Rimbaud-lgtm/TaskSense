package ai.tasksense.app.fusion

import ai.tasksense.app.recognition.*
import ai.tasksense.core.fusion.*
import ai.tasksense.core.recognition.*
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import ai.tasksense.core.manual.*
import ai.tasksense.core.SourceKind
import ai.tasksense.app.reminder.StoredReminderSetting
import ai.tasksense.core.reminder.EventReminderPreference

data class LinkView(val row:StoredEntityLink,val evidence:EntityLinkEvidence){
    val domain get()=EntityLink(row.id,row.entityId,row.candidateId,row.candidateVersion,
        LinkRelation.valueOf(row.relation),LinkReview.valueOf(row.reviewState),row.active,evidence)
}
data class UnifiedEntityView(val entity:CanonicalEntity,val links:List<LinkView>,val related:List<StoredEntityRelation>)
data class FusionDbSnapshot(val entities:List<StoredCanonicalEntity>,val links:List<StoredEntityLink>,
    val relations:List<StoredEntityRelation>,val candidates:List<StoredCandidate>,val preferences:List<StoredReminderSetting>?=null)
data class FusionJournal(val before:FusionDbSnapshot,val after:FusionDbSnapshot)
class FusionRepository(private val db:EventDatabase,private val protector:PayloadProtector,
    scope:CoroutineScope,private val gate:Mutex,private val reader:FollowUpReader?=null) {
    private val dao=db.events()
    private val engine=FusionEngine()
    private val _error=MutableStateFlow<String?>(null)
    val error=_error.asStateFlow()
    private fun <T> encode(value:T)=protector.encrypt(ResultCodec.gson.toJson(value).toByteArray(Charsets.UTF_8))
    private fun <T> decode(bytes:ByteArray,type:Class<T>):T=ResultCodec.gson.fromJson(protector.decrypt(bytes).toString(Charsets.UTF_8),type)
    /** Decrypts each row once and only again when its ciphertext changes. One decoder belongs to one flow. */
    private inner class ViewDecoder(private val onFailure:()->Unit) {
        private val states=DecodedPayloadCache{bytes:ByteArray->decode(bytes,CanonicalEntity::class.java)}
        private val proofs=DecodedPayloadCache{bytes:ByteArray->decode(bytes,EntityLinkEvidence::class.java)}
        fun read(rows:List<StoredCanonicalEntity>,links:List<StoredEntityLink>,relations:List<StoredEntityRelation>):List<UnifiedEntityView> {
            val ids=rows.map{it.id}.toSet();val owned=links.filter{it.entityId in ids}
            states.retain(ids);proofs.retain(owned.map{it.id}.toSet())
            val byEntity=owned.groupBy{it.entityId}
            return rows.mapNotNull{row->runCatching{
                val entity=row.fusionPayload?.let{states.read(row.id,it).copy(revision=row.revision,state=CanonicalState.valueOf(row.state))}?:snapshot(row)
                UnifiedEntityView(entity,byEntity[row.id].orEmpty().map{LinkView(it,proofs.read(it.id,it.cipherPayload))},
                    relations.filter{it.active&&(it.orderId==row.id||it.parcelId==row.id)})
            }.getOrElse{onFailure();null}}
        }
    }
    private val _loaded=MutableStateFlow(false)
    /** False only until the first read finishes, so a page never flashes "nothing planned" while loading. */
    val loaded=_loaded.asStateFlow()
    private val activeDecoder=ViewDecoder{_error.value="融合记录无法解密，请检查本地数据"}
    private val archivedDecoder=ViewDecoder{}
    val entities:StateFlow<List<UnifiedEntityView>> = combine(dao.observeEntities(),dao.observeLinks(),dao.observeRelations()){rows,links,relations->
        activeDecoder.read(rows.filter{it.state !in setOf("ARCHIVED","MERGED")},links,relations)
    }.catch{_error.value="事件记录读取失败，请检查本地存储";emit(emptyList())}.flowOn(Dispatchers.IO)
        .onEach{_loaded.value=true}.stateIn(scope,SharingStarted.Eagerly,emptyList())
    val archivedEntities:StateFlow<List<UnifiedEntityView>> = combine(dao.observeEntities(),dao.observeLinks(),dao.observeRelations()){rows,links,relations->
        archivedDecoder.read(rows.filter{it.state=="ARCHIVED"},links,relations)
    }.catch{emit(emptyList())}.flowOn(Dispatchers.IO).stateIn(scope,SharingStarted.WhileSubscribed(5_000),emptyList())
    fun snapshot(row:StoredCanonicalEntity):CanonicalEntity {
        row.fusionPayload?.let{return decode(it,CanonicalEntity::class.java).copy(revision=row.revision,state=CanonicalState.valueOf(row.state))}
        val result=ResultCodec.decode(protector.decrypt(row.cipherPayload))
        return EntityProjector.project(row.id,EntityType.valueOf(row.type),
            listOf(FusionMember(row.candidateId,result,Instant.ofEpochMilli(row.createdAt))),row.revision)
    }
    fun evidence(row:StoredEntityLink)=decode(row.cipherPayload,EntityLinkEvidence::class.java)
    suspend fun bootstrap()=gate.withLock{db.withTransaction{bootstrapLocked()}}
    internal suspend fun bootstrapLocked(){
        dao.allCanonical().filter{it.fusionPayload==null}.forEach{row->
            val state=snapshot(row)
            dao.saveCanonical(row.copy(fusionPayload=encode(state)))
            val candidate=dao.candidate(row.candidateId)
            if(candidate!=null&&dao.candidateLinks(candidate.id).none{it.entityId==row.id&&it.active}){
                dao.saveLink(StoredEntityLink(UUID.randomUUID().toString(),row.id,candidate.id,candidate.revision,
                    LinkRelation.SAME_AS.name,LinkReview.USER_APPROVED.name,true,row.createdAt,
                    encode(EntityLinkEvidence(state.members.first().result,"LEGACY_USER_CONFIRMATION",1.0,false,"LEGACY_USER",row.revision))))
            }
        }
    }
    private suspend fun activeEntities()=dao.allCanonical().filter{it.state !in setOf("ARCHIVED","MERGED")}.map(::snapshot)
    internal suspend fun proposeLocked(candidateId:String){
        db.withTransaction{
            bootstrapLocked()
            val candidate=dao.candidate(candidateId)?:return@withTransaction
            val result=ResultCodec.decode(protector.decrypt(candidate.cipherPayload))
            if(result.event==null)return@withTransaction
            if(dao.candidateLinks(candidateId).any{it.candidateVersion==candidate.revision&&it.active})return@withTransaction
            val proposal=engine.propose(result,activeEntities())
            proposal.targets.forEach{target->
                val old=dao.candidateLinks(candidateId).firstOrNull{it.entityId==target.entityId&&it.candidateVersion==candidate.revision}
                if(old!=null)return@forEach
                val entity=dao.canonical(target.entityId)?:return@forEach
                val evidence=EntityLinkEvidence(result,target.basis,target.score,target.conflict,"PENDING",entity.revision)
                dao.saveLink(StoredEntityLink(UUID.randomUUID().toString(),target.entityId,candidate.id,candidate.revision,
                    proposal.relation.name,LinkReview.PENDING.name,false,Instant.now().toEpochMilli(),encode(evidence)))
            }
            // Only a safe parcel observation attaches automatically to an already confirmed entity.
            if(proposal.decision==MatchDecision.STRONG&&result.event?.type==EntityType.PARCEL&&result.event?.intent==EventIntent.CREATE){
                val row=dao.candidateLinks(candidateId).firstOrNull{it.candidateVersion==candidate.revision&&it.entityId==proposal.targets.single().entityId}
                if(row!=null)applyLinkLocked(row,false)
            }
        }
    }
    internal suspend fun confirmCandidateLocked(id:String){
        db.withTransaction{
            bootstrapLocked()
            val row=dao.candidate(id)?:return@withTransaction
            if(row.reviewState=="CONFIRMED"&&dao.candidateLinks(id).any{it.active&&it.candidateVersion==row.revision})return@withTransaction
            val result=ResultCodec.decode(protector.decrypt(row.cipherPayload))
            require(result.event!=null&&result.classification !in setOf(Classification.CHAT,Classification.UNKNOWN))
            val active=dao.candidateLinks(id).firstOrNull{it.active&&it.candidateVersion==row.revision}
            if(active==null){
                val proposal=engine.propose(result,activeEntities())
                if(proposal.decision==MatchDecision.STRONG){
                    proposeLocked(id)
                    val selected=dao.candidateLinks(id).firstOrNull{it.entityId==proposal.targets.single().entityId&&it.candidateVersion==row.revision}
                    requireNotNull(selected);if(!selected.active)applyLinkLocked(selected,true)
                }else if(ReviewPolicy.canCreateEntity(result)&&proposal.targets.isEmpty()){
                    createLocked(row,result)
                }
                // Weak/update/cancel candidates remain reviewed proposals until an explicit target is chosen.
            }
            val latest=dao.candidate(id)?:row
            if(latest.reviewState!="CONFIRMED"){
                dao.saveCandidate(latest.copy(reviewState="CONFIRMED"))
                dao.appendHistory(StoredReview(UUID.randomUUID().toString(),id,"CONFIRMED",Instant.now().toEpochMilli(),latest.cipherPayload))
            }
        }
    }
    suspend fun createSeparate(candidateId:String)=gate.withLock{db.withTransaction{
        bootstrapLocked()
        val row=requireNotNull(dao.candidate(candidateId))
        val result=ResultCodec.decode(protector.decrypt(row.cipherPayload))
        require(ReviewPolicy.canCreateEntity(result))
        if(dao.candidateLinks(candidateId).any{it.active&&it.candidateVersion==row.revision})return@withTransaction
        // A batch may arrive before its first entity is confirmed. Recheck against current entities.
        if(engine.propose(result,activeEntities()).decision==MatchDecision.STRONG){
            confirmCandidateLocked(candidateId);return@withTransaction
        }
        createLocked(row,result)
    }}
    internal suspend fun autoCreateLocked(id:String,decision:AutoCreateDecision):String? {
        if(!decision.allowed)return null
        val row=dao.candidate(id)?:return null
        if(row.reviewState!="PENDING")return null
        val result=ResultCodec.decode(protector.decrypt(row.cipherPayload))
        if(result.sourceKind!=ai.tasksense.core.SourceKind.DEBUG_FIXTURE&&!decision.rules.contains(AutoCreateRule.EXPERIMENTAL_USER_OPT_IN))return null
        if(result.parserVersion !in setOf("rules-1.3",EverydayReader.VERSION)||result.event?.type !in setOf(EntityType.TASK,EntityType.MEETING)||!ReviewPolicy.canCreateEntity(result))return null
        if(!decision.rules.containsAll(listOf(AutoCreateRule.USER_ENABLED,AutoCreateRule.SOURCE_ADMITTED,
                AutoCreateRule.EXACT_FUTURE_TIME,AutoCreateRule.RULE_EVIDENCE))||
            decision.rules.none{it in setOf(AutoCreateRule.DIRECT_INCOMING_OWNER,AutoCreateRule.USER_DECLARED_SELF)})return null
        val proposal=engine.propose(result,activeEntities())
        if(proposal.decision!=MatchDecision.NEW||proposal.targets.isNotEmpty())return null
        // One source notification thread may be rewritten or withdrawn. Its later versions require review.
        if(dao.allLinks().any{it.candidateId!=id&&evidence(it).result.let{old->
            old.sourcePackage==result.sourcePackage&&old.sourceMessageId==result.sourceMessageId}})return null
        createLocked(row,result,true,decision.rules.joinToString(","){it.name})
        return dao.canonicalFor(id)?.id
    }
    /** Adds, moves or passes over what a message says, without a question. Nothing is left waiting. */
    internal suspend fun directLocked(id:String,decision:AutoCreateDecision,text:String?):DirectChange? {
        val row=dao.candidate(id)?:return null
        val result=ResultCodec.decode(protector.decrypt(row.cipherPayload))
        if(row.reviewState!="PENDING"||dao.candidateLinks(id).any{it.active})return null
        val now=result.originalMessageTime.atZone(java.time.ZoneId.of(result.timezone))
        val known=dao.allCanonical().filter{it.state!="MERGED"}.map(::snapshot)
        suspend fun settle(state:String,action:String) {
            dao.candidateLinks(id).filter{!it.active&&it.reviewState=="PENDING"}.forEach{dao.saveLink(it.copy(reviewState="REJECTED"))}
            val latest=dao.candidate(id)?:row
            if(latest.reviewState=="PENDING"){dao.saveCandidate(latest.copy(reviewState=state))
                dao.appendHistory(StoredReview(UUID.randomUUID().toString(),id,action,Instant.now().toEpochMilli(),latest.cipherPayload))}
        }
        suspend fun add(from:StoredCandidate,what:RecognitionResult):DirectChange? {
            // Told twice, already done, or thrown away by the user before: not added again.
            if(known.any{KnownEvents.same(what.event!!,it)}){settle("IGNORED","DIRECT_REPEATED");return null}
            createLocked(from,what,true,decision.rules.joinToString(","){it.name})
            settle("CONFIRMED","DIRECT_ADDED")
            return dao.canonicalFor(id)?.let{DirectChange(DirectKind.ADDED,it.id,id)}
        }
        when(val step=Conversation.decide(result,text,known,now,decision.allowed,reader)) {
            is Step.Add->{
                val from=if(step.result==result)row else row.copy(classification=step.result.classification.name,cipherPayload=encode(step.result)).also{dao.saveCandidate(it)}
                return add(from,step.result)
            }
            is Step.Move->{
                val old=step.target.event.task?.deadline?:step.target.event.meeting?.scheduledTime
                editTimeLocked(step.target.id,step.time,true);settle("CONFIRMED","DIRECT_MOVED")
                return DirectChange(DirectKind.MOVED,step.target.id,id,old)
            }
            is Step.AskMove->{
                // It may be another event, so the message stays available until the user has said which.
                if(!step.canAdd)settle("IGNORED","DIRECT_MOVE_ASKED")
                return DirectChange(DirectKind.MAYBE_MOVED,step.target.id,id,step.time)
            }
            is Step.AskCancel->{settle("IGNORED","DIRECT_CANCEL_ASKED");return DirectChange(DirectKind.MAYBE_CANCELLED,step.target.id,id)}
            Step.Pass->Unit
        }
        if(result.event!=null)settle("IGNORED","DIRECT_PASSED")
        return null
    }
    private suspend fun createLocked(row:StoredCandidate,result:RecognitionResult,automatic:Boolean=false,rules:String=""){
        val previous=dao.canonicalFor(row.id)
        val reusable=previous?.takeIf{it.state in setOf("ARCHIVED","MERGED")&&dao.allLinks().none{l->l.entityId==it.id&&l.active}}
        val id=reusable?.id?:UUID.randomUUID().toString()
        mutation(setOf(id),if(automatic)"AUTO_CREATED" else "CREATE",setOf(row.id)){
            val event=requireNotNull(result.event)
            val projected=EntityProjector.project(id,event.type,listOf(FusionMember(row.id,result,Instant.now())),(reusable?.revision?:0)+1)
            val state=if(automatic)projected.copy(event=projected.event.copy(requiresConfirmation=false))else projected
            val anchor=if(previous==null||reusable!=null)row.id else row.id+"#v"+row.revision
            dao.saveCanonical(StoredCanonicalEntity(id,anchor,event.type.name,reusable?.createdAt?:Instant.now().toEpochMilli(),
                row.cipherPayload,state.state.name,state.revision,encode(state)))
            val previousLink=dao.candidateLinks(row.id).firstOrNull{it.entityId==id&&it.candidateVersion==row.revision}
            dao.saveLink(StoredEntityLink(previousLink?.id?:UUID.randomUUID().toString(),id,row.id,row.revision,"SAME_AS",if(automatic)"AUTO_APPROVED"else "USER_APPROVED",true,
                Instant.now().toEpochMilli(),encode(EntityLinkEvidence(result,
                    if(automatic)"${AutoCreatePolicy.VERSION}:$rules" else "USER_CONFIRMED_NEW_ENTITY",1.0,false,if(automatic)"AUTO_CREATED" else "USER",state.revision))))
            dao.saveCandidate(row.copy(reviewState="CONFIRMED"))
            dao.appendHistory(StoredReview(UUID.randomUUID().toString(),row.id,if(automatic)"AUTO_CREATED" else "CONFIRMED",Instant.now().toEpochMilli(),row.cipherPayload))
        }
    }
    suspend fun approveLink(linkId:String)=gate.withLock{db.withTransaction{
        bootstrapLocked()
        val row=requireNotNull(dao.link(linkId))
        if(row.active)return@withTransaction
        require(row.reviewState=="PENDING")
        applyLinkLocked(row,true)
    }}
    private suspend fun applyLinkLocked(link:StoredEntityLink,user:Boolean){
        val target=requireNotNull(dao.canonical(link.entityId))
        require(target.state !in setOf("ARCHIVED","MERGED"))
        val proof=evidence(link)
        val candidate=requireNotNull(dao.candidate(link.candidateId))
        require(candidate.revision==link.candidateVersion)
        require(user||(!proof.conflicting&&proof.result.event?.intent==EventIntent.CREATE))
        require(user||proof.expectedRevision==target.revision)
        val old=snapshot(target)
        if(user&&proof.expectedRevision!=target.revision){
            val refreshed=engine.propose(proof.result,listOf(old)).targets.firstOrNull{it.entityId==target.id}
            require(refreshed!=null){"Target changed; review refreshed evidence"}
            // Rebase the proposal, then require a second explicit approval of the changed target.
            mutation(setOf(target.id),"REFRESH_PROPOSAL",setOf(candidate.id)){
                dao.saveLink(link.copy(cipherPayload=encode(proof.copy(matchBasis=refreshed.basis,
                    conflicting=refreshed.conflict,expectedRevision=target.revision))))
            }
            _error.value="目标已变更，匹配依据已刷新，请重新核对后确认"
            return
        }
        require(old.members.none{engine.hardIdentityConflict(it.result,proof.result)}){"Conflicting business identity"}
        val already=dao.candidateLinks(link.candidateId).filter{it.active&&it.entityId!=target.id}
        val movingEntities=already.map{it.entityId}.toSet()
        val affected=movingEntities+target.id
        mutation(affected,when(proof.result.event?.intent){EventIntent.CANCEL->"CANCEL";EventIntent.UPDATE,EventIntent.COMPLETE->"UPDATE";else->if(movingEntities.isEmpty())"ASSOCIATE" else "MERGE"},setOf(candidate.id)){
            for(sourceId in movingEntities){
                val source=requireNotNull(dao.canonical(sourceId))
                dao.allLinks().filter{it.entityId==sourceId&&it.active}.forEach{oldLink->
                    val oldProof=evidence(oldLink)
                    require(old.members.none{engine.hardIdentityConflict(it.result,oldProof.result)})
                    dao.saveLink(oldLink.copy(active=false,reviewState="DETACHED"))
                    val duplicate=dao.candidateLinks(oldLink.candidateId).firstOrNull{it.entityId==target.id&&it.candidateVersion==oldLink.candidateVersion}
                    if(duplicate==null)dao.saveLink(oldLink.copy(id=UUID.randomUUID().toString(),entityId=target.id,
                        reviewState="USER_APPROVED",active=true,cipherPayload=encode(oldProof.copy(reviewedBy="USER"))))
                }
                dao.saveCanonical(source.copy(state="MERGED",revision=source.revision+1,mergedInto=target.id))
            }
            dao.saveLink(link.copy(active=true,reviewState=if(user)"USER_APPROVED" else "AUTO_APPROVED",
                relation=when(proof.result.event?.intent){EventIntent.CANCEL->"CANCELS";EventIntent.UPDATE,EventIntent.COMPLETE->"UPDATES";else->"SAME_AS"},
                cipherPayload=encode(proof.copy(reviewedBy=if(user)"USER" else "EXACT_ID"))))
            dao.candidateLinks(candidate.id).filter{it.id!=link.id&&!it.active&&it.reviewState=="PENDING"}.forEach{
                dao.saveLink(it.copy(reviewState="REJECTED"))
            }
            rebuild(target.id)
            if(user&&candidate.reviewState!="CONFIRMED"){
                dao.saveCandidate(candidate.copy(reviewState="CONFIRMED"))
                dao.appendHistory(StoredReview(UUID.randomUUID().toString(),candidate.id,"CONFIRMED",Instant.now().toEpochMilli(),candidate.cipherPayload))
            }
        }
    }
    suspend fun rejectLink(linkId:String)=gate.withLock{db.withTransaction{
        val row=requireNotNull(dao.link(linkId));if(row.reviewState!="PENDING")return@withTransaction
        mutation(setOf(row.entityId),"REJECT_PROPOSAL",setOf(row.candidateId)){
            dao.saveLink(row.copy(reviewState="REJECTED",active=false))
            val target=requireNotNull(dao.canonical(row.entityId));dao.saveCanonical(target.copy(revision=target.revision+1))
        }
    }}
    internal suspend fun detachCandidateLocked(candidateId:String){
        dao.candidateLinks(candidateId).filter{!it.active&&it.reviewState=="PENDING"}.forEach{
            dao.saveLink(it.copy(reviewState="REJECTED"))
        }
        val active=dao.candidateLinks(candidateId).filter{it.active}
        if(active.isEmpty())return
        mutation(active.map{it.entityId}.toSet(),"DETACH",setOf(candidateId)){
            active.forEach{dao.saveLink(it.copy(active=false,reviewState="DETACHED"))}
            active.map{it.entityId}.distinct().forEach{rebuild(it)}
        }
    }
    suspend fun split(entityId:String,candidateIds:Set<String>)=gate.withLock{db.withTransaction{
        bootstrapLocked()
        val current=requireNotNull(dao.canonical(entityId))
        val links=dao.allLinks().filter{it.entityId==entityId&&it.active}
        val selected=links.filter{it.candidateId in candidateIds}
        require(selected.isNotEmpty()&&selected.size<links.size)
        if(selected.none{evidence(it).result.event?.intent==EventIntent.CREATE}){
            mutation(setOf(entityId),"SPLIT_TO_PENDING",candidateIds){
                selected.forEach{l->
                    dao.saveLink(l.copy(active=false,reviewState="DETACHED"))
                    dao.candidate(l.candidateId)?.let{dao.saveCandidate(it.copy(reviewState="PENDING"))}
                }
                rebuild(entityId)
            }
            return@withTransaction
        }
        val seed=selected.first()
        val original=dao.canonicalFor(seed.candidateId)?.takeIf{it.id!=entityId&&it.state in setOf("ARCHIVED","MERGED")}
        val newId=original?.id?:UUID.randomUUID().toString()
        mutation(setOf(entityId,newId),"SPLIT",candidateIds){
            val state=snapshot(current)
            val result=evidence(seed).result
            dao.saveCanonical(original?.copy(state="ACTIVE",mergedInto=null,revision=original.revision+1)
                ?:StoredCanonicalEntity(newId,seed.candidateId+"#split"+newId,state.type.name,Instant.now().toEpochMilli(),
                    encode(result),revision=0))
            selected.forEach{l->
                dao.saveLink(l.copy(active=false,reviewState="DETACHED"))
                val prior=dao.candidateLinks(l.candidateId).firstOrNull{it.entityId==newId&&it.candidateVersion==l.candidateVersion}
                dao.saveLink(l.copy(id=prior?.id?:UUID.randomUUID().toString(),entityId=newId,reviewState="USER_APPROVED",active=true))
            }
            rebuild(entityId);rebuild(newId)
        }
    }}
    suspend fun rollbackLatest(entityId:String)=gate.withLock{db.withTransaction{
        val latest=dao.entityHistory(entityId).firstOrNull{!it.rolledBack&&it.action!="ROLLBACK"}?:return@withTransaction
        val journal=decode(latest.cipherPayload,FusionJournal::class.java)
        journal.after.entities.forEach{after->require(dao.canonical(after.id)?.revision==after.revision){"Later entity change blocks rollback"}}
        journal.after.candidates.forEach{after->
            val current=requireNotNull(dao.candidate(after.id))
            require(current.revision==after.revision&&current.cipherPayload.contentEquals(after.cipherPayload)){"Later correction blocks rollback"}
        }
        val ids=journal.after.entities.map{it.id}.toSet()
        journal.after.preferences?.forEach{after->
            require(db.reminders().setting(after.id)?.cipherPayload?.contentEquals(after.cipherPayload)==true){"Later reminder preference change blocks rollback"}
        }
        mutation(ids,"ROLLBACK",journal.before.candidates.map{it.id}.toSet()){
            journal.before.entities.forEach{before->
                val current=requireNotNull(dao.canonical(before.id))
                val state=snapshot(before).copy(revision=current.revision+1,state=CanonicalState.valueOf(before.state))
                dao.saveCanonical(before.copy(revision=state.revision,fusionPayload=encode(state)))
            }
            journal.after.entities.filter{a->journal.before.entities.none{it.id==a.id}}.forEach{new->
                dao.saveCanonical(new.copy(state="ARCHIVED",revision=new.revision+1,mergedInto=null))
            }
            val beforeLinks=journal.before.links.associateBy{it.id}
            dao.allLinks().filter{it.id in journal.after.links.map{l->l.id}}.forEach{now->
                dao.saveLink(beforeLinks[now.id]?:now.copy(active=false,reviewState="DETACHED"))
            }
            journal.before.links.forEach{dao.saveLink(it)}
            journal.before.candidates.forEach{before->
                dao.saveCandidate(before)
                dao.appendHistory(StoredReview(UUID.randomUUID().toString(),before.id,"FUSION_ROLLBACK",Instant.now().toEpochMilli(),before.cipherPayload))
            }
            journal.after.relations.filter{a->journal.before.relations.none{it.id==a.id}}.forEach{dao.saveRelation(it.copy(active=false))}
            journal.before.relations.forEach{dao.saveRelation(it)}
            journal.before.preferences?.let{previous->
                ids.forEach{id->db.reminders().removeSetting("event:$id")}
                previous.forEach{db.reminders().saveSetting(it)}
            }
            dao.markRolledBack(latest.operationId)
        }
    }}
    suspend fun history(entityId:String)=dao.entityHistory(entityId)
    /** A bounded view of already observed structured evidence, never a chat-history fetch. */
    suspend fun semanticContext(explicitTargetId:String?=null):List<CanonicalEntity> {
        val recent=dao.allCanonical().sortedByDescending{it.createdAt}.take(200)
        val selected=explicitTargetId?.let{dao.canonical(it)}
        return (recent+listOfNotNull(selected)).distinctBy{it.id}.map(::snapshot)
    }
    suspend fun applySemanticAction(candidateId:String,targetId:String?,expectedRevision:Int?,automatic:Boolean=false,
        admission:ActionAdmission=ActionAdmission(false,"MANUAL_REVIEW"),valid:()->Boolean={true}):String=gate.withLock{db.withTransaction{
        require(valid()){ "Source no longer authorized" }
        val candidate=requireNotNull(dao.candidate(candidateId));val original=ResultCodec.decode(protector.decrypt(candidate.cipherPayload))
        val s=requireNotNull(original.semantic)
        require(!automatic||admission.allowed)
        require(!automatic||original.sourceKind==SourceKind.DEBUG_FIXTURE||s.action in ActionSafetyPolicy.releaseValidatedActions)
        require(s.flags.isNullOrEmpty()){ "Conditional, quoted or negated action requires explicit editing" }
        dao.candidateLinks(candidateId).firstOrNull{it.active}?.let{return@withTransaction it.entityId}
        val create=s.action in setOf(SemanticAction.CREATE_TASK,SemanticAction.CREATE_MEETING)
        require(create||s.action in setOf(SemanticAction.UPDATE_TIME,SemanticAction.UPDATE_FIELDS,SemanticAction.CANCEL,SemanticAction.RESTORE,SemanticAction.COMPLETE))
        val row=if(create)null else requireNotNull(targetId?.let{dao.canonical(it)})
        val old=row?.let(::snapshot)
        if(old!=null){
            require(old.revision==expectedRevision){"Target changed; review again"}
            require(old.state!=CanonicalState.MERGED)
            val chosen=s.targets.orEmpty().singleOrNull{it.entityId==old.id}
            require(chosen!=null&&chosen.revision==old.revision){"Target must come from the independently resolved list"}
            if(automatic)require(chosen.reliable&&s.targets.orEmpty().size==1)
            val lastAt=old.members.maxOfOrNull{it.result.businessTime?:it.result.originalMessageTime}
            require(lastAt==null||original.originalMessageTime>=lastAt){"Out-of-order action cannot overwrite newer evidence"}
        }
        val id=old?.id?:UUID.randomUUID().toString();val now=Instant.now()
        var state=CanonicalState.ACTIVE
        var event=old?.event?:RecognizedEvent(if(s.action==SemanticAction.CREATE_TASK)EntityType.TASK else EntityType.MEETING,
            EventIntent.CREATE,requireNotNull(s.objectText?.takeIf{it.isNotBlank()}),
            task=if(s.action==SemanticAction.CREATE_TASK)TaskFields()else null,meeting=if(s.action==SemanticAction.CREATE_MEETING)MeetingFields()else null,requiresConfirmation=false)
        if(!create&&s.action!=SemanticAction.RESTORE)require(old!!.state==CanonicalState.ACTIVE&&old.event.intent!=EventIntent.COMPLETE)
        when(s.action){
            SemanticAction.CREATE_TASK,SemanticAction.CREATE_MEETING,SemanticAction.UPDATE_TIME->{
                val expression=s.timeExpression
                val oldTime=event.task?.deadline?:event.meeting?.scheduledTime
                val contextualAnchor=if(!create&&expression!=null&&!Regex("年|月|日|今天|明天|后天|周|星期|分钟后|小时后").containsMatchIn(expression))
                    oldTime?.date?.atStartOfDay(ZoneId.of(oldTime.timezone))?.toInstant()?:original.originalMessageTime else original.originalMessageTime
                val parsed=expression?.let{ChineseTimeParser.parse(it,contextualAnchor,original.timezone)}
                val time=if(!create&&parsed?.precision==TimePrecision.TIME_ONLY&&oldTime?.date!=null&&parsed.time!=null){
                    val day=requireNotNull(oldTime.date);val clock=requireNotNull(parsed.time);val zone=ZoneId.of(oldTime.timezone)
                    val local=day.atTime(clock);val offsets=zone.rules.getValidOffsets(local);require(offsets.size==1)
                    parsed.copy(date=day,timezone=zone.id,precision=TimePrecision.EXACT,instant=local.toInstant(offsets.single()))
                }else parsed
                if(!create)require(time?.precision==TimePrecision.EXACT&&time.instant!=null){"Exact revised time required"}
                if(automatic)require(time?.instant?.let{it>now}==true)
                if(!create&&event.schedule?.end!=null)require(event.schedule?.end?.instant?.let{it>requireNotNull(time?.instant)}==true){"Edit the complete event to reconcile its end"}
                event=event.copy(task=event.task?.copy(deadline=time),meeting=event.meeting?.copy(scheduledTime=time),
                    schedule=event.schedule?.copy(historical=time?.instant?.let{it<now}==true))
            }
            SemanticAction.UPDATE_FIELDS->{
                require(!s.materials.isNullOrEmpty()||!s.location.isNullOrBlank())
                val materials=(event.task?.materials.orEmpty()+s.materials.orEmpty()).distinct().take(16)
                event=event.copy(task=event.task?.copy(materials=materials),meeting=event.meeting?.copy(location=s.location?:event.meeting?.location),
                    schedule=(event.schedule?:ScheduleDetails(if(event.type==EntityType.TASK)ManualCategory.TASK else ManualCategory.MEETING)).copy(materials=(listOfNotNull(event.schedule?.materials)+s.materials.orEmpty()).distinct().joinToString("、"),location=s.location?:event.schedule?.location))
            }
            SemanticAction.CANCEL->{state=CanonicalState.CANCELLED;event=event.copy(intent=EventIntent.CANCEL)}
            SemanticAction.COMPLETE->event=event.copy(intent=EventIntent.COMPLETE)
            SemanticAction.RESTORE->{
                require(old?.state==CanonicalState.CANCELLED||old?.state==CanonicalState.ARCHIVED)
                val cancellation=dao.entityHistory(id).firstOrNull{!it.rolledBack&&it.action in setOf("SEMANTIC_CANCEL","MANUAL_REVOKED","AUTO_CREATE_REVOKED")}
                    ?:error("No unique reversible cancellation")
                val journal=decode(cancellation.cipherPayload,FusionJournal::class.java)
                val before=journal.before.entities.single{it.id==id};val recovered=snapshot(before)
                require(recovered.state==CanonicalState.ACTIVE);event=recovered.event;state=recovered.state
            }
            else->Unit
        }
        event=event.copy(requiresConfirmation=false)
        val applied=original.copy(event=event,classification=Classification.valueOf(event.type.name),businessTime=original.originalMessageTime,
            parserVersion="semantic-action-reviewed-1",evidence=listOf(Evidence("action",s.action.name),Evidence("source","用户审核 / 动作级策略批准")))
        mutation(setOf(id),"SEMANTIC_${s.action.name}",setOf(candidateId)){
            val entity=CanonicalEntity(id,event.type,state,event,old?.members.orEmpty()+FusionMember(candidateId,applied,now),(old?.revision?:0)+1)
            dao.saveCanonical(StoredCanonicalEntity(id,row?.candidateId?:candidateId,event.type.name,row?.createdAt?:now.toEpochMilli(),
                row?.cipherPayload?:encode(applied),state.name,entity.revision,encode(entity)))
            dao.saveLink(StoredEntityLink(UUID.randomUUID().toString(),id,candidateId,candidate.revision,if(create)"SAME_AS"else "UPDATES",
                if(automatic)"AUTO_APPROVED"else "USER_APPROVED",true,now.toEpochMilli(),encode(EntityLinkEvidence(applied,"SEMANTIC_ACTION:${s.action}",s.score,false,
                    if(automatic)"AUTO_ACTION"else "USER_ACTION",old?.revision?:0,state))))
            dao.saveCandidate(candidate.copy(reviewState="CONFIRMED"))
            dao.appendHistory(StoredReview(UUID.randomUUID().toString(),candidateId,"SEMANTIC_${s.action}",now.toEpochMilli(),encode(applied)))
            require(valid()){ "Source no longer authorized" }
        };id
    }}
    /** Explicit user submissions only. Batch, preference and evidence commit in one existing Room transaction. */
    suspend fun saveManualBatch(drafts:List<ManualEventDraft>):List<String> = gate.withLock { db.withTransaction {
        require(drafts.size in 1..100 && drafts.map{it.token}.distinct().size==drafts.size)
        val now=Instant.now()
        val checked=drafts.map{draft->draft to requireNotNull(EventDraftValidator.validate(draft,now).event){"Invalid draft"}}
        checked.map { (draft,validated) ->
            require(draft.token.matches(Regex("[a-zA-Z0-9-]{1,80}")))
            val candidateId="manual:${draft.token}"
            // A retried click or interrupted response cannot duplicate a committed operation.
            val existing=dao.candidateLinks(candidateId).firstOrNull{it.active}
            if(existing!=null)return@map existing.entityId
            val before=draft.entityId?.let{requireNotNull(dao.canonical(it))}
            val old=before?.let(::snapshot)
            if(old!=null){require(old.state==CanonicalState.ACTIVE);require(old.revision==draft.expectedRevision){"Event changed"}}
            val id=old?.id?:UUID.randomUUID().toString()
            // Type changes of an existing canonical event require a new explicit item; preserve legacy fusion invariants.
            require(old==null||old.type==validated.type){"Existing event type cannot change"}
            val event=validated.copy(intent=if(old?.event?.intent==EventIntent.COMPLETE)EventIntent.COMPLETE else EventIntent.CREATE)
            val result=RecognitionResult(parserVersion="manual-event-1",observationId=candidateId,sourceMessageId=candidateId,
                sourcePackage=if(draft.source==SourceKind.IMAGE_IMPORT)"local.image" else "local.manual",sourceKind=draft.source,
                originalMessageTime=now,receivedAt=now,timezone=draft.timezone,timeBasis=SourceTimeBasis.USER_PROVIDED_TIME,
                classification=Classification.valueOf(event.type.name),event=event,businessTime=now,
                evidence=listOf(Evidence("source",if(draft.source==SourceKind.IMAGE_IMPORT)"来自用户导入图片，已人工校对"else "用户手动创建 / 编辑")),
                externalIds=draft.imageDigest?.let{mapOf("imageDigest" to it)})
            mutation(setOf(id),if(old==null)"MANUAL_CREATED" else "MANUAL_EDITED",setOf(candidateId)) {
                val cipher=encode(result)
                dao.saveObservation(StoredObservation(candidateId,result.sourcePackage,draft.source.name,now.toEpochMilli(),now.toEpochMilli(),draft.timezone,0,"USER_ACTION"))
                dao.saveCandidate(StoredCandidate(candidateId,candidateId,draft.source.name,result.classification.name,"CONFIRMED",now.toEpochMilli(),cipher))
                dao.appendHistory(StoredReview(UUID.randomUUID().toString(),candidateId,"MANUAL_CONFIRMED",now.toEpochMilli(),cipher))
                val member=FusionMember(candidateId,result,now)
                val state=CanonicalEntity(id,event.type,CanonicalState.ACTIVE,event,old?.members.orEmpty()+member,(old?.revision?:0)+1)
                dao.saveCanonical(StoredCanonicalEntity(id,before?.candidateId?:candidateId,event.type.name,before?.createdAt?:now.toEpochMilli(),
                    before?.cipherPayload?:cipher,state.state.name,state.revision,encode(state)))
                dao.saveLink(StoredEntityLink(UUID.randomUUID().toString(),id,candidateId,0,if(old==null)"SAME_AS"else "UPDATES","USER_APPROVED",true,
                    now.toEpochMilli(),encode(EntityLinkEvidence(result,"EXPLICIT_MANUAL_EVENT",1.0,false,"MANUAL",old?.revision?:0))))
                db.reminders().saveSetting(StoredReminderSetting("event:$id",encode(EventReminderPreference(draft.reminderEnabled,draft.leadMinutes.toInt()))))
            }
            id
        }
    }}
    suspend fun archiveManual(entityId:String)=gate.withLock { db.withTransaction {
        val row=requireNotNull(dao.canonical(entityId))
        require(dao.allLinks().any{it.entityId==entityId&&evidence(it).reviewedBy=="MANUAL"})
        if(row.state=="ARCHIVED")return@withTransaction
        mutation(setOf(entityId),"MANUAL_REVOKED",emptySet()){dao.saveCanonical(row.copy(state="ARCHIVED",revision=row.revision+1))}
    }}
    suspend fun revokeAutoCreation(entityId:String)=gate.withLock{db.withTransaction{
        val row=requireNotNull(dao.canonical(entityId))
        require(dao.allLinks().any{it.entityId==entityId&&evidence(it).reviewedBy=="AUTO_CREATED"})
        if(row.state=="ARCHIVED")return@withTransaction
        mutation(setOf(entityId),"AUTO_CREATE_REVOKED",emptySet()){
            dao.saveCanonical(row.copy(state="ARCHIVED",revision=row.revision+1))
        }
    }}
    /** "不做了": hides any confirmed event. Everything stays in the journal and can be brought back. */
    suspend fun drop(entityId:String)=gate.withLock{db.withTransaction{
        val row=requireNotNull(dao.canonical(entityId))
        if(row.state=="ARCHIVED")return@withTransaction
        require(row.state in setOf("ACTIVE","CONFLICT"))
        mutation(setOf(entityId),"USER_DROPPED",emptySet()){dao.saveCanonical(row.copy(state="ARCHIVED",revision=row.revision+1))}
    }}
    /** Local approved time edit adds evidence; original extraction and every association remain immutable. */
    suspend fun editTime(entityId:String,time:TemporalField,moveEnd:Boolean=false)=gate.withLock{db.withTransaction{editTimeLocked(entityId,time,moveEnd)}}
    private suspend fun editTimeLocked(entityId:String,time:TemporalField,moveEnd:Boolean) {
        val row=requireNotNull(dao.canonical(entityId));val old=snapshot(row)
        require(old.state==CanonicalState.ACTIVE&&old.type in setOf(EntityType.TASK,EntityType.MEETING))
        // A task that only had a date may move to another date without being given a clock time.
        val dateOnly=moveEnd&&time.precision==TimePrecision.DATE_ONLY&&time.date!=null&&time.time==null&&time.instant==null
        require(dateOnly||time.precision==TimePrecision.EXACT&&time.instant!=null)
        val zone=java.time.ZoneId.of(time.timezone)
        time.instant?.atZone(zone)?.let{target->require(target.toLocalDate()==time.date&&target.toLocalTime()==time.time)}
        val oldStart=(old.event.task?.deadline?:old.event.meeting?.scheduledTime)?.instant;val oldEnd=old.event.schedule?.end
        val end=if(!moveEnd)oldEnd else if(oldEnd?.instant!=null&&oldStart!=null&&time.instant!=null){
            val endZone=java.time.ZoneId.of(oldEnd.timezone);val moved=requireNotNull(time.instant).plus(java.time.Duration.between(oldStart,oldEnd.instant)).atZone(endZone)
            oldEnd.copy(date=moved.toLocalDate(),time=moved.toLocalTime(),instant=moved.toInstant(),originalExpression=null)
        }else null
        val id=UUID.randomUUID().toString();val now=Instant.now()
        val event=old.event.copy(intent=EventIntent.UPDATE,requiresConfirmation=false,
            task=old.event.task?.copy(deadline=time),meeting=old.event.meeting?.copy(scheduledTime=time),
            schedule=old.event.schedule?.copy(historical=time.instant?.let{it<now}?:(requireNotNull(time.date)<now.atZone(zone).toLocalDate()),end=end))
        end?.instant?.let{require(time.instant?.let{start->it>start}==true){"Edit the complete event to change its end time"}}
        val result=old.members.first().result.copy(observationId=id,sourceMessageId=id,sourcePackage="local.user",
            originalMessageTime=now,receivedAt=now,classification=Classification.UPDATE,event=event,businessTime=now,
            parserVersion="manual-time-edit",evidence=listOf(Evidence("time","用户修改时间")))
        mutation(setOf(entityId),"USER_TIME_EDITED",setOf(id)){
            val cipher=encode(result)
            dao.saveObservation(StoredObservation(id,"local.user",result.sourceKind.name,now.toEpochMilli(),now.toEpochMilli(),time.timezone,0,"USER_ACTION"))
            dao.saveCandidate(StoredCandidate(id,id,result.sourceKind.name,"UPDATE","CONFIRMED",now.toEpochMilli(),cipher))
            dao.appendHistory(StoredReview(UUID.randomUUID().toString(),id,"USER_TIME_EDITED",now.toEpochMilli(),cipher))
            dao.saveLink(StoredEntityLink(UUID.randomUUID().toString(),entityId,id,0,"UPDATES","USER_APPROVED",true,now.toEpochMilli(),
                encode(EntityLinkEvidence(result,"EXPLICIT_USER_TIME_EDIT",1.0,false,"USER",old.revision))))
            rebuild(entityId)
        }
    }
    /** Explicit local user action, recorded as approved evidence and reversible through the existing journal. */
    suspend fun markDone(entityId:String)=gate.withLock{db.withTransaction{
        bootstrapLocked()
        val row=requireNotNull(dao.canonical(entityId));val old=snapshot(row)
        require(old.state==CanonicalState.ACTIVE)
        require(old.type in setOf(EntityType.TASK,EntityType.MEETING,EntityType.PARCEL))
        if(old.event.intent==EventIntent.COMPLETE || old.event.parcel?.status==LogisticsStatus.COLLECTED)return@withTransaction
        val id=UUID.randomUUID().toString();val now=Instant.now()
        val event=old.event.copy(intent=if(old.type in setOf(EntityType.TASK,EntityType.MEETING))EventIntent.COMPLETE else EventIntent.UPDATE,
            parcel=old.event.parcel?.copy(status=LogisticsStatus.COLLECTED),requiresConfirmation=false)
        val result=old.members.first().result.copy(observationId=id,sourceMessageId=id,sourcePackage="local.user",
            originalMessageTime=now,receivedAt=now,classification=Classification.UPDATE,event=event,
            businessTime=now,parserVersion="manual-completion",evidence=listOf(Evidence("completion","用户明确标记完成 / 已取件")))
        mutation(setOf(entityId),"USER_COMPLETED",setOf(id)){
            dao.saveObservation(StoredObservation(id,"local.user",result.sourceKind.name,now.toEpochMilli(),now.toEpochMilli(),result.timezone,0,"USER_ACTION"))
            val cipher=encode(result)
            dao.saveCandidate(StoredCandidate(id,id,result.sourceKind.name,Classification.UPDATE.name,"CONFIRMED",now.toEpochMilli(),cipher))
            dao.appendHistory(StoredReview(UUID.randomUUID().toString(),id,"USER_COMPLETED",now.toEpochMilli(),cipher))
            dao.saveLink(StoredEntityLink(UUID.randomUUID().toString(),entityId,id,0,"UPDATES","USER_APPROVED",true,now.toEpochMilli(),
                encode(EntityLinkEvidence(result,"EXPLICIT_USER_COMPLETION",1.0,false,"USER",old.revision))))
            rebuild(entityId)
        }
    }}
    private suspend fun rebuild(id:String){
        val row=requireNotNull(dao.canonical(id))
        val links=dao.allLinks().filter{it.entityId==id&&it.active}
        if(links.isEmpty()){dao.saveCanonical(row.copy(state="ARCHIVED",revision=row.revision+1));return}
        val members=links.map{l->val e=evidence(l);FusionMember(l.candidateId,e.result,Instant.ofEpochMilli(l.createdAt),
            e.conflicting&&l.reviewState=="USER_APPROVED",
            e.matchBasis=="EXPLICIT_USER_COMPLETION"&&l.reviewState=="USER_APPROVED")}
        var state=EntityProjector.project(id,EntityType.valueOf(row.type),members,row.revision+1)
        // Full user edits can deliberately clear fields. Preserve that approved snapshot during later rebuilding.
        links.filter{it.reviewState=="USER_APPROVED"&&evidence(it).matchBasis=="EXPLICIT_MANUAL_EVENT"}.lastOrNull()?.let{manual->
            val edited=requireNotNull(evidence(manual).result.event)
            state=state.copy(event=edited.copy(intent=if(state.event.intent==EventIntent.COMPLETE)EventIntent.COMPLETE else edited.intent))
        }
        val latestFull=links.lastOrNull{evidence(it).approvedState!=null||evidence(it).matchBasis=="EXPLICIT_MANUAL_EVENT"}
        if(latestFull!=null&&evidence(latestFull).approvedState!=null){
            val proof=evidence(latestFull)
            state=state.copy(event=requireNotNull(proof.result.event),state=requireNotNull(proof.approvedState))
        }
        val lastTimeLink=links.filter{evidence(it).matchBasis=="EXPLICIT_USER_TIME_EDIT"||evidence(it).result.event?.let{event->event.task?.deadline?.instant!=null||event.meeting?.scheduledTime?.instant!=null}==true}
            .maxByOrNull{it.createdAt}
        if(lastTimeLink!=null&&evidence(lastTimeLink).matchBasis=="EXPLICIT_USER_TIME_EDIT"&&lastTimeLink.reviewState=="USER_APPROVED"){
            val edited=evidence(lastTimeLink).result.event!!
            state=state.copy(event=state.event.copy(task=state.event.task?.copy(deadline=edited.task?.deadline),
                meeting=state.event.meeting?.copy(scheduledTime=edited.meeting?.scheduledTime),schedule=edited.schedule?:state.event.schedule))
        }
        if(state.type==EntityType.MEETING&&links.any{it.reviewState=="USER_APPROVED"&&evidence(it).matchBasis=="EXPLICIT_USER_COMPLETION"})
            state=state.copy(event=state.event.copy(intent=EventIntent.COMPLETE))
        dao.saveCanonical(row.copy(state=state.state.name,revision=state.revision,fusionPayload=encode(state),mergedInto=null))
    }
    private suspend fun capture(ids:Set<String>,extra:Set<String>):FusionDbSnapshot{
        val rows=dao.allCanonical().filter{it.id in ids}
        val links=dao.allLinks().filter{it.entityId in ids}
        val candidates=(links.map{it.candidateId}+extra).distinct().mapNotNull{dao.candidate(it)}
        return FusionDbSnapshot(rows,links,dao.allRelations().filter{it.orderId in ids||it.parcelId in ids},candidates,
            ids.mapNotNull{db.reminders().setting("event:$it")})
    }
    private suspend fun mutation(ids:Set<String>,action:String,extra:Set<String>,body:suspend ()->Unit){
        val before=capture(ids,extra);body();refreshOrderRelations()
        val after=capture(ids,extra)
        val operation=UUID.randomUUID().toString();val journal=encode(FusionJournal(before,after));val now=Instant.now().toEpochMilli()
        after.entities.forEach{row->dao.appendEntityHistory(StoredEntityHistory(UUID.randomUUID().toString(),operation,row.id,action,
            before.entities.firstOrNull{it.id==row.id}?.revision?:-1,row.revision,now,false,journal))}
    }
    private suspend fun refreshOrderRelations(){
        val all=activeEntities()
        val desired=mutableSetOf<Pair<String,String>>()
        all.filter{it.type==EntityType.PARCEL}.forEach{parcel->
            parcel.event.parcel?.orderReferences.orEmpty().forEach reference@{ref->
                if(ref.platform==null)return@reference
                val matches=all.filter{order->order.type==EntityType.ORDER&&order.event.order?.orderNumber==ref.number&&
                    order.members.first().result.sourceKind==parcel.members.first().result.sourceKind&&
                    order.members.any{it.result.externalIds.orEmpty()["orderPlatform"]==ref.platform}}
                if(matches.size==1)desired+=matches.single().id to parcel.id
            }
        }
        val existing=dao.allRelations()
        existing.filter{it.active&&(it.orderId to it.parcelId) !in desired}.forEach{dao.saveRelation(it.copy(active=false))}
        desired.forEach{(order,parcel)->
            val old=existing.firstOrNull{it.orderId==order&&it.parcelId==parcel}
            dao.saveRelation(StoredEntityRelation(old?.id?:UUID.randomUUID().toString(),order,parcel,true,
                "EXPLICIT_ORDER_REFERENCE",encode(mapOf("orderId" to order,"parcelId" to parcel))))
        }
    }
}
