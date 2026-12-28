package ai.tasksense.app

import ai.tasksense.app.recognition.*
import ai.tasksense.app.reminder.*
import ai.tasksense.core.*
import ai.tasksense.core.fusion.*
import ai.tasksense.core.recognition.*
import ai.tasksense.core.reminder.*
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.database.sqlite.SQLiteDatabase
import com.google.gson.JsonParser
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.*

@RunWith(AndroidJUnit4::class)
class Phase3ReminderTest {
    private val ctx get()=InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db:EventDatabase
    private lateinit var scope:CoroutineScope
    private lateinit var recognition:RecognitionRepository
    private lateinit var reminders:ReminderRepository
    private var now=Instant.parse("2026-10-09T02:00:00Z")
    private var deviceZone=ZoneId.of("Asia/Shanghai")
    private val protector=KeystorePayloadProtector()
    private val scheduler=FakeScheduler()
    private val normalizer=NotificationNormalizer("self")
    private var sequence=0
    private class FakeScheduler:ReminderScheduler {
        var permitted=true;var rejectPublication=false;var rejectSchedule=false
        val alarms=mutableMapOf<String,ReminderPlan>()
        val delivered=mutableListOf<Pair<ReminderPlan,Boolean>>()
        val refreshed=mutableListOf<ReminderPlan>()
        var scheduledCount=0
        override fun canNotify()=permitted
        override fun schedule(plan:ReminderPlan){if(rejectSchedule)throw IllegalStateException("Synthetic scheduler unavailable")
            alarms[plan.id]=plan;scheduledCount++}
        override fun unschedule(id:String){alarms.remove(id)}
        override fun cancel(id:String){unschedule(id)}
        override fun deliver(plan:ReminderPlan,audible:Boolean):Boolean{if(!permitted||rejectPublication)return false;delivered+=plan to audible;return true}
        override fun update(plan:ReminderPlan){refreshed+=plan}
        override fun cancelAll(){alarms.clear()}
    }
    private fun wire(){recognition=RecognitionRepository(db,protector,scope)
        reminders=ReminderRepository(db,protector,recognition,scheduler,scope,{now},{deviceZone},phase5Channels=false)}
    @Before fun setup(){require(ctx.packageName.endsWith(".verification"));scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        db=Room.inMemoryDatabaseBuilder(ctx,EventDatabase::class.java).build();wire()}
    @After fun close()=runBlocking{scope.coroutineContext[Job]?.cancelAndJoin();db.close()}
    private fun result(type:EntityType=EntityType.TASK,intent:EventIntent=EventIntent.CREATE,
        time:Instant=now.plusSeconds(7200),source:String="first",status:LogisticsStatus=LogisticsStatus.AT_STATION,
        identity:Boolean=true):RecognitionResult {
        val id="synthetic-${sequence++}";val local=time.atZone(deviceZone)
        val temporal=TemporalField(local.toLocalDate(),local.toLocalTime(),deviceZone.id,TimePrecision.EXACT,time)
        val event=RecognizedEvent(type,intent,"合成提醒测试",task=if(type==EntityType.TASK)TaskFields(deadline=temporal)else null,
            meeting=if(type==EntityType.MEETING)MeetingFields(temporal)else null,
            parcel=if(type==EntityType.PARCEL)ParcelFields("顺丰","SF123456789012",status=status)else null)
        return RecognitionResult(observationId=id,sourceMessageId=id,sourcePackage="fixture.$source",sourceKind=SourceKind.DEBUG_FIXTURE,
            originalMessageTime=now.plusSeconds(sequence.toLong()),receivedAt=now,timezone=deviceZone.id,
            classification=when(intent){EventIntent.UPDATE,EventIntent.COMPLETE->Classification.UPDATE;EventIntent.CANCEL->Classification.CANCEL
                else->Classification.valueOf(type.name)},event=event,
            externalIds=if(!identity)null else when(type){EntityType.TASK->mapOf("taskId" to "SYN-T001");EntityType.MEETING->mapOf("meetingId" to "SYN-M001");else->null},
            businessTime=now.plusSeconds(sequence.toLong()))
    }
    private suspend fun accept(r:RecognitionResult):String {
        val raw=RawNotification(r.sourcePackage,r.observationId,r.originalMessageTime,now,r.timezone,text="合成提醒",kind=r.sourceKind)
        val obs=(normalizer.normalize(raw,CapturePolicy(true,setOf(raw.packageName))) as NormalizationResult.Accepted).observation
        recognition.accept(obs,r.copy(observationId=obs.observationId,sourceMessageId=obs.sourceMessageId)){true}
        return obs.observationId
    }
    private suspend fun root(r:RecognitionResult=result()):String{val candidate=accept(r);recognition.confirm(candidate)
        reminders.reconcile();return db.events().canonicalFor(candidate)!!.id}
    private suspend fun approve(candidate:String){val link=db.events().candidateLinks(candidate).first{it.reviewState=="PENDING"}
        recognition.fusion.approveLink(link.id);if(!db.events().link(link.id)!!.active)recognition.fusion.approveLink(link.id);reminders.reconcile()}
    private suspend fun active()=db.reminders().all().filter{it.status !in setOf("CANCELLED","EXPIRED")}
    @Test fun pendingDoesNotScheduleConfirmedTaskHasOneAlarm()=runBlocking {
        val c=accept(result());reminders.reconcile();assertTrue(scheduler.alarms.isEmpty())
        recognition.confirm(c);reminders.reconcile();assertEquals(1,scheduler.alarms.size)
        assertEquals(now.plusSeconds(3600),scheduler.alarms.values.single().fireAt)
        repeat(10){recognition.confirm(c);reminders.reconcile()};assertEquals(1,scheduler.scheduledCount)
    }
    @Test fun sameParcelFromThreeSourcesSchedulesAndDeliversOnce()=runBlocking {
        val id=root(result(EntityType.PARCEL));val a=accept(result(EntityType.PARCEL,source="cainiao",status=LogisticsStatus.READY_FOR_PICKUP))
        val b=accept(result(EntityType.PARCEL,source="alipay",status=LogisticsStatus.SIGNED))
        reminders.reconcile();assertEquals(1,scheduler.alarms.size);assertEquals(3,recognition.fusion.snapshot(db.events().canonical(id)!!).members.size)
        now=now.plusSeconds(3600);repeat(5){reminders.deliverDue()};assertEquals(1,scheduler.delivered.size)
        recognition.confirm(a);recognition.confirm(b);reminders.deliverDue();assertEquals(1,scheduler.delivered.size)
    }
    @Test fun taskRescheduleCancelAndRollbackSynchronizeAlarm()=runBlocking {
        val id=root();val old=scheduler.alarms.values.single()
        val update=accept(result(intent=EventIntent.UPDATE,time=now.plusSeconds(86400),source="mail"))
        reminders.reconcile();assertEquals(old.fireAt,scheduler.alarms.values.single().fireAt)
        approve(update);assertEquals(now.plusSeconds(82800),scheduler.alarms.values.single().fireAt)
        recognition.fusion.rollbackLatest(id);reminders.reconcile();assertEquals(old.occurrenceKey,scheduler.alarms.values.single().occurrenceKey)
        val cancel=accept(result(intent=EventIntent.CANCEL,source="cancel"));approve(cancel);assertTrue(scheduler.alarms.isEmpty())
        recognition.fusion.rollbackLatest(id);reminders.reconcile();assertEquals(1,scheduler.alarms.size)
        assertEquals(old.occurrenceKey,scheduler.alarms.values.single().occurrenceKey)
    }
    @Test fun explicitTaskCompleteAndCollectionCancelAndCanBeRolledBack()=runBlocking {
        val task=root();recognition.fusion.markDone(task);reminders.reconcile();assertTrue(scheduler.alarms.isEmpty())
        assertEquals(EventIntent.COMPLETE,recognition.fusion.snapshot(db.events().canonical(task)!!).event.intent)
        recognition.fusion.rollbackLatest(task);reminders.reconcile();assertEquals(1,scheduler.alarms.size)
        val parcel=root(result(EntityType.PARCEL));assertEquals(2,scheduler.alarms.size)
        recognition.fusion.markDone(parcel);reminders.reconcile();assertEquals(1,scheduler.alarms.size)
        assertFalse(recognition.fusion.snapshot(db.events().canonical(parcel)!!).pickupRequired)
        recognition.fusion.rollbackLatest(parcel);reminders.reconcile();assertEquals(2,scheduler.alarms.size)
    }
    @Test fun completionEvidenceSurvivesLaterSourceUpdates()=runBlocking {
        val id=root();recognition.fusion.markDone(id)
        val update=accept(result(intent=EventIntent.UPDATE,time=now.plusSeconds(86400),source="later"));approve(update)
        assertEquals(EventIntent.COMPLETE,recognition.fusion.snapshot(db.events().canonical(id)!!).event.intent)
        reminders.reconcile();assertTrue(scheduler.alarms.isEmpty())
    }
    @Test fun splitRollbackAndMergeKeepDeliveryAliases()=runBlocking {
        val id=root(result(identity=false));val c=accept(result(source="other",identity=false));approve(c)
        now=now.plusSeconds(4000);reminders.deliverDue();assertEquals(1,scheduler.delivered.size)
        recognition.fusion.split(id,setOf(c));reminders.reconcile();reminders.deliverDue();assertEquals(1,scheduler.delivered.size)
        assertEquals(2,active().size)
        recognition.fusion.rollbackLatest(id);reminders.reconcile();reminders.deliverDue();assertEquals(1,scheduler.delivered.size);assertEquals(1,active().size)
    }
    @Test fun addedReliableIdentityDoesNotRepeatSameDeadline()=runBlocking {
        root(result(identity=false));now=now.plusSeconds(4000);reminders.deliverDue();assertEquals(1,scheduler.delivered.size)
        val update=accept(result(intent=EventIntent.UPDATE,time=now.minusSeconds(4000).plusSeconds(7200),source="id-added"));approve(update)
        reminders.deliverDue();assertEquals(1,scheduler.delivered.size)
    }
    @Test fun permissionDenialAndRestorationRetainInAppState()=runBlocking {
        scheduler.permitted=false;root();assertTrue(scheduler.alarms.isEmpty());assertEquals("IN_APP",active().single().status)
        scheduler.permitted=true;reminders.reconcile(restore=true);assertEquals(1,scheduler.alarms.size)
        scheduler.permitted=false;now=now.plusSeconds(4000);reminders.deliverDue();assertEquals(0,scheduler.delivered.size)
        scheduler.permitted=true;repeat(3){reminders.deliverDue()};assertEquals(1,scheduler.delivered.size)
    }
    @Test fun permissionRaceReleasesRejectedClaimAndRecovers()=runBlocking {
        root();now=now.plusSeconds(4000);scheduler.rejectPublication=true;reminders.deliverDue()
        assertTrue(scheduler.delivered.isEmpty());assertEquals("IN_APP",active().single().status)
        scheduler.rejectPublication=false;reminders.deliverDue();assertEquals(1,scheduler.delivered.size)
    }
    @Test fun disableEventAndGlobalPolicyCancelPendingAlarms()=runBlocking {
        val id=root();reminders.setPreference(id,EventReminderPreference(false));assertTrue(scheduler.alarms.isEmpty())
        reminders.setPreference(id,EventReminderPreference(true,30));assertEquals(now.plusSeconds(5400),scheduler.alarms.values.single().fireAt)
        reminders.setConfig(ReminderConfig(enabled=false));assertTrue(scheduler.alarms.isEmpty())
    }
    @Test fun simultaneousMeetingTaskParcelPublishByPriorityWithOneAudibleAlert()=runBlocking {
        root();root(result(EntityType.MEETING));root(result(EntityType.PARCEL));now=now.plusSeconds(7200);reminders.deliverDue()
        assertEquals(listOf(ReminderKind.MEETING,ReminderKind.DEADLINE,ReminderKind.PICKUP),scheduler.delivered.map{it.first.kind})
        assertEquals(listOf(true,false,false),scheduler.delivered.map{it.second});repeat(3){reminders.deliverDue()};assertEquals(3,scheduler.delivered.size)
    }
    @Test fun timezoneChangeRecomputesQuietTimeNotEventInstant()=runBlocking {
        root();reminders.setConfig(ReminderConfig(quiet=QuietHours(true,10*60,13*60)))
        val original=scheduler.alarms.values.single();deviceZone=ZoneId.of("UTC");reminders.reconcile(restore=true)
        val changed=scheduler.alarms.values.single();assertEquals(original.eventAt,changed.eventAt);assertNotEquals(original.fireAt,changed.fireAt)
        assertEquals(original.occurrenceKey,changed.occurrenceKey)
    }
    @Test fun unknownTimeAndAllDayQuietNeverSchedule()=runBlocking {
        val r=result();root(r.copy(event=r.event!!.copy(task=TaskFields())));assertTrue(scheduler.alarms.isEmpty())
        root(result(EntityType.MEETING));reminders.setConfig(ReminderConfig(quiet=QuietHours(true,0,0)));assertTrue(scheduler.alarms.isEmpty())
    }
    @Test fun durableClaimSuppressesAmbiguousCrashReplay()=runBlocking {
        root();val plan=scheduler.alarms.values.single();db.reminders().claim(StoredReminderReceipt(plan.occurrenceKey,now.toEpochMilli()))
        val row=db.reminders().find(plan.id)!!;db.reminders().save(row.copy(status="CLAIMED"))
        now=now.plusSeconds(4000);reminders.reconcile(restore=true);repeat(4){reminders.deliverDue()}
        assertTrue(scheduler.delivered.isEmpty());assertEquals("CLAIMED",active().single().status)
    }
    @Test fun diskPersistenceRestoresSchedulesAndReceiptsWithoutDuplicate()=runBlocking {
        scope.coroutineContext[Job]?.cancelAndJoin();db.close();val name="phase3-persistence.db";ctx.deleteDatabase(name)
        scope=CoroutineScope(SupervisorJob()+Dispatchers.Default);db=Room.databaseBuilder(ctx,EventDatabase::class.java,name).build();wire()
        root();val plan=scheduler.alarms.values.single();assertFalse(db.reminders().all().single().cipherPayload.toString(Charsets.UTF_8).contains("合成提醒测试"))
        scope.coroutineContext[Job]?.cancelAndJoin();db.close();scheduler.alarms.clear()
        scope=CoroutineScope(SupervisorJob()+Dispatchers.Default);db=Room.databaseBuilder(ctx,EventDatabase::class.java,name).build();wire()
        reminders.reconcile(restore=true);assertEquals(plan,scheduler.alarms.values.single())
        now=now.plusSeconds(4000);reminders.deliverDue();assertEquals(1,scheduler.delivered.size)
        scope.coroutineContext[Job]?.cancelAndJoin();db.close();scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        db=Room.databaseBuilder(ctx,EventDatabase::class.java,name).build();wire();reminders.reconcile(restore=true);reminders.deliverDue()
        assertEquals(1,scheduler.delivered.size);assertTrue(scheduler.alarms.isEmpty())
    }
    @Test fun v2MigrationPreservesOldSchemaAndAcceptsReminderRows()=runBlocking {
        scope.coroutineContext[Job]?.cancelAndJoin();db.close();val name="phase3-migration.db";ctx.deleteDatabase(name)
        val schema=InstrumentationRegistry.getInstrumentation().context.assets.open("ai.tasksense.app.recognition.EventDatabase/2.json")
            .bufferedReader().use{JsonParser.parseReader(it).asJsonObject["database"].asJsonObject}
        ctx.getDatabasePath(name).parentFile!!.mkdirs();val old=SQLiteDatabase.openOrCreateDatabase(ctx.getDatabasePath(name),null)
        schema["entities"].asJsonArray.forEach{v->val e=v.asJsonObject
            old.execSQL(e["createSql"].asString.replace("$"+"{TABLE_NAME}",e["tableName"].asString))
            e["indices"]?.asJsonArray?.forEach{old.execSQL(it.asJsonObject["createSql"].asString.replace("$"+"{TABLE_NAME}",e["tableName"].asString))}}
        schema["setupQueries"].asJsonArray.forEach{old.execSQL(it.asString)}
        old.execSQL("INSERT INTO source_observations VALUES ('old','fixture.old','DEBUG_FIXTURE',1,2,'Asia/Shanghai',1,'synthetic')")
        old.version=2;old.close();scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        db=Room.databaseBuilder(ctx,EventDatabase::class.java,name).addMigrations(EventMigrations.FROM_2_TO_3).build();wire()
        assertEquals(3,db.openHelper.readableDatabase.version)
        db.openHelper.readableDatabase.query("SELECT id FROM source_observations").use{assertTrue(it.moveToFirst());assertEquals("old",it.getString(0))}
        root();assertEquals(1,db.reminders().all().size)
    }
    @Test fun clearCancelsRegisteredAlarmsAndRemovesDeliveryAndEventSettings()=runBlocking {
        val id=root();reminders.setPreference(id,EventReminderPreference(leadMinutes=5));assertEquals(1,scheduler.alarms.size)
        recognition.clear();reminders.reconcile();assertTrue(scheduler.alarms.isEmpty());assertTrue(db.reminders().all().isEmpty())
        assertEquals(EventReminderPreference(),reminders.preference(id))
    }
    @Test fun schedulingFailureRemainsRetryableWithoutForcedRestore()=runBlocking {
        scheduler.rejectSchedule=true;root();assertTrue(scheduler.alarms.isEmpty())
        assertEquals("IN_APP",active().single().status);assertNotNull(reminders.error.value)
        scheduler.rejectSchedule=false;reminders.reconcile();assertEquals(1,scheduler.alarms.size)
        assertNull(reminders.error.value)
    }
    @Test fun expiredPlansAreExplicitlyExpiredAndNeverPublishedOnRecovery()=runBlocking {
        root();now=now.plusSeconds(2*86400);reminders.reconcile(restore=true);reminders.deliverDue()
        assertTrue(scheduler.alarms.isEmpty());assertTrue(scheduler.delivered.isEmpty())
        assertEquals("EXPIRED",db.reminders().all().single().status)
    }
}
