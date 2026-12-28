package ai.tasksense.core.calendar

import ai.tasksense.core.fusion.*
import ai.tasksense.core.recognition.*
import java.time.*
import java.time.temporal.TemporalAdjusters

data class CalendarEntry(val id:String,val title:String,val type:EntityType,val date:LocalDate?,val time:LocalTime?,
    val originalZone:String?,val precision:TimePrecision,val pending:Boolean=false,val status:String="ACTIVE",val endDate:LocalDate?=null,
    val category:ai.tasksense.core.manual.ManualCategory?=null,val endTime:LocalTime?=null)
object CalendarProjection {
    fun entry(entity:CanonicalEntity,zone:ZoneId,now:Instant):CalendarEntry? {
        if(entity.state in setOf(CanonicalState.ARCHIVED,CanonicalState.MERGED))return null
        val temporal=entity.event.task?.deadline?:entity.event.meeting?.scheduledTime
        val status=when {
            entity.state!=CanonicalState.ACTIVE->entity.state.name
            entity.event.intent==EventIntent.COMPLETE||entity.event.parcel?.status==LogisticsStatus.COLLECTED->"COMPLETED"
            temporal?.instant?.let{it<now}==true->"OVERDUE"
            else->"ACTIVE"
        }
        return from(entity.id,entity.event,zone,false,status)
    }
    fun candidate(result:RecognitionResult,zone:ZoneId):CalendarEntry?=result.event?.takeIf{
        it.intent==EventIntent.CREATE&&result.classification.name==it.type.name }?.let{from(result.observationId,it,zone,true,"PENDING")}
    private fun from(id:String,event:RecognizedEvent,zone:ZoneId,pending:Boolean,status:String):CalendarEntry {
        val temporal=event.task?.deadline?:event.meeting?.scheduledTime
        val display=temporal?.instant?.atZone(zone)
        val date=display?.toLocalDate()?:temporal?.takeIf{it.precision==TimePrecision.DATE_ONLY}?.date
        return CalendarEntry(id,event.title,event.type,date,display?.toLocalTime(),temporal?.timezone,
            temporal?.precision?:TimePrecision.UNKNOWN,pending,status,event.schedule?.end?.let{it.instant?.atZone(zone)?.toLocalDate()?:it.date},event.schedule?.category,
            event.schedule?.end?.instant?.atZone(zone)?.takeIf{it.toLocalDate()==date}?.toLocalTime())
    }
    fun monthDays(month:YearMonth):List<LocalDate> {
        val start=month.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val end=month.atEndOfMonth().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        return (0..java.time.temporal.ChronoUnit.DAYS.between(start,end)).map{start.plusDays(it)}
    }
    fun weekDays(date:LocalDate):List<LocalDate> {
        val start=date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        return (0L..6L).map{start.plusDays(it)}
    }
    fun onDay(entry:CalendarEntry,date:LocalDate)=entry.date?.let{start->date>=start&&date<=(entry.endDate?:start)}==true
    fun agenda(entries:List<CalendarEntry>,date:LocalDate)=entries.filter{onDay(it,date)}
        .sortedWith(compareBy<CalendarEntry>{it.time?:LocalTime.MIN}.thenBy{it.title}.thenBy{it.id})
}
