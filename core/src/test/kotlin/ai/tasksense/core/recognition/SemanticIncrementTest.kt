package ai.tasksense.core.recognition

import ai.tasksense.core.SourceKind
import ai.tasksense.core.fusion.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class SemanticIncrementTest {
    @Test fun inferenceTimeoutReturnsToRulesAndNeverQueuesUnboundedNativeWork(){
        val entered=java.util.concurrent.CountDownLatch(1);val release=java.util.concurrent.CountDownLatch(1)
        val calls=java.util.concurrent.atomic.AtomicInteger()
        BoundedSemanticBackend({calls.incrementAndGet();entered.countDown();release.await();null},30).use{backend->
            val start=System.nanoTime();assertNull(backend.infer(SemanticRequest("PPI","anchor","UTC")))
            assertTrue((System.nanoTime()-start)/1_000_000<500);assertTrue(entered.await(1,java.util.concurrent.TimeUnit.SECONDS))
            repeat(5){assertNull(backend.infer(SemanticRequest("PPI","anchor","UTC")))}
            assertEquals(1,calls.get());release.countDown()
        }
    }
    private val now=Instant.parse("2026-10-12T00:00:00Z")
    private fun input(text:String)=AnalysisInput("new","thread","local.input",SourceKind.USER_INPUT,now,now,"Asia/Shanghai",text)
    private val owner=MessageContext(MessageDirection.SELF,RecipientScope.DIRECT_CURRENT_USER,true,conversationId="observed")
    private fun entity(id:String,title:String):CanonicalEntity {
        val result=RuleBasedExtractor().recognize(input("请你明天9点提交报告")).copy(event=RecognizedEvent(EntityType.TASK,EventIntent.CREATE,title,task=TaskFields()),semantic=SemanticEvidence(SemanticAction.CREATE_TASK,.99,"fixture",context=owner))
        return CanonicalEntity(id,EntityType.TASK,CanonicalState.ACTIVE,result.event!!,listOf(FusionMember(id,result,now)),1)
    }
    @Test fun uniqueSemanticSimilarityDoesNotBecomeStrongIdentityAndNamesCannotSelectBetweenTwo(){
        val s=SemanticEvidence(SemanticAction.UPDATE_TIME,.999,"fixture",objectText="周报",context=owner)
        val all=listOf(entity("a","制造部周报"),entity("b","科研部周报"))
        val resolver=ConversationEventResolver()
        assertEquals(2,resolver.resolve(input("周报改到周四"),s,all).size)
        assertFalse(resolver.resolve(input("周报改到周四"),s,all.take(1)).single().reliable)
        val selected=resolver.resolve(input("周报改到周四"),s.copy(context=owner.copy(explicitTargetId="b")),all).single()
        assertEquals("b",selected.entityId);assertTrue(selected.reliable)
    }
    @Test fun crossConversationAndMissingTargetsNeverCreateAnUpdateTarget(){
        val s=SemanticEvidence(SemanticAction.CANCEL,.999,"fixture",context=owner.copy(conversationId="different"))
        assertTrue(ConversationEventResolver().resolve(input("先别交了"),s,listOf(entity("a","PPI"))).isEmpty())
        assertTrue(ConversationEventResolver().resolve(input("先别交了"),s.copy(context=owner.copy(explicitTargetId="missing")),listOf(entity("a","PPI"))).isEmpty())
    }
    @Test fun everyActionRequiresIndependentEvidenceEvenWhenUserEnablesAllSwitches(){
        val settings=SemanticSettings("ASSIST",SemanticAction.entries.map{it.name}.toSet())
        val auto=AutoCreateSettings(experimentalEnabled=true,experimentalSources=setOf("local.input"))
        for(action in listOf(SemanticAction.CREATE_TASK,SemanticAction.UPDATE_TIME,SemanticAction.UPDATE_FIELDS,SemanticAction.CANCEL,SemanticAction.RESTORE,SemanticAction.COMPLETE)){
            val s=SemanticEvidence(action,1.0,"fixture",targets=listOf(ActionTarget("a",1,true,"USER_SELECTED_TARGET")),context=owner)
            assertEquals("INDEPENDENT_ACTION_QUALITY_NOT_VALIDATED",ActionSafetyPolicy.decide(s,input("动作"),settings,auto,true,now).reason)
        }
    }
    @Test fun controlledAdmissionRejectsUnsafeOwnerSourceStaleLowScoreAndAmbiguity(){
        val action=SemanticAction.CANCEL;val settings=SemanticSettings("ASSIST",setOf(action.name));val auto=AutoCreateSettings(experimentalEnabled=true,experimentalSources=setOf("local.input"))
        val s=SemanticEvidence(action,1.0,"fixture",targets=listOf(ActionTarget("a",1,true,"EXPLICIT")),context=owner)
        fun allowed(v:SemanticEvidence=s,admitted:Boolean=true,time:Instant=now)=ActionSafetyPolicy.decide(v,input("取消PPI"),settings,auto,admitted,time,setOf(action)).allowed
        assertTrue(allowed());assertFalse(allowed(admitted=false));assertFalse(allowed(s.copy(context=MessageContext())))
        assertFalse(allowed(s.copy(flags=SemanticSafety.flags("如果下雨就取消"))))
        assertFalse(allowed(s.copy(flags=SemanticSafety.flags("别取消原来的会议"))))
        assertFalse(allowed(s.copy(targets=s.targets!!+ActionTarget("b",1,true,"EXPLICIT"))))
        assertFalse(allowed(s.copy(score=.5)));assertFalse(allowed(time=now.plusSeconds(86401)))
    }
    @Test fun invalidModelSpansAndExceptionsFailClosedAndPpiIsNeverChangedToPpt(){
        val engine=SemanticIntentEngine{SemanticProposal(schema="2.0",classification=Classification.UNKNOWN,action=SemanticAction.CREATE_TASK,score=.9,objectSpan=TextSpan(3,6))}
        assertEquals("PPI",engine.analyze(input("明早交PPI"),owner,emptyList())!!.objectText)
        val bad=SemanticIntentEngine{SemanticProposal(schema="2.0",classification=Classification.UNKNOWN,action=SemanticAction.CANCEL,score=.9,objectSpan=TextSpan(0,9999))}
        assertNull(bad.analyze(input("PPI"),owner,emptyList()))
        assertNull(SemanticIntentEngine{error("failed")}.analyze(input("PPI"),owner,emptyList()))
    }
}
