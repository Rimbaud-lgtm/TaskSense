package ai.tasksense.app

import ai.tasksense.app.manual.ManualEventService
import ai.tasksense.app.recognition.KeystorePayloadProtector
import ai.tasksense.core.manual.*
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.*
import org.junit.*
import org.junit.runner.RunWith
import java.time.LocalDate

/** Shows where time goes while an event is stored. Made-up data only; prints method names, never content. */
@RunWith(AndroidJUnit4::class)
class WriteSpeedTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val app get()=ui.activity.application as TaskSenseApp
    private fun say(text:String)=Log.i("TaskSenseUi",text)
    private suspend fun timed(name:String,block:suspend ()->Unit) {
        val tops=mutableMapOf<String,Int>();val began=SystemClock.elapsedRealtime();var samples=0
        coroutineScope {
            val sampler=Thread{runCatching{while(true){Thread.sleep(15);samples++
                Thread.getAllStackTraces().forEach{(thread,stack)->
                    if(thread===Thread.currentThread()||stack.isEmpty()||stack[0].methodName in setOf("park","parkNanos","nativePollOnce","wait","sleep"))return@forEach
                    val ours=stack.firstOrNull{it.className.startsWith("ai.tasksense")&&!it.className.contains("WriteSpeed")}?:return@forEach
                    val key="${thread.name.take(24)} | ${stack[0].className.substringAfterLast('.')}.${stack[0].methodName} <- ${ours.className.substringAfterLast('.')}.${ours.methodName}:${ours.lineNumber}"
                    synchronized(tops){tops[key]=(tops[key]?:0)+1}
                }}}}.apply{start()}
            try{withContext(Dispatchers.IO){block()}}finally{sampler.interrupt()}
        }
        say("$name: ${SystemClock.elapsedRealtime()-began} ms, $samples samples")
        synchronized(tops){tops.entries.sortedByDescending{it.value}.take(9).forEach{say("   ${it.value}  ${it.key}")}}
    }
    @Test fun whereTheTimeGoes()=runBlocking<Unit> {
        require(app.packageName=="ai.tasksense.app.verification");app.awaitReminderReady();app.recognition.clear()
        val key=KeystorePayloadProtector();val small=ByteArray(3000);lateinit var sealed:ByteArray
        timed("10 encrypts of 3 KB"){repeat(10){sealed=key.encrypt(small)}};timed("10 decrypts of 3 KB"){repeat(10){key.decrypt(sealed)}}
        val large=ByteArray(200_000);timed("1 encrypt of 200 KB"){sealed=key.encrypt(large)};timed("1 decrypt of 200 KB"){key.decrypt(sealed)}
        lateinit var ids:List<String>;val day=LocalDate.now().plusDays(1).toString()
        timed("save 7"){ids=ManualEventService(app.recognition.fusion).save((1..7).map{ManualEventDraft(title="模拟 $it",date=day,time="1$it:00",category=ManualCategory.TASK)})}
        delay(3000)
        timed("markDone only"){app.recognition.fusion.markDone(ids[0])}
        delay(3000);timed("markDone again"){app.recognition.fusion.markDone(ids[1])}
        delay(3000);timed("rollback"){app.recognition.fusion.rollbackLatest(ids[1])}
        delay(3000);timed("reconcile"){app.reminders.reconcile()};timed("deliverDue"){app.reminders.deliverDue()}
        timed("whole change"){app.mutateEvent{app.recognition.fusion.markDone(ids[2])}}
        val size=app.database.events().entityHistory(ids[2]).first().cipherPayload.size;say("history entry $size bytes, row ${app.database.events().canonical(ids[2])!!.fusionPayload!!.size} bytes")
        app.recognition.clear()
    }
}
