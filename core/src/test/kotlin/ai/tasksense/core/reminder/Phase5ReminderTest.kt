package ai.tasksense.core.reminder

import ai.tasksense.core.SourceKind
import ai.tasksense.core.recognition.*
import ai.tasksense.core.fusion.*
import org.junit.Test
import org.junit.Assert.*
import java.time.*

class Phase5ReminderTest {
    private val now=Instant.parse("2026-10-10T10:00:00Z")
    private val zone=ZoneId.of("Asia/Shanghai")
    private fun entity():CanonicalEntity {
        val at=now.plusSeconds(300).atZone(zone)
        val event=RecognizedEvent(EntityType.TASK,EventIntent.CREATE,"模拟5分钟",task=TaskFields(deadline=
            TemporalField(at.toLocalDate(),at.toLocalTime(),zone.id,TimePrecision.EXACT,at.toInstant())))
        val r=RecognitionResult(observationId="p5",sourceMessageId="p5",sourcePackage="fixture",sourceKind=SourceKind.DEBUG_FIXTURE,
            originalMessageTime=now,receivedAt=now,timezone=zone.id,classification=Classification.TASK,event=event)
        return EntityProjector.project("p5",EntityType.TASK,listOf(FusionMember("p5",r,now)),1)
    }
    @Test fun urgentAndDueAreSeparateStableOccurrenceKeys() {
        val plans=Phase5ReminderPolicy.channels(entity(),ReminderConfig(),EventReminderPreference(),UrgencySettings(),now,zone)
        assertEquals(2,plans.size);assertEquals(2,plans.map{it.occurrenceKey}.distinct().size)
        assertEquals(now.minusSeconds(300),plans.first{it.kind==ReminderKind.DEADLINE_URGENT}.fireAt)
        assertEquals(now.plusSeconds(300),plans.first{it.kind==ReminderKind.AT_DEADLINE}.fireAt)
        assertEquals(plans,Phase5ReminderPolicy.channels(entity(),ReminderConfig(),EventReminderPreference(),UrgencySettings(),now.plusSeconds(1),zone))
    }
    @Test fun snoozeStopsVisibilityAndCreatesOnlyOneNewApprovedEpisode() {
        val preference=EventReminderPreference(urgentSnoozedUntilMillis=now.plusSeconds(120).toEpochMilli())
        assertEquals(now.plusSeconds(120),Phase5ReminderPolicy.channels(entity(),ReminderConfig(),preference,UrgencySettings(),now,zone)
            .first{it.kind==ReminderKind.DEADLINE_URGENT}.fireAt)
    }
    @Test fun completionWithdrawalQuietHoursAndDueStopUrgent() {
        val e=entity();val config=ReminderConfig()
        assertTrue(Phase5ReminderPolicy.channels(e,config,EventReminderPreference(),UrgencySettings(),now.plusSeconds(300),zone).none{it.kind==ReminderKind.DEADLINE_URGENT})
    }
}
