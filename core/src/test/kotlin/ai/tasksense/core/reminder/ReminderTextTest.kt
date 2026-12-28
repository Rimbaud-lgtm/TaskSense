package ai.tasksense.core.reminder

import ai.tasksense.core.calendar.*
import ai.tasksense.core.fusion.*
import ai.tasksense.core.manual.*
import ai.tasksense.core.recognition.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class ReminderTextTest {
    private val zone=ZoneId.of("America/New_York")
    private val day=LocalDate.of(2026,12,24)
    private fun time(text:String)=day.atTime(LocalTime.parse(text)).atZone(zone)
    private fun meeting(title:String,start:String)=RecognizedEvent(EntityType.MEETING,EventIntent.CREATE,title,meeting=MeetingFields(Postpone.exact(time(start)),"理科楼 302"),
        schedule=ScheduleDetails(ManualCategory.MEETING,Postpone.exact(time("15:30")),materials="实验数据、PPT"))
    private fun task(title:String,due:String)=RecognizedEvent(EntityType.TASK,EventIntent.CREATE,title,task=TaskFields(deadline=Postpone.exact(time(due))))
    private fun entity(event:RecognizedEvent)=CanonicalEntity(event.title,event.type,CanonicalState.ACTIVE,event,emptyList())
    private fun plan(kind:ReminderKind)=ReminderPlan("p","e",kind,"k",time("14:00").toInstant(),Instant.EPOCH,Instant.MAX,title="组会",detail=ReminderText.detail(meeting("组会","14:00"),zone))
    private fun timeline(at:String,vararg events:RecognizedEvent)=DayTimeline.build(events.map(::entity),time(at))

    @Test fun titleSaysWhichEventAndWhen() {
        val text=ReminderText.of(plan(ReminderKind.MEETING),time("13:45").toInstant())
        assertEquals("组会 15 分钟后开始",text.title);assertEquals("14:00 到 15:30，理科楼 302。带上实验数据、PPT",text.body)
        assertEquals("组会 开始了",ReminderText.of(plan(ReminderKind.MEETING),time("14:00").toInstant()).title)
    }
    @Test fun plansStoredByOlderVersionsStillReadWell() {
        val old=plan(ReminderKind.DEADLINE).copy(title=null,detail=null)
        assertEquals("一件安排，还有 1 小时",ReminderText.of(old,time("13:00").toInstant()).title)
    }
    @Test fun morningComesBeforeTheFirstEventWithinReason() {
        fun at(vararg e:RecognizedEvent,quiet:QuietHours=QuietHours())=DayBrief.morningAt(timeline("00:00",*e),zone,quiet)?.toLocalTime()
        assertEquals(LocalTime.of(7,30),at(meeting("课","08:00")));assertEquals(LocalTime.of(6,30),at(meeting("飞机","05:00")))
        assertEquals(LocalTime.of(9,0),at(task("周报","22:00")));assertNull(at())
        assertEquals(LocalTime.of(8,0),at(meeting("课","08:00"),quiet=QuietHours(true,22*60,8*60)))
    }
    @Test fun eveningAvoidsQuietHours() {
        assertEquals(LocalTime.of(21,30),DayBrief.eveningAt(day,zone,QuietHours())!!.toLocalTime())
        assertEquals(LocalTime.of(20,45),DayBrief.eveningAt(day,zone,QuietHours(true,21*60,7*60))!!.toLocalTime())
        assertNull(DayBrief.eveningAt(day,zone,QuietHours(true,15*60,7*60)))
    }
    @Test fun briefsListEventsAndStaySilentWhenThereIsNothing() {
        val morning=DayBrief.morning(timeline("07:30",meeting("组会","14:00"),task("周报","22:00")))!!
        assertEquals("今天 2 件事，14:00 组会",morning.title);assertEquals(listOf("14:00 组会，理科楼 302","22:00 周报"),morning.lines)
        val evening=DayBrief.evening(timeline("21:30",meeting("组会","14:00"),task("邮件","11:30"),task("周报","22:00")))!!
        assertEquals("还有 2 件没做完",evening.title);assertEquals("邮件、周报",evening.body)
        assertNull(DayBrief.evening(timeline("21:30",meeting("组会","14:00"))));assertNull(DayBrief.morning(timeline("23:00")))
    }
}
