package ai.tasksense.app

import ai.tasksense.app.imageimport.*
import ai.tasksense.core.imageimport.ImageEventExtractor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class Phase6OcrEvaluationTest {
    data class Expected(val date:String,val time:String,val location:String,val transportNumber:String)
    data class Case(val id:String,val file:String,val split:String,val scenario:String,val text:String,val events:List<Expected>,val expectedError:Boolean,val sha256:String)
    private fun normalized(text:String)=text.filter{it.isLetterOrDigit()}.lowercase()
    private fun distance(a:String,b:String):Int {
        var previous=IntArray(b.length+1){it}
        a.forEachIndexed{i,c->val next=IntArray(b.length+1);next[0]=i+1
            b.forEachIndexed{j,d->next[j+1]=minOf(next[j]+1,previous[j+1]+1,previous[j]+if(c==d)0 else 1)};previous=next}
        return previous[b.length]
    }
    @Test fun frozenSixtyImagesReportOcrFieldsRecallAndLatencyWithoutQualityGate()=runBlocking {
        val instrumentation=InstrumentationRegistry.getInstrumentation();val context=instrumentation.targetContext
        require(context.packageName=="ai.tasksense.app.verification")
        val assets=instrumentation.context.assets;val gson=Gson()
        val cases=assets.open("ocr-phase6/labels.json").bufferedReader().use{gson.fromJson(it,Array<Case>::class.java)}
        assertEquals(60,cases.size)
        val repository=ImageImportRepository(context);val extractor=ImageEventExtractor();val results=mutableListOf<Map<String,Any?>>()
        val pssBefore=android.os.Debug.getPss()
        MlKitChineseOcrEngine().use{engine->cases.forEach{case->
            val file=repository.tempFile("png")
            assets.open("ocr-phase6/${case.file}").use{input->file.outputStream().use{input.copyTo(it)}}
            val hash=MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it)};assertEquals(case.sha256,hash)
            val started=System.nanoTime();var recognized="";var failure=false;var actual=emptyList<Expected>()
            try{val bitmap=repository.decode(file)
                val lines=try{engine.recognize(bitmap)}finally{bitmap.recycle()}
                recognized=extractor.readingOrder(lines)
                actual=extractor.extract(lines,"Asia/Shanghai").map{Expected(it.draft.date,it.draft.time,it.draft.location,it.draft.transportNumber)}
            }catch(_:IllegalArgumentException){failure=true}finally{repository.remove(file)}
            val edits=distance(normalized(case.text),normalized(recognized))
            val matches=case.events.indices.map{i->val expected=case.events[i];val found=actual.getOrNull(i)
                mapOf("date" to (found?.date==expected.date),"time" to (found?.time==expected.time),"location" to (found?.location==expected.location),"transportNumber" to (found?.transportNumber==expected.transportNumber))}
            results+=mapOf("id" to case.id,"split" to case.split,"scenario" to case.scenario,"expectedError" to case.expectedError,"rejected" to failure,
                "characters" to normalized(case.text).length,"edits" to edits,"ocrText" to recognized,"expected" to case.events,"actual" to actual,"fields" to matches,
                "latencyMs" to (System.nanoTime()-started)/1_000_000.0,"pssKb" to android.os.Debug.getPss())
        }}
        val report=mapOf("kind" to "AUTHOR_GENERATED_SYNTHETIC_ENGINEERING_EVALUATION","independentHumanReview" to false,
            "pssBeforeKb" to pssBefore,"results" to results)
        File(context.filesDir,"phase6-ocr-results.json").writeText(gson.toJson(report))
        assertEquals(60,results.size)
        assertTrue(results.filter{it["expectedError"]==true}.all{it["rejected"]==true})
        // Successful evaluation execution is not a claim that an OCR quality target was met.
    }
}
