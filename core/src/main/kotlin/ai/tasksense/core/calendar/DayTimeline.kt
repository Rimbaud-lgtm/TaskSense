package ai.tasksense.core.calendar

import ai.tasksense.core.fusion.*
import ai.tasksense.core.recognition.*
import java.time.*

enum class DayStatus { DONE, MISSED, PASSED, STARTED, AHEAD }
data class DayItem(val id:String,val title:String,val type:EntityType,val start:ZonedDateTime?,val end:ZonedDateTime?,
    val status:DayStatus,val date:LocalDate?=null,val place:String?=null,val bring:String?=null,val code:String?=null,val allDay:Boolean=false)
/** What the 今天 page shows. Everything is derived from confirmed events; nothing here invents a time. */
data class DayTimeline(val date:LocalDate,val past:List<DayItem>,val upcoming:List<DayItem>,val anytime:List<DayItem>,
    val leftover:List<DayItem>,val undated:List<DayItem>,val nextDay:List<DayItem>) {
    val remaining get()=upcoming.size+anytime.size
    val missed get()=past.count{it.status==DayStatus.MISSED}
    /** Tasks that are still open today or were left from earlier days. Meetings cannot be unfinished. */
    val unfinished get()=(past.filter{it.status==DayStatus.MISSED}+upcoming.filter{it.type==EntityType.TASK}+
        anytime.filter{it.type==EntityType.TASK}+leftover).distinctBy{it.id}
    companion object {
        /** An event without an end stays "started" this long. It is only used for sorting, never shown as an end time. */
        private val OPEN_END=Duration.ofMinutes(30)
        private const val LEFTOVER_DAYS=14L
        fun build(entities:List<CanonicalEntity>,now:ZonedDateTime,doneIds:Set<String> = emptySet(),lessons:List<Lesson> = emptyList()):DayTimeline {
            val today=now.toLocalDate();val items=entities.mapNotNull{item(it,now,it.id in doneIds)}+lessons.map{Lessons.dayItem(it,now)}
            val timed=items.filter{it.start!=null}.sortedWith(compareBy<DayItem>{it.start!!.toInstant()}.thenBy{it.title}.thenBy{it.id})
            // An event that began on an earlier day but has not finished still belongs to today.
            fun onToday(item:DayItem)=item.start!!.toLocalDate()==today||item.start.toLocalDate()<today&&item.end?.let{it>now}==true
            val mine=timed.filter(::onToday)
            val behind=setOf(DayStatus.DONE,DayStatus.MISSED,DayStatus.PASSED)
            val loose=items.filter{it.start==null}
            fun covers(item:DayItem)=item.date?.let{it<=today&&(item.end?.toLocalDate()?:it)>=today}==true
            val dated=loose.filter(::covers).sortedBy{it.title}
            val parcels=loose.filter{it.type==EntityType.PARCEL&&it.status==DayStatus.AHEAD}
            fun older(item:DayItem)=(item.start?.toLocalDate()?:item.date)?.let{it<today&&it>=today.minusDays(LEFTOVER_DAYS)}==true
            return DayTimeline(today,mine.filter{it.status in behind}+dated.filter{it.status==DayStatus.DONE},
                mine.filter{it.status !in behind},parcels+dated.filter{it.status!=DayStatus.DONE},
                items.filter{it.type==EntityType.TASK&&it.status!=DayStatus.DONE&&older(it)}.sortedByDescending{it.start?.toLocalDate()?:it.date},
                loose.filter{it.type!=EntityType.PARCEL&&it.date==null&&it.status!=DayStatus.DONE}.sortedBy{it.title},
                timed.filter{it.start!!.toLocalDate()==today.plusDays(1)&&it.status!=DayStatus.DONE})
        }
        private fun item(entity:CanonicalEntity,now:ZonedDateTime,markedDone:Boolean):DayItem? {
            if(entity.state !in setOf(CanonicalState.ACTIVE,CanonicalState.CONFLICT)||entity.type==EntityType.ORDER)return null
            val event=entity.event;val zone=now.zone
            val done=markedDone||event.intent==EventIntent.COMPLETE
            event.parcel?.let{parcel->
                if(parcel.status==LogisticsStatus.COLLECTED||!entity.pickupRequired&&
                    parcel.status !in setOf(LogisticsStatus.AT_STATION,LogisticsStatus.READY_FOR_PICKUP))return null
                return DayItem(entity.id,event.title,entity.type,null,null,if(done)DayStatus.DONE else DayStatus.AHEAD,
                    place=parcel.pickupLocation,code=parcel.pickupCode)
            }
            val time=event.task?.deadline?:event.meeting?.scheduledTime
            val start=time?.instant?.atZone(zone)
            val last=event.schedule?.end
            val end=last?.instant?.atZone(zone)?:last?.date?.takeIf{start==null}?.atTime(LocalTime.MAX)?.atZone(zone)
            val task=entity.type==EntityType.TASK
            val status=when {
                done->DayStatus.DONE
                start==null||start>now->DayStatus.AHEAD
                task->DayStatus.MISSED
                (end?:start.plus(OPEN_END))>now->DayStatus.STARTED
                else->DayStatus.PASSED
            }
            return DayItem(entity.id,event.title,entity.type,start,end,status,start?.toLocalDate()?:time?.date,
                (event.schedule?.location?:event.meeting?.location)?.takeIf{it.isNotBlank()},
                (event.schedule?.materials?:event.task?.materials?.joinToString("、"))?.takeIf{it.isNotBlank()},null,start==null&&time?.date!=null)
        }
    }
}
/** "1 小时 20 分钟" */
fun durationText(minutes:Long):String {
    val m=maxOf(0,minutes);val days=m/1440;val hours=m%1440/60;val rest=m%60
    return listOfNotNull(if(days>0)"$days 天" else null,if(hours>0)"$hours 小时" else null,
        if(days==0L&&(rest>0||hours==0L))"$rest 分钟" else null).joinToString(" ")
}
