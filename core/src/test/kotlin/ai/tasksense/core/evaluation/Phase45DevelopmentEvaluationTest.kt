package ai.tasksense.core.evaluation

import ai.tasksense.core.recognition.RuleBasedExtractor
import com.google.gson.*
import org.junit.Test
import java.io.File

/** The observed Phase4 texts are now diagnostics; this is deliberately not a new holdout score. */
class Phase45DevelopmentEvaluationTest {
    @Test fun reportImprovedRulesOnObservedDevelopmentDiagnostics() {
        val samples = File(System.getProperty("tasksense.phase4Root"), "recognition.jsonl").readLines()
            .filter(String::isNotBlank).map { JsonParser.parseString(it).asJsonObject }
        val evaluator = Phase4EvaluationTest()
        val rule = RuleBasedExtractor()
        val result = evaluator.evaluate(samples) { i -> rule.recognize(i).let {
            Phase4EvaluationTest.Prediction(it.classification, evaluator.actualTime(it))
        } }
        File(System.getProperty("tasksense.phase4Metrics"), "phase5-old120-development-diagnostic.json").writeText(
            GsonBuilder().serializeNulls().setPrettyPrinting().create().toJson(mapOf(
                "provenance" to "OBSERVED_PHASE4_NOW_DEVELOPMENT_ONLY", "real_user_rows" to 0, "rules_1_3" to result)) + "\n")
    }
}
