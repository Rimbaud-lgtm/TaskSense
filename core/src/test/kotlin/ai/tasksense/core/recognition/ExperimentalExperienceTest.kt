package ai.tasksense.core.recognition

import ai.tasksense.core.SourceKind
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ExperimentalExperienceTest {
    private val at=Instant.parse("2026-10-10T02:00:00Z")
    private val incoming=MessageContext(MessageDirection.INCOMING,RecipientScope.DIRECT_CURRENT_USER,true)
    private fun input(text:String,kind:SourceKind=SourceKind.SYSTEM_NOTIFICATION,source:String="com.example.tasks")=
        AnalysisInput("isolated","family",source,kind,at,at.plusSeconds(1),"Asia/Shanghai",text)
    private fun check(i:AnalysisInput,ctx:MessageContext=incoming,setting:AutoCreateSettings=AutoCreateSettings(experimentalEnabled=true,experimentalSources=setOf(i.sourcePackage)),admitted:Boolean=true)=
        AutoCreatePolicy.decide(i,RuleBasedExtractor().recognize(i),ctx,setting,admitted,at.plusSeconds(1))
    @Test fun feedbackGrammarGetsExactTimeAndExperimentalDecisionWithoutClaimingQuality() {
        val cases=mapOf("今天13点前要看见你的科研汇报" to at.plusSeconds(10800),
            "请于5分钟后提交研究生开题报告电子版和导师签字确认页。" to at.plusSeconds(300))
        cases.forEach{(text,time)->val i=input(text);val result=RuleBasedExtractor().recognize(i)
            assertEquals(Classification.TASK,result.classification);assertEquals(time,result.event!!.task!!.deadline!!.instant)
            assertTrue(check(i).allowed);assertTrue(check(i).rules.contains(AutoCreateRule.EXPERIMENTAL_USER_OPT_IN))}
        assertFalse(AutoCreatePolicy.RELEASE_QUALITY_VALIDATED)
    }
    @Test fun optInDoesNotMigrateFromLegacyOrBroadenToOtherSources() {
        val i=input("请于5分钟后提交报告")
        assertFalse(check(i,setting=AutoCreateSettings(enabled=true)).allowed)
        assertFalse(check(i,setting=AutoCreateSettings(experimentalEnabled=true,experimentalSources=setOf("another.source"))).allowed)
        assertFalse(check(i,admitted=false).allowed)
    }
    @Test fun unknownOutgoingGroupsExpiredNegatedAndCancelledCannotAutoCreate() {
        val i=input("今天13点前要看见你的科研汇报")
        listOf(MessageContext(),incoming.copy(direction=MessageDirection.OUTGOING),incoming.copy(recipient=RecipientScope.GROUP),incoming.copy(reliable=false)).forEach{assertFalse(check(i,it).allowed)}
        listOf("请你今天8点提交报告","申请表先别交了","取消今天13点报告任务","希望5分钟后看到报告","你们今天13点提交报告","请你明天提交报告").forEach{assertFalse(it,check(input(it)).allowed)}
    }
    @Test fun explicitlyOwnedInputCanCreateButCannotSpoofNotificationDirection() {
        val own=MessageContext(MessageDirection.SELF,RecipientScope.DIRECT_CURRENT_USER,true)
        val i=input("请于5分钟后提交报告",SourceKind.USER_INPUT,"local.input")
        assertTrue(check(i,own).allowed);assertTrue(check(i,own).rules.contains(AutoCreateRule.USER_DECLARED_SELF))
        assertFalse(check(input(i.text!!),own).allowed)
    }
}
