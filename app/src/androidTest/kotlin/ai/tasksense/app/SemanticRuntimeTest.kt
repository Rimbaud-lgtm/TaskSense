package ai.tasksense.app

import ai.tasksense.app.recognition.*
import ai.tasksense.core.recognition.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SemanticRuntimeTest {
    data class Probe(val id:String,val text:String,val expected:String,val ids:LongArray)
    @Test fun actualOfflineInt8InferenceTokenizerParityAndResourceReport(){
        val instrumentation=InstrumentationRegistry.getInstrumentation();val ctx=instrumentation.targetContext
        require(ctx.packageName=="ai.tasksense.app.verification")
        val probes=instrumentation.context.assets.open("semantic-runtime-probes.json").bufferedReader().use{Gson().fromJson(it,Array<Probe>::class.java)}
        val tokenizer=BertWordPiece(ctx.assets.open("semantic/vocab.txt").bufferedReader().use{it.readLines()})
        val before=android.os.Debug.getPss();val results=mutableListOf<Map<String,Any?>>()
        OnnxSemanticBackend(ctx).use{backend->probes.forEach{p->
            assertArrayEquals("Tokenizer mismatch ${p.id}",p.ids,tokenizer.tokenize(p.text).ids)
            val start=android.os.SystemClock.elapsedRealtime()
            val result=backend.infer(SemanticRequest(p.text,"2026-10-12T00:00:00Z","Asia/Shanghai"))
            results+=mapOf("id" to p.id,"expectedDesktopLabel" to p.expected,"actual" to result?.action?.name,"latencyMs" to (android.os.SystemClock.elapsedRealtime()-start),"status" to backend.lastStatus,"pssKb" to android.os.Debug.getPss())
        }
            val matches=results.count{it["expectedDesktopLabel"]==it["actual"]}
            val report=mapOf("model" to "ACTUAL_ONNX_INT8","samples" to probes.size,"matches" to matches,"loadMillis" to backend.loadMillis,"pssBeforeKb" to before,"results" to results)
            File(ctx.filesDir,"semantic-runtime.json").writeText(Gson().toJson(report))
            assertTrue("Actual model unavailable or insufficient cross-platform parity",matches.toDouble()/probes.size>=.98)
            backend.close();assertNotNull(backend.infer(SemanticRequest("明天9点提交PPI","2026-10-12T00:00:00Z","Asia/Shanghai")))
        }
    }
    @Test fun ocrBudgetRejectsSemanticConcurrencyAndBadInputWithoutDataLoss(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext;require(ctx.packageName=="ai.tasksense.app.verification")
        assertTrue(InferenceBudget.trySemantic())
        try{OnnxSemanticBackend(ctx).use{backend->assertNull(backend.infer(SemanticRequest("提交PPI","2026-10-12T00:00:00Z","Asia/Shanghai")));assertEquals("OCR_BUSY_RULE_FALLBACK",backend.lastStatus)}}finally{InferenceBudget.release()}
        OnnxSemanticBackend(ctx).use{backend->assertNull(backend.infer(SemanticRequest("x".repeat(513),"bad","invalid")))}
    }
}
