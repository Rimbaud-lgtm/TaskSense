package ai.tasksense.app.recognition

import android.content.Context
import ai.tasksense.core.recognition.*
import ai.onnxruntime.*
import org.json.JSONObject
import java.io.File
import java.nio.LongBuffer
import java.security.MessageDigest

/** Lazy, serialized, offline inference. No user text is persisted or logged. */
class OnnxSemanticBackend(private val context:Context):LocalSemanticBackend,AutoCloseable {
    private var session:OrtSession?=null
    private var tokenizer:BertWordPiece?=null
    private var labels=emptyList<String>();private var roles=emptyList<String>()
    var lastLatencyMs:Long=0;private set
    var loadMillis:Long=0;private set
    var lastStatus:String="NOT_LOADED";private set
    private fun load(){
        if(session!=null)return
        val start=android.os.SystemClock.elapsedRealtime()
        val config=JSONObject(context.assets.open("semantic/runtime.json").bufferedReader().use{it.readText()})
        val file=File(context.noBackupFilesDir,"semantic-v1.onnx")
        fun digest()=if(file.exists())MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it)}else ""
        val expected=config.getString("sha256")
        if(digest()!=expected){context.assets.open("semantic/tasksense-semantic-int8.onnx").use{input->file.outputStream().use{input.copyTo(it)}}}
        require(digest()==expected){"Model integrity mismatch"}
        labels=(0 until config.getJSONArray("labels").length()).map{config.getJSONArray("labels").getString(it)}
        roles=(0 until config.getJSONArray("bioLabels").length()).map{config.getJSONArray("bioLabels").getString(it)}
        require(labels==SemanticAction.entries.map{it.name}&&roles.size==7)
        tokenizer=BertWordPiece(context.assets.open("semantic/vocab.txt").bufferedReader().use{it.readLines()})
        OrtSession.SessionOptions().use{options->options.setIntraOpNumThreads(2);options.setInterOpNumThreads(1)
            session=OrtEnvironment.getEnvironment().createSession(file.absolutePath,options)}
        loadMillis=android.os.SystemClock.elapsedRealtime()-start;lastStatus="READY"
    }
    @Synchronized override fun infer(request:SemanticRequest):SemanticProposal? {
        if(request.text.isBlank()||request.text.length>512)return null
        if(!InferenceBudget.trySemantic()){lastStatus="OCR_BUSY_RULE_FALLBACK";return null}
        return try {
            load();val start=android.os.SystemClock.elapsedRealtime();val tokens=requireNotNull(tokenizer).tokenize(request.text)
            val env=OrtEnvironment.getEnvironment();val shape=longArrayOf(1,tokens.ids.size.toLong())
            OnnxTensor.createTensor(env,LongBuffer.wrap(tokens.ids),shape).use{ids->
                OnnxTensor.createTensor(env,LongBuffer.wrap(tokens.mask),shape).use{mask->
                    OnnxTensor.createTensor(env,LongBuffer.wrap(tokens.types),shape).use{types->
                        session!!.run(mapOf("input_ids" to ids,"attention_mask" to mask,"token_type_ids" to types)).use{result->
                            @Suppress("UNCHECKED_CAST") val logits=(result[0].value as Array<FloatArray>)[0]
                            @Suppress("UNCHECKED_CAST") val roleLogits=(result[1].value as Array<Array<FloatArray>>)[0]
                            require(logits.size==labels.size&&logits.all{it.isFinite()}&&roleLogits.size==tokens.ids.size)
                            val winner=logits.indices.maxBy{logits[it]};val max=logits[winner].toDouble()
                            val score=1.0/logits.sumOf{kotlin.math.exp(it-max)}
                            val extracted=mutableMapOf<String,MutableList<TextSpan>>()
                            var current:String?=null;var span:TextSpan?=null
                            fun flush(){if(current!=null&&span!=null)extracted.getOrPut(current!!){mutableListOf()}.add(span!!);current=null;span=null}
                            roleLogits.forEachIndexed{i,values->
                                val offset=tokens.spans[i];val tag=roles[values.indices.maxBy{values[it]}]
                                if(offset==null||tag=="O"){flush()}else{
                                    val kind=tag.substring(2)
                                    if(tag.startsWith("B-")||current!=kind){flush();current=kind;span=offset}
                                    else span=TextSpan(span!!.start,offset.endExclusive)
                                }
                            };flush()
                            val action=SemanticAction.valueOf(labels[winner])
                            lastLatencyMs=android.os.SystemClock.elapsedRealtime()-start
                            if(lastLatencyMs>1500){lastStatus="SLOW_RESULT_DISCARDED";return null}
                            SemanticProposal(schema="2.0",classification=Classification.UNKNOWN,action=action,score=score,
                                objectSpan=extracted["OBJECT"]?.maxByOrNull{it.endExclusive-it.start},timeExpression=extracted["TIME"]?.lastOrNull(),materialSpans=extracted["MATERIAL"].orEmpty())
                        }
                    }
                }
            }
        }catch(_:LinkageError){lastStatus="NATIVE_UNAVAILABLE_RULE_FALLBACK";null}
        catch(_:OutOfMemoryError){lastStatus="LOW_MEMORY_RULE_FALLBACK";close();null}
        catch(_:Exception){lastStatus="UNAVAILABLE_RULE_FALLBACK";close();null}finally{InferenceBudget.release()}
    }
    @Synchronized override fun close(){session?.close();session=null;tokenizer=null}
}
