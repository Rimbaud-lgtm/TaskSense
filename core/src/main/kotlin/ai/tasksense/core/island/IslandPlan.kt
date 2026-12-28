package ai.tasksense.core.island

import ai.tasksense.core.calendar.*
import ai.tasksense.core.fusion.*
import ai.tasksense.core.recognition.*
import java.time.*
import java.time.format.DateTimeFormatter

/** One thing with a definite start that may be shown live. */
data class LiveEntry(val id:String,val title:String,val start:Instant,val end:Instant?,val task:Boolean,
    val place:String?=null,val bring:String?=null,val lesson:Boolean=false) {
    /** A bare room number such as 302 says nothing on its own. */
    val placeText get()=place?.let{if(Regex("[A-Za-z]?-?\\d+[A-Za-z]?").matches(it.trim()))"地点 ${it.trim()}" else it}
}
enum class LivePhase { BEFORE, DURING }
/** [pill] never contains a remaining time: it must stay true even when the phone delays a refresh. */
data class LiveCard(val entry:LiveEntry,val phase:LivePhase,val title:String,val body:String,val pill:String,
    val percent:Int,val moving:Boolean) {
    /** Identifies what the user swiped away: the same stage of the same event at the same time. */
    val key get()="${entry.id}|${entry.start}|$phase"
}
/** Colours along the bar. Before the start they warm up as it comes closer; during it they follow the day's sky. Bright enough for dark glass. */
object LiveColors {
    private fun rgb(value:Long)=value.toInt()
    val BEFORE=listOf(rgb(0xFF5FE3B8),rgb(0xFFFFD25E),rgb(0xFFFF8A5C))
    val DURING=listOf(rgb(0xFF5FE3B8),rgb(0xFF62C8FF),rgb(0xFF9BA6FF),rgb(0xFFE59BE8))
    fun of(phase:LivePhase)=if(phase==LivePhase.BEFORE)BEFORE else DURING
    /** Lengths that add up to 100. */
    fun lengths(count:Int)=List(count){index->100*(index+1)/count-100*index/count}
}
/** Decides what the system's live area shows. One thing at a time, like the island on other phones. */
object IslandPlan {
    /** Shown from half an hour before. Tasks leave at the deadline, meetings with a known end stay until it. */
    val LEAD:Duration=Duration.ofMinutes(30)
    private val OPEN_END=Duration.ofMinutes(5)
    private val SOON=Duration.ofMinutes(10)
    private val LONG=Duration.ofHours(12)
    private val clock=DateTimeFormatter.ofPattern("H:mm")
    fun entry(entity:CanonicalEntity):LiveEntry? {
        if(entity.state!=CanonicalState.ACTIVE||entity.event.intent in setOf(EventIntent.COMPLETE,EventIntent.CANCEL)||
            entity.event.schedule?.historical==true)return null
        val event=entity.event;val time=event.task?.deadline?:event.meeting?.scheduledTime?:return null
        val start=time.instant?.takeIf{time.precision==TimePrecision.EXACT}?:return null
        return LiveEntry(entity.id,event.title,start,event.schedule?.end?.instant?.takeIf{it>start},event.task!=null,
            (event.schedule?.location?:event.meeting?.location)?.takeIf{it.isNotBlank()},
            (event.schedule?.materials?:event.task?.materials?.joinToString("、"))?.takeIf{it.isNotBlank()})
    }
    private fun stop(entry:LiveEntry)=when {
        entry.task->entry.start
        entry.end==null->entry.start.plus(OPEN_END)
        Duration.between(entry.start,entry.end)>=LONG->entry.start.plus(OPEN_END)
        else->entry.end
    }
    private fun phase(entry:LiveEntry,now:Instant)=when {
        now<entry.start.minus(LEAD)||now>=stop(entry)->null
        now<entry.start->LivePhase.BEFORE
        else->LivePhase.DURING
    }
    private fun left(now:Instant,until:Instant)=durationText(Duration.between(now,until).plusSeconds(59).toMinutes())
    fun card(entries:List<LiveEntry>,now:Instant,zone:ZoneId,hidden:Set<String> = emptySet()):LiveCard? {
        val open=entries.mapNotNull{entry->phase(entry,now)?.let{entry to it}}.filter{(entry,phase)->"${entry.id}|${entry.start}|$phase" !in hidden}
        // About to start beats what is running; what is running beats something half an hour away.
        fun rank(entry:LiveEntry,phase:LivePhase)=if(phase==LivePhase.DURING)1 else if(entry.start<=now.plus(SOON))0 else 2
        val (entry,phase)=open.minWithOrNull(compareBy<Pair<LiveEntry,LivePhase>>{rank(it.first,it.second)}.thenBy{if(it.second==LivePhase.DURING)stop(it.first)else it.first.start}.thenBy{it.first.id})?:return null
        fun at(time:Instant)=time.atZone(zone).format(clock)
        val next=entries.filter{it.id!=entry.id&&it.start>now&&it.start<now.plus(Duration.ofHours(3))}.minByOrNull{it.start}
        val shortEnd=entry.end?.takeIf{Duration.between(entry.start,it)<LONG}
        if(phase==LivePhase.BEFORE) {
            val head=at(entry.start)+(if(entry.task)" 截止"else " 开始")+"，还有 ${left(now,entry.start)}"
            return LiveCard(entry,phase,entry.title,listOfNotNull(head,entry.placeText,entry.bring?.let{"带上$it"}).joinToString("，"),
                at(entry.start)+if(entry.task)" 截止"else " 开始",percent(entry.start.minus(LEAD),entry.start,now),true)
        }
        if(shortEnd==null)return LiveCard(entry,phase,entry.title,listOfNotNull("已经开始",entry.placeText).joinToString("，"),"已开始",100,false)
        return LiveCard(entry,phase,entry.title,listOfNotNull("${at(shortEnd)} 结束，还有 ${left(now,shortEnd)}",entry.placeText,next?.let{"接着 ${at(it.start)} ${it.title}"}).joinToString("，"),
            at(shortEnd)+" 结束",percent(entry.start,shortEnd,now),true)
    }
    private fun percent(from:Instant,to:Instant,now:Instant):Int {
        val whole=Duration.between(from,to).toMillis().coerceAtLeast(1);return (Duration.between(from,now).toMillis()*100/whole).toInt().coerceIn(0,100)
    }
    /** When the card has to change next. The phone is only woken at these moments. */
    fun nextChange(entries:List<LiveEntry>,now:Instant):Instant? =
        entries.flatMap{listOf(it.start.minus(LEAD),it.start.minus(SOON),it.start,stop(it))}.filter{it>now}.minOrNull()
}
