package ai.tasksense.app

import ai.tasksense.app.recognition.*
import ai.tasksense.app.reminder.*
import ai.tasksense.core.*
import ai.tasksense.core.calendar.CalendarProjection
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

@RunWith(AndroidJUnit4::class)
class Phase5StorageTest {
    private val ctx get()=InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db:EventDatabase
    private lateinit var scope:CoroutineScope
    private lateinit var repository:RecognitionRepository
    private lateinit var reminders:ReminderRepository
    private val protector=KeystorePayloadProtector()
    private var now=Instant.parse("2026-10-10T10:00:00Z")
    private var sequence=0
    private val normalizer=NotificationNormalizer("self")
    private val scheduler=object:ReminderScheduler {
        val alarms=mutableMapOf<String,ReminderPlan>();val delivered=mutableListOf<ReminderPlan>()
        override fun canNotify()=true
        override fun schedule(plan:ReminderPlan){alarms[plan.id]=plan}
        override fun cancel(id:String){alarms.remove(id)}
        override fun unschedule(id:String){alarms.remove(id)}
        override fun cancelAll(){alarms.clear()}
        override fun deliver(plan:ReminderPlan,audible:Boolean):Boolean {delivered+=plan;return true}
        override fun update(plan:ReminderPlan)=Unit
    }
    @Before fun setup(){require(ctx.packageName=="ai.tasksense.app.verification");scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        db=Room.inMemoryDatabaseBuilder(ctx,EventDatabase::class.java).build()
        repository=RecognitionRepository(db,protector,scope)
        reminders=ReminderRepository(db,protector,repository,scheduler,scope,{now},{ZoneId.of("Asia/Shanghai")})}
    @After fun close()=runBlocking{scope.coroutineContext[Job]?.cancelAndJoin();db.close()}
    private suspend fun accept(text:String="5分钟后要看见你的汇报表格",context:MessageContext=MessageContext(MessageDirection.INCOMING,RecipientScope.DIRECT_CURRENT_USER,true),
        sourceKind:SourceKind=SourceKind.DEBUG_FIXTURE,key:String="p5-${sequence++}",valid:()->Boolean={true}):String {
        val raw=RawNotification("fixture.p5test",key,now,now,"Asia/Shanghai",text=text,kind=sourceKind,messageContext=context)
        val obs=(normalizer.normalize(raw,CapturePolicy(true,setOf(raw.packageName))) as NormalizationResult.Accepted).observation
        LocalRecognitionCoordinator(repository,{true},autoSettings={AutoCreateSettings(enabled=true,demoEnabled=true)},now={now}).accept(raw,obs,valid)
        return obs.observationId
    }
    @Test fun automaticCommitCreatesOneCanonicalSchedulesDistinctChannelsAndClaimsOnce()=runBlocking {
        val candidate=accept();val stored=db.events().canonicalFor(candidate)!!
        assertEquals("CONFIRMED",db.events().candidate(candidate)!!.reviewState)
        assertTrue(db.events().entityHistory(stored.id).any{it.action=="AUTO_CREATED"})
        val link=db.events().candidateLinks(candidate).single()
        assertEquals("AUTO_CREATED",repository.fusion.evidence(link).reviewedBy)
        assertTrue(repository.fusion.evidence(link).matchBasis.contains("EXACT_FUTURE_TIME"))
        reminders.reconcile();reminders.noticeAutoCreated(stored.id);repeat(3){reminders.deliverDue()}
        assertEquals(1,db.events().canonicalCount())
        assertEquals(1,scheduler.delivered.count{it.kind==ReminderKind.AUTO_CREATED_NOTICE})
        assertEquals(1,scheduler.delivered.count{it.kind==ReminderKind.DEADLINE_URGENT})
        assertTrue(scheduler.alarms.values.any{it.kind==ReminderKind.AT_DEADLINE&&it.fireAt==now.plusSeconds(300)})
        assertFalse(link.cipherPayload.toString(Charsets.UTF_8).contains("要看见"))
        assertEquals(now.plusSeconds(300),repository.fusion.snapshot(stored).event.task!!.deadline!!.instant)
    }
    @Test fun editRevokeRestorePreserveIdEvidenceHistoryAndInvalidateOldAlarms()=runBlocking {
        val c=accept();val id=db.events().canonicalFor(c)!!.id
        val original=repository.fusion.snapshot(db.events().canonical(id)!!).members.first().result
        val time=now.plusSeconds(3600).atZone(ZoneId.of("Asia/Shanghai"))
        repository.fusion.editTime(id,TemporalField(time.toLocalDate(),time.toLocalTime(),time.zone.id,TimePrecision.EXACT,time.toInstant()))
        reminders.reconcile()
        assertEquals(time.toInstant(),repository.fusion.snapshot(db.events().canonical(id)!!).event.task!!.deadline!!.instant)
        assertTrue(scheduler.alarms.values.all{it.eventAt==time.toInstant()})
        repository.fusion.revokeAutoCreation(id);reminders.reconcile();assertTrue(scheduler.alarms.isEmpty())
        assertNull(CalendarProjection.entry(repository.fusion.snapshot(db.events().canonical(id)!!),time.zone,now))
        repository.fusion.rollbackLatest(id);reminders.reconcile();assertEquals(1,db.events().canonicalCount())
        val restored=repository.fusion.snapshot(db.events().canonical(id)!!)
        assertEquals(original,restored.members.first().result)
        assertEquals(time.toInstant(),restored.event.task!!.deadline!!.instant)
        assertTrue(db.events().entityHistory(id).map{it.action}.containsAll(listOf("AUTO_CREATED","USER_TIME_EDITED","AUTO_CREATE_REVOKED","ROLLBACK")))
    }
    @Test fun ambiguityAndRealUnvalidatedQualityNeverCreateFormalEntities()=runBlocking {
        accept(context=MessageContext());accept(context=MessageContext(MessageDirection.OUTGOING,RecipientScope.DIRECT_CURRENT_USER,true))
        accept(context=MessageContext(MessageDirection.INCOMING,RecipientScope.GROUP,true));accept(text="请你明天提交报告")
        accept(text="申请表先别交了，这项要求撤掉");accept(sourceKind=SourceKind.SYSTEM_NOTIFICATION)
        assertEquals(0,db.events().canonicalCount());reminders.reconcile();assertTrue(scheduler.alarms.isEmpty())
    }
    @Test fun consentRevocationRollsBackWholeAutomaticTransaction()=runBlocking {
        var checks=0
        accept(valid={++checks<5})
        assertEquals(0,db.events().canonicalCount());assertTrue(db.events().allLinks().isEmpty())
    }
    @Test fun laterVersionOfSameNotificationThreadRequiresReview()=runBlocking {
        accept(key="one-thread")
        val next=accept(text="6分钟后要看见你的汇报表格",key="one-thread")
        assertEquals(1,db.events().canonicalCount());assertEquals("PENDING",db.events().candidate(next)!!.reviewState)
    }
    @Test fun completionAndSnoozeClearUrgentAndDeadlineDeliversOnce()=runBlocking {
        val c=accept();val id=db.events().canonicalFor(c)!!.id
        reminders.reconcile();reminders.deliverDue()
        reminders.setPreference(id,EventReminderPreference(urgentSnoozedUntilMillis=now.plusSeconds(120).toEpochMilli()))
        assertTrue(scheduler.alarms.values.any{it.kind==ReminderKind.DEADLINE_URGENT&&it.fireAt==now.plusSeconds(120)})
        now=now.plusSeconds(300);repeat(3){reminders.deliverDue()}
        assertEquals(1,scheduler.delivered.count{it.kind==ReminderKind.AT_DEADLINE})
        repository.fusion.markDone(id);reminders.reconcile();assertTrue(scheduler.alarms.isEmpty())
    }
    @Test fun encryptedSettingsRoundTripAndDefaultsDoNotBypassQuality()=runBlocking {
        reminders.setAutoSettings(AutoCreateSettings(enabled=true,demoEnabled=true));reminders.setUrgency(UrgencySettings(7))
        val auto=db.reminders().setting("auto-create")!!
        assertFalse(auto.cipherPayload.toString(Charsets.UTF_8).contains("demoEnabled"))
        assertEquals(true,ResultCodec.gson.fromJson(protector.decrypt(auto.cipherPayload).toString(Charsets.UTF_8),AutoCreateSettings::class.java).demoEnabled)
        assertFalse(AutoCreatePolicy.RELEASE_QUALITY_VALIDATED)
    }
    @Test fun automaticHistorySettingsAndDeliveryClaimsSurviveDatabaseReopen()=runBlocking {
        scope.coroutineContext[Job]?.cancelAndJoin();db.close()
        val name="phase5-owned-restart.db";ctx.deleteDatabase(name)
        fun open(){scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
            db=Room.databaseBuilder(ctx,EventDatabase::class.java,name).addMigrations(EventMigrations.FROM_1_TO_2,EventMigrations.FROM_2_TO_3).build()
            repository=RecognitionRepository(db,protector,scope)
            reminders=ReminderRepository(db,protector,repository,scheduler,scope,{now},{ZoneId.of("Asia/Shanghai")})}
        open();val c=accept();val id=db.events().canonicalFor(c)!!.id
        reminders.setAutoSettings(AutoCreateSettings(demoEnabled=true));reminders.reconcile();reminders.deliverDue()
        val delivered=scheduler.delivered.size
        scope.coroutineContext[Job]?.cancelAndJoin();db.close();open()
        reminders.reconcile(restore=true);reminders.deliverDue()
        assertEquals(id,db.events().canonicalFor(c)!!.id);assertEquals(delivered,scheduler.delivered.size)
        assertTrue(db.events().entityHistory(id).any{it.action=="AUTO_CREATED"})
        assertNotNull(db.reminders().setting("auto-create"))
        repository.fusion.revokeAutoCreation(id);reminders.reconcile();assertTrue(scheduler.alarms.isEmpty())
    }
}
