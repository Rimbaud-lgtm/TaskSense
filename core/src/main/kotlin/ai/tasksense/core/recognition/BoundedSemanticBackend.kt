package ai.tasksense.core.recognition

import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean

/** Return to rules on deadline; at most one native inference can remain in flight. */
class BoundedSemanticBackend(private val delegate:LocalSemanticBackend,private val timeoutMillis:Long=1500):LocalSemanticBackend,AutoCloseable {
    private val busy=AtomicBoolean(false)
    private val executor=ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,ArrayBlockingQueue(1),{task->Thread(task,"tasksense-local-semantic").apply{isDaemon=true}}).apply{allowCoreThreadTimeOut(true)}
    override fun infer(request:SemanticRequest):SemanticProposal? {
        if(!busy.compareAndSet(false,true))return null
        val future=try{executor.submit<SemanticProposal?>{try{delegate.infer(request)}finally{busy.set(false)}}}catch(_:RejectedExecutionException){busy.set(false);return null}
        return try{future.get(timeoutMillis,TimeUnit.MILLISECONDS)}catch(_:TimeoutException){null}catch(_:ExecutionException){null}catch(_:InterruptedException){Thread.currentThread().interrupt();null}
        // Do not launch another native call if the first one cannot be cancelled by its runtime.
    }
    override fun close(){executor.shutdownNow()}
}
