package ai.tasksense.app

import ai.tasksense.app.recognition.*
import ai.tasksense.core.*
import ai.tasksense.core.recognition.*
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonParser
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class Phase4RecoveryTest {
    private val ctx get()=InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db:EventDatabase
    private lateinit var scope:CoroutineScope
    private lateinit var repository:RecognitionRepository
    private val protector=KeystorePayloadProtector()
    @Before fun setup(){require(ctx.packageName.endsWith(".verification"));scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        db=Room.inMemoryDatabaseBuilder(ctx,EventDatabase::class.java).build();repository=RecognitionRepository(db,protector,scope)}
    @After fun close()=runBlocking{scope.coroutineContext[Job]?.cancelAndJoin();db.close()}
    private suspend fun accept(text:String,id:String,at:Instant):String {
        val raw=RawNotification("evaluation.$id",id,at,at,"Asia/Shanghai",text=text,kind=SourceKind.DEBUG_FIXTURE)
        val obs=(NotificationNormalizer("self").normalize(raw,CapturePolicy(true,setOf(raw.packageName))) as NormalizationResult.Accepted).observation
        val r=RuleBasedExtractor().recognize(AnalysisInput(obs.observationId,obs.sourceMessageId,raw.packageName,raw.kind,at,at,raw.timezone,text))
        repository.accept(obs,r){true};return obs.observationId
    }
    @Test fun authoredNegativeWrongAssociationCanSplitAndRollbackWithoutLosingEvidence()=runBlocking{
        val row=InstrumentationRegistry.getInstrumentation().context.assets.open("phase4/fusion.jsonl").bufferedReader().use{reader->
            reader.readLines().map{JsonParser.parseString(it).asJsonObject}.first{it["id"].asString=="P025"}}
        assertFalse(row["same_event"].asBoolean)
        val at=Instant.parse(row["anchor"].asString)
        val root=accept(row["root"].asString,"root",at);repository.confirm(root)
        val entity=db.events().canonicalFor(root)!!.id
        val other=accept(row["incoming"].asString,"new",at.plusSeconds(60))
        val proposed=db.events().candidateLinks(other).first{it.reviewState=="PENDING"}
        repository.fusion.approveLink(proposed.id)
        assertEquals(2,repository.fusion.snapshot(db.events().canonical(entity)!!).members.size)
        repository.fusion.split(entity,setOf(other))
        val active=db.events().allCanonical().filter{it.state=="ACTIVE"}.map(repository.fusion::snapshot)
        assertEquals(2,active.size)
        assertEquals(setOf("模拟书","模拟笔"),active.map{it.event.parcel!!.productName}.toSet())
        assertTrue(db.events().allLinks().any{it.candidateId==other&&it.reviewState=="DETACHED"})
        repository.fusion.rollbackLatest(entity)
        assertEquals(1,db.events().canonicalCount());assertEquals(2,db.events().observeCandidates().first().size)
        assertTrue(repository.fusion.history(entity).any{it.action=="ROLLBACK"})
    }
}
