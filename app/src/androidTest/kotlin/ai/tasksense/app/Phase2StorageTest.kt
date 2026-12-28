package ai.tasksense.app

import ai.tasksense.app.recognition.*
import ai.tasksense.core.*
import ai.tasksense.core.fusion.*
import ai.tasksense.core.recognition.*
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonParser
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class Phase2StorageTest {
    private val ctx get()=InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db:EventDatabase
    private lateinit var repository:RecognitionRepository
    private lateinit var scope:CoroutineScope
    private val protector=KeystorePayloadProtector()
    private val clock=Instant.parse("2026-10-08T02:00:00Z")
    private val normalizer=NotificationNormalizer("self")
    @Before fun setup(){
        require(ctx.packageName.endsWith(".verification"))
        scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        db=Room.inMemoryDatabaseBuilder(ctx,EventDatabase::class.java).build()
        repository=RecognitionRepository(db,protector,scope)
    }
    @After fun close()=runBlocking{scope.coroutineContext[Job]?.cancelAndJoin();db.close()}
    private fun result(type:EntityType,id:String,intent:EventIntent=EventIntent.CREATE,offset:Long=0,
        source:String="jd",number:String="SF123456789012",status:LogisticsStatus=LogisticsStatus.SHIPPED,
        kind:SourceKind=SourceKind.DEBUG_FIXTURE,owner:String="示例同学",refs:List<OrderReference>?=null):RecognitionResult {
        val at=clock.plusSeconds(offset)
        val scheduled=clock.plusSeconds(86400).atZone(java.time.ZoneId.of("Asia/Shanghai"))
        val t=TemporalField(scheduled.toLocalDate(),scheduled.toLocalTime(),"Asia/Shanghai",TimePrecision.EXACT,scheduled.toInstant())
        val event=RecognizedEvent(type,intent,"合成${type.name}示例",task=if(type==EntityType.TASK)TaskFields("提交示例报告",t,owner,listOf("电子版"))else null,
            meeting=if(type==EntityType.MEETING)MeetingFields(t,"示例A室","示例团队")else null,
            parcel=if(type==EntityType.PARCEL)ParcelFields("顺丰",number,status=status,orderReferences=refs)else null,
            order=if(type==EntityType.ORDER)OrderFields(number,"示例文具","CREATED")else null)
        return RecognitionResult(observationId=id,sourceMessageId=id,sourcePackage="fixture.$source",sourceKind=kind,
            originalMessageTime=at,receivedAt=at,timezone="Asia/Shanghai",classification=when(intent){
                EventIntent.UPDATE,EventIntent.COMPLETE->Classification.UPDATE;EventIntent.CANCEL->Classification.CANCEL;else->Classification.valueOf(type.name)},event=event,
            externalIds=when(type){EntityType.MEETING->mapOf("meetingId" to "DEMO-M001");EntityType.TASK->mapOf("taskId" to "DEMO-T001")
                EntityType.ORDER->mapOf("orderPlatform" to "JD");else->null},businessTime=at)
    }
    private suspend fun accept(r:RecognitionResult,valid:()->Boolean={true}):String{
        val raw=RawNotification(r.sourcePackage,"synthetic-${r.observationId}",r.originalMessageTime,r.receivedAt,r.timezone,
            text="合成样本 ${r.observationId}",kind=r.sourceKind)
        val obs=(normalizer.normalize(raw,CapturePolicy(true,setOf(raw.packageName))) as NormalizationResult.Accepted).observation
        repository.accept(obs,r.copy(observationId=obs.observationId,sourceMessageId=obs.sourceMessageId),valid)
        return obs.observationId
    }
    private suspend fun root(type:EntityType,id:String="root",number:String="SF123456789012",refs:List<OrderReference>?=null):Pair<String,String>{
        val candidate=accept(result(type,id,number=number,refs=refs));repository.confirm(candidate)
        return candidate to db.events().canonicalFor(candidate)!!.id
    }
    private suspend fun entity(id:String)=repository.fusion.snapshot(db.events().canonical(id)!!)
    private suspend fun approve(candidate:String){
        val link=db.events().candidateLinks(candidate).first{it.reviewState=="PENDING"}
        repository.fusion.approveLink(link.id)
        if(db.events().link(link.id)?.active!=true)repository.fusion.approveLink(link.id)
        assertTrue(db.events().link(link.id)!!.active)
    }
    @Test fun duplicateConfirmationAndCrossSourceDuplicatesDoNotCreateExtraEntities()=runBlocking{
        val (candidate,id)=root(EntityType.PARCEL)
        val other=accept(result(EntityType.PARCEL,"duplicate",source="cainiao",offset=60))
        repository.confirm(candidate);repository.confirm(other);repository.confirm(other)
        assertEquals(1,db.events().canonicalCount());assertEquals(2,entity(id).members.size)
        assertEquals(2,entity(id).timeline.size)
        assertEquals(listOf("CREATED","CONFIRMED"),repository.history(other).map{it.action})
    }
    @Test fun batchArrivingBeforeFirstConfirmationStillProducesOneParcel()=runBlocking{
        val first=accept(result(EntityType.PARCEL,"batch1"))
        val second=accept(result(EntityType.PARCEL,"batch2",source="cainiao",offset=60))
        val third=accept(result(EntityType.PARCEL,"batch3",source="taobao",offset=90))
        assertEquals(0,db.events().canonicalCount())
        repository.fusion.createSeparate(first);repository.fusion.createSeparate(second);repository.fusion.createSeparate(third)
        assertEquals(1,db.events().canonicalCount())
        assertEquals(3,entity(db.events().canonicalFor(first)!!.id).members.size)
    }
    @Test fun oneOrderManyParcelsAndManyOrdersOneParcelAreRelationshipsNotMerges()=runBlocking{
        root(EntityType.ORDER,"order1",number="DEMO-O001");root(EntityType.ORDER,"order2",number="DEMO-O002")
        root(EntityType.PARCEL,"p1",refs=listOf(OrderReference("JD","DEMO-O001"),OrderReference("JD","DEMO-O002")))
        root(EntityType.PARCEL,"p2",number="SF999999789012",refs=listOf(OrderReference("JD","DEMO-O001")))
        assertEquals(4,db.events().canonicalCount());assertEquals(3,db.events().allRelations().count{it.active})
        assertEquals(2,db.events().allCanonical().count{it.type=="PARCEL"})
    }
    @Test fun missingOrderNamespaceNeverForcesRelation()=runBlocking{
        root(EntityType.ORDER,"order1",number="DEMO-O001")
        root(EntityType.PARCEL,"p1",refs=listOf(OrderReference(null,"DEMO-O001")))
        assertTrue(db.events().allRelations().isEmpty())
    }
    @Test fun meetingUpdateAndCancelRequireExplicitReviewThenCanRollback()=runBlocking{
        val (_,id)=root(EntityType.MEETING)
        val newTime=clock.plusSeconds(172800).atZone(java.time.ZoneId.of("Asia/Shanghai"))
        val changed=result(EntityType.MEETING,"update",EventIntent.UPDATE,60,"mail").let{it.copy(event=it.event!!.copy(
            meeting=it.event!!.meeting!!.copy(location="示例B室",scheduledTime=TemporalField(newTime.toLocalDate(),newTime.toLocalTime(),"Asia/Shanghai",TimePrecision.EXACT,newTime.toInstant()))))}
        val update=accept(changed);assertEquals("示例A室",entity(id).event.meeting?.location)
        approve(update);assertEquals("示例B室",entity(id).event.meeting?.location)
        val cancel=accept(result(EntityType.MEETING,"cancel",EventIntent.CANCEL,120,"wechat"))
        assertEquals(CanonicalState.ACTIVE,entity(id).state)
        approve(cancel);assertEquals(CanonicalState.CANCELLED,entity(id).state)
        repository.fusion.rollbackLatest(id)
        assertEquals(CanonicalState.ACTIVE,entity(id).state);assertEquals("示例B室",entity(id).event.meeting?.location)
        assertTrue(db.events().candidateLinks(cancel).isNotEmpty())
    }
    @Test fun materialsAndDeadlineUpdatesPreservePreviousEvidence()=runBlocking{
        val (_,id)=root(EntityType.TASK)
        val change=result(EntityType.TASK,"materials",EventIntent.UPDATE,60,"mail").let{it.copy(event=it.event!!.copy(
            task=it.event!!.task!!.copy(materials=listOf("签字页"),deadline=it.event!!.task!!.deadline!!.copy(date=java.time.LocalDate.of(2026,10,10),instant=clock.plusSeconds(172800)))))}
        val candidate=accept(change);assertEquals(listOf("电子版"),entity(id).event.task?.materials)
        approve(candidate);assertEquals(listOf("电子版","签字页"),entity(id).event.task?.materials)
        repository.fusion.rollbackLatest(id);assertEquals(listOf("电子版"),entity(id).event.task?.materials)
        assertEquals(2,db.events().allLinks().size)
    }
    @Test fun weakWrongMergeCanSplitAndRestoreWithoutDeletingEvidence()=runBlocking{
        val (_,id)=root(EntityType.TASK)
        val independent=result(EntityType.TASK,"different",offset=60,source="mail").copy(externalIds=null)
        val candidate=accept(independent)
        assertEquals(1,entity(id).members.size);approve(candidate)
        assertEquals(2,entity(id).members.size)
        val oldLinkCount=db.events().allLinks().size
        repository.fusion.split(id,setOf(candidate))
        assertEquals(2,db.events().canonicalCount());assertEquals(1,entity(id).members.size)
        assertTrue(db.events().allLinks().size>oldLinkCount)
        repository.fusion.rollbackLatest(id)
        assertEquals(1,db.events().canonicalCount());assertEquals(2,entity(id).members.size)
        assertTrue(db.events().allLinks().count{!it.active}>=1)
        assertTrue(runCatching{repository.fusion.rollbackLatest(id)}.isFailure) // Later revision blocks an older operation.
    }
    @Test fun hardIdentifierConflictsCannotBeManuallyMerged()=runBlocking{
        val (_,id)=root(EntityType.PARCEL)
        val other=accept(result(EntityType.PARCEL,"other",source="taobao",number="SF999999789012"))
        repository.confirm(other)
        assertEquals(2,db.events().canonicalCount());assertEquals(1,entity(id).members.size)
        assertTrue(db.events().candidateLinks(other).none{it.entityId==id})
    }
    @Test fun twoExistingEntitiesCanMergeAndRollbackBothOriginals()=runBlocking{
        val (_,id)=root(EntityType.TASK)
        val candidate=accept(result(EntityType.TASK,"second",offset=60,source="mail",owner="另一同学"))
        repository.fusion.createSeparate(candidate)
        assertEquals(2,db.events().canonicalCount())
        val otherId=db.events().canonicalFor(candidate)!!.id
        approve(candidate);assertEquals(1,db.events().canonicalCount());assertEquals(2,entity(id).members.size)
        assertEquals("MERGED",db.events().canonical(otherId)?.state)
        repository.fusion.rollbackLatest(id)
        assertEquals(2,db.events().canonicalCount());assertEquals(1,entity(id).members.size);assertEquals(1,entity(otherId).members.size)
    }
    @Test fun staleApprovalRefreshesBeforeApplyingAndRepeatedApprovalIsIdempotent()=runBlocking{
        val (_,id)=root(EntityType.MEETING)
        val c=accept(result(EntityType.MEETING,"pending",EventIntent.UPDATE,60,"mail"))
        val link=db.events().candidateLinks(c).single()
        val newer=accept(result(EntityType.MEETING,"newer",offset=30,source="wechat"));repository.confirm(newer)
        repository.fusion.approveLink(link.id)
        assertFalse(db.events().link(link.id)!!.active)
        repository.fusion.approveLink(link.id)
        val revision=entity(id).revision;val history=repository.fusion.history(id).size
        repository.fusion.approveLink(link.id)
        assertEquals(revision,entity(id).revision);assertEquals(history,repository.fusion.history(id).size)
    }
    @Test fun sameTitleDifferentMeetingsStaySeparate()=runBlocking{
        root(EntityType.MEETING)
        val other=accept(result(EntityType.MEETING,"other",source="mail").copy(externalIds=mapOf("meetingId" to "DEMO-M002")))
        repository.confirm(other);assertEquals(2,db.events().canonicalCount())
    }
    @Test fun admissionRevokedDuringFusionRollsBackAllChanges()=runBlocking{
        val (_,id)=root(EntityType.PARCEL)
        var calls=0
        val candidate=accept(result(EntityType.PARCEL,"blocked",source="cainiao",offset=60),valid={++calls<4})
        assertNull(db.events().candidate(candidate));assertEquals(1,entity(id).members.size)
        assertEquals(1,db.events().allLinks().size)
    }
    @Test fun sourceKindsAndRevokedConsentDoNotAddPrivateEvidence()=runBlocking{
        root(EntityType.PARCEL)
        val r=accept(result(EntityType.PARCEL,"real",kind=SourceKind.SYSTEM_NOTIFICATION,source="cainiao",offset=60))
        assertTrue(db.events().candidateLinks(r).isEmpty())
        repository.removeRealPending();assertNull(db.events().candidate(r))
        assertEquals(1,db.events().canonicalCount())
    }
    @Test fun revokingConsentPurgesUnreviewedRealProposalButKeepsConfirmedProof()=runBlocking{
        val first=accept(result(EntityType.TASK,"real-root",kind=SourceKind.SYSTEM_NOTIFICATION))
        repository.confirm(first)
        val pending=accept(result(EntityType.TASK,"real-change",EventIntent.UPDATE,60,"mail",kind=SourceKind.SYSTEM_NOTIFICATION))
        assertEquals(1,db.events().candidateLinks(pending).size)
        repository.removeRealPending()
        assertNull(db.events().candidate(pending));assertTrue(db.events().candidateLinks(pending).isEmpty())
        assertEquals(1,db.events().allLinks().size);assertEquals("CONFIRMED",db.events().candidate(first)?.reviewState)
    }
    @Test fun splittingWrongCancellationRestoresOriginalAndReturnsChangeToPending()=runBlocking{
        val (_,id)=root(EntityType.MEETING)
        val cancel=accept(result(EntityType.MEETING,"wrong-cancel",EventIntent.CANCEL,60,"mail"))
        approve(cancel);assertEquals(CanonicalState.CANCELLED,entity(id).state)
        repository.fusion.split(id,setOf(cancel))
        assertEquals(CanonicalState.ACTIVE,entity(id).state);assertEquals(1,db.events().canonicalCount())
        assertEquals("PENDING",db.events().candidate(cancel)?.reviewState)
        assertTrue(db.events().candidateLinks(cancel).all{!it.active})
    }
    @Test fun rollbackCannotOverwriteALaterManualCorrection()=runBlocking{
        val (candidate,id)=root(EntityType.TASK)
        val row=db.events().candidate(candidate)!!
        val old=ResultCodec.decode(protector.decrypt(row.cipherPayload))
        repository.correct(candidate,old.copy(event=old.event!!.copy(title="较晚人工纠正")))
        assertTrue(runCatching{repository.fusion.rollbackLatest(id)}.isFailure)
        assertEquals("较晚人工纠正",ResultCodec.decode(protector.decrypt(db.events().candidate(candidate)!!.cipherPayload)).event?.title)
    }
    @Test fun entityLinksHistoryAndEncryptionSurviveDatabaseReopen()=runBlocking{
        scope.coroutineContext[Job]?.cancelAndJoin();db.close()
        val name="phase2-persistence.db";ctx.deleteDatabase(name)
        scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        db=Room.databaseBuilder(ctx,EventDatabase::class.java,name).build()
        repository=RecognitionRepository(db,protector,scope)
        val (_,id)=root(EntityType.PARCEL)
        accept(result(EntityType.PARCEL,"arrived",offset=60,source="cainiao",status=LogisticsStatus.AT_STATION))
        val historyCount=repository.fusion.history(id).size
        assertTrue(db.events().allLinks().all{!it.cipherPayload.toString(Charsets.UTF_8).contains("SF123456789012")})
        scope.coroutineContext[Job]?.cancelAndJoin();db.close()
        scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        db=Room.databaseBuilder(ctx,EventDatabase::class.java,name).build();repository=RecognitionRepository(db,protector,scope)
        assertEquals(2,entity(id).members.size);assertEquals(historyCount,repository.fusion.history(id).size)
        assertTrue(entity(id).pickupRequired)
        repository.clear();assertTrue(db.events().allLinks().isEmpty());assertTrue(db.events().allRelations().isEmpty());assertTrue(repository.fusion.history(id).isEmpty())
    }
    @Test fun migrationPreservesPhase1CiphertextAndUserReview()=runBlocking{
        scope.coroutineContext[Job]?.cancelAndJoin();db.close()
        val name="phase2-migration.db";ctx.deleteDatabase(name)
        val schema=InstrumentationRegistry.getInstrumentation().context.assets.open("ai.tasksense.app.recognition.EventDatabase/1.json")
            .bufferedReader().use{JsonParser.parseReader(it).asJsonObject["database"].asJsonObject}
        ctx.getDatabasePath(name).parentFile!!.mkdirs()
        val legacy=SQLiteDatabase.openOrCreateDatabase(ctx.getDatabasePath(name),null)
        schema["entities"].asJsonArray.forEach{value->val e=value.asJsonObject
            legacy.execSQL(e["createSql"].asString.replace("$"+"{TABLE_NAME}",e["tableName"].asString))
            e["indices"]?.asJsonArray?.forEach{legacy.execSQL(it.asJsonObject["createSql"].asString.replace("$"+"{TABLE_NAME}",e["tableName"].asString))}
        }
        schema["setupQueries"].asJsonArray.forEach{legacy.execSQL(it.asString)}
        val r=result(EntityType.TASK,"legacy").copy(externalIds=null,businessTime=null)
        val oldJson=ResultCodec.gson.toJsonTree(r).asJsonObject.apply{remove("externalIds");remove("businessTime")}.toString()
        val payload=protector.encrypt(oldJson.toByteArray())
        fun insert(table:String,values:ContentValues){assertTrue(legacy.insertOrThrow(table,null,values)>0)}
        insert("source_observations",ContentValues().apply{put("id","legacy");put("sourcePackage",r.sourcePackage);put("sourceKind",r.sourceKind.name);put("originalAt",clock.toEpochMilli());put("receivedAt",clock.toEpochMilli());put("timezone",r.timezone);put("revision",1);put("fieldShape","synthetic")})
        insert("recognition_candidates",ContentValues().apply{put("id","legacy");put("observationId","legacy");put("sourceKind",r.sourceKind.name);put("classification","TASK");put("reviewState","CONFIRMED");put("createdAt",clock.toEpochMilli());put("cipherPayload",payload)})
        insert("canonical_entities",ContentValues().apply{put("id","legacy-entity");put("candidateId","legacy");put("type","TASK");put("createdAt",clock.toEpochMilli());put("cipherPayload",payload)})
        insert("review_history",ContentValues().apply{put("id","legacy-review");put("candidateId","legacy");put("action","CONFIRMED");put("createdAt",clock.toEpochMilli());put("cipherPayload",payload)})
        legacy.version=1;legacy.close()
        scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        db=Room.databaseBuilder(ctx,EventDatabase::class.java,name).addMigrations(EventMigrations.FROM_1_TO_2,EventMigrations.FROM_2_TO_3).build()
        repository=RecognitionRepository(db,protector,scope)
        assertArrayEquals(payload,db.events().candidate("legacy")!!.cipherPayload)
        assertEquals(listOf("CONFIRMED"),repository.history("legacy").map{it.action})
        repository.fusion.bootstrap()
        assertEquals(1,db.events().canonicalCount());assertEquals("合成TASK示例",entity("legacy-entity").event.title)
        assertEquals("LEGACY_USER_CONFIRMATION",repository.fusion.evidence(db.events().allLinks().single()).matchBasis)
    }
}
