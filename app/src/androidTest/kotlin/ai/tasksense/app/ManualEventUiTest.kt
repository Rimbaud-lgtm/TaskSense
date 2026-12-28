package ai.tasksense.app

import ai.tasksense.app.manual.EventEditorActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ManualEventUiTest {
    @get:Rule val compose=createAndroidComposeRule<EventEditorActivity>()
    @Test fun titleOnlyExplicitSaveCreatesOneManualEventAndReturnsToExistingCalendar(){
        require(InstrumentationRegistry.getInstrumentation().targetContext.packageName=="ai.tasksense.app.verification")
        compose.onNodeWithTag("editor-save").assertIsNotEnabled()
        compose.onNodeWithTag("draft-title-0").performTextInput("自动化手动日程")
        compose.onNodeWithTag("editor-save").assertIsEnabled().performClick()
        compose.waitUntil(15_000){compose.onAllNodesWithTag("editor-return-calendar").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("已保存 1 条日程").assertIsDisplayed()
        val app=compose.activity.application as TaskSenseApp
        kotlinx.coroutines.runBlocking{
            val rows=app.database.events().allCanonical().map(app.recognition.fusion::snapshot).filter{it.event.title=="自动化手动日程"}
            assertEquals(1,rows.size);assertNull(rows.single().event.meeting!!.scheduledTime)
            app.recognition.fusion.archiveManual(rows.single().id)
        }
    }
}
