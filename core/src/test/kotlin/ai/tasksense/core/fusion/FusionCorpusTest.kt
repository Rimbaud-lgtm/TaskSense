package ai.tasksense.core.fusion

import ai.tasksense.core.*
import ai.tasksense.core.recognition.*
import com.google.gson.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.*

class FusionCorpusTest {
    private fun result(o:JsonObject,id:String):RecognitionResult {
        val type=EntityType.valueOf(o["type"].asString)
        val intent=EventIntent.valueOf(o["intent"].asString)
        val whenAt=Instant.parse(o["when"].asString)
        val local=whenAt.atZone(ZoneId.of("Asia/Shanghai"))
        val time=TemporalField(local.toLocalDate(),local.toLocalTime(),"Asia/Shanghai",TimePrecision.EXACT,whenAt)
        fun str(key:String)=o[key]?.takeUnless{it.isJsonNull}?.asString
        val event=RecognizedEvent(type,intent,o["title"].asString,
            task=if(type==EntityType.TASK)TaskFields(deadline=time,responsibleParty=str("owner"))else null,
            meeting=if(type==EntityType.MEETING)MeetingFields(time)else null,
            parcel=if(type==EntityType.PARCEL)ParcelFields(str("carrier"),str("number"),str("tail"),
                status=LogisticsStatus.valueOf(o["status"].asString))else null,
            order=if(type==EntityType.ORDER)OrderFields(str("number"))else null)
        return RecognitionResult(observationId=id,sourceMessageId=id,sourcePackage=o["source"].asString,
            sourceKind=SourceKind.DEBUG_FIXTURE,originalMessageTime=Instant.parse(o["at"].asString),
            receivedAt=Instant.parse(o["at"].asString),timezone="Asia/Shanghai",
            classification=when(intent){EventIntent.UPDATE->Classification.UPDATE;EventIntent.CANCEL->Classification.CANCEL
                else->Classification.valueOf(type.name)},event=event,
            externalIds=o["ids"].asJsonObject.entrySet().associate{it.key to it.value.asString})
    }
    private fun evaluate(split:String) {
        val root=File(System.getProperty("tasksense.fusionRoot"))
        val rows=File(root,"$split.jsonl").readLines().filter(String::isNotBlank).map{JsonParser.parseString(it).asJsonObject}
        val engine=FusionEngine()
        val failures=mutableListOf<Map<String,String>>()
        var strong=0;var correctStrong=0;var positives=0;var recalled=0;var changes=0;var correctChanges=0
        var uniqueChanges=0;var correctUniqueChanges=0;var ambiguousChanges=0
        rows.forEach{row->
            assertTrue(row["synthetic"].asBoolean)
            val base=result(row["existing"].asJsonObject,"old")
            val entities=(0 until row["existing_count"].asInt).map{index->
                EntityProjector.project("entity$index",base.event!!.type,
                    listOf(FusionMember("old$index",base.copy(observationId="old$index"),Instant.EPOCH)),1)
            }
            val incoming=result(row["incoming"].asJsonObject,"incoming")
            val proposal=engine.propose(incoming,entities)
            val expected=row["expected"].asString
            if(proposal.decision.name!=expected)failures+=mapOf("id" to row["id"].asString,"expected" to expected,"actual" to proposal.decision.name)
            val positive=row["ground_truth_same_entity"].asBoolean
            if(positive){positives++;if(proposal.targets.any{it.entityId=="entity0"})recalled++}
            if(proposal.decision==MatchDecision.STRONG){strong++;if(positive)correctStrong++}
            if(incoming.event!!.intent!=EventIntent.CREATE){
                changes++
                if(expected=="REVIEW"){
                    uniqueChanges++
                    if(proposal.targets.singleOrNull()?.entityId=="entity0"&&proposal.decision==MatchDecision.REVIEW)correctUniqueChanges++
                }else if(expected=="AMBIGUOUS")ambiguousChanges++
                if((expected=="AMBIGUOUS"&&proposal.decision==MatchDecision.AMBIGUOUS)||
                    (expected=="REVIEW"&&proposal.targets.singleOrNull()?.entityId=="entity0"&&proposal.decision==MatchDecision.REVIEW))correctChanges++
            }
        }
        val metrics=mapOf("split" to split,"synthetic_only" to true,"samples" to rows.size,
            "strong_merges" to strong,"correct_strong_merges" to correctStrong,"wrong_strong_merges" to strong-correctStrong,
            "strong_precision" to if(strong==0)null else correctStrong.toDouble()/strong,
            "same_entity_positive_count" to positives,"retrieved_same_entity_count" to recalled,
            "missed_association_rate" to if(positives==0)null else (positives-recalled).toDouble()/positives,
            "change_cases" to changes,"correct_change_or_ambiguity_count" to correctChanges,
            "change_decision_accuracy" to if(changes==0)null else correctChanges.toDouble()/changes,
            "unique_change_cases" to uniqueChanges,"correct_unique_change_targets" to correctUniqueChanges,
            "change_target_accuracy" to if(uniqueChanges==0)null else correctUniqueChanges.toDouble()/uniqueChanges,
            "ambiguous_change_cases" to ambiguousChanges,
            "decision_errors" to failures,
            "limitations" to "Structured generated scenarios, not actual notifications or independent human natural-language labels. Candidate recall is reported separately from automatic strong merges.")
        File(System.getProperty("tasksense.fusionMetrics"),"phase2-$split-metrics.json")
            .writeText(GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(metrics)+"\n")
        assertEquals("Wrong strong merges",0,strong-correctStrong)
        assertTrue("Matching contract errors: $failures",failures.isEmpty())
    }
    @Test fun developmentCorpus(){evaluate("development")}
    @Test fun sealedAcceptanceCorpus(){
        org.junit.Assume.assumeTrue(System.getProperty("tasksense.fusionAcceptance")=="true")
        evaluate("acceptance")
    }
}
