package ai.tasksense.core.reminder

import ai.tasksense.core.SourceKind
import ai.tasksense.core.fusion.*
import ai.tasksense.core.recognition.*
import org.junit.Test
import org.junit.Assert.*
import java.time.*

class ReminderPolicyTest {
    private val now=Instant.parse("2026-10-09T02:00:00Z")
    private val zone=ZoneId.of("Asia/Shanghai")
    private val at=now.plusSeconds(7200)
    private fun entity(type:EntityType=EntityType.TASK,id:String="entity",time:Instant=at,status:LogisticsStatus=LogisticsStatus.AT_STATION):CanonicalEntity {
        val local=time.atZone(zone);val temporal=TemporalField(local.toLocalDate(),local.toLocalTime(),zone.id,TimePrecision.EXACT,time)
        val event=RecognizedEvent(type,EventIntent.CREATE,"合成测试",task=if(type==EntityType.TASK)TaskFields(deadline=temporal)else null,
            meeting=if(type==EntityType.MEETING)MeetingFields(temporal)else null,
            parcel=if(type==EntityType.PARCEL)ParcelFields("顺丰","SF123456789012",status=status)else null)
        val r=RecognitionResult(observationId="source1",sourceMessageId="message",sourcePackage="fixture.source",sourceKind=SourceKind.DEBUG_FIXTURE,
            originalMessageTime=now,receivedAt=now,timezone=zone.id,classification=Classification.valueOf(type.name),event=event,
            externalIds=if(type==EntityType.TASK)mapOf("taskId" to "TEST-T001")else if(type==EntityType.MEETING)mapOf("meetingId" to "TEST-M001")else null)
        return CanonicalEntity(id,type,CanonicalState.ACTIVE,event,listOf(FusionMember("candidate",r,now)),
            timeline=if(type==EntityType.PARCEL)listOf(ParcelTimeline("c","fixture.source",now,status))else emptyList(),pickupRequired=type==EntityType.PARCEL)
    }
    private fun plan(e:CanonicalEntity,c:ReminderConfig=ReminderConfig(),p:EventReminderPreference=EventReminderPreference(),z:ZoneId=zone)=ReminderPolicy.plan(e,c,p,now,z)
    @Test fun taskAndMeetingRespectSeparateLeadTimes(){assertEquals(at.minusSeconds(3600),plan(entity())!!.fireAt)
        assertEquals(at.minusSeconds(900),plan(entity(EntityType.MEETING))!!.fireAt)}
    @Test fun customLeadAndPerEventDisable(){assertEquals(at.minusSeconds(1200),plan(entity(),p=EventReminderPreference(leadMinutes=20))!!.fireAt)
        assertNull(plan(entity(),p=EventReminderPreference(false)));assertNull(plan(entity(),ReminderConfig(enabled=false)))}
    @Test fun unknownOrDateOnlyTimeNeverSchedules(){val e=entity();assertNull(plan(e.copy(event=e.event.copy(task=TaskFields()))))
        assertNull(plan(e.copy(event=e.event.copy(task=TaskFields(deadline=e.event.task!!.deadline!!.copy(precision=TimePrecision.DATE_ONLY,instant=null))))))}
    @Test fun cancellationCompletionArchivesAndConflictsCancelPlans(){val e=entity()
        CanonicalState.entries.filter{it!=CanonicalState.ACTIVE}.forEach{assertNull(plan(e.copy(state=it)))}
        assertNull(plan(e.copy(event=e.event.copy(intent=EventIntent.COMPLETE))));assertNull(plan(e.copy(event=e.event.copy(intent=EventIntent.CANCEL))))}
    @Test fun stationAndPickupReadyUseOneOccurrence(){val e=entity(EntityType.PARCEL)
        val ready=e.copy(event=e.event.copy(parcel=e.event.parcel!!.copy(status=LogisticsStatus.READY_FOR_PICKUP)),
            timeline=e.timeline+ParcelTimeline("other","fixture.other",now.plusSeconds(200),LogisticsStatus.READY_FOR_PICKUP),revision=3)
        assertEquals(plan(e)!!.occurrenceKey,plan(ready)!!.occurrenceKey);assertEquals(plan(e)!!.fireAt,plan(ready)!!.fireAt)
        assertEquals(now.plusSeconds(1800),plan(e)!!.fireAt)}
    @Test fun receivedDuplicatesAndRevisionDoNotChangeOccurrence(){val e=entity();val source=e.members.first()
        val duplicate=source.copy(candidateId="second",result=source.result.copy(sourcePackage="fixture.other",receivedAt=at))
        val changed=e.copy(revision=12,members=e.members+duplicate)
        assertEquals(plan(e)!!.id,plan(changed)!!.id);assertEquals(plan(e)!!.occurrenceKey,plan(changed)!!.occurrenceKey)}
    @Test fun rescheduleChangesOccurrenceAndRollbackRestoresKey(){val e=entity();val changed=entity(time=at.plusSeconds(86400))
        assertNotEquals(plan(e)!!.occurrenceKey,plan(changed)!!.occurrenceKey)
        assertEquals(plan(e)!!.occurrenceKey,plan(e.copy(revision=9))!!.occurrenceKey)}
    @Test fun approvedMemberAliasesSurviveMergeAndSplit(){val original=plan(entity())!!;val split=plan(entity(id="split"))!!
        assertNotEquals(original.occurrenceKey,split.occurrenceKey)
        assertTrue(original.aliasKeys.intersect(split.aliasKeys.toSet()).isNotEmpty())}
    @Test fun independentCanonicalsWithSameBusinessIdAndTimeNeverShareReceipt(){val e=entity()
        val independent=e.copy(id="independent",members=e.members.map{it.copy(candidateId="independent-candidate",
            result=it.result.copy(observationId="independent-source",sourceMessageId="independent-message"))})
        val a=plan(e)!!;val b=plan(independent)!!
        assertNotEquals(a.occurrenceKey,b.occurrenceKey);assertTrue(a.aliasKeys.intersect(b.aliasKeys.toSet()).isEmpty())}
    @Test fun explicitCollectionCancelsPickupSignedDoesNot(){val e=entity(EntityType.PARCEL)
        assertNotNull(plan(e.copy(event=e.event.copy(parcel=e.event.parcel!!.copy(status=LogisticsStatus.SIGNED)))))
        assertNull(plan(e.copy(event=e.event.copy(parcel=e.event.parcel!!.copy(status=LogisticsStatus.COLLECTED)))))
        assertNull(plan(e.copy(pickupRequired=false)))}
    @Test fun crossMidnightQuietHoursAndDaytimeQuiet(){val quiet=QuietHours(true)
        val night=Instant.parse("2026-10-09T15:00:00Z")
        assertTrue(quiet.contains(night,zone));assertEquals(Instant.parse("2026-10-10T00:00:00Z"),quiet.nextAllowed(night,zone))
        assertFalse(quiet.contains(now,zone));val day=QuietHours(true,9*60,12*60)
        assertEquals(Instant.parse("2026-10-09T04:00:00Z"),day.nextAllowed(now,zone))}
    @Test fun quietHoursRespectDeviceZoneWithoutChangingEventInstant(){val c=ReminderConfig(quiet=QuietHours(true,10*60,13*60))
        val sh=plan(entity(),c)!!;val utc=plan(entity(),c,z=ZoneId.of("UTC"))!!
        assertEquals(sh.eventAt,utc.eventAt);assertNotEquals(sh.fireAt,utc.fireAt);assertEquals(sh.occurrenceKey,utc.occurrenceKey)}
    @Test fun allDayQuietAndTooLateMeetingDoNotSchedule(){assertNull(plan(entity(),ReminderConfig(quiet=QuietHours(true,0,0))))
        assertNull(plan(entity(EntityType.MEETING,time=now.minusSeconds(901))))}
    @Test fun simultaneousRemindersHaveStablePriorityAndNoDuplicateLane(){val task=plan(entity())!!;val meeting=plan(entity(EntityType.MEETING,id="m"))!!
        val parcel=plan(entity(EntityType.PARCEL,id="p"))!!
        assertEquals(listOf(meeting.id,task.id,parcel.id),ReminderPolicy.prioritized(listOf(parcel,task,meeting,task)).map{it.id})}
    @Test fun quietBoundaryAndDstGapAreDeterministic(){val q=QuietHours(true,22*60,8*60)
        assertFalse(q.contains(Instant.parse("2026-10-09T00:00:00Z"),zone))
        val dst=ZoneId.of("America/New_York");val gap=QuietHours(true,0,2*60+30)
        assertEquals(Instant.parse("2026-03-08T07:30:00Z"),gap.nextAllowed(Instant.parse("2026-03-08T06:00:00Z"),dst))}
    @Test fun extractorVersionCannotForgeExplicitUserCollection(){val e=entity(EntityType.PARCEL)
        val member=e.members.single().copy(result=e.members.single().result.copy(parserVersion="manual-completion"))
        val projected=EntityProjector.project(e.id,e.type,listOf(member),1)
        assertEquals(LogisticsStatus.AT_STATION,projected.event.parcel!!.status);assertTrue(projected.pickupRequired)
        val completed=EntityProjector.project(e.id,e.type,listOf(member.copy(explicitCompletion=true)),2)
        assertEquals(LogisticsStatus.COLLECTED,completed.event.parcel!!.status);assertFalse(completed.pickupRequired)}
}
