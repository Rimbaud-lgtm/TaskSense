package ai.tasksense.app

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ai.tasksense.app.recognition.*
import ai.tasksense.app.reminder.*
import ai.tasksense.core.*
import ai.tasksense.core.recognition.*
import ai.tasksense.core.reminder.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class PreferencesRealtimeStorageTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext.also{require(it.packageName=="ai.tasksense.app.verification")}
    private class CounterProtector:PayloadProtector {
        private val delegate=KeystorePayloadProtector()
        val decryptions=AtomicInteger()
        override fun encrypt(plain:ByteArray)=delegate.encrypt(plain)
        override fun decrypt(ciphertext:ByteArray)=delegate.decrypt(ciphertext).also{decryptions.incrementAndGet()}
    }
    private val scheduler=object:ReminderScheduler {
        override fun canNotify()=false
        override fun schedule(plan:ReminderPlan)=Unit
        override fun cancel(id:String)=Unit
        override fun unschedule(id:String)=Unit
        override fun deliver(plan:ReminderPlan,audible:Boolean)=false
        override fun update(plan:ReminderPlan)=Unit
        override fun cancelAll()=Unit
    }
    @Test fun backgroundCandidatesStayReadyAndPageReentryDoesNotDecryptAgain()=runBlocking {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        val db=Room.inMemoryDatabaseBuilder(context,EventDatabase::class.java).build()
        val protector=CounterProtector()
        try {
            val repository=RecognitionRepository(db,protector,scope)
            val normalizer=NotificationNormalizer(context.packageName)
            suspend fun add(key:String):String {
                val at=Instant.now()
                val raw=RawNotification("fixture.live-cache",key,at,at,"Asia/Shanghai",text="请于5分钟后提交模拟周报",kind=SourceKind.DEBUG_FIXTURE)
                val observation=(normalizer.normalize(raw,CapturePolicy()) as NormalizationResult.Accepted).observation
                LocalRecognitionCoordinator(repository,{false}).accept(raw,observation){true}
                return observation.observationId
            }
            val first=add("cache-first")
            withTimeout(5000){while(repository.candidates.value.none{it.id==first})delay(10)}
            val reads=protector.decryptions.get()
            repeat(3){val subscriber=scope.launch(start=CoroutineStart.UNDISPATCHED){repository.candidates.collect{}}
                delay(50);subscriber.cancelAndJoin();assertEquals(1,repository.candidates.value.size)}
            assertEquals("Three page reentries must not decrypt unchanged results",reads,protector.decryptions.get())
            val second=add("cache-second")
            withTimeout(5000){while(repository.candidates.value.none{it.id==second})delay(10)}
            assertEquals(2,repository.candidates.value.size)
            repository.clear()
            withTimeout(5000){while(repository.candidates.value.isNotEmpty())delay(10)}
        }finally{scope.coroutineContext[Job]!!.cancelAndJoin();db.close()}
    }
    @Test fun settingsMergeAndSelectionsSurviveDatabaseCloseAndReopen()=runBlocking {
        val name="preferences-test-${UUID.randomUUID()}.db"
        var scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        var db=Room.databaseBuilder(context,EventDatabase::class.java,name).build()
        val protector=KeystorePayloadProtector()
        try {
            var recognition=RecognitionRepository(db,protector,scope)
            var settings=ReminderRepository(db,protector,recognition,scheduler,scope)
            assertTrue(withTimeout(5000){settings.settingsState.first{it.loaded}}.view.showPending)
            val authorized=setOf("local.input","local.share","fixture.authorized")
            settings.enableExperimentalSources(authorized)
            coroutineScope {
                launch{settings.updateAutoSettings{it.copy(experimentalSources=it.experimentalSources.orEmpty()-"local.share")}}
                launch{settings.updateAutoSettings{it.copy(demoEnabled=true)}}
                launch{settings.updateViewPreferences{it.copy(island=false)}}
                launch{settings.updateViewPreferences{it.copy(phoneCalendar=true)}}
                launch{settings.updateConfig{it.copy(enabled=false)}}
                launch{settings.updateConfig{it.copy(reviewHints=true)}}
                launch{settings.updateViewPreferences{it.copy(showPending=false,showArchived=true)}}
                launch{settings.updateViewPreferences{it.copy(calendarMode="周",recognitionFilter=ReviewState.IGNORED)}}
            }
            settings.setImportantTips(false)
            scope.coroutineContext[Job]!!.cancelAndJoin();db.close()
            scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
            db=Room.databaseBuilder(context,EventDatabase::class.java,name).build()
            recognition=RecognitionRepository(db,protector,scope)
            settings=ReminderRepository(db,protector,recognition,scheduler,scope)
            val restored=withTimeout(5000){settings.settingsState.first{it.loaded}}
            assertFalse(restored.storageError)
            assertFalse(restored.view.showPending);assertTrue(restored.view.showArchived)
            assertEquals("周",restored.view.calendarMode);assertEquals(ReviewState.IGNORED,restored.view.recognitionFilter)
            assertTrue(restored.auto.experimentalEnabled);assertTrue(restored.auto.demoEnabled)
            assertEquals(authorized-"local.share",restored.auto.experimentalSources)
            assertFalse(restored.view.island);assertTrue(restored.view.phoneCalendar)
            assertFalse(restored.config.enabled);assertTrue(restored.config.reviewHints);assertFalse(restored.important)
        }finally{scope.coroutineContext[Job]!!.cancelAndJoin();db.close();context.deleteDatabase(name)}
    }
}
