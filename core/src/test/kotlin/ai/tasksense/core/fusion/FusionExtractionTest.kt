package ai.tasksense.core.fusion

import ai.tasksense.core.SourceKind
import ai.tasksense.core.recognition.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class FusionExtractionTest {
    private fun parse(text:String)=RuleBasedExtractor().recognize(AnalysisInput("synthetic-id","family","fixture.jd",
        SourceKind.DEBUG_FIXTURE,Instant.parse("2026-10-08T02:00:00Z"),Instant.parse("2026-10-09T02:00:00Z"),"Asia/Shanghai",text))
    @Test fun extractsOnlyExplicitBusinessKeysAndLogisticsClock(){
        val result=parse("顺丰包裹已发货；运单号：SF123456789012；物流时间：2026年10月8日09:00；订单平台：JD；关联订单：DEMO-O001,DEMO-O002")
        assertEquals(Instant.parse("2026-10-08T01:00:00Z"),result.businessTime)
        assertEquals("SF123456789012",result.event?.parcel?.trackingNumber)
        assertEquals(listOf(OrderReference("JD","DEMO-O001"),OrderReference("JD","DEMO-O002")),result.event?.parcel?.orderReferences)
        assertEquals("JD",result.externalIds?.get("orderPlatform"))
    }
    @Test fun businessTimestampDoesNotBecomeMeetingSchedule(){
        val result=parse("会议通知；主题：合成组会；明天14点；会议ID：DEMO-M001；业务时间：2026年10月8日09:00")
        assertEquals(Instant.parse("2026-10-09T06:00:00Z"),result.event?.meeting?.scheduledTime?.instant)
        assertEquals("DEMO-M001",result.externalIds?.get("meetingId"))
    }
    @Test fun retainsFullTrackingWhenTailAlsoPresent(){
        val result=parse("顺丰包裹到达驿站；运单号：SF123456789012；运单尾号：9012")
        assertEquals("SF123456789012",result.event?.parcel?.trackingNumber)
        assertEquals("9012",result.event?.parcel?.trackingTail)
        assertNull(result.businessTime)
    }
    @Test fun taskIdentifierIsNeverInventedFromTitle(){
        assertNull(parse("请明天17点提交示例报告").externalIds)
        val result=parse("请明天17点提交示例报告；任务ID：DEMO-T001；事项上下文ID：DEMO-C001")
        assertEquals("DEMO-T001",result.externalIds?.get("taskId"))
        assertEquals("DEMO-C001",result.externalIds?.get("conversationId"))
    }
    @Test fun identifiedTaskCanChangeDeadlineWithoutRepeatingOriginalAction(){
        val r=parse("任务ID：DEMO-T001；截止改为后天17点")
        assertEquals(Classification.UPDATE,r.classification)
        assertEquals(EntityType.TASK,r.event?.type)
        assertEquals(Instant.parse("2026-10-10T09:00:00Z"),r.event?.task?.deadline?.instant)
        assertFalse(ReviewPolicy.canCreateEntity(r))
    }
}
