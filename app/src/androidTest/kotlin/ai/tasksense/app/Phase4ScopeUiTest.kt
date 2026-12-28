package ai.tasksense.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Phase4ScopeUiTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val app get()=ui.activity.application as TaskSenseApp
    @Before fun prepare(){require(app.packageName.endsWith(".verification"));ui.waitUntil(5000){app.settings.state.value.loaded}
        ui.runOnIdle{app.settings.setEnabled(false);app.settings.setLocalTextConsent(false);app.settings.setSource("fixture.phase4.unapproved",true)}}
    @After fun cleanup(){ui.runOnIdle{app.settings.setEnabled(false);app.settings.setSource("fixture.phase4.unapproved",false)}}
    @Test fun captureNeedsScopeConfirmationAndCancelDoesNotEnable(){
        ui.runOnIdle{ui.activity.nav.openPage(ai.tasksense.app.ui.HomeNav.CAPTURE)}
        ui.onNodeWithTag("capture-list").performScrollToNode(hasTestTag("capture-switch"));ui.onNodeWithTag("capture-switch").performClick()
        ui.onNodeWithTag("confirm-capture-scope").assertExists();assertFalse(app.observations.capturePolicy.value.enabled)
        ui.onNodeWithTag("cancel-capture-scope").performClick();assertFalse(app.observations.capturePolicy.value.enabled)
        ui.onNodeWithTag("capture-switch").performClick();ui.onNodeWithTag("confirm-capture-scope").performClick()
        ui.waitUntil(5000){app.observations.capturePolicy.value.enabled}
        assertFalse(app.settings.state.value.localTextConsent)
    }
}
