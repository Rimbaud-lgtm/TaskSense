package ai.tasksense.app

import ai.tasksense.app.recognition.*
import ai.tasksense.core.*
import ai.tasksense.core.recognition.*
import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class Phase1StorageTest {
    private lateinit var db:EventDatabase
    private lateinit var repository:RecognitionRepository
    private lateinit var scope:CoroutineScope
    private val time=Instant.parse("2026-10-08T02:00:00Z")
    @Before fun setup(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        require(ctx.packageName.endsWith(".verification")){"Use tasksense.verificationBuild=true"}
        db=Room.inMemoryDatabaseBuilder(ctx,EventDatabase::class.java).build()
        scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        repository=RecognitionRepository(db,KeystorePayloadProtector(),scope)
    }
    @After fun close()=runBlocking{
        scope.coroutineContext[Job]?.cancelAndJoin()
        db.close()
    }
    private fun raw(kind:SourceKind=SourceKind.DEBUG_FIXTURE,text:String="请明天17点提交示例报告电子版")=
        RawNotification("fixture.storage","synthetic-key",time,time,"Asia/Shanghai",text=text,kind=kind)
    private fun observation(raw:RawNotification):SourceObservation=
        (NotificationNormalizer("self").normalize(raw,CapturePolicy(true,setOf(raw.packageName))) as NormalizationResult.Accepted).observation
    private suspend fun accept(text:String="请明天17点提交示例报告电子版"):String{
        val raw=raw(text=text)
        val observation=observation(raw)
        LocalRecognitionCoordinator(repository,{false}).accept(raw,observation){true}
        return observation.observationId
    }
    @Test fun pendingCandidateCannotBecomeFormalBeforeUserConfirmation()=runBlocking{
        val id=accept()
        assertEquals(0,db.events().canonicalCount())
        assertEquals("PENDING",db.events().candidate(id)?.reviewState)
        repository.confirm(id);repository.confirm(id)
        assertEquals(1,db.events().canonicalCount())
        assertEquals(listOf("CREATED","CONFIRMED"),repository.history(id).map{it.action})
    }
    @Test fun confirmCorrectIgnoreAreTransactionalAndPreserveHistory()=runBlocking{
        val id=accept();repository.confirm(id)
        val stored=db.events().candidate(id)!!
        val result=ResultCodec.decode(KeystorePayloadProtector().decrypt(stored.cipherPayload))
        repository.correct(id,result.copy(event=result.event!!.copy(title="人工纠正示例任务")))
        assertEquals(0,db.events().canonicalCount())
        assertEquals("PENDING",db.events().candidate(id)?.reviewState)
        repository.confirm(id);repository.ignore(id)
        assertEquals(0,db.events().canonicalCount())
        assertEquals(listOf("CREATED","CONFIRMED","CORRECTED","CONFIRMED","IGNORED"),repository.history(id).map{it.action})
    }
    @Test fun realTextRequiresSeparateConsentAndLiveSourcePermission()=runBlocking{
        var consent=false
        val engine=object:UnderstandingEngine{
            var calls=0
            override fun recognize(input:AnalysisInput):RecognitionResult{calls++;return RuleBasedExtractor().recognize(input)}
        }
        val coordinator=LocalRecognitionCoordinator(repository,{consent},engine)
        val raw=raw(SourceKind.SYSTEM_NOTIFICATION)
        val obs=observation(raw)
        coordinator.accept(raw,obs){true}
        assertEquals(0,engine.calls);assertNull(db.events().candidate(obs.observationId))
        consent=true
        coordinator.accept(raw,obs){false}
        assertEquals(0,engine.calls)
        coordinator.accept(raw,obs){true}
        assertEquals(1,engine.calls);assertNotNull(db.events().candidate(obs.observationId))
    }
    @Test fun privacyIsRecheckedAfterInferenceBeforePersistence()=runBlocking{
        var consent=true
        val raw=raw(SourceKind.SYSTEM_NOTIFICATION)
        val obs=observation(raw)
        val engine=object:UnderstandingEngine{
            override fun recognize(input:AnalysisInput):RecognitionResult{
                consent=false
                return RuleBasedExtractor().recognize(input)
            }
        }
        LocalRecognitionCoordinator(repository,{consent},engine).accept(raw,obs){true}
        assertNull(db.events().candidate(obs.observationId))
    }
    @Test fun cipherPayloadDoesNotExposeStructuredTextOrRawMessage()=runBlocking{
        val id=accept("请明天17点提交示例报告。附言：RAW_SENTINEL_NOT_FOR_STORAGE")
        val row=db.events().candidate(id)!!
        assertFalse(row.cipherPayload.toString(Charsets.UTF_8).contains("提交示例报告"))
        val decoded=ResultCodec.decode(KeystorePayloadProtector().decrypt(row.cipherPayload))
        assertFalse(ResultCodec.encode(decoded).toString(Charsets.UTF_8).contains("RAW_SENTINEL_NOT_FOR_STORAGE"))
        val altered=row.cipherPayload.copyOf().apply{this[lastIndex]=(this[lastIndex].toInt() xor 1).toByte()}
        assertTrue(runCatching{KeystorePayloadProtector().decrypt(altered)}.isFailure)
    }
    @Test fun chatCannotBeConfirmedAndCompleteClearRemovesAllTables()=runBlocking{
        val id=accept("哈哈，今天吃什么")
        assertTrue(runCatching{repository.confirm(id)}.isFailure)
        assertEquals(0,db.events().canonicalCount())
        repository.clear()
        assertNull(db.events().candidate(id))
        assertTrue(repository.history(id).isEmpty())
    }
}
