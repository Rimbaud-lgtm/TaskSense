package ai.tasksense.app

import ai.tasksense.app.fixture.Phase4DemoFixtures
import ai.tasksense.core.recognition.AutoCreateSettings
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Phase5UiTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val app get()=ui.activity.application as TaskSenseApp
    @Before fun prepare(){require(app.packageName=="ai.tasksense.app.verification");runBlocking{app.awaitReminderReady();app.recognition.clear()}}
    @Test fun demoAutoCreateCalendarDetailEditAndRevokeUseSameEntity() {
        runBlocking{app.reminders.setAutoSettings(AutoCreateSettings(demoEnabled=true))}
        ui.waitUntil(20_000){app.reminders.autoSettings.value.demoEnabled}
        assertTrue(Phase4DemoFixtures.inject("p5-incoming",app.observations))
        ui.waitUntil(20_000){runBlocking{app.database.events().canonicalCount()==1}}
        ui.page(8)
        ui.waitUntil(20_000){app.recognition.fusion.entities.value.size==1}
        val id=app.recognition.fusion.entities.value.single().entity.id
        ui.onNodeWithTag("calendar-screen").performScrollToNode(hasTestTag("calendar-event-$id"))
        ui.onNodeWithTag("calendar-event-$id").performClick()
        ui.onNodeWithTag("event-detail-sheet").assertExists()
        ui.onNodeWithTag("detail-more").performClick()
        ui.onNodeWithTag("detail-edit-time").performClick()
        ui.onNodeWithTag("time-edit-clock").performTextReplacement("23:40")
        ui.onNodeWithTag("time-edit-save").performClick()
        ui.waitUntil(20_000){runBlocking{app.database.events().canonical(id)!!.revision>=2}}
        ui.onNodeWithTag("detail-more").performClick()
        ui.onNodeWithTag("detail-revoke").performClick()
        ui.waitUntil(20_000){runBlocking{app.database.events().canonicalCount()==0}}
        assertEquals("ARCHIVED",runBlocking{app.database.events().canonical(id)!!.state})
    }
    @Test fun launcherOpensTodayAndPendingReviewCanBeReachedWithoutCreatingAlarm() {
        ui.onNodeWithTag("today-list").assertIsDisplayed()
        assertTrue(Phase4DemoFixtures.inject("p5-unknown",app.observations))
        ui.waitUntil(20_000){app.recognition.candidates.value.any{it.state==ai.tasksense.core.recognition.ReviewState.PENDING}}
        val id=app.recognition.candidates.value.first{it.state==ai.tasksense.core.recognition.ReviewState.PENDING}.id
        ui.onNodeWithTag("tab-2").performClick()
        ui.onNodeWithTag("review-$id").assertIsDisplayed()
        assertEquals(0,runBlocking{app.database.events().canonicalCount()})
    }
}
