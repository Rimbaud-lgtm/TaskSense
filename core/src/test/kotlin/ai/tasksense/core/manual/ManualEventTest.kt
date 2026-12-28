package ai.tasksense.core.manual

import ai.tasksense.core.SourceKind
import ai.tasksense.core.calendar.CalendarProjection
import ai.tasksense.core.fusion.*
import ai.tasksense.core.recognition.*
import ai.tasksense.core.reminder.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class ManualEventTest {
    private val now=Instant.parse("2026-10-11T00:00:00Z")
    private fun check(d:ManualEventDraft)=EventDraftValidator.validate(d,now)
    @Test fun allCategoriesSupportMissingPlaceAndUnknownOrDateOnlyWithoutInventingClock(){
        ManualCategory.entries.forEach{category->
            val unknown=check(ManualEventDraft(title="自行填写",category=category));assertTrue(unknown.valid)
            assertNull(unknown.event!!.meeting?.scheduledTime?:unknown.event.task?.deadline)
            val date=check(ManualEventDraft(title="日程",category=category,date="2026-10-12",allDay=true))
            assertTrue(date.valid);val t=date.event!!.meeting?.scheduledTime?:date.event.task?.deadline
            assertEquals(TimePrecision.DATE_ONLY,t!!.precision);assertNull(t.instant);assertNull(date.event.schedule!!.location)
        }
    }
    @Test fun exactTodayFuturePastAndCrossMidnightAreExplicit(){
        val start=ManualEventDraft(title="科研会议",date="2026-10-11",time="23:30",endDate="2026-10-12",endTime="01:00",timezone="Asia/Shanghai")
        assertTrue(check(start).valid);assertEquals(Instant.parse("2026-10-11T17:00:00Z"),check(start).event!!.schedule!!.end!!.instant)
        assertFalse(check(start.copy(endDate="2026-10-11")).valid)
        val old=check(start.copy(date="2026-10-10",time="01:00",endDate="",endTime=""))
        assertTrue(old.valid);assertTrue(old.event!!.schedule!!.historical);assertTrue(old.warnings.isNotEmpty())
    }
    @Test fun invalidDatesTimezoneDstGapAndOverlapFailWithoutNormalization(){
        val d=ManualEventDraft(title="日程",date="2026-02-30",time="09:00")
        assertFalse(check(d).valid);assertFalse(check(d.copy(date="2026-10-12",timezone="Moon/Sea")).valid)
        assertFalse(check(d.copy(date="2026-03-08",time="02:30",timezone="America/New_York")).valid)
        assertFalse(check(d.copy(date="2026-11-01",time="01:30",timezone="America/New_York")).valid)
        assertTrue(check(d.copy(date="2026-11-01",time="01:30",timezone="-04:00")).valid)
        assertFalse(check(d.copy(date="",time="09:00")).valid)
        assertFalse(check(d.copy(title="",date="2026-10-12")).valid)
    }
    @Test fun tripHasIndependentEndpointZonesAndProjectsAllDates(){
        val e=check(ManualEventDraft(title="出行",category=ManualCategory.TRIP,date="2026-10-12",time="22:00",timezone="Asia/Shanghai",
            endDate="2026-10-13",endTime="06:00",endTimezone="Asia/Tokyo")).event!!
        val entity=CanonicalEntity("trip",e.type,CanonicalState.ACTIVE,e,emptyList())
        val entry=CalendarProjection.entry(entity,ZoneId.of("Asia/Shanghai"),now)!!
        assertTrue(CalendarProjection.onDay(entry,LocalDate.parse("2026-10-13")))
        assertEquals("Asia/Tokyo",e.schedule!!.end!!.timezone)
    }
    @Test fun manualHistoricalItemsNeverBackfillReminderAndGlobalDenialStillApplies(){
        val e=check(ManualEventDraft(title="历史",date="2026-10-10",time="20:00")).event!!
        val result=RecognitionResult(observationId="m",sourceMessageId="m",sourcePackage="local.manual",sourceKind=SourceKind.MANUAL,
            originalMessageTime=now,receivedAt=now,timezone="Asia/Shanghai",classification=Classification.MEETING,event=e)
        val entity=CanonicalEntity("m",e.type,CanonicalState.ACTIVE,e,listOf(FusionMember("m",result,now)))
        assertNull(ReminderPolicy.plan(entity,ReminderConfig(),EventReminderPreference(),now,ZoneId.of("Asia/Shanghai")))
        assertTrue(Phase5ReminderPolicy.channels(entity,ReminderConfig(),EventReminderPreference(),UrgencySettings(),now,ZoneId.of("Asia/Shanghai")).isEmpty())
    }
    @Test fun listenerRecoveryRequiresExistingConsentAndBacksOff(){
        assertTrue(ListenerRecoveryPolicy.shouldRequest(true,true,true,false,1000,0))
        assertFalse(ListenerRecoveryPolicy.shouldRequest(true,true,false,false,1000,0))
        assertFalse(ListenerRecoveryPolicy.shouldRequest(true,false,true,false,1000,0))
        assertFalse(ListenerRecoveryPolicy.shouldRequest(false,true,true,false,1000,0))
        assertFalse(ListenerRecoveryPolicy.shouldRequest(true,true,true,true,1000,0))
        assertFalse(ListenerRecoveryPolicy.shouldRequest(true,true,true,false,2000,1000))
        assertTrue(ListenerRecoveryPolicy.shouldRequest(true,true,true,false,61000,1000))
    }
}
