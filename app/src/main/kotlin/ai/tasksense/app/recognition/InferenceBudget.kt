package ai.tasksense.app.recognition

import java.util.concurrent.Semaphore
import kotlinx.coroutines.*

object InferenceBudget {
    private val permit=Semaphore(1,true)
    @Volatile var releaseSemantic:()->Unit={}
    fun trySemantic()=permit.tryAcquire()
    fun release()=permit.release()
    suspend fun <T> ocr(block:suspend ()->T):T=withContext(Dispatchers.IO){
        check(permit.tryAcquire(2,java.util.concurrent.TimeUnit.SECONDS)){"Local inference busy"}
        try{releaseSemantic();block()}finally{permit.release()}
    }
}
