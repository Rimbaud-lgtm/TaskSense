package ai.tasksense.app.diagnostics

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Process
import ai.tasksense.app.TaskSenseApp
import ai.tasksense.core.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID
import ai.tasksense.app.recognition.KeystorePayloadProtector
import ai.tasksense.app.recognition.ResultCodec
import ai.tasksense.core.recognition.AutoCreatePolicy
import ai.tasksense.core.recognition.AutoCreateSettings
import ai.tasksense.core.reminder.ReminderConfig
import kotlinx.coroutines.*

/** Read-only metadata inspection. Debug only, guarded by a system signature permission. */
class DebugDiagnosticProvider : ContentProvider() {
    private val processSession = UUID.randomUUID().toString()
    private val aliases = LinkedHashMap<String, String>()
    private var aliasSequence = 0
    private var previousClear = -1L
    override fun onCreate() = true
    override fun getType(uri: Uri) = "application/vnd.tasksense.diagnostic+json"
    @Synchronized
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val ctx = requireNotNull(context)
        if (Binder.getCallingUid() != Process.myUid() &&
            ctx.checkCallingPermission(Manifest.permission.DUMP) != PackageManager.PERMISSION_GRANTED)
            throw SecurityException("Read-only diagnostics require DUMP")
        val app = ctx.applicationContext as TaskSenseApp
        if(uri.path=="/tip-status") {
            val stats=app.tips.state.value;val auto=app.reminders.autoSettings.value
            val payload=JSONObject(mapOf("schema_version" to "tip-status-1.0","important_enabled" to app.reminders.importantTips.value,
                "experimental_enabled" to auto.experimentalEnabled,"experimental_source_count" to auto.experimentalSources.orEmpty().size,
                "quality_verified" to false,"candidate_events" to stats.candidateEvents,"auto_events" to stats.autoEvents,
                "dispatched" to stats.dispatched,"duplicate_suppressed" to stats.suppressedDuplicate,
                "posted" to stats.posted,"refused" to stats.refused,"scenario" to JSONArray(ScenarioState.results)))
            return MatrixCursor(arrayOf("status")).apply{addRow(arrayOf(payload.toString()))}
        }
        if(uri.path=="/recognition-status") {
            val payload=runBlocking(Dispatchers.IO){withTimeout(5000){
                app.awaitReminderReady()
                val protector=KeystorePayloadProtector()
                suspend fun <T> setting(id:String,type:Class<T>,default:T):T=app.database.reminders().setting(id)?.let {
                    ResultCodec.gson.fromJson(protector.decrypt(it.cipherPayload).toString(Charsets.UTF_8),type)
                }?:default
                val auto=setting("auto-create",AutoCreateSettings::class.java,AutoCreateSettings())
                val reminders=setting("global",ReminderConfig::class.java,ReminderConfig())
                val counts=JSONArray()
                app.database.events().diagnosticCandidateCounts("com.tencent.mm").forEach {
                    counts.put(JSONObject(mapOf("classification" to it.classification,"review_state" to it.reviewState,"count" to it.count)))
                }
                JSONObject(mapOf("schema_version" to "recognition-status-1.0","scope" to "WECHAT_REAL_AGGREGATE",
                    "local_text_consent" to app.settings.state.value.localTextConsent,"real_auto_create_requested" to auto.enabled,
                    "real_auto_create_quality_validated" to AutoCreatePolicy.RELEASE_QUALITY_VALIDATED,
                    "demo_auto_create_enabled" to auto.demoEnabled,"reminders_enabled" to reminders.enabled,
                    "review_hints_enabled" to reminders.reviewHints,"quiet_hours_enabled" to reminders.quiet.enabled,
                    "notifications_allowed" to app.reminderScheduler.canNotify(),
                    "candidate_counts" to counts,"storage_error" to (app.recognition.error.value!=null||app.reminders.error.value!=null)))
            }}
            return MatrixCursor(arrayOf("status")).apply{addRow(arrayOf(payload.toString()))}
        }
        require(uri.path == "/snapshot") { "Only safe read-only diagnostic routes are available" }
        val actual = PermissionDiagnostics.snapshot(ctx).notificationAccess
        app.observations.setNotificationAccess(actual)
        val snapshot = app.observations.diagnosticSnapshot()
        if (snapshot.clearSequence != previousClear) {
            aliases.clear()
            previousClear = snapshot.clearSequence
        }
        val count = snapshot.wechat
        val counters = JSONObject(mapOf(
            "posted_callbacks" to count.postedCallbacks, "removed_callbacks" to count.removedCallbacks,
            "paused_callbacks" to count.pausedCallbacks, "source_off_callbacks" to count.sourceOffCallbacks,
            "access_denied_callbacks" to count.accessDeniedCallbacks,
            "disconnected_callbacks" to count.disconnectedCallbacks,
            "mapped_posts" to count.mappedPosts, "readable_posts" to count.readablePosts,
            "title_posts" to count.titlePosts, "text_posts" to count.textPosts,
            "big_text_posts" to count.bigTextPosts, "messaging_posts" to count.messagingPosts,
            "summary_posts" to count.summaryPosts, "added" to count.added, "updated" to count.updated,
            "removed" to count.removed, "duplicates" to count.duplicates,
            "sensitive_filtered" to count.sensitiveFiltered, "oversized_filtered" to count.oversizedFiltered,
            "unknown_removals" to count.unknownRemovals, "queue_dropped" to count.queueDropped,
            "invalidated_queued" to count.invalidatedQueued, "mapping_errors" to count.mappingErrors,
        ))
        val rows = JSONArray()
        snapshot.observations.filter { it.sourceKind == SourceKind.SYSTEM_NOTIFICATION &&
            it.sourcePackage == "com.tencent.mm" }.forEach { observation ->
            val alias = aliases.getOrPut(observation.sourceMessageId) { "n" + (++aliasSequence) }
            val field = observation.fieldAvailability
            rows.put(JSONObject(mapOf(
                "notification_alias" to alias, "revision" to observation.revision,
                "change" to observation.change.name, "content_state" to observation.contentState.name,
                "title_available" to field.title, "text_available" to field.text,
                "big_text_available" to field.bigText, "message_count" to field.messageCount,
                "text_line_count" to field.textLineCount, "body_characters" to field.bodyCharacters,
            )))
        }
        while (aliases.size > 256) aliases.remove(aliases.keys.first())
        val diag = snapshot.diagnostics
        val payload = JSONObject(mapOf(
            "schema_version" to "0.5", "captured_at" to Instant.now().toString(),
            "session_id" to processSession, "clear_sequence" to snapshot.clearSequence,
            "notification_access" to actual, "capture_enabled" to snapshot.policy.enabled,
            "wechat_source_enabled" to ("com.tencent.mm" in snapshot.policy.allowedPackages),
            "settings_loaded" to app.settings.state.value.loaded,
            "listener_state" to diag.listener.name, "listener_connects" to diag.listenerConnects,
            "listener_disconnects" to diag.listenerDisconnects, "access_revocations" to diag.accessRevocations,
            "counters" to counters, "wechat_versions" to rows,
        ))
        return MatrixCursor(arrayOf("snapshot")).apply { addRow(arrayOf(payload.toString())) }
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("Read only")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Read only")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Read only")
}
