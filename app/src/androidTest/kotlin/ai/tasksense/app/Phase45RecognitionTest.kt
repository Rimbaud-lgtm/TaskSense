package ai.tasksense.app

import ai.tasksense.app.recognition.*
import ai.tasksense.app.reminder.*
import ai.tasksense.core.*
import ai.tasksense.core.recognition.*
import ai.tasksense.core.reminder.ReminderPlan
import android.os.Debug
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.*

@RunWith(AndroidJUnit4::class)
class Phase45RecognitionTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = instrumentation.targetContext
    private fun isolated() { require(ctx.packageName == "ai.tasksense.app.verification") }

    @Test fun frozenSyntheticRuntimeResultsAndDevicePerformanceAreRecorded() {
        isolated()
        val rows = instrumentation.context.assets.open("phase45/recognition.jsonl").bufferedReader().use { reader ->
            reader.readLines().filter(String::isNotBlank).map { JsonParser.parseString(it).asJsonObject }
        }
        val inputs = rows.map { row -> AnalysisInput(row["id"].asString, row["id"].asString, "fixture.android45", SourceKind.DEBUG_FIXTURE,
            Instant.parse(row["anchor"].asString), Instant.parse(row["received_at"].asString), row["timezone"].asString, row["text"].asString) }
        val engine = ai.tasksense.app.evaluation.phase45baseline.RuleBasedExtractor()
        val errors = mutableListOf<String>()
        var correct = 0; var explicit = 0; var timeCorrect = 0; var nullCorrect = 0
        rows.zip(inputs).forEach { (row, i) ->
            val result = engine.recognize(i)
            val time = result.event?.task?.deadline?.instant ?: result.event?.meeting?.scheduledTime?.instant ?: result.businessTime
            val goldTime = row["expected_instant"].takeUnless { it.isJsonNull }?.asString?.let(Instant::parse)
            val classCorrect = result.classification.name == row["expected_classification"].asString
            if (classCorrect) correct++
            if (goldTime != null) { explicit++; if (goldTime == time) timeCorrect++ } else if (time == null) nullCorrect++
            if (!classCorrect || goldTime != time) errors += row["id"].asString
            assertTrue(result.event?.requiresConfirmation != false)
        }
        // Assert JVM/device equivalence to the retained first result, not a claim that every gold row passes.
        assertEquals(140, rows.size); assertEquals(120, correct); assertEquals(46, explicit); assertEquals(38, timeCorrect); assertEquals(93, nullCorrect)
        assertEquals(listOf("N011", "N013", "N017", "N021", "N022", "N040", "N041", "N042", "N044", "N046",
            "N047", "N048", "N051", "N057", "N083", "N087", "N088", "N126", "N127", "N138"), errors)
        repeat(3) { inputs.forEach { engine.recognize(it) } }
        fun heap() = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()
        val heapBefore = heap(); val pssBefore = Debug.getPss(); val cpuBefore = Debug.threadCpuTimeNanos()
        val durations = mutableListOf<Long>(); val start = System.nanoTime()
        var checksum = 0
        repeat(10) { inputs.forEach { i -> val at = System.nanoTime(); val r = engine.recognize(i)
            durations += System.nanoTime() - at; checksum += r.classification.ordinal } }
        val elapsed = System.nanoTime() - start; val cpu = Debug.threadCpuTimeNanos() - cpuBefore
        val heapAfter = heap(); val pssAfter = Debug.getPss(); val ordered = durations.sorted()
        val metrics = mapOf("package" to ctx.packageName, "api" to android.os.Build.VERSION.SDK_INT,
            "synthetic_only" to true, "runtime" to "ANDROID_ART_IMPROVED_RULES_NO_SEMANTIC_MODEL", "rows" to rows.size,
            "correct" to correct, "explicit_time_correct" to timeCorrect, "explicit_time_total" to explicit,
            "null_time_correct" to nullCorrect, "errors" to errors, "warmup_passes" to 3, "measured_passes" to 10,
            "operations" to durations.size, "checksum" to checksum, "median_ms" to ordered[ordered.size / 2] / 1e6,
            "p95_ms" to ordered[(ordered.size * .95).toInt()] / 1e6, "wall_ms" to elapsed / 1e6, "thread_cpu_ms" to cpu / 1e6,
            "heap_before_bytes" to heapBefore, "heap_after_bytes" to heapAfter, "pss_before_kb" to pssBefore, "pss_after_kb" to pssAfter,
            "limits" to "Whole verification/instrumentation process; heap/PSS snapshots include test framework and GC noise, not isolated engine footprint or battery/24h stability.")
        File(ctx.filesDir, "phase45-device-metrics.json").writeText(GsonBuilder().setPrettyPrinting().create().toJson(metrics))
    }

    @Test fun colloquialCandidateStillNeedsConfirmationBeforeReminderScheduling() = runBlocking {
        isolated()
        val db = Room.inMemoryDatabaseBuilder(ctx, EventDatabase::class.java).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val protector = KeystorePayloadProtector()
            val repository = RecognitionRepository(db, protector, scope)
            val alarms = mutableMapOf<String, ReminderPlan>()
            val scheduler = object : ReminderScheduler {
                override fun canNotify() = true
                override fun schedule(plan: ReminderPlan) { alarms[plan.id] = plan }
                override fun cancel(id: String) { alarms.remove(id) }
                override fun unschedule(id: String) { alarms.remove(id) }
                override fun cancelAll() { alarms.clear() }
                override fun deliver(plan: ReminderPlan, audible: Boolean) = false
                override fun update(plan: ReminderPlan) = Unit
            }
            val now = Instant.parse("2026-11-04T02:20:00Z")
            val reminders = ReminderRepository(db, protector, repository, scheduler, scope, { now }, { ZoneId.of("Asia/Shanghai") },phase5Channels=false)
            val raw = RawNotification("fixture.oral45", "oral45", now, now, "Asia/Shanghai",
                text = "麻烦补齐实验说明，明晚七点半发给助教", kind = SourceKind.DEBUG_FIXTURE)
            val obs = (NotificationNormalizer("self").normalize(raw, CapturePolicy(true, setOf(raw.packageName))) as NormalizationResult.Accepted).observation
            LocalRecognitionCoordinator(repository, { false }).accept(raw, obs) { true }
            reminders.reconcile(); assertTrue(alarms.isEmpty()); assertEquals(0, db.events().canonicalCount())
            val candidate = ResultCodec.decode(protector.decrypt(db.events().candidate(obs.observationId)!!.cipherPayload))
            assertEquals(Classification.TASK, candidate.classification); assertTrue(candidate.event!!.requiresConfirmation)
            repeat(3) { repository.confirm(obs.observationId); reminders.reconcile() }
            assertEquals(1, db.events().canonicalCount()); assertEquals(1, alarms.size)
            assertEquals(Instant.parse("2026-11-05T11:30:00Z"), alarms.values.single().eventAt)
        } finally { scope.coroutineContext[Job]?.cancelAndJoin(); db.close() }
    }

    @Test fun newDebugQualitySamplesAndSemanticOutputValidationStayLocal() {
        isolated()
        val samples = ai.tasksense.app.fixture.Phase4DemoFixtures.samples
        assertTrue(samples.map { it.id }.containsAll(listOf("oral-task", "preparation-task", "question-chat", "vague-task")))
        val at = Instant.parse("2026-11-04T02:20:00Z")
        val i = AnalysisInput("synthetic", "family", "fixture.validation45", SourceKind.DEBUG_FIXTURE, at, at, "Asia/Shanghai", "请提交报告")
        val adapter = StructuredSemanticAdapter(LocalSemanticBackend {
            SemanticProposal(classification = Classification.TASK, type = EntityType.TASK, intent = EventIntent.CREATE,
                title = TextSpan(1, 5), evidence = listOf(TextSpan(1, 5)))
        }) { true }
        val result = ReplaceableExtractor(semanticModel = adapter).recognize(i)
        assertEquals("semantic-adapter-1.0", result.parserVersion)
        assertTrue(result.event!!.requiresConfirmation)
        assertNull(result.externalIds)
    }
}
