package ai.tasksense.core.evaluation

import ai.tasksense.core.SourceKind
import ai.tasksense.core.recognition.*
import ai.tasksense.core.evaluation.phase45baseline.RuleBasedExtractor as Phase45Rules
import ai.tasksense.core.evaluation.phase51baseline.AutoCreatePolicy as HistoricalAutoPolicy
import ai.tasksense.core.evaluation.phase51baseline.RuleBasedExtractor as HistoricalRules
import ai.tasksense.core.evaluation.phase51baseline.AutoCreateSettings as HistoricalAutoSettings
import ai.tasksense.core.evaluation.phase51baseline.MessageContext as HistoricalContext
import ai.tasksense.core.evaluation.phase51baseline.MessageDirection as HistoricalDirection
import ai.tasksense.core.evaluation.phase51baseline.RecipientScope as HistoricalScope
import com.google.gson.*
import org.junit.Test
import org.junit.Assert.*
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.time.Instant
import kotlin.math.sqrt

class Phase5EvaluationTest {
    private val gson=GsonBuilder().serializeNulls().setPrettyPrinting().create()
    private fun sha(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
    private fun interval(correct:Int,total:Int):List<Double>? {
        if(total==0)return null
        val z=1.959963984540054;val p=correct.toDouble()/total;val d=1+z*z/total
        val center=(p+z*z/(2*total))/d;val half=z*sqrt(p*(1-p)/total+z*z/(4.0*total*total))/d
        return listOf(center-half,center+half)
    }
    @Test fun firstFrozenDiagnosticPublishesEveryErrorWithoutClaimingIndependentAdmission() {
        val root=File(System.getProperty("tasksense.projectRoot"));val folder=File(root,"tests/fixtures/phase5")
        val manifest=JsonParser.parseString(File(folder,"manifest.json").readText()).asJsonObject
        val data=File(folder,"recognition.jsonl")
        assertEquals(manifest["sha256"].asString,sha(data.readBytes()))
        manifest["engine_lf_sha256"].asJsonObject.entrySet().forEach{(path,hash)->
            assertEquals("Historical frozen engine changed: $path",hash.asString,sha(File(root,"tests/baselines/phase51-frozen/"+File(path).name).readBytes().toString(Charsets.UTF_8).replace("\r\n","\n").toByteArray()))}
        val rows=data.readLines().filter(String::isNotBlank).map{JsonParser.parseString(it).asJsonObject}
        assertEquals(manifest["rows"].asInt,rows.size)
        val evaluator=Phase4EvaluationTest();val old=Phase45Rules();val current=HistoricalRules()
        val methods=linkedMapOf("keyword" to evaluator.evaluate(rows,evaluator::keyword),
            "phase45_rules" to evaluator.evaluate(rows){i->old.recognize(i).let{Phase4EvaluationTest.Prediction(it.classification,evaluator.actualTime(it))}},
            "phase5_rules" to evaluator.evaluate(rows){i->current.recognize(i).let{Phase4EvaluationTest.Prediction(it.classification,evaluator.actualTime(it))}})
        var proposed=0;var valid=0;var eligible=0;var correctlyOwned=0
        val falseAuto=mutableListOf<String>();val rejected=mutableListOf<Map<String,Any?>>()
        rows.forEach{row->
            val i=AnalysisInput(row["id"].asString,row["id"].asString,"fixture.frozen5",SourceKind.DEBUG_FIXTURE,
                Instant.parse(row["anchor"].asString),Instant.parse(row["received_at"].asString),row["timezone"].asString,row["text"].asString)
            val r=current.recognize(i);val context=HistoricalContext(HistoricalDirection.valueOf(row["direction"].asString),
                HistoricalScope.valueOf(row["recipient"].asString),row["reliable"].asBoolean)
            val decision=HistoricalAutoPolicy.decide(i,r,context,HistoricalAutoSettings(demoEnabled=true),true,i.receivedAt)
            val gold=row["expected_auto_create"].asBoolean
            if(gold)eligible++
            if(decision.allowed){
                proposed++
                val correct=gold&&r.classification.name==row["expected_classification"].asString&&
                    evaluator.actualTime(r)?.toString()==row["expected_instant"].takeUnless{it.isJsonNull}?.asString
                if(correct)valid++else falseAuto+=row["id"].asString
                if(context.direction==HistoricalDirection.INCOMING&&context.recipient==HistoricalScope.DIRECT_CURRENT_USER&&context.reliable)correctlyOwned++
            }else if(gold)rejected+=mapOf("id" to row["id"].asString,"blocked_by" to decision.blockedBy)
        }
        val improved=methods.getValue("phase5_rules");val task=(improved["per_class"] as Map<*,*>)["TASK"] as Map<*,*>
        val time=improved["time_explicit"] as Map<*,*>
        val metrics=mapOf("provenance" to manifest["provenance"].asString,"rows" to rows.size,"sha256" to sha(data.readBytes()),
            "independent_human_review" to false,"real_user_rows" to 0,"semantic_model" to "NOT_EXECUTED",
            "methods" to methods,"auto_create_demo_diagnostic" to mapOf("proposed" to proposed,"correct" to valid,"gold_eligible" to eligible,
                "precision" to if(proposed==0)null else valid.toDouble()/proposed,"precision_wilson95" to interval(valid,proposed),
                "owned_correct" to correctlyOwned,"false_auto_create_ids" to falseAuto,"rejected_eligible" to rejected),
            "wilson95" to mapOf("classification" to interval(improved["correct"] as Int,rows.size),
                "task_precision" to interval(task["tp"] as Int,task["predicted"] as Int),"task_recall" to interval(task["tp"] as Int,task["support"] as Int),
                "explicit_time" to interval(time["correct"] as Int,time["total"] as Int)),
            "real_auto_create_admission" to "NOT_VALIDATED_INDEPENDENT_REVIEW_MISSING; CHANNEL_CLOSED")
        val output=File(root,"docs/evidence");val json=gson.toJson(metrics)+"\n"
        val first=File(output,"phase5-evaluation-first.json")
        if(!first.exists())Files.write(first.toPath(),json.toByteArray(),StandardOpenOption.CREATE_NEW)
        File(output,"phase5-evaluation-current.json").writeText(json)
        val retained=JsonParser.parseString(first.readText()).asJsonObject
        for(name in methods.keys)for(key in listOf("correct","per_class","time_explicit","time_null_abstention","errors"))
            assertEquals("First result must stay unchanged: $name/$key",retained["methods"].asJsonObject[name].asJsonObject[key],gson.toJsonTree(methods[name]!![key]))
        assertEquals(retained["auto_create_demo_diagnostic"],gson.toJsonTree(metrics["auto_create_demo_diagnostic"]))
    }
}
