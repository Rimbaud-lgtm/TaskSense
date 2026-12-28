package ai.tasksense.core.evaluation

import ai.tasksense.core.*
import ai.tasksense.core.recognition.*
import ai.tasksense.core.fusion.*
import ai.tasksense.core.evaluation.phase4baseline.RuleBasedExtractor as Phase4Rules
import com.google.gson.*
import org.junit.Test
import org.junit.Assert.*
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.time.*

/** Historical engine replay. The 120 texts are development diagnostics starting in Phase4.5. */
class Phase4EvaluationTest {
    private val gson=GsonBuilder().serializeNulls().setPrettyPrinting().create()
    private fun sha(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
    private fun rows(file:File)=file.readLines(Charsets.UTF_8).filter(String::isNotBlank).map{JsonParser.parseString(it).asJsonObject}
    private fun input(row:JsonObject,text:String=row["text"].asString,id:String=row["id"].asString,offset:Long=0)=AnalysisInput(
        id,id,"evaluation.$id",SourceKind.DEBUG_FIXTURE,Instant.parse(row["anchor"].asString).plusSeconds(offset),
        row["received_at"]?.let{Instant.parse(it.asString)}?:Instant.parse(row["anchor"].asString).plusSeconds(offset),
        row["timezone"].asString,text)
    internal fun actualTime(result:RecognitionResult)=result.event?.task?.deadline?.instant?:result.event?.meeting?.scheduledTime?.instant?:result.businessTime
    internal data class Prediction(val category:Classification,val time:Instant?)
    internal fun keyword(input:AnalysisInput):Prediction {
        val t=input.text.orEmpty()
        val raw=RawNotification(input.sourcePackage,"eval",input.anchor,input.receivedAt,input.timezone,text=t,title=input.title)
        val c=when{
            t.isBlank()||PrivacyGuard.isSensitive(raw)->Classification.UNKNOWN
            listOf("取消","撤销","不用","不需要").any(t::contains)->Classification.CANCEL
            listOf("延期","改期","改为","改到","改成","变更","已提交","已上传","交完").any(t::contains)->Classification.UPDATE
            listOf("包裹","快递","物流","运单","取件码","提货码").any(t::contains)->Classification.PARCEL
            listOf("会议","组会","例会","答辩","讲座","日程","研讨会","面试").any(t::contains)->Classification.MEETING
            listOf("订单","下单").any(t::contains)->Classification.ORDER
            listOf("提交","上传","填写","准备","完成","报告","作业","材料","论文","PPT","请").any(t::contains)->Classification.TASK
            else->Classification.CHAT
        }
        // Deliberately simple, documented absolute-time regex; no borrowed relative-time parser.
        val m=Regex("(20\\d{2})[年/-](\\d{1,2})[月/-](\\d{1,2})日?[ T]*(\\d{1,2})(?:[:点时])(\\d{1,2})?分?").find(t)
        val at=m?.let{v->runCatching{LocalDateTime.of(v.groupValues[1].toInt(),v.groupValues[2].toInt(),v.groupValues[3].toInt(),
            v.groupValues[4].toInt(),v.groupValues[5].toIntOrNull()?:0).atZone(ZoneId.of(input.timezone)).toInstant()}.getOrNull()}
        return Prediction(c,at)
    }
    internal fun evaluate(samples:List<JsonObject>,predict:(AnalysisInput)->Prediction):Map<String,Any> {
        val labels=Classification.entries;val matrix=Array(labels.size){IntArray(labels.size)}
        var correct=0;var exact=0;var exactCorrect=0;var nulls=0;var nullCorrect=0
        val errors=mutableListOf<Map<String,Any?>>()
        val durations=mutableListOf<Long>()
        samples.forEach{row->
            assertTrue(row["synthetic"].asBoolean);val i=input(row);val started=System.nanoTime();val p=predict(i)
            durations+=(System.nanoTime()-started)
            val gold=Classification.valueOf(row["expected_classification"].asString)
            matrix[gold.ordinal][p.category.ordinal]++
            if(gold==p.category)correct++
            val whenGold=row["expected_instant"].takeUnless{it.isJsonNull}?.asString?.let(Instant::parse)
            if(whenGold==null){nulls++;if(p.time==null)nullCorrect++}else{exact++;if(whenGold==p.time)exactCorrect++}
            if(gold!=p.category||whenGold!=p.time)errors+=mapOf("id" to row["id"].asString,"gold" to gold.name,"predicted" to p.category.name,
                "gold_time" to whenGold?.toString(),"predicted_time" to p.time?.toString())
        }
        val byClass=labels.associate{label->
            val tp=matrix[label.ordinal][label.ordinal];val predicted=matrix.sumOf{it[label.ordinal]};val support=matrix[label.ordinal].sum()
            val precision=if(predicted==0)0.0 else tp.toDouble()/predicted;val recall=if(support==0)0.0 else tp.toDouble()/support
            label.name to mapOf("tp" to tp,"predicted" to predicted,"support" to support,"precision" to precision,"recall" to recall,
                "f1" to if(precision+recall==0.0)0.0 else 2*precision*recall/(precision+recall))
        }
        val ordered=durations.sorted()
        return mapOf("rows" to samples.size,"correct" to correct,"accuracy" to correct.toDouble()/samples.size,
            "micro_precision" to correct.toDouble()/samples.size,"micro_recall" to correct.toDouble()/samples.size,"micro_f1" to correct.toDouble()/samples.size,
            "macro_f1" to byClass.values.map{it["f1"] as Double}.average(),"per_class" to byClass,
            "confusion_labels" to labels.map{it.name},"confusion_matrix_gold_rows_predicted_columns" to matrix.map{it.toList()},
            "time_explicit" to mapOf("correct" to exactCorrect,"total" to exact,"accuracy" to if(exact==0)null else exactCorrect.toDouble()/exact),
            "time_null_abstention" to mapOf("correct" to nullCorrect,"total" to nulls),"errors" to errors,
            "desktop_single_pass_ms" to mapOf("total" to durations.sum()/1e6,"median" to ordered[ordered.size/2]/1e6,
                "p95" to ordered[(ordered.size*0.95).toInt().coerceAtMost(ordered.lastIndex)]/1e6))
    }
    private fun fusion(pairs:List<JsonObject>):Map<String,Any?> {
        val extractor=Phase4Rules();val engine=FusionEngine();var positives=0;var recalled=0;var auto=0;var wrongAuto=0
        var strong=0;var falseStrong=0;var eligible=0;var conditionalRecall=0;var negatives=0;var falseCandidates=0
        val details=pairs.map{row->
            val r=extractor.recognize(input(row,row["root"].asString,row["id"].asString+"-root"))
            val incoming=extractor.recognize(input(row,row["incoming"].asString,row["id"].asString+"-new",60))
            val existing=if(ReviewPolicy.canCreateEntity(r))listOf(EntityProjector.project("root",r.event!!.type,
                listOf(FusionMember(r.observationId,r,Instant.EPOCH)),1))else emptyList()
            val p=engine.propose(incoming,existing)
            val same=row["same_event"].asBoolean;val found=p.targets.any{it.entityId=="root"}
            val autoDecision=p.decision==MatchDecision.STRONG&&incoming.event?.type==EntityType.PARCEL&&incoming.event?.intent==EventIntent.CREATE
            if(same){positives++;if(found)recalled++;if(existing.isNotEmpty()&&incoming.event?.type==r.event?.type){eligible++;if(found)conditionalRecall++}}
            else{negatives++;if(found)falseCandidates++}
            if(p.decision==MatchDecision.STRONG){strong++;if(!same)falseStrong++}
            if(autoDecision){auto++;if(!same||!row["auto_allowed"].asBoolean)wrongAuto++}
            mapOf("id" to row["id"].asString,"root_classification" to r.classification.name,"incoming_classification" to incoming.classification.name,
                "gold_same_event" to same,"decision" to p.decision.name,"target_recalled" to found,"automatic_association" to autoDecision,
                "basis" to p.targets.map{it.basis},"review_required" to p.targets.any{it.requiresReview||it.conflict})
        }
        return mapOf("pairs" to pairs.size,"positive_pairs" to positives,"target_recalled" to recalled,"candidate_recall" to recalled.toDouble()/positives,
            "both_extracted_positive_pairs" to eligible,"conditional_target_recalled" to conditionalRecall,
            "conditional_candidate_recall" to if(eligible==0)null else conditionalRecall.toDouble()/eligible,
            "negative_pairs" to negatives,"negative_pairs_recalled_for_review" to falseCandidates,
            "strong_candidates" to strong,"false_strong_candidates" to falseStrong,
            "automatic_associations" to auto,"incorrect_automatic_associations" to wrongAuto,
            "automatic_precision" to if(auto==0)null else (auto-wrongAuto).toDouble()/auto,"details" to details)
    }
    @Test fun historicalFrozenEngineAndFirstResultsRemainReproducible(){
        val root=File(System.getProperty("tasksense.phase4Root"));val manifest=JsonParser.parseString(File(root,"manifest.json").readText()).asJsonObject
        manifest["files"].asJsonObject.entrySet().forEach{(name,value)->assertEquals(value.asJsonObject["sha256"].asString,sha(File(root,name).readBytes()))}
        val project=File(System.getProperty("tasksense.projectRoot"))
        manifest["engine_lf_sha256"].asJsonObject.entrySet().forEach{(name,value)->
            val file=if(name.contains("/recognition/")) File(System.getProperty("tasksense.phase4Baseline"),File(name).name) else File(project,name)
            assertEquals("Frozen engine changed: $name",value.asString,sha(file.readText(Charsets.UTF_8).replace("\r\n","\n").toByteArray(Charsets.UTF_8)))}
        val samples=rows(File(root,"recognition.jsonl"));assertTrue(samples.size>=100)
        val rule=Phase4Rules()
        val metrics=mapOf("run" to "RUN-2026-10-09-002","provenance" to "HISTORICAL_PHASE4_REPLAY_NOW_DEVELOPMENT_DIAGNOSTIC",
            "real_user_rows" to 0,"semantic_model" to "NOT_EXECUTED_NO_DEPLOYED_AUTHORIZED_MODEL",
            "recognition_sha256" to sha(File(root,"recognition.jsonl").readBytes()),"fusion_sha256" to sha(File(root,"fusion.jsonl").readBytes()),
            "keyword" to evaluate(samples,::keyword),"rules" to evaluate(samples){i->rule.recognize(i).let{Prediction(it.classification,actualTime(it))}},
            "fusion" to fusion(rows(File(root,"fusion.jsonl"))))
        val output=File(System.getProperty("tasksense.phase4Metrics"));output.mkdirs()
        val json=gson.toJson(metrics)+"\n"
        File(output,"phase4-baseline-replay.json").writeText(json)
        val first=File(output,"phase4-independent-first.json")
        assertTrue("Historical first result must already exist",first.exists())
        val original=JsonParser.parseString(first.readText()).asJsonObject
        assertEquals(original["keyword"].asJsonObject["correct"].asInt,(metrics["keyword"] as Map<*,*>)["correct"])
        assertEquals(original["rules"].asJsonObject["errors"],gson.toJsonTree((metrics["rules"] as Map<*,*>)["errors"]))
    }
}
