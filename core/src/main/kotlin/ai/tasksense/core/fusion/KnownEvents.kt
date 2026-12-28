package ai.tasksense.core.fusion

import ai.tasksense.core.recognition.*
import java.time.*

/** Finds the event a message talks about, among the ones already on the list. */
object KnownEvents {
    private fun plain(value:String)=value.replace(Regex("[\\s，。、：:（）()“”\"]|开个?|参加|举行|去|一起|的|课$|局$"),"")
    /** How much of the shorter name is found in the longer one. */
    fun likeness(a:String,b:String):Double {
        val x=plain(a);val y=plain(b);if(x.isEmpty()||y.isEmpty())return 0.0
        if(x==y||x.length>=2&&x in y||y.length>=2&&y in x)return 1.0
        if(x.length==1||y.length==1)return if(x in y||y in x).6 else 0.0
        val left=x.windowed(2).toSet();val right=y.windowed(2).toSet()
        return left.intersect(right).size.toDouble()/minOf(left.size,right.size)
    }
    private fun time(event:RecognizedEvent)=event.task?.deadline?:event.meeting?.scheduledTime
    /** The same thing told twice: the same moment and nearly the same words, or the same pickup code. */
    fun same(event:RecognizedEvent,other:CanonicalEntity):Boolean {
        val b=other.event
        if(event.type==EntityType.PARCEL){val code=event.parcel?.pickupCode;return other.type==EntityType.PARCEL&&(if(code!=null)code==b.parcel?.pickupCode else b.parcel?.pickupCode==null&&event.parcel?.pickupLocation==b.parcel?.pickupLocation&&event.title==b.title)}
        if(other.type !in setOf(EntityType.TASK,EntityType.MEETING))return false
        val x=time(event);val y=time(b);val alike=likeness(event.title,b.title)
        if(x?.instant!=null&&y?.instant!=null)return x.instant==y.instant&&alike>=.5
        return x?.date==y?.date&&alike>=.8
    }
    private fun open(known:List<CanonicalEntity>,now:ZonedDateTime)=known.filter{it.state==CanonicalState.ACTIVE&&it.type in setOf(EntityType.TASK,EntityType.MEETING)&&it.event.intent !in setOf(EventIntent.COMPLETE,EventIntent.CANCEL)}
        .filter{val t=time(it.event);if(t?.instant!=null)t.instant>now.toInstant().minusSeconds(7200)else t?.date?.let{d->d>=now.toLocalDate()}!=false}
    private val RECENT=Duration.ofHours(2)
    /** Events that came out of the same chat, the last one first, with the moment they were spoken of. */
    fun fromChat(message:RecognitionResult,known:List<CanonicalEntity>,now:ZonedDateTime,within:Duration)=spokenOf(known,now,within){it.sourcePackage==message.sourcePackage&&it.sourceMessageId==message.sourceMessageId}
    fun touched(known:List<CanonicalEntity>,now:ZonedDateTime,within:Duration)=spokenOf(known,now,within){true}
    private fun spokenOf(known:List<CanonicalEntity>,now:ZonedDateTime,within:Duration,from:(RecognitionResult)->Boolean)=open(known,now).mapNotNull{entity->
        entity.members.filter{from(it.result)}.maxOfOrNull{it.result.originalMessageTime}?.let{entity to it}
    }.filter{(_,at)->at<=now.toInstant().plusSeconds(60)&&at>=now.toInstant().minus(within)}.sortedByDescending{it.second}
    /** What a message like "算了不去了" points back to: the last event that came out of the same chat. */
    fun lastFrom(message:RecognitionResult,known:List<CanonicalEntity>,now:ZonedDateTime)=latest(message.event!!,known,now){it.sourcePackage==message.sourcePackage&&it.sourceMessageId==message.sourceMessageId}
    /** The same for the user's own words: the last event added or changed, wherever it came from. */
    fun lastTouched(change:RecognizedEvent,known:List<CanonicalEntity>,now:ZonedDateTime)=latest(change,known,now){true}
    private fun latest(change:RecognizedEvent,known:List<CanonicalEntity>,now:ZonedDateTime,from:(RecognitionResult)->Boolean):CanonicalEntity? {
        val day=if(change.intent==EventIntent.CANCEL)time(change)?.date else null
        return open(known,now).filter{day==null||time(it.event)?.date==day}.mapNotNull{entity->
            entity.members.filter{from(it.result)}.maxOfOrNull{it.result.originalMessageTime}?.let{entity to it}
        }.filter{(_,at)->at<=now.toInstant().plusSeconds(60)&&at>=now.toInstant().minus(RECENT)}.maxByOrNull{it.second}?.first
    }
    /** The one event a change is about, or null when none or several fit equally well. */
    fun target(change:RecognizedEvent,known:List<CanonicalEntity>,now:ZonedDateTime):CanonicalEntity? {
        // For a cancellation the day in the message is the day of the event itself.
        val day=if(change.intent==EventIntent.CANCEL)time(change)?.date else null
        val fits=open(known,now).map{it to likeness(change.title,it.event.title)}.filter{(it,score)->score>=.5&&(day==null||time(it.event)?.date==null||time(it.event)?.date==day)}
        val best=fits.maxOfOrNull{it.second}?:return null;val top=fits.filter{it.second==best}.map{it.first}
        // A weekly meeting is on the list several times: the next one is meant.
        return top.singleOrNull()?:top.takeIf{list->list.map{plain(it.event.title)}.distinct().size==1}?.minByOrNull{time(it.event)?.instant?:Instant.MAX}
    }
    /** The new moment. When only a clock was named, the event keeps its day. */
    fun moved(change:RecognitionResult,target:CanonicalEntity,now:ZonedDateTime):TemporalField? {
        val minutes=change.evidence.firstOrNull{it.field==EverydayReader.SHIFT}?.excerpt?.toLongOrNull()
        if(minutes!=null){val at=time(target.event)?.instant?.atZone(now.zone)?.plusMinutes(minutes)?.takeIf{it>now}?:return null
            return TemporalField(at.toLocalDate(),at.toLocalTime(),now.zone.id,TimePrecision.EXACT,at.toInstant())}
        return moved(change.event!!,change.evidence.any{it.field==EverydayReader.CLOCK_ONLY},target,now)
    }
    fun moved(change:RecognizedEvent,clockOnly:Boolean,target:CanonicalEntity,now:ZonedDateTime):TemporalField? {
        val next=time(change)?.takeIf{it.date!=null}?:return null
        val old=time(target.event);val day=if(clockOnly&&next.time!=null)old?.date?:next.date!! else next.date!!
        val clock=next.time?:old?.time
        if(clock==null)return TemporalField(day,null,now.zone.id,TimePrecision.DATE_ONLY)
        val at=day.atTime(clock).atZone(now.zone);if(at<=now)return null
        return TemporalField(at.toLocalDate(),at.toLocalTime(),now.zone.id,TimePrecision.EXACT,at.toInstant())
    }
    /** What the user's own sentence changes, or null when it is simply something new. A null time means: take it off. */
    fun spoken(said:RecognitionResult,known:List<CanonicalEntity>,now:ZonedDateTime):SpokenChange? {
        val change=said.event?.takeIf{it.intent in setOf(EventIntent.UPDATE,EventIntent.CANCEL)&&it.type in setOf(EntityType.TASK,EntityType.MEETING)}?:return null
        val target=(if(said.evidence.any{it.field==EverydayReader.REFERS_BACK})lastTouched(change,known,now)else target(change,known,now))?:return null
        if(change.intent==EventIntent.CANCEL)return SpokenChange(target,null)
        return moved(said,target,now)?.let{SpokenChange(target,it)}
    }
}
data class SpokenChange(val target:CanonicalEntity,val time:TemporalField?)
