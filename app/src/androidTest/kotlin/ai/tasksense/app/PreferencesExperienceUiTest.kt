package ai.tasksense.app

import ai.tasksense.app.reminder.ViewPreferences
import ai.tasksense.core.recognition.AutoCreateSettings
import ai.tasksense.core.recognition.MessageContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PreferencesExperienceUiTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val app get()=ui.activity.application as TaskSenseApp
    @Before fun prepare()=runBlocking {
        require(app.packageName=="ai.tasksense.app.verification")
        app.awaitReminderReady();app.recognition.clear()
        app.reminders.setImportantTips(false);app.reminders.setAutoSettings(AutoCreateSettings())
        app.reminders.updateViewPreferences{ViewPreferences()}
        withTimeout(5000){app.reminders.settingsState.first{it.loaded&&!it.important&&!it.auto.experimentalEnabled&&it.view.showPending}}
        Unit
    }
    private fun page(id:Int){ui.page(id)}
    @Test fun recognizedResultsStayReadyOnEntryAndUpdateWhileOpen() {
        fun add(key:String)=runBlocking{app.analyzeUserText("请于5分钟后提交模拟列表报告",java.time.Instant.now(),"local.input",MessageContext(),key)!!}
        val first=add("visible-before-entry")
        ui.waitUntil(5000){app.recognition.candidates.value.any{it.id==first}}
        page(4)
        ui.onNodeWithTag("recognition-list").performScrollToNode(hasTestTag("correct-$first"))
        ui.onNodeWithTag("correct-$first").assertIsDisplayed()
        val second=add("visible-while-open")
        ui.waitUntil(5000){app.recognition.candidates.value.any{it.id==second}}
        ui.onNodeWithTag("recognition-list").performScrollToNode(hasTestTag("correct-$second"))
        ui.onNodeWithTag("correct-$second").assertIsDisplayed()
        page(8);page(4)
        ui.onNodeWithTag("recognition-list").performScrollToNode(hasTestTag("correct-$first"))
        ui.onNodeWithTag("correct-$first").assertIsDisplayed()
    }
    @Test fun calendarViewChangesAtOnceAndIsRemembered() {
        page(8);ui.onNodeWithTag("calendar-周").performClick()
        ui.onNodeWithTag("week-time-grid").assertExists()
        page(4);ui.waitUntil(5000){app.reminders.settingsState.value.view.calendarMode=="周"}
        page(8);ui.onNodeWithTag("calendar-周").assertIsSelected()
        ui.onNodeWithTag("calendar-月").performClick();ui.onNodeWithTag("month-pager").assertExists()
    }
    @Test fun explicitExperimentalEnableChecksCurrentSourcesAndPersistsManualDeselection() {
        app.settings.setAllSources(app.settings.state.value.policy.allowedPackages,false)
        app.settings.setSource("fixture.authorized",true)
        app.settings.confirmCaptureScopeAndEnable(setOf("fixture.authorized"))
        page(6)
        ui.onNodeWithTag("reminder-list").performScrollToNode(hasTestTag("auto-create-enabled"))
        ui.onNodeWithTag("auto-create-enabled").performClick()
        ui.onNodeWithTag("confirm-auto-create").performClick()
        page(8)
        val expected=setOf("local.input","local.share","fixture.authorized")
        ui.waitUntil(5000){app.reminders.settingsState.value.auto.experimentalEnabled&&app.reminders.settingsState.value.auto.experimentalSources==expected}
        page(6)
        expected.forEach{source->ui.onNodeWithTag("reminder-list").performScrollToNode(hasTestTag("experimental-$source"))
            ui.onNodeWithTag("experimental-$source").assertIsOn()}
        ui.onNodeWithTag("experimental-fixture.authorized").performClick()
        page(4);ui.waitUntil(5000){"fixture.authorized" !in app.reminders.settingsState.value.auto.experimentalSources.orEmpty()}
        page(6)
        ui.onNodeWithTag("reminder-list").performScrollToNode(hasTestTag("experimental-fixture.authorized"))
        ui.onNodeWithTag("experimental-fixture.authorized").assertIsOff()
        assertTrue(app.reminders.settingsState.value.auto.experimentalEnabled)
    }
}
