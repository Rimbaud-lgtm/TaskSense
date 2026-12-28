package ai.tasksense.app

import ai.tasksense.app.data.ObservationRepository
import ai.tasksense.core.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import kotlin.coroutines.CoroutineContext

class CaptureGateTest {
    private class ManualDispatcher : CoroutineDispatcher() {
        val work = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { work.addLast(block) }
        fun drain() { while(work.isNotEmpty()) work.removeFirst().run() }
    }
    private val time = Instant.parse("2026-10-08T06:00:00Z")
    private fun raw(text: String? = "人工示例") = RawNotification(
        "com.tencent.mm", "synthetic-key", time, time, "Asia/Shanghai", text = text)
    private fun runControlled(check: (() -> Boolean)? = null, test: (ObservationRepository, ManualDispatcher) -> Unit) {
        val dispatcher = ManualDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val repository = ObservationRepository("self", true, scope, dispatcher, check)
            repository.setNotificationAccess(true)
            repository.listenerState(ListenerState.CONNECTED)
            repository.updatePolicy(CapturePolicy(true, setOf("com.tencent.mm")))
            dispatcher.drain()
            test(repository, dispatcher)
        } finally { scope.cancel(); dispatcher.drain() }
    }
    @Test fun revokedPermissionInvalidatesPendingAndFutureInputs() = runControlled { repo, dispatcher ->
        assertTrue(repo.enqueue(raw()))
        repo.accessRevoked()
        dispatcher.drain()
        assertTrue(repo.observations.value.isEmpty())
        assertFalse(repo.enqueue(raw()))
        assertEquals(1, repo.diagnostics.value.accessRevocations)
    }
    @Test fun actualPermissionIsCheckedBeforeWorkerAcceptsAnAlreadyQueuedInput() {
        var actual = true
        runControlled({ actual }) { repo, dispatcher ->
            assertTrue(repo.enqueue(raw()))
            actual = false
            dispatcher.drain()
            assertTrue(repo.observations.value.isEmpty())
            assertFalse(repo.canCapture("com.tencent.mm"))
        }
    }
    @Test fun pauseInvalidatesQueuedInputsWithoutRetainingText() = runControlled { repo, dispatcher ->
        repo.enqueue(raw())
        repo.updatePolicy(CapturePolicy(false, setOf("com.tencent.mm")))
        dispatcher.drain()
        assertTrue(repo.observations.value.isEmpty())
        assertFalse(repo.enqueue(raw()))
        assertFalse(repo.admitCallback("com.tencent.mm", CaptureAction.POSTED, true))
        assertEquals(1, repo.wechat.value.pausedCallbacks)
        assertEquals(1, repo.wechat.value.mappedPosts) // The pre-pause candidate was mapped, then invalidated.
        assertEquals(0, repo.wechat.value.added)
        assertEquals(1, repo.wechat.value.invalidatedQueued)
    }
    @Test fun sourceOffBlocksPayloadButRecordsMetadataOnlyCallbackReason() = runControlled { repo, dispatcher ->
        repo.enqueue(raw())
        repo.updatePolicy(CapturePolicy(true))
        dispatcher.drain()
        assertTrue(repo.observations.value.isEmpty())
        assertFalse(repo.admitCallback("com.tencent.mm", CaptureAction.POSTED, true))
        assertFalse(repo.enqueue(raw()))
        assertEquals(1, repo.wechat.value.sourceOffCallbacks)
        assertEquals(1, repo.wechat.value.mappedPosts) // No extra mapping occurs after source-off.
        assertEquals(0, repo.wechat.value.added)
    }
    @Test fun clearRemovesQueuedInputsAndResetsTheMeasuredWindow() = runControlled { repo, dispatcher ->
        repo.enqueue(raw())
        repo.clear()
        dispatcher.drain()
        assertTrue(repo.observations.value.isEmpty())
        assertEquals(0, repo.wechat.value.mappedPosts)
        assertEquals(0, repo.wechat.value.invalidatedQueued)
        assertEquals(1L, repo.diagnosticSnapshot().clearSequence)
    }
    @Test fun updatesHaveOneCurrentCardAndDistinctRetainedVersions() = runControlled { repo, dispatcher ->
        listOf("示例一", "示例二", "示例三").forEach {
            assertTrue(repo.admitCallback("com.tencent.mm", CaptureAction.POSTED, true))
            assertTrue(repo.enqueue(raw(it)))
            dispatcher.drain()
        }
        assertEquals(3, repo.observations.value.size)
        assertEquals(1, repo.observations.value.distinctByLastSourceMessage().size)
        assertEquals(3, repo.observations.value.distinctByLastSourceMessage().single().revision)
        assertEquals(1, repo.wechat.value.added)
        assertEquals(2, repo.wechat.value.updated)
        assertEquals(3, repo.wechat.value.readablePosts)
        assertTrue(repo.observations.value.all { it.bodyPreview == null && it.titlePreview == null })
    }
    @Test fun duplicateAndSensitiveFiltersHaveSeparateCounters() = runControlled { repo, dispatcher ->
        repo.enqueue(raw()); dispatcher.drain()
        repo.enqueue(raw()); dispatcher.drain()
        repo.enqueue(raw("验证码123456")); dispatcher.drain()
        assertEquals(1, repo.wechat.value.duplicates)
        assertEquals(1, repo.wechat.value.sensitiveFiltered)
        assertEquals(1, repo.observations.value.size)
    }
    @Test fun titleOnlyMustNotCountAsReadableBody() = runControlled { repo, dispatcher ->
        repo.enqueue(raw(null).copy(title = "示例标题")); dispatcher.drain()
        assertEquals(0, repo.wechat.value.readablePosts)
        assertEquals(1, repo.wechat.value.titlePosts)
        assertEquals(0, repo.observations.value.single().fieldAvailability.bodyCharacters)
    }
    @Test fun disconnectStopsIngressAndRestorationNeedsAConnectedListener() = runControlled { repo, dispatcher ->
        repo.enqueue(raw())
        repo.listenerState(ListenerState.DISCONNECTED)
        dispatcher.drain()
        assertTrue(repo.observations.value.isEmpty())
        assertFalse(repo.enqueue(raw()))
        repo.listenerState(ListenerState.CONNECTED)
        assertTrue(repo.enqueue(raw()))
        dispatcher.drain()
        assertEquals(1, repo.observations.value.size)
    }
}
