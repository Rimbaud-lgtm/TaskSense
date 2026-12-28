package ai.tasksense.core.recognition

import ai.tasksense.core.SourceKind
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class PeriodicReportExperienceTest {
    @Test fun explicitPeriodicReportsBecomeTimedReviewCandidatesWithOwnerGateIntact() {
        val at=Instant.parse("2026-10-10T07:00:00Z")
        val extractor=ReplaceableExtractor()
        val input=AnalysisInput("isolated-reports","reports-family","fixture.reports",SourceKind.SYSTEM_NOTIFICATION,
            at,at.plusSeconds(1),"Asia/Shanghai","请于5分钟后提交模拟周报和月报")
        val result=extractor.recognize(input)
        assertEquals(Classification.TASK,result.classification)
        assertEquals(EventIntent.CREATE,result.event!!.intent)
        assertEquals(at.plusSeconds(300),result.event!!.task!!.deadline!!.instant)
        assertTrue(result.event!!.title.contains("周报和月报"))
        val enabled=AutoCreateSettings(experimentalEnabled=true,experimentalSources=setOf(input.sourcePackage))
        assertFalse(AutoCreatePolicy.decide(input,result,MessageContext(),enabled,true,at.plusSeconds(1)).allowed)
        assertTrue(AutoCreatePolicy.decide(input,result,MessageContext(MessageDirection.INCOMING,RecipientScope.DIRECT_CURRENT_USER,true),
            enabled,true,at.plusSeconds(1)).allowed)
        listOf("最近的周报和月报怎么样？","我喜欢看周报","收到月报了").forEach { text ->
            assertEquals(Classification.CHAT,extractor.recognize(input.copy(text=text)).classification)
        }
        val cancelled=extractor.recognize(input.copy(text="不用提交周报和月报了"))
        assertEquals(Classification.CANCEL,cancelled.classification)
        assertFalse(AutoCreatePolicy.decide(input.copy(text="不用提交周报和月报了"),cancelled,MessageContext(),enabled,true,at).allowed)
    }
}
