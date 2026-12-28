package ai.tasksense.core.calendar

import ai.tasksense.core.SourceKind
import ai.tasksense.core.recognition.*
import ai.tasksense.core.fusion.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class Phase5CalendarTest {
    private val now=Instant.parse("2026-10-10T10:00:00Z")
    private fun entity(time:TemporalField?=null,intent:EventIntent=EventIntent.CREATE):CanonicalEntity {
        val event=RecognizedEvent(EntityType.TASK,intent,"模拟日历",task=TaskFields(deadline=time))
        val r=RecognitionResult(observationId="cal",sourceMessageId="cal",sourcePackage="fixture",sourceKind=SourceKind.DEBUG_FIXTURE,
            originalMessageTime=now,receivedAt=now,timezone="Asia/Shanghai",classification=Classification.TASK,event=event)
        return EntityProjector.project("cal",EntityType.TASK,listOf(FusionMember("cal",r,now)),1)
    }
    @Test fun leapMonthsYearBoundaryAndWeekHaveCompleteCivilDates() {
        val feb=CalendarProjection.monthDays(YearMonth.of(2028,2))
        assertTrue(feb.contains(LocalDate.of(2028,2,29)));assertEquals(0,feb.size%7)
        assertEquals(DayOfWeek.MONDAY,feb.first().dayOfWeek);assertEquals(DayOfWeek.SUNDAY,feb.last().dayOfWeek)
        val week=CalendarProjection.weekDays(LocalDate.of(2027,1,1))
        assertEquals(LocalDate.of(2026,12,28),week.first());assertEquals(LocalDate.of(2027,1,3),week.last())
    }
    @Test fun dateOnlyAndUnknownNeverAcquireFabricatedClock() {
        val date=LocalDate.of(2026,10,12)
        val entry=CalendarProjection.entry(entity(TemporalField(date=date,timezone="Asia/Shanghai",precision=TimePrecision.DATE_ONLY)),ZoneId.of("UTC"),now)!!
        assertEquals(date,entry.date);assertNull(entry.time)
        assertNull(CalendarProjection.entry(entity(),ZoneId.of("UTC"),now)!!.date)
        assertNull(CalendarProjection.entry(entity().copy(state=CanonicalState.ARCHIVED),ZoneId.of("UTC"),now))
    }
    @Test fun instantKeepsOriginalZoneWhileDisplayCrossesMidnightAndDst() {
        val instant=Instant.parse("2026-11-01T05:30:00Z")
        val local=instant.atZone(ZoneId.of("Asia/Shanghai"))
        val field=TemporalField(local.toLocalDate(),local.toLocalTime(),"Asia/Shanghai",TimePrecision.EXACT,instant)
        val entry=CalendarProjection.entry(entity(field),ZoneId.of("America/Los_Angeles"),now)!!
        assertEquals(LocalDate.of(2026,10,31),entry.date);assertEquals(LocalTime.of(22,30),entry.time)
        assertEquals("Asia/Shanghai",entry.originalZone)
        assertEquals("COMPLETED",CalendarProjection.entry(entity(field,EventIntent.COMPLETE),ZoneId.of("UTC"),now)!!.status)
        assertEquals("OVERDUE",CalendarProjection.entry(entity(field),ZoneId.of("UTC"),instant.plusSeconds(1))!!.status)
    }
}
