package ai.tasksense.app

import android.content.ComponentName
import android.content.ContentValues
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ai.tasksense.app.diagnostics.DebugDiagnosticProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import ai.tasksense.app.recognition.*
import ai.tasksense.core.*
import ai.tasksense.core.recognition.*
import kotlinx.coroutines.runBlocking
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class DiagnosticProviderTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val uri get() = Uri.parse("content://${context.packageName}.diagnostics/snapshot")
    @Suppress("DEPRECATION")
    @Test fun diagnosticEndpointRequiresExistingSystemDumpPermission() {
        val info = context.packageManager.getProviderInfo(ComponentName(context, DebugDiagnosticProvider::class.java), 0)
        assertEquals("android.permission.DUMP", info.readPermission)
        assertEquals("android.permission.DUMP", info.writePermission)
        assertTrue(info.exported)
    }
    @Test fun diagnosticOutputHasMetadataOnlyAndNoNotificationIdentityHashes() {
        context.contentResolver.query(uri, null, null, null, null)!!.use { cursor ->
            assertTrue(cursor.moveToFirst())
            val data = JSONObject(cursor.getString(0))
            assertEquals("0.5", data.getString("schema_version"))
            val rows = data.getJSONArray("wechat_versions")
            val banned = setOf("text", "title", "body", "bodyPreview", "titlePreview",
                "notificationKey", "fingerprint", "sourceMessageId", "sender")
            for (index in 0 until rows.length()) {
                val row = rows.getJSONObject(index)
                assertTrue(row.getString("notification_alias").matches(Regex("n[0-9]+")))
                row.keys().forEach { assertFalse(it in banned) }
            }
        }
    }
    @Test fun diagnosticEndpointCannotMutateSettingsOrObservations() {
        try {
            context.contentResolver.update(uri, ContentValues(), null, null)
            fail("Diagnostic endpoint must be read-only")
        } catch (_: UnsupportedOperationException) { /* Expected. No mutation occurred. */ }
    }
    @Test fun recognitionStatusExportsOnlyWhitelistedFlagsAndAggregateEnums():Unit =runBlocking {
        require(context.packageName=="ai.tasksense.app.verification")
        val app=context.applicationContext as TaskSenseApp
        app.awaitReminderReady();app.recognition.clear()
        val at=Instant.now()
        val raw=RawNotification("com.tencent.mm","diagnostic-owned-test",at,at,"Asia/Shanghai",text="fictional metadata",kind=SourceKind.SYSTEM_NOTIFICATION)
        val observation=(NotificationNormalizer("self").normalize(raw,CapturePolicy(true,setOf(raw.packageName))) as NormalizationResult.Accepted).observation
        val result=RecognitionResult(observationId=observation.observationId,sourceMessageId=observation.sourceMessageId,
            sourcePackage=raw.packageName,sourceKind=raw.kind,originalMessageTime=at,receivedAt=at,timezone=raw.timezone,
            classification=Classification.TASK,event=RecognizedEvent(EntityType.TASK,EventIntent.CREATE,"PRIVATE_SENTINEL_DIAGNOSTIC_MUST_HIDE"))
        app.recognition.accept(observation,result){true}
        val statusUri=Uri.parse("content://${context.packageName}.diagnostics/recognition-status")
        context.contentResolver.query(statusUri,null,null,null,null)!!.use{cursor->
            assertTrue(cursor.moveToFirst());val json=cursor.getString(0);val data=JSONObject(json)
            val allowed=setOf("schema_version","scope","local_text_consent","real_auto_create_requested","real_auto_create_quality_validated",
                "demo_auto_create_enabled","reminders_enabled","review_hints_enabled","quiet_hours_enabled",
                "notifications_allowed","candidate_counts","storage_error")
            assertEquals(allowed,data.keys().asSequence().toSet())
            assertFalse(json.contains("PRIVATE_SENTINEL"));assertFalse(json.contains(observation.observationId));assertFalse(json.contains(observation.sourceMessageId))
            assertFalse(data.getBoolean("real_auto_create_quality_validated"))
            val count=data.getJSONArray("candidate_counts").getJSONObject(0)
            assertEquals(setOf("classification","review_state","count"),count.keys().asSequence().toSet())
            assertEquals("TASK",count.getString("classification"));assertEquals("PENDING",count.getString("review_state"));assertEquals(1,count.getInt("count"))
        }
        try{context.contentResolver.update(statusUri,ContentValues(),null,null);fail("Status route must stay read only")}
        catch(_:UnsupportedOperationException){ }
        app.recognition.clear()
    }
}
