package ai.tasksense.app

import ai.tasksense.app.recognition.*
import ai.tasksense.app.reminder.*
import ai.tasksense.core.*
import ai.tasksense.core.recognition.*
import ai.tasksense.core.fusion.*
import ai.tasksense.core.reminder.*
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.*

@RunWith(AndroidJUnit4::class)
class SemanticTransactionTest {
    private val ctx get()=InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db:EventDatabase;private lateinit var scope:CoroutineScope;private lateinit var repo:RecognitionRepository;private lateinit var reminders:ReminderRepository
    private val protector=KeystorePayloadProtector();private var turn=0;private val base=Instant.parse("2027-03-01T00:00:00Z")
    private val alarms=mutableMapOf<String,ReminderPlan>()
    private val scheduler=object:ReminderScheduler{override fun canNotify()=true;override fun schedule(plan:ReminderPlan){alarms[plan.id]=plan}
        override fun cancel(id:String){alarms.remove(id)};override fun unschedule(id:String){alarms.remove(id)};override fun cancelAll(){alarms.clear()}
        override fun deliver(plan:ReminderPlan,audible:Boolean)=true;override fun update(plan:ReminderPlan)=Unit}
    @Before fun setup(){require(ctx.packageName=="ai.tasksense.app.verification");scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        db=Room.inMemoryDatabaseBuilder(ctx,EventDatabase::class.java).build();repo=RecognitionRepository(db,protector,scope)
        reminders=ReminderRepository(db,protector,repo,scheduler,scope,{base},{ZoneId.of("Asia/Shanghai")})}
    @After fun close()=runBlocking{scope.coroutineContext[Job]?.cancelAndJoin();db.close()}
    private suspend fun candidate(action:SemanticAction,id:String?=null,time:String?=null,materials:List<String> = emptyList(),at:Instant=base.plusSeconds(++turn*30L)):String {
        val text="模拟语义事务 $turn";val raw=RawNotification("fixture.semantic","message-$turn",at,at,"Asia/Shanghai",text=text,kind=SourceKind.DEBUG_FIXTURE)
        val obs=(NotificationNormalizer("self").normalize(raw,CapturePolicy()) as NormalizationResult.Accepted).observation
        val target=id?.let{db.events().canonical(it)}
        val s=SemanticEvidence(action,1.0,"MOCK_TRANSACTION_ONLY",objectText="PPI",timeExpression=time,materials=materials,
            targets=target?.let{listOf(ActionTarget(it.id,it.revision,true,"USER_SELECTED_TARGET"))}.orEmpty(),context=MessageContext(MessageDirection.INCOMING,RecipientScope.DIRECT_CURRENT_USER,true,"visible-test",id))
        val result=RuleBasedExtractor().recognize(AnalysisInput(obs.observationId,obs.sourceMessageId,raw.packageName,raw.kind,at,at,raw.timezone,text)).copy(semantic=s)
        repo.accept(obs,result){true};return obs.observationId
    }
    private suspend fun apply(c:String,id:String?=null,automatic:Boolean=false):String {
        val revision=id?.let{db.events().canonical(it)!!.revision}
        val result=repo.fusion.applySemanticAction(c,id,revision,automatic,ActionAdmission(true,"CONTROLLED_FIXTURE"));reminders.reconcile();return result
    }
    @Test fun sixActionChainSharesOneIdAndUndoRestoresCancelledReminderState()=runBlocking{
        val create=candidate(SemanticAction.CREATE_TASK,time="明天9点");val id=apply(create)
        assertEquals(id,apply(create));assertEquals(1,db.events().canonicalCount());assertTrue(alarms.isNotEmpty())
        apply(candidate(SemanticAction.UPDATE_TIME,id,"下午3点"),id)
        var e=repo.fusion.snapshot(db.events().canonical(id)!!)
        assertEquals("2027-03-02T07:00:00Z",e.event.task!!.deadline!!.instant.toString())
        assertTrue(alarms.values.all{it.eventAt==e.event.task!!.deadline!!.instant})
        apply(candidate(SemanticAction.UPDATE_FIELDS,id,materials=listOf("导师签字页")),id)
        apply(candidate(SemanticAction.CANCEL,id),id);assertTrue(alarms.isEmpty())
        apply(candidate(SemanticAction.RESTORE,id),id);assertTrue(alarms.isNotEmpty())
        apply(candidate(SemanticAction.COMPLETE,id),id);assertTrue(alarms.isEmpty())
        e=repo.fusion.snapshot(db.events().canonical(id)!!);assertEquals(EventIntent.COMPLETE,e.event.intent);assertEquals(listOf("导师签字页"),e.event.task!!.materials)
        repo.fusion.rollbackLatest(id);reminders.reconcile();assertTrue(alarms.isNotEmpty());assertEquals(1,db.events().canonicalCount())
        assertEquals(id,repo.fusion.snapshot(db.events().canonical(id)!!).id);assertTrue(db.events().entityHistory(id).size>=7)
        Unit
    }
    @Test fun staleRevisionOutOfOrderAndRevocationRollbackWithoutExtraEntity()=runBlocking{
        val id=apply(candidate(SemanticAction.CREATE_TASK,time="明天9点"))
        val stale=candidate(SemanticAction.UPDATE_TIME,id,"明天15点")
        apply(candidate(SemanticAction.UPDATE_FIELDS,id,materials=listOf("报告")),id)
        assertTrue(runCatching{apply(stale,id)}.isFailure)
        val late=candidate(SemanticAction.CANCEL,id,at=base)
        assertTrue(runCatching{apply(late,id)}.isFailure)
        val cancel=candidate(SemanticAction.CANCEL,id);val version=db.events().canonical(id)!!.revision
        var checks=0
        assertTrue(runCatching{repo.fusion.applySemanticAction(cancel,id,version,valid={++checks<2})}.isFailure)
        assertEquals(version,db.events().canonical(id)!!.revision);assertEquals("PENDING",db.events().candidate(cancel)!!.reviewState);assertEquals(1,db.events().canonicalCount());Unit
    }
    @Test fun missingTargetAndDuplicateProcessingNeverInventEntities()=runBlocking{
        val missing=candidate(SemanticAction.COMPLETE)
        assertTrue(runCatching{apply(missing,"does-not-exist")}.isFailure);assertEquals(0,db.events().canonicalCount())
        val id=apply(candidate(SemanticAction.CREATE_TASK,time="明天9点"))
        val update=candidate(SemanticAction.UPDATE_FIELDS,id,materials=listOf("签字页"));apply(update,id)
        val history=db.events().entityHistory(id).size;repeat(3){apply(update,id)}
        assertEquals(history,db.events().entityHistory(id).size);assertEquals(1,db.events().canonicalCount());Unit
    }
    @Test fun oldPayloadAndNewSettingsRemainEncryptedAndLegacyManualCreationWorks()=runBlocking{
        reminders.setSemanticSettings(SemanticSettings("SHADOW"));reminders.setDomainTerms(listOf(DomainTerm("PPI",listOf("工作指标"),"项目进展信息","科研",listOf("上交PPI"),1)))
        val cipher=db.reminders().setting("semantic-terms")!!.cipherPayload;assertFalse(cipher.toString(Charsets.UTF_8).contains("PPI"))
        assertEquals("PPI",reminders.domainTerms().single().term);assertEquals("SHADOW",reminders.semanticSettings().mode)
        val id=repo.fusion.saveManualBatch(listOf(ai.tasksense.core.manual.ManualEventDraft(title="保留v13手动事项"))).single()
        assertNull(repo.fusion.snapshot(db.events().canonical(id)!!).members.first().result.semantic)
        repo.fusion.archiveManual(id);repo.fusion.rollbackLatest(id);assertEquals("ACTIVE",db.events().canonical(id)!!.state);Unit
    }
}
