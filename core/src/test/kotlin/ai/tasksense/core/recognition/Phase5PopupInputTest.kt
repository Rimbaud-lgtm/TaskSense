package ai.tasksense.core.recognition

import ai.tasksense.core.SourceKind
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

/** Fictional equivalent grammar; no real notification text is persisted as a fixture. */
class Phase5PopupInputTest {
    @Test fun politeRelativeDeliveryRemainsTaskCandidateWithOriginalFiveMinuteAnchor() {
        val at=Instant.parse("2026-10-10T02:00:00Z")
        val input=AnalysisInput("fictional-popup","fictional-popup","fixture.popup",SourceKind.DEBUG_FIXTURE,
            at,at.plusSeconds(600),"Asia/Shanghai","请于5分钟后提交模拟课程报告电子版和模拟签字页。")
        val result=RuleBasedExtractor().recognize(input)
        assertEquals(Classification.TASK,result.classification)
        assertEquals(at.plusSeconds(300),result.event?.task?.deadline?.instant)
        assertTrue(result.event!!.requiresConfirmation)
        assertTrue(result.event!!.task!!.materials.containsAll(listOf("报告电子版","签字页")))
    }
}
