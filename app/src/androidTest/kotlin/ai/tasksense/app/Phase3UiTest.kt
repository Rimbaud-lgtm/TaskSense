package ai.tasksense.app

import ai.tasksense.app.diagnostics.installedSources
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Phase3UiTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val app get()=ui.activity.application as TaskSenseApp
    @Before fun prepare(){require(app.packageName.endsWith(".verification"));runBlocking{app.recognition.clear()}
        ui.waitUntil(5000){app.settings.state.value.loaded}}
    private fun page(){ui.page(6)}
    private fun click(tag:String){ui.onNodeWithTag("reminder-list").performScrollToNode(hasTestTag(tag));ui.onNodeWithTag(tag).performScrollTo().performClick()}
    @Test fun policyPersists(){
        page();click("edit-reminder-policy");ui.onNodeWithTag("policy-task-lead").performTextReplacement("25")
        ui.onNodeWithTag("save-reminder-policy").performClick();ui.waitUntil(5000){app.reminders.config.value.taskLeadMinutes==25}
    }
    @Test fun completeSourceListCanReachLastVisibleApplicationAndAllOffOn(){
        ui.page(0)
        val sources=installedSources(ui.activity)
        assertTrue(sources.isNotEmpty())
        ui.waitUntil(20_000){ui.onAllNodesWithTag("sources-disable-all").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithTag("home-list").performScrollToNode(hasTestTag("source-${sources.last().packageName}"))
        ui.onNodeWithTag("source-${sources.last().packageName}").assertIsDisplayed()
        ui.onNodeWithTag("home-list").performScrollToNode(hasTestTag("sources-disable-all"));ui.onNodeWithTag("sources-disable-all").performClick()
        ui.waitUntil(5000){sources.none{it.packageName in app.settings.state.value.policy.allowedPackages}}
        ui.onNodeWithTag("sources-enable-all").performClick();ui.waitUntil(5000){sources.all{it.packageName in app.settings.state.value.policy.allowedPackages}}
    }
}
