package ai.tasksense.core.calendar

import ai.tasksense.core.fusion.*
import ai.tasksense.core.recognition.*
import ai.tasksense.core.reminder.ReminderPolicy
import java.time.*

/** One entry as it should appear in the phone's calendar. Times are UTC milliseconds; all-day entries use UTC midnight. */
data class PhoneEntry(val key:String,val title:String,val start:Long,val end:Long,val allDay:Boolean,val zone:String,val place:String,val note:String) {
    val digest get()=ReminderPolicy.digest(listOf(title,start,end,allDay,zone,place,note).joinToString("|"))
}
data class PhoneRow(val row:Long,val key:String,val digest:String)
data class PhoneChanges(val add:List<PhoneEntry>,val replace:List<Pair<Long,PhoneEntry>>,val remove:List<Long>) {val none get()=add.isEmpty()&&replace.isEmpty()&&remove.isEmpty()}
/** Keeps a separate calendar in step with confirmed events. An entry whose source did not change is never touched, so edits made in the calendar app stay. */
object PhoneMirror {
    private const val BACK=30L;private const val AHEAD=400L
    fun entry(entity:CanonicalEntity,zone:ZoneId):PhoneEntry? {
        if(entity.state !in setOf(CanonicalState.ACTIVE,CanonicalState.CONFLICT))return null
        val event=entity.event;val time=event.task?.deadline?:event.meeting?.scheduledTime?:return null
        val task=event.task!=null;val done=event.intent==EventIntent.COMPLETE
        val title=(if(done)"✓ "else if(task&&time.instant!=null)"截止："else "")+event.title
        val place=(event.schedule?.location?:event.meeting?.location).orEmpty()
        val note=(event.schedule?.materials?:event.task?.materials?.joinToString("、"))?.takeIf{it.isNotBlank()}?.let{"带上$it"}.orEmpty()
        val at=time.instant
        if(at!=null) {
            val end=event.schedule?.end?.instant?.takeIf{it>at}?:if(task)at else at.plusSeconds(3600)
            return PhoneEntry(entity.id,title,at.toEpochMilli(),end.toEpochMilli(),false,zone.id,place,note)
        }
        val date=time.date?:return null;val last=maxOf(date,event.schedule?.end?.date?:date)
        fun utc(day:LocalDate)=day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        return PhoneEntry(entity.id,title,utc(date),utc(last.plusDays(1)),true,"UTC",place,note)
    }
    fun wanted(entities:List<CanonicalEntity>,lessons:List<Lesson>,now:ZonedDateTime):List<PhoneEntry> {
        val from=now.minusDays(BACK).toInstant().toEpochMilli();val to=now.plusDays(AHEAD).toInstant().toEpochMilli()
        return (entities.mapNotNull{entry(it,now.zone)}+lessons.map{PhoneEntry(it.id,it.course.name,it.start.toInstant().toEpochMilli(),it.end.toInstant().toEpochMilli(),false,it.start.zone.id,it.course.place.orEmpty(),it.course.teacher.orEmpty())})
            .filter{it.end>=from&&it.start<=to}
    }
    fun plan(rows:List<PhoneRow>,wanted:List<PhoneEntry>):PhoneChanges {
        val first=rows.groupBy{it.key};val keys=wanted.map{it.key}.toSet()
        return PhoneChanges(wanted.filter{it.key !in first},
            wanted.mapNotNull{entry->first[entry.key]?.first()?.takeIf{it.digest!=entry.digest}?.let{it.row to entry}},
            rows.filter{it.key !in keys}.map{it.row}+first.values.flatMap{it.drop(1)}.filter{it.key in keys}.map{it.row})
    }
}
