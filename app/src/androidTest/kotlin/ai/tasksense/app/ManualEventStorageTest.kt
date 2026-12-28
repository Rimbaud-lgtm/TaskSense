package ai.tasksense.app

import ai.tasksense.app.manual.ManualEventService
import ai.tasksense.app.recognition.*
import ai.tasksense.app.reminder.*
import ai.tasksense.core.SourceKind
import ai.tasksense.core.manual.*
import ai.tasksense.core.fusion.CanonicalState
import ai.tasksense.core.recognition.*
import ai.tasksense.core.reminder.*
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.*
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ManualEventStorageTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db:EventDatabase
    private lateinit var scope:CoroutineScope
    private lateinit var repo:RecognitionRepository
    private lateinit var service:ManualEventService
    private lateinit var reminders:ReminderRepository
    private val protector=KeystorePayloadProtector()
    private val alarms=mutableMapOf<String,ReminderPlan>()
    private var canNotify=true
    private val scheduler=object:ReminderScheduler{
        override fun canNotify()=canNotify
        override fun schedule(plan:ReminderPlan){alarms[plan.id]=plan}
        override fun cancel(id:String){alarms.remove(id)}
        override fun unschedule(id:String){alarms.remove(id)}
        override fun cancelAll(){alarms.clear()}
        override fun deliver(plan:ReminderPlan,audible:Boolean)=true
        override fun update(plan:ReminderPlan)=Unit
    }
    @Before fun setup(){require(context.packageName=="ai.tasksense.app.verification");open()}
    private fun open(){scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        db=Room.inMemoryDatabaseBuilder(context,EventDatabase::class.java).build();repo=RecognitionRepository(db,protector,scope)
        service=ManualEventService(repo.fusion);reminders=ReminderRepository(db,protector,repo,scheduler,scope)}
    @After fun close()=runBlocking{scope.coroutineContext[Job]?.cancelAndJoin();db.close()}
    private fun draft(source:SourceKind=SourceKind.MANUAL)=ManualEventDraft(title="公开合成科研会议",source=source,category=ManualCategory.MEETING,
        date=LocalDate.now().plusDays(4).toString(),time="14:00",endDate=LocalDate.now().plusDays(4).toString(),endTime="16:00",location="合成实验楼301",materials="开题PPT",notes="测试备注")
    @Test fun manualCreationBypassesAutomaticQualityAndIsAtomicAndIdempotent()=runBlocking{
        assertFalse(reminders.autoSettingsSnapshot().experimentalEnabled)
        val a=draft();val b=draft(SourceKind.IMAGE_IMPORT).copy(title="合成火车行程",category=ManualCategory.TRIP,imageDigest="a".repeat(64))
        val ids=service.save(listOf(a,b));assertEquals(ids,service.save(listOf(a,b)));assertEquals(2,db.events().canonicalCount())
        assertEquals(ids,service.save(listOf(a,b)))
        val stored=db.events().canonical(ids[0])!!;val entity=repo.fusion.snapshot(stored)
        assertEquals("MANUAL",entity.members.first().result.sourceKind.name);assertEquals("开题PPT",entity.event.schedule!!.materials)
        assertFalse(stored.fusionPayload!!.toString(Charsets.UTF_8).contains("合成实验楼"))
        reminders.reconcile();assertTrue(alarms.values.any{it.entityId==ids[0]});assertTrue(alarms.values.any{it.entityId==ids[1]})
        assertEquals("MANUAL",repo.fusion.evidence(db.events().allLinks().first()).reviewedBy)
        Unit
    }
    @Test fun fullEditClearFieldsCompleteRevokeRestoreShareIdentityAndCancelAlarms()=runBlocking{
        val d=draft();val id=service.save(listOf(d)).single();val old=repo.fusion.snapshot(db.events().canonical(id)!!)
        service.save(listOf(d.copy(token=UUID.randomUUID().toString(),entityId=id,expectedRevision=old.revision,title="已编辑",time="17:00",endTime="18:00",location="",materials="",notes="变更",leadMinutes="5")))
        reminders.reconcile();assertTrue(alarms.values.all{it.eventAt.atZone(ZoneId.systemDefault()).hour==17})
        assertEquals("已编辑",repo.fusion.snapshot(db.events().canonical(id)!!).event.title)
        repo.fusion.markDone(id);reminders.reconcile();assertTrue(alarms.isEmpty())
        var entity=repo.fusion.snapshot(db.events().canonical(id)!!);assertNull(entity.event.schedule!!.location);assertNull(entity.event.schedule!!.materials)
        assertEquals(EventIntent.COMPLETE,entity.event.intent)
        repo.fusion.rollbackLatest(id);reminders.reconcile();assertTrue(alarms.isNotEmpty())
        repo.fusion.archiveManual(id);reminders.reconcile();assertTrue(alarms.isEmpty())
        repo.fusion.rollbackLatest(id);reminders.reconcile();entity=repo.fusion.snapshot(db.events().canonical(id)!!)
        assertEquals(CanonicalState.ACTIVE,entity.state);assertEquals(id,entity.id);assertEquals(1,db.events().canonicalCount())
        assertEquals(5,reminders.preference(id).leadMinutes);assertTrue(alarms.isNotEmpty());Unit
    }
    @Test fun invalidBatchAndStaleEditsNeverPartiallySave()=runBlocking{
        assertTrue(runCatching{service.save(listOf(draft(),draft().copy(title="")))}.isFailure);assertEquals(0,db.events().canonicalCount())
        val d=draft();val id=service.save(listOf(d)).single()
        val count=db.events().allLinks().size
        assertTrue(runCatching{service.save(listOf(draft(),d.copy(token=UUID.randomUUID().toString(),entityId=id,expectedRevision=0)))}.isFailure)
        assertEquals(1,db.events().canonicalCount());assertEquals(count,db.events().allLinks().size);Unit
    }
    @Test fun distinctManualSameTitleAllowedButNoTimeOrPermissionCannotSchedule()=runBlocking{
        val d=draft().copy(time="",endTime="")
        val ids=service.save(listOf(d,d.copy(token=UUID.randomUUID().toString())))
        assertEquals(2,ids.distinct().size);reminders.reconcile();assertTrue(alarms.isEmpty())
        canNotify=false;service.save(listOf(draft()));reminders.reconcile();assertTrue(alarms.isEmpty())
        assertTrue(db.reminders().all().any{it.status=="IN_APP"});Unit
    }
    @Test fun oldCipherWithoutNewOptionalFieldStillBootstrapsAndSurvivesNewWrites()=runBlocking{
        val now=Instant.now();val old=RecognitionResult(observationId="legacy",sourceMessageId="legacy",sourcePackage="fixture.legacy",sourceKind=SourceKind.DEBUG_FIXTURE,
            originalMessageTime=now,receivedAt=now,timezone="Asia/Shanghai",classification=Classification.TASK,event=RecognizedEvent(EntityType.TASK,EventIntent.CREATE,"旧合成事项",task=TaskFields()))
        val oldJson=com.google.gson.JsonParser.parseString(ResultCodec.gson.toJson(old)).asJsonObject
        oldJson.getAsJsonObject("event").remove("schedule")
        val cipher=protector.encrypt(oldJson.toString().toByteArray(Charsets.UTF_8));val before=cipher.copyOf()
        db.events().saveObservation(StoredObservation("legacy","fixture.legacy","DEBUG_FIXTURE",0,0,"Asia/Shanghai",0,"TEST"))
        db.events().saveCandidate(StoredCandidate("legacy","legacy","DEBUG_FIXTURE","TASK","CONFIRMED",0,cipher))
        db.events().saveCanonical(StoredCanonicalEntity("old-id","legacy","TASK",0,cipher))
        repo.fusion.bootstrap();service.save(listOf(draft()));val stored=db.events().canonical("old-id")!!
        assertArrayEquals(before,stored.cipherPayload);assertNull(repo.fusion.snapshot(stored).event.schedule)
        assertEquals("旧合成事项",repo.fusion.snapshot(stored).event.title);assertEquals(2,db.events().canonicalCount());Unit
    }
    @Test fun encryptedDiskReopenRecoversDraftIdentityAndReminderPlans()=runBlocking{
        val name="manual-reopen-${UUID.randomUUID()}.db"
        scope.coroutineContext[Job]?.cancelAndJoin();db.close()
        scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        db=Room.databaseBuilder(context,EventDatabase::class.java,name).build();repo=RecognitionRepository(db,protector,scope)
        service=ManualEventService(repo.fusion)
        val d=draft();val id=service.save(listOf(d)).single()
        scope.coroutineContext[Job]?.cancelAndJoin();db.close()
        scope=CoroutineScope(SupervisorJob()+Dispatchers.Default);db=Room.databaseBuilder(context,EventDatabase::class.java,name).build()
        repo=RecognitionRepository(db,protector,scope);service=ManualEventService(repo.fusion)
        assertEquals(listOf(id),service.save(listOf(d)));assertEquals("开题PPT",repo.fusion.snapshot(db.events().canonical(id)!!).event.schedule!!.materials)
        reminders=ReminderRepository(db,protector,repo,scheduler,scope);reminders.reconcile(restore=true);assertTrue(alarms.values.any{it.entityId==id})
        scope.coroutineContext[Job]?.cancelAndJoin();db.close();context.deleteDatabase(name);open();Unit
    }
}
