package ai.tasksense.app

import android.content.Intent
import ai.tasksense.app.imageimport.ImageImportRepository
import ai.tasksense.app.manual.EventEditorActivity
import ai.tasksense.core.SourceKind
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImageShareReviewUiTest {
    @get:Rule val compose=createEmptyComposeRule()
    @Test fun screenshotShareRequiresRecognizeAndReviewThenSavesEditedFields(){
        val instrumentation=InstrumentationRegistry.getInstrumentation();val context=instrumentation.targetContext
        require(context.packageName=="ai.tasksense.app.verification")
        val app=context.applicationContext as TaskSenseApp
        val title="合成截图校对"+java.util.UUID.randomUUID().toString().take(8)
        val before=runBlocking{app.awaitReminderReady();app.database.events().canonicalCount()}
        val images=ImageImportRepository(context);val file=images.tempFile("png")
        instrumentation.context.assets.open("ocr-phase6/OCR001.png").use{input->file.outputStream().use{input.copyTo(it)}}
        val intent=Intent(context,EventEditorActivity::class.java).setAction(Intent.ACTION_SEND).setType("image/png")
            .putExtra(Intent.EXTRA_STREAM,images.uri(file)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ActivityScenario.launch<EventEditorActivity>(intent).use{
            compose.waitUntil(15_000){compose.onAllNodesWithTag("editor-recognize").fetchSemanticsNodes().isNotEmpty()}
            assertEquals(before,runBlocking{app.database.events().canonicalCount()})
            compose.onNodeWithTag("editor-save").assertIsNotEnabled()
            compose.onNodeWithTag("editor-recognize").performClick()
            compose.waitUntil(15_000){compose.onAllNodesWithTag("ocr-text").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("editor-save").assertIsNotEnabled()
            compose.onNodeWithTag("editor-list").performScrollToNode(hasTestTag("draft-0"))
            compose.onNodeWithTag("draft-title-0").performTextReplacement(title)
            compose.onNodeWithTag("draft-select-0").performClick()
            compose.onNodeWithTag("editor-save").performClick()
            compose.waitUntil(15_000){compose.onAllNodesWithTag("editor-return-calendar").fetchSemanticsNodes().isNotEmpty()}
            runBlocking{
                val entity=app.database.events().allCanonical().map(app.recognition.fusion::snapshot).single{e->e.event.title==title}
                assertEquals(SourceKind.IMAGE_IMPORT,entity.members.first().result.sourceKind)
                assertEquals("科研楼301",entity.event.schedule!!.location)
                app.recognition.fusion.archiveManual(entity.id)
            }
        }
        images.remove(file)
    }
}
