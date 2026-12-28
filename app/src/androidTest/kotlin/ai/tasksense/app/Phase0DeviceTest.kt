package ai.tasksense.app

import android.app.Notification
import android.content.Context
import android.service.notification.StatusBarNotification
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ai.tasksense.app.data.ObservationRepository
import ai.tasksense.app.notification.NotificationMapper
import ai.tasksense.app.fixture.DiagnosticFixtures
import ai.tasksense.core.*
import kotlinx.coroutines.*
import org.junit.*
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class Phase0DeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val app get() = compose.activity.application as TaskSenseApp

    @Test fun fixtureButtonFlowsThroughRepositoryIntoComposeList() {
        compose.runOnIdle { app.observations.clear() }
        compose.page(3)
        compose.onNodeWithTag("inject-wechat_task").performClick()
        compose.waitUntil(5000) { app.observations.observations.value.any { it.fixtureLabel == "模拟 · 微信作业任务" } }
        compose.page(2)
        compose.onNodeWithText("模拟 · 微信作业任务").assertIsDisplayed()
        compose.onNodeWithText("fixture.wechat_task", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("clear").performClick()
        compose.onNodeWithText("还没有观察").assertIsDisplayed()
    }
    @Test fun androidMapperReadsMessagingStyleWithoutKeepingPrivateText() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val notification = Notification.Builder(context, "synthetic-test")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setStyle(Notification.MessagingStyle("示例本人")
                .addMessage("提交报告", 1000L, "示例人员")
                .addMessage("改到明天", 2000L, "示例人员")).build()
        val raw = NotificationMapper().map(sbn(context, notification), CaptureAction.POSTED)
        Assert.assertEquals(2, raw.messages.size)
        Assert.assertEquals(Instant.ofEpochMilli(1000), raw.messages[0].sentAt)
        val normalized = NotificationNormalizer(context.packageName).normalize(raw,
            CapturePolicy(true, setOf("fixture.android"))) as NormalizationResult.Accepted
        Assert.assertNull(normalized.observation.bodyPreview)
        Assert.assertEquals(2, normalized.observation.fieldAvailability.messageCount)
    }
    @Test fun sameNotificationUpdateRendersOneCurrentCard() {
        compose.runOnIdle { app.observations.clear() }
        val input = DiagnosticFixtures.samples.first().input
        compose.runOnIdle { app.observations.enqueue(input) }
        compose.waitUntil(5000) { app.observations.observations.value.size == 1 }
        compose.runOnIdle { app.observations.enqueue(input.copy(text = "人工示例更正")) }
        compose.waitUntil(5000) { app.observations.observations.value.size == 2 }
        compose.page(2)
        compose.onAllNodesWithText("模拟 · 微信作业任务").assertCountEquals(1)
        compose.onNodeWithText("通知 1 · 版本 2").assertIsDisplayed()
    }
    @Test fun androidMapperHandlesMissingSummaryAndRemovalFields() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val notification = Notification.Builder(context, "synthetic-test")
            .setSmallIcon(android.R.drawable.ic_dialog_info).setGroup("test").setGroupSummary(true).build()
        val raw = NotificationMapper().map(sbn(context, notification), CaptureAction.POSTED)
        Assert.assertTrue(raw.isGroupSummary)
        Assert.assertTrue(raw.messages.isEmpty())
        val removed = NotificationMapper().map(sbn(context, notification), CaptureAction.REMOVED)
        Assert.assertNull(removed.text)
        Assert.assertEquals(CaptureAction.REMOVED, removed.action)
    }
    @Test fun pausingAndClearingPreventQueuedObservationsReappearing() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repository = ObservationRepository("self", true, scope)
            repository.setNotificationAccess(true)
            repository.listenerState(ListenerState.CONNECTED)
            repository.updatePolicy(CapturePolicy(true, setOf("fixture.android")))
            val raw = RawNotification("fixture.android", "test", Instant.now(), Instant.now(), "UTC", text = "普通文字")
            repository.enqueue(raw)
            repository.updatePolicy(CapturePolicy(false))
            delay(150)
            Assert.assertTrue(repository.observations.value.isEmpty())
            Assert.assertFalse(repository.enqueue(raw))
            repository.enqueue(raw.copy(kind = SourceKind.DEBUG_FIXTURE))
            repository.clear()
            delay(150)
            Assert.assertTrue(repository.observations.value.isEmpty())
        } finally { scope.cancel() }
    }
    @Test fun productionRepositoryRejectsSyntheticInputs() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repository = ObservationRepository("self", false, scope)
            Assert.assertFalse(repository.enqueue(RawNotification("fixture.android", "test", Instant.now(), Instant.now(), "UTC", kind = SourceKind.DEBUG_FIXTURE)))
        } finally { scope.cancel() }
    }
    @Suppress("DEPRECATION")
    private fun sbn(context: Context, notification: Notification) = StatusBarNotification(
        "fixture.android", "fixture.android", 1, "test", 1000, 0, 0, notification,
        android.os.Process.myUserHandle(), 1000L,
    )
}
