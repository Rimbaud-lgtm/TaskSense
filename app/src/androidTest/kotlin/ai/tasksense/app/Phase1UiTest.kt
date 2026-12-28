package ai.tasksense.app

import ai.tasksense.app.fixture.DiagnosticFixtures
import ai.tasksense.core.recognition.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Phase1UiTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val app get()=ui.activity.application as TaskSenseApp
    @Before fun prepare(){
        require(app.packageName.endsWith(".verification")){"Use isolated verification APK"}
        runBlocking{app.recognition.clear()}
        ui.runOnIdle{app.observations.clear()}
        ui.waitUntil(5000){app.settings.state.value.loaded}
    }
    @Test fun fixtureRecognitionReviewCorrectionAndIgnoreFlow(){
        ui.page(3)
        ui.onNodeWithTag("inject-wechat_task").performClick()
        ui.page(4)
        ui.waitUntil(5000){app.recognition.candidates.value.any{it.result.classification==Classification.TASK}}
        val candidate=app.recognition.candidates.value.first{it.result.classification==Classification.TASK}
        assertEquals(ReviewState.PENDING,candidate.state)
        assertEquals(0,runBlocking{app.database.events().canonicalCount()})
        ui.onNodeWithTag("recognition-list").performScrollToNode(hasTestTag("confirm-${candidate.id}"))
        ui.onNodeWithTag("confirm-${candidate.id}").performClick()
        ui.waitUntil(5000){app.recognition.candidates.value.any{it.id==candidate.id&&it.state==ReviewState.CONFIRMED}}
        assertEquals(1,runBlocking{app.database.events().canonicalCount()})
        ui.onNodeWithTag("recognition-list").performScrollToNode(hasTestTag("correct-${candidate.id}"))
        ui.onNodeWithTag("correct-${candidate.id}").performClick()
        ui.onNodeWithTag("correction-title").performTextReplacement("人工纠正示例报告")
        ui.onNodeWithTag("save-correction").performClick()
        ui.waitUntil(5000){app.recognition.candidates.value.any{it.id==candidate.id&&it.result.event?.title=="人工纠正示例报告"&&it.state==ReviewState.PENDING}}
        ui.onNodeWithTag("recognition-list").performScrollToNode(hasTestTag("ignore-${candidate.id}"))
        ui.onNodeWithTag("ignore-${candidate.id}").performClick()
        ui.waitUntil(5000){app.recognition.candidates.value.any{it.id==candidate.id&&it.state==ReviewState.IGNORED}}
        assertEquals(0,runBlocking{app.database.events().canonicalCount()})
    }
    @Test fun separateTextConsentRequiresExplicitDialogAgreement(){
        ui.runOnIdle{app.settings.setLocalTextConsent(false)}
        ui.page(4)
        ui.onNodeWithTag("local-analysis-consent").performClick()
        assertFalse(app.settings.state.value.localTextConsent)
        ui.onNodeWithText("保持关闭").performClick()
        assertFalse(app.settings.state.value.localTextConsent)
        ui.onNodeWithTag("local-analysis-consent").performClick()
        ui.onNodeWithTag("agree-local-analysis").performClick()
        ui.waitUntil(5000){app.settings.state.value.localTextConsent}
        ui.onNodeWithTag("local-analysis-consent").performClick()
        ui.waitUntil(5000){!app.settings.state.value.localTextConsent}
    }
}
