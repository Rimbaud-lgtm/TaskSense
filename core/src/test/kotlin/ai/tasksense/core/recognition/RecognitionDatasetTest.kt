package ai.tasksense.core.recognition

import ai.tasksense.core.*
import com.google.gson.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.*

class RecognitionDatasetTest {
    @Test fun evaluateVersionedSyntheticDatasetAndReportAllErrors() {
        val rows = File(System.getProperty("tasksense.dataset")).readLines().filter(String::isNotBlank).map {
            JsonParser.parseString(it).asJsonObject
        }
        assertTrue(rows.size >= 200)
        assertTrue(rows.count { it["difficulty"].asString == "hard_negative" } >= 50)
        val engine = RuleBasedExtractor()
        val labels = Classification.entries.map { it.name }
        val matrix = labels.associateWith { labels.associateWith { 0 }.toMutableMap() }
        val errors = mutableListOf<Map<String, String>>()
        val fields = linkedMapOf<String, MutableList<Boolean>>()
        var negativeAutoCreates = 0
        rows.forEach { row ->
            assertTrue(row["synthetic"].asBoolean)
            val id = row["id"].asString
            val text = row["text"].takeUnless { it.isJsonNull }?.asString
            val input = AnalysisInput(id, id, "fixture.dataset", SourceKind.DEBUG_FIXTURE,
                Instant.parse(row["posted_at"].asString), Instant.parse(row["posted_at"].asString),
                row["timezone"].asString, text, isGroupSummary = row["is_group_summary"]?.asBoolean ?: false)
            val actual = engine.recognize(input)
            val expected = row["expected_classification"].asString
            matrix.getValue(expected)[actual.classification.name] = matrix.getValue(expected).getValue(actual.classification.name) + 1
            if(expected != actual.classification.name)
                errors += mapOf("id" to id, "field" to "classification", "expected" to expected, "actual" to actual.classification.name)
            if(expected in setOf("CHAT","UNKNOWN","CANCEL","UPDATE") && ReviewPolicy.canCreateEntity(actual))
                negativeAutoCreates++ // Eligibility is evaluated conservatively; storage always still needs a user action.
            assertTrue(actual.event?.requiresConfirmation != false)
            row["expected_fields"].asJsonObject.entrySet().forEach { (field,value) ->
                val observed: Any? = when(field) {
                    "time_instant" -> (actual.event?.task?.deadline ?: actual.event?.meeting?.scheduledTime)?.instant?.toString()
                    "time_precision" -> (actual.event?.task?.deadline ?: actual.event?.meeting?.scheduledTime)?.precision?.name
                    "responsible_party" -> actual.event?.task?.responsibleParty
                    "materials" -> actual.event?.task?.materials
                    "location" -> actual.event?.meeting?.location
                    "organizer" -> actual.event?.meeting?.organizer
                    "carrier" -> actual.event?.parcel?.carrier
                    "tracking_number" -> actual.event?.parcel?.trackingNumber
                    "tracking_tail" -> actual.event?.parcel?.trackingTail
                    "pickup_code" -> actual.event?.parcel?.pickupCode
                    "logistics_status" -> actual.event?.parcel?.status?.name
                    "product_name" -> actual.event?.parcel?.productName ?: actual.event?.order?.productName
                    "order_number" -> actual.event?.order?.orderNumber
                    "order_status" -> actual.event?.order?.status
                    "intent" -> actual.event?.intent?.name
                    else -> error("Unknown ground truth field $field")
                }
                val expectedValue: Any? = when {
                    value.isJsonNull -> null
                    value.isJsonArray -> value.asJsonArray.map { it.asString }
                    else -> value.asString
                }
                val correct = if(expectedValue is List<*>) observed is List<*> && observed.containsAll(expectedValue)
                    else expectedValue == observed
                fields.getOrPut(field) { mutableListOf() } += correct
                if(!correct) errors += mapOf("id" to id, "field" to field,
                    "expected" to expectedValue.toString(), "actual" to observed.toString())
            }
        }
        val perClass = labels.associateWith { label ->
            val tp = matrix.getValue(label).getValue(label)
            val predicted = matrix.values.sumOf { it.getValue(label) }
            val support = matrix.getValue(label).values.sum()
            val precision = if(predicted == 0) 0.0 else tp.toDouble() / predicted
            val recall = if(support == 0) 0.0 else tp.toDouble() / support
            mapOf("support" to support,"precision" to precision,"recall" to recall,
                "f1" to if(precision+recall == 0.0) 0.0 else 2*precision*recall/(precision+recall))
        }
        val report = mapOf("dataset" to "recognition-v1","synthetic_only" to true,"sample_count" to rows.size,
            "hard_negative_count" to rows.count { it["difficulty"].asString=="hard_negative" },
            "parser_version" to "rules-1.2","confusion_matrix" to matrix,"per_class" to perClass,
            "classification_accuracy" to labels.sumOf { matrix.getValue(it).getValue(it) }.toDouble()/rows.size,
            "field_accuracy" to fields.mapValues { (_,v) -> mapOf("correct" to v.count { it },"total" to v.size,"accuracy" to v.count { it }.toDouble()/v.size) },
            "negative_create_eligibility_errors" to negativeAutoCreates,"automatic_entity_creations" to 0,
            "errors" to errors,"limitations" to listOf("Manually labelled template fixtures; no real-notification recognition score.",
                "Rules are developed against this regression set; these are not held-out real-world accuracy estimates."))
        File(System.getProperty("tasksense.metrics")).writeText(GsonBuilder().setPrettyPrinting().create().toJson(report) + "\n")
        assertEquals("Negative examples must not qualify as new formal events: $errors",0,negativeAutoCreates)
        assertTrue("Classification errors: $errors", labels.sumOf { matrix.getValue(it).getValue(it) }.toDouble()/rows.size >= 0.9)
        val exact = fields["time_instant"].orEmpty()
        assertTrue("Time field errors: $errors", exact.isNotEmpty() && exact.count { it }.toDouble()/exact.size >= 0.95)
    }
}
