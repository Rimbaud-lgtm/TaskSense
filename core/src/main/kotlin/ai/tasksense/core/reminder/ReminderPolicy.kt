package ai.tasksense.core.reminder

import ai.tasksense.core.fusion.*
import ai.tasksense.core.recognition.*
import java.security.MessageDigest
import java.time.*

enum class ReminderKind(val priority:Int) { REVIEW(1), PICKUP(2), DEADLINE(3), MEETING(4),
    AUTO_CREATED_NOTICE(1), CANDIDATE_NOTICE(1), DEADLINE_URGENT(5), AT_DEADLINE(6), SNOOZED(4) }
enum class ReminderStatus { SCHEDULED, IN_APP, CLAIMED, DELIVERED, CANCELLED, EXPIRED }
data class QuietHours(val enabled:Boolean=false,val startMinute:Int=22*60,val endMinute:Int=8*60) {
    init { require(startMinute in 0..1439 && endMinute in 0..1439) }
    fun contains(at:Instant,zone:ZoneId):Boolean {
        if(!enabled)return false
        val t=at.atZone(zone).toLocalTime();val minute=t.hour*60+t.minute
        return if(startMinute==endMinute)true else if(startMinute<endMinute)
            minute in startMinute until endMinute else minute>=startMinute || minute<endMinute
    }
    /** Device-local quiet hours; event instants retain their original timezone meaning. */
    fun nextAllowed(at:Instant,zone:ZoneId):Instant? {
        if(!contains(at,zone))return at
        if(startMinute==endMinute)return null
        val local=at.atZone(zone)
        val end=LocalTime.of(endMinute/60,endMinute%60)
        val date=if(local.toLocalTime()>=end)local.toLocalDate().plusDays(1) else local.toLocalDate()
        return date.atTime(end).atZone(zone).toInstant()
    }
}
data class ReminderConfig(val enabled:Boolean=true,val taskLeadMinutes:Int=60,val meetingLeadMinutes:Int=15,
    val pickupDelayMinutes:Int=30,val quiet:QuietHours=QuietHours(),val reviewHints:Boolean=false,
    val morningBrief:Boolean=true,val eveningWrap:Boolean=true) {
    init { require(listOf(taskLeadMinutes,meetingLeadMinutes,pickupDelayMinutes).all{it in 0..10080}) }
}
data class EventReminderPreference(val enabled:Boolean=true,val leadMinutes:Int?=null,val urgentSnoozedUntilMillis:Long=0) {
    init { require(leadMinutes==null || leadMinutes in 0..10080) }
}
data class ReminderPlan(val id:String,val entityId:String,val kind:ReminderKind,val occurrenceKey:String,
    val eventAt:Instant,val fireAt:Instant,val expiresAt:Instant,val priority:Int=kind.priority,val entityRevision:Int=0,
    val aliasKeys:List<String> = emptyList(),val simulated:Boolean=false,
    val title:String?=null,val detail:String?=null,val quietly:Boolean=false,val task:Boolean=false)
