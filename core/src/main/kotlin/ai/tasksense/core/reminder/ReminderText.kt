package ai.tasksense.core.reminder

import ai.tasksense.core.calendar.*
import ai.tasksense.core.recognition.*
import java.time.*
import java.time.format.DateTimeFormatter

data class NoticeText(val title:String,val body:String,val lines:List<String> = emptyList())
/** Notification wording: which event, when, where. */
object ReminderText {
    private val clock=DateTimeFormatter.ofPattern("H:mm")
    fun detail(event:RecognizedEvent,zone:ZoneId):String {
        event.parcel?.let{return listOfNotNull(it.pickupLocation,it.pickupCode?.let{code->"取件码 $code"}).joinToString("，")}
        val start=(event.task?.deadline?:event.meeting?.scheduledTime)?.instant?.atZone(zone)
        val end=event.schedule?.end?.instant?.atZone(zone)?.takeIf{it.toLocalDate()==start?.toLocalDate()}
        val place=(event.schedule?.location?:event.meeting?.location)?.takeIf{it.isNotBlank()}
        val bring=(event.schedule?.materials?:event.task?.materials?.joinToString("、"))?.takeIf{it.isNotBlank()}
        val first=listOfNotNull(start?.format(clock)?.let{it+(end?.let{e->" 到 "+e.format(clock)}?:"")},place).joinToString("，")
        return listOfNotNull(first.takeIf{it.isNotEmpty()},bring?.let{"带上$it"}).joinToString("。")
    }
    fun of(plan:ReminderPlan,now:Instant):NoticeText {
        val name=plan.title?.takeIf{it.isNotBlank()}?:"一件安排";val left=Duration.between(now,plan.eventAt).plusSeconds(59).toMinutes()
        val title=when(plan.kind) {
            ReminderKind.DEADLINE->if(left>0)"$name，还有 ${durationText(left)}"else "$name 到时间了"
            ReminderKind.MEETING->if(left>0)"$name ${durationText(left)}后开始"else "$name 开始了"
            ReminderKind.SNOOZED->if(left>0)"$name，还有 ${durationText(left)}"else "再提醒一次：$name"
            ReminderKind.DEADLINE_URGENT->"$name 快到时间了";ReminderKind.AT_DEADLINE->"$name 到时间了"
            ReminderKind.PICKUP->"$name 到了，等你去取";ReminderKind.AUTO_CREATED_NOTICE->"已加入：$name"
            ReminderKind.REVIEW,ReminderKind.CANDIDATE_NOTICE->"有新安排等你确认"
        }
        return NoticeText(title,plan.detail?.takeIf{it.isNotBlank()}?:"点开看详情")
    }
}
/** Two optional notices a day: the plan in the morning, what is unfinished in the evening. */
object DayBrief {
    private val clock=DateTimeFormatter.ofPattern("H:mm")
    private val EARLIEST=LocalTime.of(6,30);private val LATEST=LocalTime.of(9,0)
    /** Half an hour before the first event, never before 6:30 and never after 9:00. Nothing planned means no notice. */
    fun morningAt(day:DayTimeline,zone:ZoneId,quiet:QuietHours):ZonedDateTime? {
        if(day.remaining==0)return null
        val first=day.upcoming.firstOrNull()?.start?.takeIf{it.toLocalDate()==day.date}?.toLocalTime()
        val time=when{first==null||first>=LocalTime.of(9,30)->LATEST;first<=LocalTime.of(7,0)->EARLIEST;else->first.minusMinutes(30)}
        val at=day.date.atTime(time).atZone(zone)
        return quiet.nextAllowed(at.toInstant(),zone)?.atZone(zone)?.takeIf{it.toLocalDate()==day.date&&it.toLocalTime()<LocalTime.NOON}
    }
    /** 21:30, or shortly before quiet hours when they begin earlier in the evening. */
    fun eveningAt(date:LocalDate,zone:ZoneId,quiet:QuietHours):ZonedDateTime? {
        val usual=date.atTime(21,30).atZone(zone)
        if(!quiet.contains(usual.toInstant(),zone))return usual
        if(quiet.startMinute<17*60+15||quiet.startMinute>21*60+30)return null
        return date.atTime(LocalTime.ofSecondOfDay((quiet.startMinute-15)*60L)).atZone(zone)
    }
    private fun line(item:DayItem)=listOfNotNull(item.start?.format(clock),item.title).joinToString(" ")+(item.place?.let{"，$it"}?:"")
    fun morning(day:DayTimeline):NoticeText? {
        if(day.remaining==0)return null
        val first=day.upcoming.firstOrNull{it.status==DayStatus.AHEAD}
        val all=day.upcoming+day.anytime;val rest=all.size-5
        return NoticeText("今天 ${day.remaining} 件事"+(first?.let{"，${it.start!!.format(clock)} ${it.title}"}?:""),all.take(3).joinToString("；"){line(it)},
            all.take(5).map(::line)+if(rest>0)listOf("还有 $rest 件")else emptyList())
    }
    fun evening(day:DayTimeline):NoticeText? {
        val open=day.unfinished;if(open.isEmpty())return null;val rest=open.size-5
        return NoticeText("还有 ${open.size} 件没做完",open.take(3).joinToString("、"){it.title},open.take(5).map{it.title}+if(rest>0)listOf("还有 $rest 件")else emptyList())
    }
}
