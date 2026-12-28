package ai.tasksense.core.evaluation

import ai.tasksense.core.SourceKind
import ai.tasksense.core.evaluation.phase4baseline.RuleBasedExtractor as Phase4Rules
import ai.tasksense.core.evaluation.phase45baseline.RuleBasedExtractor as Phase45Rules
import ai.tasksense.core.recognition.*
import com.google.gson.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.time.Instant

/** No accuracy target is asserted. An execution PASS must still publish every failure. */
class Phase45EvaluationTest {
    private val gson = GsonBuilder().serializeNulls().setPrettyPrinting().create()
    private val evaluator = Phase4EvaluationTest()
    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun input(row: JsonObject) = AnalysisInput(row["id"].asString, row["id"].asString, "fixture.phase45evaluation",
        SourceKind.DEBUG_FIXTURE, Instant.parse(row["anchor"].asString), Instant.parse(row["received_at"].asString), row["timezone"].asString, row["text"].asString)

    private fun benchmark(samples: List<AnalysisInput>, predict: (AnalysisInput) -> Phase4EvaluationTest.Prediction): Map<String, Any?> {
        repeat(3) { samples.forEach { predict(it) } }
        val bean = ManagementFactory.getThreadMXBean()
        val allocation = bean as? com.sun.management.ThreadMXBean
        if (allocation?.isThreadAllocatedMemorySupported == true && !allocation.isThreadAllocatedMemoryEnabled)
            allocation.isThreadAllocatedMemoryEnabled = true
        if (bean.isThreadCpuTimeSupported && !bean.isThreadCpuTimeEnabled) bean.isThreadCpuTimeEnabled = true
        val id = Thread.currentThread().threadId()
        val bytesBefore = allocation?.takeIf { it.isThreadAllocatedMemoryEnabled }?.getThreadAllocatedBytes(id)
        val cpuBefore = bean.takeIf { it.isThreadCpuTimeEnabled }?.currentThreadCpuTime
        val start = System.nanoTime()
        val durations = ArrayList<Long>()
        var checksum = 0
        repeat(20) { samples.forEach { i ->
            val at = System.nanoTime(); val prediction = predict(i); durations += System.nanoTime() - at
            checksum += prediction.category.ordinal
        } }
        val elapsed = System.nanoTime() - start
        val allocated = bytesBefore?.let { allocation!!.getThreadAllocatedBytes(id) - it }
        val cpu = cpuBefore?.let { bean.currentThreadCpuTime - it }
        val ordered = durations.sorted()
        return mapOf("platform" to "DESKTOP_JVM_WARM_SINGLE_THREAD", "jdk" to System.getProperty("java.version"),
            "warmup_passes" to 3, "measured_passes" to 20, "operations" to durations.size, "checksum" to checksum,
            "median_ms" to ordered[ordered.size / 2] / 1e6, "p95_ms" to ordered[(ordered.size * .95).toInt()] / 1e6,
            "wall_ms" to elapsed / 1e6, "thread_cpu_ms" to cpu?.div(1e6),
            "allocated_bytes_per_operation" to allocated?.toDouble()?.div(durations.size),
            "limits" to "Warm latency and allocated bytes are desktop measurements, not Android RSS, battery or real-stream false reminders.")
    }

    @Test fun newFrozenTextsComparedOnceWithHistoricalAndImprovedRules() {
        val root = File(System.getProperty("tasksense.phase45Root"))
        val manifest = JsonParser.parseString(File(root, "manifest.json").readText()).asJsonObject
        val data = File(root, "recognition.jsonl")
        assertEquals(manifest["files"].asJsonObject["recognition.jsonl"].asJsonObject["sha256"].asString, sha(data.readBytes()))
        val project = File(System.getProperty("tasksense.projectRoot"))
        manifest["engine_lf_sha256"].asJsonObject.entrySet().forEach { (path, hash) ->
            assertEquals("Do not tune the engine after evaluating the holdout: $path", hash.asString,
                sha(File(project, "tests/baselines/phase45/recognition/"+File(path).name).readText().replace("\r\n", "\n").toByteArray(Charsets.UTF_8)))
        }
        val rows = data.readLines(Charsets.UTF_8).filter(String::isNotBlank).map { JsonParser.parseString(it).asJsonObject }
        assertEquals(140, rows.size)
        val old = Phase4Rules(); val improved = Phase45Rules()
        val methods = linkedMapOf<String, (AnalysisInput) -> Phase4EvaluationTest.Prediction>(
            "keyword" to evaluator::keyword,
            "phase4_rules" to { i -> old.recognize(i).let { Phase4EvaluationTest.Prediction(it.classification, evaluator.actualTime(it)) } },
            "improved_rules" to { i -> improved.recognize(i).let { Phase4EvaluationTest.Prediction(it.classification, evaluator.actualTime(it)) } })
        val results = methods.mapValues { (_, predict) ->
            val negative = rows.filter { it["expected_classification"].asString in setOf("CHAT", "UNKNOWN") }
            val falseCandidate = negative.count { predict(input(it)).category in setOf(Classification.TASK, Classification.MEETING, Classification.PARCEL, Classification.ORDER) }
            evaluator.evaluate(rows, predict) + mapOf(
                "false_create_candidate_proxy" to mapOf("wrong" to falseCandidate, "negative_rows" to negative.size,
                    "rate" to falseCandidate.toDouble() / negative.size, "definition" to "Create-category predictions on CHAT/UNKNOWN; all are still review-only, not actual reminders."),
                "real_false_reminder_rate" to "UNVERIFIED_NO_CONFIRMED_REAL_STREAM",
                "warm_performance" to benchmark(rows.map(::input), predict))
        }
        val metrics = mapOf("run" to "RUN-2026-10-09-002", "recognition_sha256" to sha(data.readBytes()),
            "provenance" to manifest["provenance"].asString, "independent_human_review" to false, "real_user_rows" to 0,
            "phase4_120_usage" to "DEVELOPMENT_DIAGNOSTIC_ONLY", "semantic_model" to "NOT_EXECUTED_NO_DEPLOYED_RUNTIME_OR_WEIGHTS",
            "methods" to results)
        val output = File(System.getProperty("tasksense.phase4Metrics"))
        val json = gson.toJson(metrics) + "\n"
        val first = File(output, "phase45-independent-first.json")
        if (!first.exists()) Files.write(first.toPath(), json.toByteArray(Charsets.UTF_8), StandardOpenOption.CREATE_NEW)
        File(output, "phase45-independent-current.json").writeText(json)
        val retained = JsonParser.parseString(first.readText()).asJsonObject
        results.forEach { (name, metric) ->
            val original = retained["methods"].asJsonObject[name].asJsonObject
            listOf("correct", "per_class", "time_explicit", "time_null_abstention", "errors", "false_create_candidate_proxy").forEach { key ->
                assertEquals("Historical numerical result changed: $name/$key", original[key], gson.toJsonTree(metric[key]))
            }
        }
    }
}
