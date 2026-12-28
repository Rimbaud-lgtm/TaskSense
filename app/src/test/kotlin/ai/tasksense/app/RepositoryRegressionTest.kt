package ai.tasksense.app

import ai.tasksense.app.data.ObservationRepository
import ai.tasksense.core.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class RepositoryRegressionTest {
    private val posted = Instant.parse("2026-10-08T06:00:00Z")
    private fun raw(text: String = "提交示例报告") = RawNotification(
        "com.tencent.mm", "synthetic-key", posted, posted, "Asia/Shanghai", text = text)
    @Test fun unrelatedSourceToggleMustPreserveExistingNotificationRevision() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repository = ObservationRepository("self", true, scope)
            repository.setNotificationAccess(true)
            repository.listenerState(ListenerState.CONNECTED)
            repository.updatePolicy(CapturePolicy(true, setOf("com.tencent.mm")))
            repository.enqueue(raw())
            withTimeout(3000) { while(repository.observations.value.size < 1) delay(10) }
            repository.updatePolicy(CapturePolicy(true, setOf("com.tencent.mm", "synthetic.other")))
            repository.enqueue(raw("提交示例签字页"))
            withTimeout(3000) { while(repository.observations.value.size < 2) delay(10) }
            assertEquals(ObservationChange.UPDATED, repository.observations.value.last().change)
            assertEquals(2, repository.observations.value.last().revision)
        } finally { scope.cancel() }
    }
    @Test fun accessRevocationMustBlockSubsequentIngress() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repository = ObservationRepository("self", true, scope)
            repository.setNotificationAccess(true)
            repository.listenerState(ListenerState.CONNECTED)
            repository.updatePolicy(CapturePolicy(true, setOf("com.tencent.mm")))
            repository.accessRevoked()
            assertFalse(repository.enqueue(raw()))
        } finally { scope.cancel() }
    }
}
