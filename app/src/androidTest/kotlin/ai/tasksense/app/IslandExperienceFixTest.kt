package ai.tasksense.app

import ai.tasksense.core.*
import ai.tasksense.core.recognition.*
import ai.tasksense.core.reminder.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.*

@RunWith(AndroidJUnit4::class)
class IslandExperienceFixTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val app get()=ui.activity.application as TaskSenseApp
    @Before fun ready(){require(app.packageName=="ai.tasksense.app.verification");runBlocking{
        app.awaitReminderReady();app.recognition.clear();app.reminders.setImportantTips(true);app.reminders.setConfig(ReminderConfig(reviewHints=false))
    }}
    @After fun clean(){runBlocking{app.recognition.clear()}}
    @Test fun importantCandidateDispatchIsIndependentOfSilentHintAndPersistentlyDeduplicated() {
        val at=Instant.now();val before=app.tips.state.value
        val raw=RawNotification("fixture.island.test","one-family",at,at,"Asia/Shanghai",text="请于5分钟后提交模拟报告",kind=SourceKind.DEBUG_FIXTURE)
        assertTrue(app.observations.enqueue(raw))
        ui.waitUntil(5000){app.tips.state.value.dispatched>before.dispatched}
        val dispatched=app.tips.state.value.dispatched
        assertFalse(app.reminders.config.value.reviewHints)
        assertEquals(0,runBlocking{app.database.events().canonicalCount()})
        assertTrue(app.observations.enqueue(raw.copy(text=raw.text+"。")))
        ui.waitUntil(5000){app.tips.state.value.suppressedDuplicate>before.suppressedDuplicate}
        assertEquals(dispatched,app.tips.state.value.dispatched)
    }
    @Test fun sourceOptInAndExplicitSelfCreateOneEntityAndPermitEditRevokeRestore()=runBlocking {
        app.reminders.setAutoSettings(AutoCreateSettings(experimentalEnabled=true,experimentalSources=setOf("local.input")))
        val at=Instant.now().minusSeconds(1)
        val id=app.analyzeUserText("请于5分钟后提交模拟报告",at,"local.input",MessageContext(MessageDirection.SELF,RecipientScope.DIRECT_CURRENT_USER,true),"owned-input")!!
        val entity=app.database.events().canonicalFor(id)!!;assertEquals(1,app.database.events().canonicalCount())
        assertEquals(SourceTimeBasis.USER_PROVIDED_TIME,app.recognition.candidateView(id)!!.result.timeBasis)
        assertEquals(at.plusSeconds(300),app.recognition.fusion.snapshot(entity).event.task!!.deadline!!.instant)
        assertTrue(app.database.events().entityHistory(entity.id).any{it.action=="AUTO_CREATED"})
        app.analyzeUserText("请于5分钟后提交模拟报告",at,"local.input",MessageContext(MessageDirection.SELF,RecipientScope.DIRECT_CURRENT_USER,true),"owned-input")
        assertEquals(1,app.database.events().canonicalCount())
        app.recognition.fusion.revokeAutoCreation(entity.id);app.reminders.reconcile();assertEquals(0,app.database.events().canonicalCount())
        app.recognition.fusion.rollbackLatest(entity.id);assertEquals(1,app.database.events().canonicalCount())
        val denied=app.analyzeUserText("请于5分钟后提交模拟代码",at,"local.share",MessageContext(MessageDirection.SELF,RecipientScope.DIRECT_CURRENT_USER,true),"other-source")!!
        assertEquals(ReviewState.PENDING,app.recognition.candidateView(denied)!!.state)
    }
    @Test fun pendingCardOpensDetailsAndAllowsTimeEditAndIgnore() {
        runBlocking{app.analyzeUserText("请于5分钟后提交模拟课程材料",Instant.now(),"local.input",MessageContext(),"candidate-card")}
        ui.waitUntil(5000){app.recognition.candidates.value.any{it.state==ReviewState.PENDING}}
        val id=app.recognition.candidates.value.first{it.state==ReviewState.PENDING}.id
        ui.onNodeWithTag("tab-2").performClick()
        ui.onNodeWithTag("review-edit-$id").performClick()
        ui.onNodeWithTag("candidate-detail-sheet").assertExists()
        ui.waitUntil(5000){ui.onAllNodesWithTag("candidate-time-clock").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithTag("candidate-time-clock").performTextReplacement("23:45")
        ui.onNodeWithTag("candidate-time-save").performClick()
        ui.waitUntil(5000){runBlocking{app.recognition.candidateView(id)!!.result.event!!.task!!.deadline!!.time==LocalTime.of(23,45)}}
        ui.onNodeWithTag("candidate-ignore").performScrollTo().performClick()
        ui.waitUntil(5000){runBlocking{app.recognition.candidateView(id)!!.state==ReviewState.IGNORED}}
    }
}
