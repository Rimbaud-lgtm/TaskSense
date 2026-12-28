package ai.tasksense.core.fusion

import ai.tasksense.core.recognition.*

/** Projection is rebuilt from approved immutable evidence; arrival time never chooses parcel state. */
object EntityProjector {
    fun project(id:String,type:EntityType,members:List<FusionMember>,revision:Int):CanonicalEntity {
        require(members.isNotEmpty())
        require(members.all{it.result.event?.type==type})
        val ordered=members.sortedWith(compareBy<FusionMember>{it.result.businessTime?:it.result.originalMessageTime}
            .thenBy{it.userOverride}.thenBy{it.approvedAt}
            .thenBy{it.result.observationId})
        val base=ordered.first().result.event!!
        var current=base
        var state=CanonicalState.ACTIVE
        val conflicts=mutableListOf<String>()
        val timeline=mutableListOf<ParcelTimeline>()
        var pickup=false
        ordered.forEach{member->
            val result=member.result;val event=result.event!!
            if(event.intent==EventIntent.CANCEL){state=CanonicalState.CANCELLED;return@forEach}
            when(type){
                EntityType.TASK->{
                    val old=current.task?:TaskFields();val value=event.task?:TaskFields()
                    current=current.copy(task=TaskFields(value.requirements?:old.requirements,value.deadline?:old.deadline,
                        value.responsibleParty?:old.responsibleParty,(old.materials+value.materials).distinct().take(16)))
                    if(event.intent==EventIntent.COMPLETE)current=current.copy(intent=EventIntent.COMPLETE)
                }
                EntityType.MEETING->{
                    val old=current.meeting?:MeetingFields();val value=event.meeting?:MeetingFields()
                    current=current.copy(meeting=MeetingFields(value.scheduledTime?:old.scheduledTime,
                        value.location?:old.location,value.organizer?:old.organizer))
                }
                EntityType.PARCEL->{
                    val old=current.parcel?:ParcelFields();val value=event.parcel?:ParcelFields()
                    val at=result.businessTime?:result.originalMessageTime
                    val previous=timeline.lastOrNull()
                    val conflict=previous!=null&&value.status!=LogisticsStatus.UNKNOWN&&
                        ((previous.businessAt==at&&previous.status!=value.status)||
                            (at>previous.businessAt&&FusionEngine.rank(value.status)<FusionEngine.rank(previous.status)))
                    timeline+=ParcelTimeline(member.candidateId,result.sourcePackage,at,value.status,conflict)
                    if(conflict)conflicts+=(if(member.userOverride)"REVIEWED_CONFLICT:" else "LOGISTICS_CONFLICT:")+member.candidateId
                    val status=if(value.status==LogisticsStatus.UNKNOWN||(conflict&&!member.userOverride))old.status else value.status
                    current=current.copy(parcel=ParcelFields(value.carrier?:old.carrier,value.trackingNumber?:old.trackingNumber,
                        value.trackingTail?:old.trackingTail,value.productName?:old.productName,status,
                        value.pickupCode?:old.pickupCode,value.pickupLocation?:old.pickupLocation,
                        (old.orderReferences.orEmpty()+value.orderReferences.orEmpty()).distinct()))
                    if(status in setOf(LogisticsStatus.AT_STATION,LogisticsStatus.READY_FOR_PICKUP)||value.pickupCode!=null)pickup=true
                    if(status==LogisticsStatus.COLLECTED)pickup=false
                }
                EntityType.ORDER->{
                    val old=current.order?:OrderFields();val value=event.order?:OrderFields()
                    current=current.copy(order=OrderFields(value.orderNumber?:old.orderNumber,value.productName?:old.productName,value.status?:old.status))
                }
            }
        }
        // A local, explicitly approved completion is authoritative until its evidence is detached/rolled back.
        // This flag is supplied by approved local action evidence, never by an extractor's parserVersion.
        if(members.any{it.explicitCompletion})when(type){
            EntityType.TASK->current=current.copy(intent=EventIntent.COMPLETE)
            EntityType.PARCEL->{current=current.copy(parcel=current.parcel?.copy(status=LogisticsStatus.COLLECTED));pickup=false}
            else->Unit
        }
        if(conflicts.any{it.startsWith("LOGISTICS_CONFLICT:")}&&state==CanonicalState.ACTIVE)state=CanonicalState.CONFLICT
        return CanonicalEntity(id,type,state,current,members,revision,timeline,conflicts,pickup)
    }
}