private const val HEX="0123456789abcdef"
object ReminderPolicy {
    fun digest(value:String)=MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        .joinToString(""){byte->val v=byte.toInt() and 255;"${HEX[v shr 4]}${HEX[v and 15]}"}
    fun plan(entity:CanonicalEntity,config:ReminderConfig,preference:EventReminderPreference,
        now:Instant,deviceZone:ZoneId):ReminderPlan? {
        if(!config.enabled || !preference.enabled || entity.state!=CanonicalState.ACTIVE || entity.members.isEmpty())return null
        if(entity.event.intent in setOf(EventIntent.CANCEL,EventIntent.COMPLETE))return null
        if(entity.event.schedule?.historical==true)return null
        val kind:ReminderKind;val at:Instant;val raw:Instant;val expires:Instant
        when(entity.type) {
            EntityType.TASK -> {
                val time=entity.event.task?.deadline?:return null
                if(time.precision!=TimePrecision.EXACT)return null
                kind=ReminderKind.DEADLINE;at=time.instant?:return null
                raw=at.minusSeconds((preference.leadMinutes?:config.taskLeadMinutes)*60L)
                expires=at.plusSeconds(86400)
            }
            EntityType.MEETING -> {
                val time=entity.event.meeting?.scheduledTime?:return null
                if(time.precision!=TimePrecision.EXACT)return null
                kind=ReminderKind.MEETING;at=time.instant?:return null
                raw=at.minusSeconds((preference.leadMinutes?:config.meetingLeadMinutes)*60L)
                expires=at.plusSeconds(900)
            }
            EntityType.PARCEL -> {
                if(!entity.pickupRequired || entity.event.parcel?.status==LogisticsStatus.COLLECTED)return null
                kind=ReminderKind.PICKUP
                at=entity.timeline.firstOrNull{it.status in setOf(LogisticsStatus.AT_STATION,LogisticsStatus.READY_FOR_PICKUP)}?.businessAt
                    ?:entity.members.minOf{it.result.businessTime?:it.result.originalMessageTime}
                raw=at.plusSeconds((preference.leadMinutes?:config.pickupDelayMinutes)*60L)
                expires=at.plusSeconds(7*86400)
            }
            EntityType.ORDER -> return null
        }
        if(now>expires)return null
        // One pickup episode per parcel: AT_STATION and READY_FOR_PICKUP update the same reminder.
        val occurrence=if(kind==ReminderKind.PICKUP)"pickup" else at.toString()
        val key=digest("entity:${entity.id}|${kind.name}|$occurrence")
        // Retain delivery identity when a later source supplies an ID, or a user merges/splits evidence.
        val aliases=(listOf("entity:${entity.id}")+entity.members.map{"candidate:${it.candidateId}"})
            .map{digest("$it|${kind.name}|$occurrence")}
        val fire=config.quiet.nextAllowed(raw,deviceZone)?:return null
        if(fire>expires)return null
        return ReminderPlan("${entity.id}:${kind.name}",entity.id,kind,key,at,fire,expires,entityRevision=entity.revision,aliasKeys=aliases,
            simulated=entity.members.first().result.sourceKind==ai.tasksense.core.SourceKind.DEBUG_FIXTURE,
            task=entity.type==EntityType.TASK,title=entity.event.title,detail=ReminderText.detail(entity.event,deviceZone))
    }
    /** "过一会儿再叫": one extra reminder at the moment the user chose. It survives a restart like any other plan. */
    fun snoozed(entity:CanonicalEntity,config:ReminderConfig,preference:EventReminderPreference,until:Instant,now:Instant,zone:ZoneId):ReminderPlan? {
        if(!config.enabled||!preference.enabled||entity.state!=CanonicalState.ACTIVE||entity.members.isEmpty())return null
        if(entity.event.intent in setOf(EventIntent.CANCEL,EventIntent.COMPLETE)||entity.event.parcel?.status==LogisticsStatus.COLLECTED)return null
        val expires=until.plusSeconds(7200);if(now>expires)return null
        val fire=config.quiet.nextAllowed(until,zone)?.takeIf{it<=expires}?:return null
        val at=(entity.event.task?.deadline?:entity.event.meeting?.scheduledTime)?.instant?:until
        return ReminderPlan("${entity.id}:SNOOZED",entity.id,ReminderKind.SNOOZED,digest("entity:${entity.id}|SNOOZED|$until"),at,fire,expires,
            entityRevision=entity.revision,simulated=entity.members.first().result.sourceKind==ai.tasksense.core.SourceKind.DEBUG_FIXTURE,
            task=entity.type==EntityType.TASK,title=entity.event.title,detail=ReminderText.detail(entity.event,zone))
    }
    fun prioritized(plans:List<ReminderPlan>)=plans.distinctBy{it.id}.sortedWith(
        compareByDescending<ReminderPlan>{it.priority}.thenBy{it.eventAt}.thenBy{it.id})
}
