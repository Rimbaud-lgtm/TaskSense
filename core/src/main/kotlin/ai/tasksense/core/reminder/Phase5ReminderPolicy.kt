package ai.tasksense.core.reminder

import ai.tasksense.core.fusion.*
import ai.tasksense.core.recognition.*
import java.time.*

data class UrgencySettings(val thresholdMinutes:Int=10) { init { require(thresholdMinutes in 1..120) } }
object Phase5ReminderPolicy {
    fun channels(entity:CanonicalEntity,config:ReminderConfig,preference:EventReminderPreference,
        urgency:UrgencySettings,now:Instant,zone:ZoneId):List<ReminderPlan> {
        if(!config.enabled||!preference.enabled||entity.state!=CanonicalState.ACTIVE||entity.event.intent in setOf(EventIntent.CANCEL,EventIntent.COMPLETE))return emptyList()
        if(entity.type !in setOf(EntityType.TASK,EntityType.MEETING))return emptyList()
        if(entity.event.schedule?.historical==true)return emptyList()
        val time=entity.event.task?.deadline?:entity.event.meeting?.scheduledTime?:return emptyList()
        val at=time.instant?.takeIf{time.precision==TimePrecision.EXACT}?:return emptyList()
        // The countdown that follows a reminder from a few minutes ago changes the notification without another sound.
        val lead=preference.leadMinutes?:if(entity.type==EntityType.MEETING)config.meetingLeadMinutes else config.taskLeadMinutes
        val justReminded=lead in urgency.thresholdMinutes..urgency.thresholdMinutes+15
        fun plan(kind:ReminderKind,fire:Instant,expires:Instant):ReminderPlan? {
            if(now>expires)return null
            val adjusted=config.quiet.nextAllowed(fire,zone)?.takeIf{it<=expires}?:return null
            val occurrence=at.toString()+if(kind==ReminderKind.DEADLINE_URGENT)":snooze:${preference.urgentSnoozedUntilMillis}" else ""
            val key=ReminderPolicy.digest("entity:${entity.id}|${kind.name}|$occurrence")
            val aliases=(listOf("entity:${entity.id}")+entity.members.map{"candidate:${it.candidateId}"})
                .map{ReminderPolicy.digest("$it|${kind.name}|$occurrence")}
            return ReminderPlan("${entity.id}:${kind.name}",entity.id,kind,key,at,adjusted,expires,
                entityRevision=entity.revision,aliasKeys=aliases,simulated=entity.members.firstOrNull()?.result?.sourceKind==ai.tasksense.core.SourceKind.DEBUG_FIXTURE,
                task=entity.type==EntityType.TASK,title=entity.event.title,detail=ReminderText.detail(entity.event,zone),quietly=kind==ReminderKind.DEADLINE_URGENT&&justReminded)
        }
        val urgentAt=maxOf(at.minusSeconds(urgency.thresholdMinutes*60L),Instant.ofEpochMilli(preference.urgentSnoozedUntilMillis))
        return listOfNotNull(if(now<at)plan(ReminderKind.DEADLINE_URGENT,urgentAt,at)else null,
            plan(ReminderKind.AT_DEADLINE,at,at.plusSeconds(if(entity.type==EntityType.MEETING)900 else 86400)))
    }
}
