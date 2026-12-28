package ai.tasksense.core.fusion

import ai.tasksense.core.recognition.*
import java.net.URI
import java.util.Locale

/** Similarity retrieves candidates only. No semantic score enables a strong merge. */
class FusionEngine(private val recall:CandidateSimilarity=LocalSemanticSimilarity()) {
    fun propose(incoming:RecognitionResult,entities:List<CanonicalEntity>):FusionProposal {
        val event=incoming.event?:return FusionProposal(MatchDecision.NEW,LinkRelation.POSSIBLE_MATCH,emptyList())
        val relation=when(event.intent){EventIntent.CANCEL->LinkRelation.CANCELS
            EventIntent.UPDATE,EventIntent.COMPLETE->LinkRelation.UPDATES;else->LinkRelation.SAME_AS}
        val targets=entities.filter{it.type==event.type && it.state !in setOf(CanonicalState.ARCHIVED,CanonicalState.MERGED)}
            .mapNotNull{match(incoming,it)}
            .sortedWith(compareByDescending<MatchTarget>{it.reliableIdentity&&!it.conflict}.thenByDescending{it.score}.thenBy{it.entityId})
        if(targets.isEmpty())return FusionProposal(if(event.intent!=EventIntent.CREATE)MatchDecision.REVIEW else MatchDecision.NEW,relation,emptyList())
        val exact=targets.filter{it.reliableIdentity&&!it.conflict}
        val selected=if(exact.isNotEmpty())exact else targets
        val decision=when {
            event.intent!=EventIntent.CREATE && selected.size>1->MatchDecision.AMBIGUOUS
            event.intent!=EventIntent.CREATE->MatchDecision.REVIEW
            exact.size==1->MatchDecision.STRONG
            exact.size>1->MatchDecision.AMBIGUOUS
            else->MatchDecision.POSSIBLE
        }
        return FusionProposal(decision,if(decision==MatchDecision.POSSIBLE)LinkRelation.POSSIBLE_MATCH else relation,selected)
    }
    private fun match(input:RecognitionResult,entity:CanonicalEntity):MatchTarget? {
        if(entity.members.any{it.result.sourceKind!=input.sourceKind})return null
        if(entity.members.any{it.result.observationId==input.observationId})
            return MatchTarget(entity.id,"SAME_OBSERVATION",1.0,true,false,false)
        val a=input.event?:return null
        val b=entity.event
        val known=entity.members.map{it.result}
        val reference=input.externalIds.orEmpty()["referencesObservation"]
        if(reference!=null && known.any{it.observationId==reference}&&known.none{hardIdentityConflict(it,input)})
            return MatchTarget(entity.id,"EXPLICIT_OBSERVATION_REFERENCE",1.0,true)
        when(a.type){
            EntityType.PARCEL->{
                val p=a.parcel?:return null;val q=b.parcel?:return null
                val pc=carrier(p.carrier);val qc=carrier(q.carrier)
                val pn=tracking(p.trackingNumber);val qn=tracking(q.trackingNumber)
                if(pn!=null&&qn!=null){
                    if(pn!=qn || (pc!=null&&qc!=null&&pc!=qc))return null
                    if(pc!=null&&pc==qc){
                        val last=entity.timeline.maxByOrNull{it.businessAt}
                        val at=input.businessTime?:input.originalMessageTime
                        val conflict=last!=null&&p.status!=LogisticsStatus.UNKNOWN&&
                            ((at==last.businessAt&&last.status!=p.status) ||
                             (at>last.businessAt&&rank(p.status)<rank(last.status)) )
                        return MatchTarget(entity.id,"CARRIER_AND_FULL_TRACKING",1.0,true,conflict,conflict)
                    }
                    return MatchTarget(entity.id,"FULL_TRACKING_MISSING_CARRIER",0.8,conflict=false)
                }
                val tail=p.trackingTail?:pn?.takeLast(4)
                val other=q.trackingTail?:qn?.takeLast(4)
                if(tail!=null&&tail==other && (pc==null||qc==null||pc==qc))
                    return MatchTarget(entity.id,"TAIL_ONLY_REQUIRES_REVIEW",0.65)
            }
            EntityType.MEETING->{
                val key=meetingKey(input)
                val same=known.any{meetingKey(it)==key && key!=null}
                if(same){
                    val ad=a.meeting?.scheduledTime?.date;val bd=b.meeting?.scheduledTime?.date
                    val owner=a.meeting?.organizer;val other=b.meeting?.organizer
                    val ta=a.meeting?.scheduledTime?.instant;val tb=b.meeting?.scheduledTime?.instant
                    val conflict=(a.intent==EventIntent.CREATE&&ad!=null&&bd!=null&&ad!=bd) ||
                        (a.intent==EventIntent.CREATE&&ta!=null&&tb!=null&&ta!=tb) ||
                        (owner!=null&&other!=null&&normal(owner)!=normal(other))
                    return MatchTarget(entity.id,"MEETING_BUSINESS_ID",1.0,true,conflict,true)
                }
                if(key!=null&&known.any{meetingKey(it)!=null})return null
                val score=recall.score(a.title,b.title)
                val ta=a.meeting?.scheduledTime?.instant;val tb=b.meeting?.scheduledTime?.instant
                if(a.intent==EventIntent.CREATE&&ta!=null&&tb!=null&&ta!=tb)return null
                val owner=a.meeting?.organizer;val other=b.meeting?.organizer
                if(owner!=null&&other!=null&&normal(owner)!=normal(other))return null
                if(score>=0.45)return MatchTarget(entity.id,
                    if(ta!=null&&ta==tb&&owner!=null&&owner==other)"MEETING_STRUCTURED_FIELDS_REVIEW" else "LOCAL_SEMANTIC_RECALL_ONLY",score)
            }
            EntityType.TASK->{
                val id=input.externalIds.orEmpty()["taskId"]?.takeIf{validId(it)}
                val matches=id!=null&&known.any{it.externalIds.orEmpty()["taskId"]==id}
                val owner=a.task?.responsibleParty;val other=b.task?.responsibleParty
                val conversation=input.externalIds.orEmpty()["conversationId"]
                val previous=known.mapNotNull{it.externalIds.orEmpty()["conversationId"]}.toSet()
                if(matches){
                    val ta=a.task?.deadline?.instant;val tb=b.task?.deadline?.instant
                    val conflict=(owner!=null&&other!=null&&normal(owner)!=normal(other)) ||
                        (a.intent==EventIntent.CREATE&&ta!=null&&tb!=null&&ta!=tb) ||
                        (conversation!=null&&previous.isNotEmpty()&&conversation !in previous)
                    return MatchTarget(entity.id,"TASK_BUSINESS_ID",1.0,true,conflict,true)
                }
                if(id!=null&&known.any{it.externalIds.orEmpty()["taskId"]!=null})return null
                if(owner!=null&&other!=null&&normal(owner)!=normal(other))return null
                if(conversation!=null&&previous.isNotEmpty()&&conversation !in previous)return null
                val ta=a.task?.deadline?.instant;val tb=b.task?.deadline?.instant
                if(a.intent==EventIntent.CREATE&&ta!=null&&tb!=null&&ta!=tb)return null
                val score=recall.score(a.title,b.title)
                if(score>=0.45)return MatchTarget(entity.id,
                    if(owner!=null&&owner==other&&ta!=null&&ta==tb)"TASK_FIELDS_REVIEW" else "LOCAL_SEMANTIC_RECALL_ONLY",score)
            }
            EntityType.ORDER->{
                val p=a.order?.orderNumber;val q=b.order?.orderNumber
                if(p!=null&&q!=null&&p!=q)return null
                val platform=input.externalIds.orEmpty()["orderPlatform"]?:input.sourcePackage
                val same=p!=null&&validId(p)&&known.any{it.event?.order?.orderNumber==p&&
                    (it.externalIds.orEmpty()["orderPlatform"]?:it.sourcePackage)==platform}
                if(same)return MatchTarget(entity.id,"PLATFORM_AND_ORDER_ID",1.0,true)
                if(p!=null&&q!=null)return null
                val score=recall.score(a.title,b.title)
                if(score>=0.6)return MatchTarget(entity.id,"ORDER_TITLE_RECALL_ONLY",score)
            }
        }
        if(known.any{it.sourcePackage==input.sourcePackage&&it.sourceMessageId==input.sourceMessageId})
            return MatchTarget(entity.id,"SAME_NOTIFICATION_FAMILY_REVIEW",0.6)
        return null
    }
    fun hardIdentityConflict(a:RecognitionResult,b:RecognitionResult):Boolean {
        val x=a.event?:return true;val y=b.event?:return true
        if(x.type!=y.type || a.sourceKind!=b.sourceKind)return true
        if(x.type==EntityType.PARCEL){
            val n=tracking(x.parcel?.trackingNumber);val m=tracking(y.parcel?.trackingNumber)
            val c=carrier(x.parcel?.carrier);val d=carrier(y.parcel?.carrier)
            return (n!=null&&m!=null&&n!=m)||(c!=null&&d!=null&&c!=d)
        }
        if(x.type==EntityType.ORDER&&x.order?.orderNumber!=null&&y.order?.orderNumber!=null&&
            (a.externalIds.orEmpty()["orderPlatform"]?:a.sourcePackage)!=(b.externalIds.orEmpty()["orderPlatform"]?:b.sourcePackage))return true
        val key=when(x.type){EntityType.MEETING->meetingKey(a);EntityType.TASK->a.externalIds.orEmpty()["taskId"]
            EntityType.ORDER->x.order?.orderNumber;EntityType.PARCEL->null}
        val other=when(y.type){EntityType.MEETING->meetingKey(b);EntityType.TASK->b.externalIds.orEmpty()["taskId"]
            EntityType.ORDER->y.order?.orderNumber;else->null}
        return key!=null&&other!=null&&key!=other
    }
    companion object{
        fun carrier(value:String?):String?=when(value?.trim()?.uppercase(Locale.ROOT)){
            "顺丰","顺丰快递","顺丰速运","SF","SFEXPRESS"->"SF"
            "中通","中通快递","ZTO"->"ZTO";"圆通","圆通速递","YTO"->"YTO"
            "韵达","YD"->"YD";"申通","STO"->"STO";"京东物流","JD"->"JD"
            "EMS","中国邮政"->"EMS";"极兔","J&T"->"JT";"德邦"->"DEPPON"
            "示例快递"->"SYNTHETIC";else->null
        }
        fun tracking(value:String?):String?=value?.trim()?.uppercase(Locale.ROOT)?.takeIf{
            it.matches(Regex("[A-Z0-9]{8,32}"))&&it.count(Char::isDigit)>=8}
        fun validId(value:String)=value.length in 5..180 && value.none(Char::isWhitespace)
        fun meetingKey(result:RecognitionResult):String? {
            val ids=result.externalIds.orEmpty()
            ids["calendarUid"]?.takeIf(::validId)?.let{return "UID:$it"}
            ids["meetingId"]?.takeIf(::validId)?.let{return "MEETING:$it"}
            return ids["meetingLink"]?.let{link->
                runCatching{URI(link)}.getOrNull()?.takeIf{it.scheme=="https"&&it.host!=null&&it.userInfo==null&&it.path.length>3}
                    ?.let{"URL:"+it.host.lowercase()+it.path.trimEnd('/')+(it.query?.let{q->"?$q"}?:"")}
            }
        }
        fun normal(value:String)=value.lowercase(Locale.ROOT).replace(Regex("[\\s，。:：-]"),"")
        fun similarity(a:String,b:String):Double{
            val x=normal(a);val y=normal(b)
            if(x.isBlank()||y.isBlank())return 0.0
            if(x==y)return 1.0
            val left=x.windowed(2).toSet();val right=y.windowed(2).toSet()
            if(left.isEmpty()||right.isEmpty())return 0.0
            return left.intersect(right).size.toDouble()/left.union(right).size
        }
        fun rank(status:LogisticsStatus)=when(status){
            LogisticsStatus.UNKNOWN->0;LogisticsStatus.SHIPPED->1;LogisticsStatus.IN_TRANSIT->2
            LogisticsStatus.OUT_FOR_DELIVERY->3;LogisticsStatus.AT_STATION->4
            LogisticsStatus.READY_FOR_PICKUP->4;LogisticsStatus.SIGNED->5;LogisticsStatus.COLLECTED->6
        }
    }
}
