package ai.tasksense.core.calendar

import ai.tasksense.core.fusion.*
import ai.tasksense.core.manual.*
import ai.tasksense.core.recognition.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class DayTimelineTest {
    private val zone=ZoneId.of("America/New_York")
    private val now=ZonedDateTime.of(2026,12,24,13,25,0,0,zone)
    private fun at(text:String,day:Int=24)=now.toLocalDate().withDayOfMonth(day).atTime(LocalTime.parse(text)).atZone(zone)
        .let{TemporalField(it.toLocalDate(),it.toLocalTime(),zone.id,TimePrecision.EXACT,it.toInstant())}
    private fun entity(id:String,event:RecognizedEvent,state:CanonicalState=CanonicalState.ACTIVE,pickup:Boolean=false)=
        CanonicalEntity(id,event.type,state,event,emptyList(),pickupRequired=pickup)
    private fun task(id:String,time:TemporalField?,intent:EventIntent=EventIntent.CREATE)=
        entity(id,RecognizedEvent(EntityType.TASK,intent,id,task=TaskFields(deadline=time)))
    private fun meeting(id:String,start:TemporalField,end:TemporalField?=null)=entity(id,RecognizedEvent(EntityType.MEETING,EventIntent.CREATE,id,
        meeting=MeetingFields(start,"302"),schedule=end?.let{ScheduleDetails(ManualCategory.MEETING,it)}))
    private fun parcel(id:String,status:LogisticsStatus)=entity(id,RecognizedEvent(EntityType.PARCEL,EventIntent.CREATE,id,
        parcel=ParcelFields(status=status,pickupCode="6-2-3017",pickupLocation="南门店")))
    private fun build(vararg list:CanonicalEntity,done:Set<String> = emptySet())=DayTimeline.build(list.toList(),now,done)
    private fun List<DayItem>.ids()=map{it.id}

    @Test fun morningCollapsesAndOnlyTasksCanBeMissed() {
        val day=build(meeting("class",at("08:00"),at("09:35")),task("reagent",at("10:30"),EventIntent.COMPLETE),task("mail",at("11:30")),
            meeting("group",at("14:00"),at("15:30")),task("reply",at("18:00")))
        assertEquals(listOf("class","reagent","mail"),day.past.ids());assertEquals(1,day.missed)
        assertEquals(listOf(DayStatus.PASSED,DayStatus.DONE,DayStatus.MISSED),day.past.map{it.status})
        assertEquals(listOf("group","reply"),day.upcoming.ids());assertEquals(2,day.remaining)
    }
    @Test fun runningEventsStayInViewEvenAcrossMidnight() {
        val day=build(meeting("long",at("12:00"),at("14:00")),meeting("open",at("13:10")),meeting("over",at("12:30")),
            meeting("trip",at("22:00",23),at("20:00")))
        assertEquals(listOf("trip","long","open"),day.upcoming.ids());assertTrue(day.upcoming.all{it.status==DayStatus.STARTED})
        assertEquals(listOf("over"),day.past.ids())
    }
    @Test fun parcelsWaitWithCodeAndDisappearOnceCollected() {
        val day=build(parcel("ready",LogisticsStatus.READY_FOR_PICKUP),parcel("moving",LogisticsStatus.IN_TRANSIT),parcel("got",LogisticsStatus.COLLECTED))
        assertEquals(listOf("ready"),day.anytime.ids());assertEquals("6-2-3017",day.anytime.single().code)
        assertTrue(build(parcel("ready",LogisticsStatus.READY_FOR_PICKUP),done=setOf("ready")).anytime.isEmpty())
    }
    @Test fun dateOnlyIsNeverGivenAClockTime() {
        val date=TemporalField(now.toLocalDate(),null,zone.id,TimePrecision.DATE_ONLY)
        val day=build(task("paper",date),task("someday",null),task("old",date.copy(date=now.toLocalDate().minusDays(2))))
        assertNull(day.anytime.single().start);assertEquals(listOf("someday"),day.undated.ids());assertEquals(listOf("old"),day.leftover.ids())
        assertEquals(listOf("paper"),build(task("paper",date),done=setOf("paper")).past.ids())
    }
    @Test fun leftoverKeepsRecentUnfinishedTasksOnly() {
        val day=build(task("y",at("09:00",23)),task("doneY",at("09:00",23),EventIntent.COMPLETE),task("ancient",at("09:00",1)),
            meeting("pastMeeting",at("09:00",23)),task("tomorrow",at("09:00",25)))
        assertEquals(listOf("y"),day.leftover.ids());assertEquals(listOf("tomorrow"),day.nextDay.ids());assertTrue(day.past.isEmpty())
    }
    @Test fun cancelledArchivedAndOrdersNeverShow() {
        val cancelled=task("c",at("18:00")).copy(state=CanonicalState.CANCELLED)
        val order=entity("o",RecognizedEvent(EntityType.ORDER,EventIntent.CREATE,"o",order=OrderFields("1")))
        assertEquals(0,build(cancelled,order).remaining)
    }
    @Test fun finishingEarlyMovesTheItemBehindUs() {
        val day=build(task("reply",at("18:00")),done=setOf("reply"));assertTrue(day.upcoming.isEmpty());assertEquals(DayStatus.DONE,day.past.single().status)
    }
    @Test fun durations() {
        assertEquals("35 分钟",durationText(35));assertEquals("2 小时 20 分钟",durationText(140));assertEquals("2 小时",durationText(120))
        assertEquals("1 天 3 小时",durationText(1440+185));assertEquals("0 分钟",durationText(0))
    }
}
