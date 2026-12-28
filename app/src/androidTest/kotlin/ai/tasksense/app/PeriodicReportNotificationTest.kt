package ai.tasksense.app

import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ai.tasksense.app.notification.NotificationMapper
import ai.tasksense.app.recognition.*
import ai.tasksense.core.*
import ai.tasksense.core.recognition.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class PeriodicReportNotificationTest {
    @Test fun plainNotificationProducesTimedPendingCandidateAndImportantEvent()=runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        require(context.packageName=="ai.tasksense.app.verification")
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        val db=Room.inMemoryDatabaseBuilder(context,EventDatabase::class.java).build()
        try {
            val repository=RecognitionRepository(db,KeystorePayloadProtector(),scope)
            val at=Instant.now()
            val notification=NotificationCompat.Builder(context,"reports-test").setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("模拟来源").setContentText("请于5分钟后提交模拟周报和月报").build()
            val sbn=StatusBarNotification("fixture.reports",context.packageName,42,"reports-test",10001,0,0,
                notification,android.os.Process.myUserHandle(),at.toEpochMilli())
            val raw=NotificationMapper().map(sbn,CaptureAction.POSTED,at.plusSeconds(1))
            assertEquals(SourceKind.SYSTEM_NOTIFICATION,raw.kind)
            assertEquals(MessageDirection.UNKNOWN,raw.messageContext.direction)
            val observation=(NotificationNormalizer(context.packageName).normalize(raw,CapturePolicy(true,setOf(raw.packageName)))
                as NormalizationResult.Accepted).observation
            assertNull(observation.bodyPreview)
            val event=scope.async(start=CoroutineStart.UNDISPATCHED){repository.candidateNotices.first()}
            LocalRecognitionCoordinator(repository,{true},autoSettings={
                AutoCreateSettings(experimentalEnabled=true,experimentalSources=setOf(raw.packageName))
            },now={at.plusSeconds(1)}).accept(raw,observation){true}
            val notice=withTimeout(5000){event.await()}
            val view=repository.candidateView(notice.candidateId)!!
            assertEquals(Classification.TASK,view.result.classification)
            assertEquals(ReviewState.PENDING,view.state)
            assertEquals(raw.postedAt.plusSeconds(300),view.result.event!!.task!!.deadline!!.instant)
            assertEquals(0,db.events().canonicalCount())
        } finally {scope.coroutineContext[Job]!!.cancelAndJoin();db.close()}
    }
}
