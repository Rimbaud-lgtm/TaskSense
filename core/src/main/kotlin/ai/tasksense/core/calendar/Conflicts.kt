package ai.tasksense.core.calendar

import ai.tasksense.core.fusion.*
import ai.tasksense.core.recognition.*
import java.time.*

/** A block of time that is really occupied. [endKnown] is false when the end is only assumed. */
data class Busy(val id:String,val title:String,val start:Instant,val end:Instant,val endKnown:Boolean)
/** [certain] is false when the overlap depends on an assumed end, so the wording must stay careful. */
data class Clash(val id:String,val title:String,val certain:Boolean) {
    val text get()=if(certain)"和“$title”撞了"else "可能和“$title”撞了"
}
object Conflicts {
    private val ASSUMED=Duration.ofMinutes(60)
    /** Trips and day-long entries surround other plans; they do not clash with them. */
    private val LONG=Duration.ofHours(12)
    fun span(event:RecognizedEvent,id:String=""):Busy? {
        val time=event.meeting?.scheduledTime?:return null
        val start=time.instant?.takeIf{time.precision==TimePrecision.EXACT}?:return null
        val end=event.schedule?.end?.instant?.takeIf{it>start}
        if(end!=null&&Duration.between(start,end)>=LONG)return null
        return Busy(id,event.title,start,end?:start.plus(ASSUMED),end!=null)
    }
    /** Deadlines take no time, so only meetings, courses and personal events count. */
    fun busy(entities:List<CanonicalEntity>)=entities.filter{it.state==CanonicalState.ACTIVE&&
        it.event.intent !in setOf(EventIntent.COMPLETE,EventIntent.CANCEL)}.mapNotNull{span(it.event,it.id)}.sortedBy{it.start}
    fun of(mine:Busy,busy:List<Busy>,except:Set<String> = setOf(mine.id)):List<Clash> = busy.mapNotNull{other->
        if(other.id in except||mine.start>=other.end||other.start>=mine.end)return@mapNotNull null
        val first=if(mine.start<=other.start)mine else other
        Clash(other.id,other.title,mine.start==other.start||first.endKnown)
    }
    fun all(busy:List<Busy>):Map<String,List<Clash>> = busy.associate{it.id to of(it,busy)}.filterValues{it.isNotEmpty()}
    /** First free half hour later the same day, before 22:00. */
    fun nextFree(mine:Busy,busy:List<Busy>,zone:ZoneId):ZonedDateTime? {
        val length=Duration.between(mine.start,mine.end);val begin=mine.start.atZone(zone);val limit=begin.toLocalDate().atTime(22,0).atZone(zone)
        var at=begin.withSecond(0).withNano(0).plusMinutes((30-begin.minute%30).toLong())
        while(at.plus(length)<=limit) {
            val end=at.plus(length).toInstant()
            if(busy.none{it.id!=mine.id&&at.toInstant()<it.end&&it.start<end})return at
            at=at.plusMinutes(30)
        }
        return null
    }
}
/** Where an unfinished task can go next. */
object Postpone {
    fun tonight(now:ZonedDateTime):ZonedDateTime? {
        val evening=now.toLocalDate().atTime(20,0).atZone(now.zone)
        if(now.plusMinutes(30)<=evening)return evening
        val base=now.plusMinutes(45).withSecond(0).withNano(0);val at=base.plusMinutes(((30-base.minute%30)%30).toLong())
        return at.takeIf{it.toLocalDate()==now.toLocalDate()&&it.toLocalTime()<=LocalTime.of(22,30)}
    }
    /** Keeps the original clock time. A task that never had one does not get one. */
    fun onDate(old:TemporalField?,date:LocalDate,zone:ZoneId):TemporalField {
        val clock=old?.instant?.atZone(zone)?.toLocalTime()?:return TemporalField(date,null,zone.id,TimePrecision.DATE_ONLY)
        return exact(date.atTime(clock).atZone(zone))
    }
    fun exact(at:ZonedDateTime)=TemporalField(at.toLocalDate(),at.toLocalTime(),at.zone.id,TimePrecision.EXACT,at.toInstant())
}
