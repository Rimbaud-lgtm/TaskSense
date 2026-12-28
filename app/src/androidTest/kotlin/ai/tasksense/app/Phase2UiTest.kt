package ai.tasksense.app

import ai.tasksense.app.fixture.DiagnosticFixtures
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Phase2UiTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val app get()=ui.activity.application as TaskSenseApp
    @Before fun prepare(){
        require(app.packageName.endsWith(".verification"))
        runBlocking{app.recognition.clear()}
        ui.runOnIdle{app.observations.clear()}
        ui.waitUntil(5000){app.settings.state.value.loaded}
        ui.page(5)
    }
    private fun inject(id:String):String{
        ui.runOnIdle{assertTrue(DiagnosticFixtures.injectFusion(id,app.observations))}
        val source=DiagnosticFixtures.fusionSamples.first{it.id==id}.input.packageName
        return runBlocking{withTimeout(5000){app.database.events().observeCandidates().first{rows->rows.any{it.id !in seen&&it.sourceKind=="DEBUG_FIXTURE"}}
            .first{it.id !in seen}.id.also{seen+=it}}}
    }
    private var seen=mutableSetOf<String>()
    private fun click(tag:String){ui.onNodeWithTag("fusion-list").performScrollToNode(hasTestTag(tag));ui.onNodeWithTag(tag).performClick()}
    private fun root(sample:String):String{
        val c=inject(sample)
        ui.waitUntil(5000){app.recognition.candidates.value.any{it.id==c}}
        click("separate-$c")
        ui.waitUntil(5000){app.recognition.fusion.entities.value.size==1}
        return app.recognition.fusion.entities.value.single().entity.id
    }
    private fun approve(candidate:String){
        val link=runBlocking{app.database.events().candidateLinks(candidate).first{it.reviewState=="PENDING"}}
        click("approve-link-${link.id}")
        ui.onNodeWithTag("fusion-confirm-action").performClick()
        ui.waitUntil(5000){runBlocking{app.database.events().link(link.id)?.active==true}}
    }
    @Test fun crossSourceTimelineSplitAndRollbackPreserveEvidence(){
        val id=root("parcel-jd")
        val c=inject("parcel-cainiao")
        ui.waitUntil(5000){app.recognition.fusion.entities.value.singleOrNull()?.entity?.members?.size==2}
        click("entity-details-$id")
        ui.onAllNodesWithText("SF123456789012",substring=true).assertCountEquals(0)
        click("split-$id")
        ui.onNodeWithTag("split-source-$c").performClick()
        ui.onNodeWithTag("split-apply").performClick()
        ui.waitUntil(5000){app.recognition.fusion.entities.value.size==2}
        click("rollback-$id")
        ui.onNodeWithTag("fusion-confirm-action").performClick()
        ui.waitUntil(5000){app.recognition.fusion.entities.value.size==1&&app.recognition.fusion.entities.value.single().entity.members.size==2}
        assertTrue(runBlocking{app.database.events().allLinks().size>=3})
    }
    @Test fun meetingChangeAndCancelReviewThenRestore(){
        val id=root("meeting-wechat")
        click("entity-details-$id")
        val update=inject("meeting-change")
        ui.waitUntil(5000){app.recognition.fusion.entities.value.single().links.any{it.row.candidateId==update}}
        assertEquals("示例A室",app.recognition.fusion.entities.value.single().entity.event.meeting?.location)
        approve(update)
        ui.waitUntil(5000){app.recognition.fusion.entities.value.single().entity.event.meeting?.location=="示例B室"}
        val cancel=inject("meeting-cancel")
        ui.waitUntil(5000){app.recognition.fusion.entities.value.single().links.any{it.row.candidateId==cancel}}
        assertEquals("ACTIVE",app.recognition.fusion.entities.value.single().entity.state.name)
        approve(cancel)
        ui.waitUntil(5000){app.recognition.fusion.entities.value.single().entity.state.name=="CANCELLED"}
        click("rollback-$id");ui.onNodeWithTag("fusion-confirm-action").performClick()
        ui.waitUntil(5000){app.recognition.fusion.entities.value.single().entity.state.name=="ACTIVE"}
    }
}
