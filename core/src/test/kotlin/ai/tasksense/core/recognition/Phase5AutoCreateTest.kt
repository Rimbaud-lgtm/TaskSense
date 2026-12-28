package ai.tasksense.core.recognition

import ai.tasksense.core.SourceKind
import ai.tasksense.core.evaluation.phase51baseline.AutoCreatePolicy
import ai.tasksense.core.evaluation.phase51baseline.AutoCreateSettings
import ai.tasksense.core.evaluation.phase51baseline.MessageContext
import ai.tasksense.core.evaluation.phase51baseline.MessageDirection
import ai.tasksense.core.evaluation.phase51baseline.RecipientScope
import ai.tasksense.core.evaluation.phase51baseline.AutoCreateRule
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class Phase5AutoCreateTest {
    private val now=Instant.parse("2026-10-10T10:00:00Z")
    private val incoming=MessageContext(MessageDirection.INCOMING,RecipientScope.DIRECT_CURRENT_USER,true)
    private fun input(text:String="5分钟后要看见你的汇报表格",kind:SourceKind=SourceKind.DEBUG_FIXTURE)=AnalysisInput("p5","msg","fixture.p5",kind,now,now,"Asia/Shanghai",text)
    private fun decision(i:AnalysisInput=input(),context:MessageContext=incoming,settings:AutoCreateSettings=AutoCreateSettings(demoEnabled=true),admitted:Boolean=true,
        clock:Instant=now,quality:Boolean=false)=AutoCreatePolicy.decide(i,RuleBasedExtractor().recognize(i),context,settings,admitted,clock,quality)
    @Test fun explicitIncomingDemoCreatesWithoutPerItemConfirmation() {
        assertTrue(decision().allowed)
        assertTrue(decision().rules.contains(AutoCreateRule.DEMO_ONLY))
        assertTrue(decision(input("请你参加今天晚上八点组会")).allowed)
    }
    @Test fun realChannelRequiresIndependentQualityInAdditionToUserChoice() {
        val i=input(kind=SourceKind.SYSTEM_NOTIFICATION)
        assertFalse(decision(i,settings=AutoCreateSettings(enabled=true)).allowed)
        assertEquals("INDEPENDENT_QUALITY_NOT_VALIDATED",decision(i,settings=AutoCreateSettings(enabled=true)).blockedBy)
        assertTrue(decision(i,settings=AutoCreateSettings(enabled=true),quality=true).allowed)
        assertFalse(AutoCreatePolicy.RELEASE_QUALITY_VALIDATED)
    }
    @Test fun everyIdentityDirectionAndConsentGateRejects() {
        listOf(MessageContext(),incoming.copy(direction=MessageDirection.OUTGOING),incoming.copy(recipient=RecipientScope.GROUP),incoming.copy(reliable=false)).forEach {
            assertFalse(decision(context=it).allowed) }
        assertFalse(decision(settings=AutoCreateSettings()).allowed)
        assertFalse(decision(admitted=false).allowed)
        assertFalse(decision(clock=now.plusSeconds(300)).allowed)
    }
    @Test fun negativesUpdatesDateOnlyNamedOwnersAndVagueTimesStayReviewOnly() {
        listOf("5分钟后要看见你们的报告","请小明今天19点提交报告","请你明天提交报告","五分钟后你能发给我一份报告吗", "希望五分钟后你提交报告",
            "取消今天19点报告任务","你的报告延期到今天19点","老师说“要看见你的汇报”","今天17点看到你整理的图表，配色很棒",
            "请你今天19点或20点提交报告","请你今天19点提交报告；责任人：小李").forEach{assertFalse(it,decision(input(it)).allowed)}
        val i=input();val r=RuleBasedExtractor().recognize(i)
        assertFalse(AutoCreatePolicy.decide(i,r.copy(parserVersion="semantic-adapter-1.0"),incoming,AutoCreateSettings(demoEnabled=true),true,now).allowed)
    }
}
