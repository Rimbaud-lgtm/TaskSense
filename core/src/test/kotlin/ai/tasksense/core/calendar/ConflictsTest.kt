package ai.tasksense.core.calendar

import ai.tasksense.core.fusion.*
import ai.tasksense.core.manual.*
import ai.tasksense.core.recognition.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class ConflictsTest {
    private val zone=ZoneId.of("America/New_York")
    private val day=LocalDate.of(2026,12,24)
    private fun at(text:String)=Postpone.exact(day.atTime(LocalTime.parse(text)).atZone(zone))
    private fun meeting(id:String,start:String,end:String?=null)=CanonicalEntity(id,EntityType.MEETING,CanonicalState.ACTIVE,
        RecognizedEvent(EntityType.MEETING,EventIntent.CREATE,id,meeting=MeetingFields(at(start)),schedule=end?.let{ScheduleDetails(ManualCategory.MEETING,at(it))}),emptyList())
    private fun clashes(vararg list:CanonicalEntity)=Conflicts.all(Conflicts.busy(list.toList()))

    @Test fun overlapIsFoundOnBothSidesAndTouchingIsFine() {
        val found=clashes(meeting("a","10:00","11:30"),meeting("b","11:00","12:00"),meeting("c","12:00","13:00"))
        assertEquals(setOf("a","b"),found.keys);assertEquals("b",found.getValue("a").single().id);assertTrue(found.getValue("b").single().certain)
        assertEquals("和“b”撞了",found.getValue("a").single().text)
    }
    @Test fun assumedEndIsWordedCarefully() {
        val found=clashes(meeting("open","10:00"),meeting("b","10:30","11:00"))
        assertEquals("可能和“open”撞了",found.getValue("b").single().text)
        assertTrue(clashes(meeting("x","10:00"),meeting("y","10:00")).getValue("x").single().certain)
    }
    @Test fun deadlinesTripsAndFinishedEventsNeverClash() {
        val task=CanonicalEntity("t",EntityType.TASK,CanonicalState.ACTIVE,RecognizedEvent(EntityType.TASK,EventIntent.CREATE,"t",task=TaskFields(deadline=at("10:30"))),emptyList())
        val done=meeting("done","10:00","11:00").let{it.copy(event=it.event.copy(intent=EventIntent.COMPLETE))}
        assertTrue(clashes(meeting("a","10:00","11:00"),task,done,meeting("trip","06:00","20:00")).isEmpty())
    }
    @Test fun nextFreeSkipsBusyTimeAndStopsAtNight() {
        val mine=Conflicts.busy(listOf(meeting("mine","18:00","19:00"))).single()
        val busy=Conflicts.busy(listOf(meeting("dinner","17:30","19:45"),meeting("call","20:00","20:30")))
        assertEquals(LocalTime.of(20,30),Conflicts.nextFree(mine,busy,zone)!!.toLocalTime())
        assertNull(Conflicts.nextFree(mine,Conflicts.busy(listOf(meeting("late","17:00","21:30"))),zone))
    }
    @Test fun postponeKeepsClockAndNeverInventsOne() {
        val now=day.atTime(13,25).atZone(zone)
        assertEquals(LocalTime.of(20,0),Postpone.tonight(now)!!.toLocalTime())
        assertEquals(LocalTime.of(21,0),Postpone.tonight(day.atTime(20,10).atZone(zone))!!.toLocalTime())
        assertNull(Postpone.tonight(day.atTime(22,10).atZone(zone)))
        assertEquals(LocalTime.of(11,30),Postpone.onDate(at("11:30"),day.plusDays(1),zone).time)
        val dateOnly=Postpone.onDate(null,day.plusDays(1),zone);assertNull(dateOnly.instant);assertEquals(TimePrecision.DATE_ONLY,dateOnly.precision)
    }
}
