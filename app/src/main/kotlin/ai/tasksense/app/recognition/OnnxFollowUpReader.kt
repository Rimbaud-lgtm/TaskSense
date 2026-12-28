package ai.tasksense.app.recognition

import android.content.Context
import ai.onnxruntime.*
import ai.tasksense.core.fusion.*
import ai.tasksense.core.recognition.*
import java.io.File
import java.nio.LongBuffer

/**
 * The small model that reads a message together with the plan before it. It runs on the phone and keeps no text.
 * Without the model file, on low memory or on any failure it answers null and the rules decide alone.
 */
class OnnxFollowUpReader(private val context:Context):FollowUpReader,AutoCloseable {
    private var session:OrtSession?=null;private var words:BertWordPiece?=null;private var broken=false
    var lastMillis=0L;private set
    val ready get()=session!=null
    private fun load() {
        if(session!=null)return
        val version=context.assets.open("semantic/followup.version").bufferedReader().use{it.readText().trim()}
        val file=File(context.noBackupFilesDir,"followup-$version.onnx")
        if(!file.exists()) {
            context.noBackupFilesDir.listFiles{it->it.name.startsWith("followup-")}?.forEach{it.delete()}
            // Written under another name first, so a copy cut short is never used.
            val part=File(context.noBackupFilesDir,"followup-part");context.assets.open(MODEL).use{input->part.outputStream().use{input.copyTo(it)}}
            check(part.renameTo(file))
        }
        words=BertWordPiece(context.assets.open("semantic/vocab.txt").bufferedReader().use{it.readLines()},64)
        OrtSession.SessionOptions().use{it.setIntraOpNumThreads(2);it.setInterOpNumThreads(1);session=OrtEnvironment.getEnvironment().createSession(file.absolutePath,it)}
    }
    @Synchronized override fun read(earlier:String,said:String):Reading? {
        if(broken||said.isBlank()||!InferenceBudget.trySemantic())return null
        return try {
            load();val start=android.os.SystemClock.elapsedRealtime();val tokens=requireNotNull(words).pair(earlier,said)
            val env=OrtEnvironment.getEnvironment();val shape=longArrayOf(1,tokens.ids.size.toLong())
            fun tensor(values:LongArray)=OnnxTensor.createTensor(env,LongBuffer.wrap(values),shape)
            tensor(tokens.ids).use{ids->tensor(tokens.mask).use{mask->tensor(tokens.types).use{types->
                session!!.run(mapOf("input_ids" to ids,"attention_mask" to mask,"token_type_ids" to types)).use{result->
                    @Suppress("UNCHECKED_CAST") val raw=(result[0].value as Array<FloatArray>)[0]
                    require(raw.size==4&&raw.all{it.isFinite()})
                    val top=raw.max();val e=raw.map{kotlin.math.exp(it-top)};val sum=e.sum()
                    lastMillis=android.os.SystemClock.elapsedRealtime()-start
                    Reading(move=e[1]/sum,cancel=e[2]/sum,other=e[3]/sum,talk=e[0]/sum)
                }}}}
        }catch(_:java.io.FileNotFoundException){broken=true;null}
        catch(_:LinkageError){broken=true;null}
        catch(_:OutOfMemoryError){close();null}
        catch(_:Exception){close();null}
        finally{InferenceBudget.release()}
    }
    @Synchronized override fun close(){session?.close();session=null;words=null}
    companion object { const val MODEL="semantic/followup-int8.onnx" }
}
