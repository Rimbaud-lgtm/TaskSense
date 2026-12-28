package ai.tasksense.app.reminder

import ai.tasksense.app.TaskSenseApp
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.*
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import kotlinx.coroutines.*

/** Buttons on notifications. Not exported; every intent names this class explicitly. */
class ReminderActionReceiver:BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        val app=context.applicationContext as TaskSenseApp;val pending=goAsync()
        val kind=intent.getStringExtra(KIND).orEmpty();val target=intent.getStringExtra(TARGET).orEmpty()
        val tag=intent.getStringExtra(TAG);val id=intent.getIntExtra(ID,0)
        val work=app.runReminderAction {
            val finished=try{awaitReminderReady();act(kind,target,intent.getStringExtra(SECOND).orEmpty());true}
                catch(e:CancellationException){throw e}catch(_:Exception){false}
            // The notification stays when nothing was changed, so the user can still open it.
            if(finished)context.getSystemService(NotificationManager::class.java).cancel(tag,id)
            else withContext(Dispatchers.Main){Toast.makeText(context,"没有完成，内容可能变过了，请打开应用看看",Toast.LENGTH_LONG).show()}
        }
        // The system allows a receiver about ten seconds. The write itself continues in the app scope.
        app.runReminderAction{try{withTimeoutOrNull(8000){work.join()}}finally{pending.finish()}}
    }
    private suspend fun TaskSenseApp.act(kind:String,target:String,second:String) {
        when(kind) {
            DONE->mutateEvent{recognition.fusion.markDone(target)}
            SNOOZE->reminders.snooze(target,requireNotNull(second.toIntOrNull()))
            DROP->mutateEvent{recognition.fusion.drop(target)}
            ACCEPT->mutateEvent{recognition.confirm(target)}
            IGNORE->mutateEvent{recognition.ignore(target)}
            APPROVE->mutateEvent{recognition.fusion.approveLink(target)}
            REJECT->mutateEvent{recognition.fusion.rejectLink(target);recognition.ignore(second)}
            SEPARATE->mutateEvent{recognition.fusion.createSeparate(target)}
            MOVE->mutateEvent{
                val (candidate,date,time,zoneName)=second.split("|");val zone=java.time.ZoneId.of(zoneName);val day=java.time.LocalDate.parse(date)
                val clock=time.takeIf{it.isNotEmpty()}?.let(java.time.LocalTime::parse)
                recognition.fusion.editTime(target,ai.tasksense.core.recognition.TemporalField(day,clock,zoneName,
                    if(clock==null)ai.tasksense.core.recognition.TimePrecision.DATE_ONLY else ai.tasksense.core.recognition.TimePrecision.EXACT,clock?.let{day.atTime(it).atZone(zone).toInstant()}),moveEnd=true)
                recognition.ignore(candidate)
            }
            UNDO->mutateEvent{recognition.fusion.rollbackLatest(target)}
            DISMISS->Unit
            BRIEF->briefs.fire(target)
            LIVE->{live.refresh(reload=target!="tick");if(target!="tick")widgets.update()}
            HIDE->{live.hide(target);live.refresh()}
            LATER->{live.hide(second);reminders.snooze(target,10);live.refresh()}
            SKIP->{reminders.updateTimetable{it?.copy(skipped=it.skipped+target)};live.refresh()}
            else->error("Unknown action")
        }
    }
    companion object {
        const val DONE="done";const val SNOOZE="snooze";const val DROP="drop";const val ACCEPT="accept";const val IGNORE="ignore"
        const val APPROVE="approve";const val REJECT="reject";const val DISMISS="dismiss";const val UNDO="undo";const val MOVE="move";const val SEPARATE="separate";const val BRIEF="brief"
        const val LIVE="live";const val HIDE="hide";const val LATER="later";const val SKIP="skip"
        private const val KIND="kind";private const val TARGET="target";private const val SECOND="second";private const val TAG="tag";private const val ID="id"
        fun intent(context:Context,kind:String,target:String,second:String="",tag:String?=null,id:Int=0):PendingIntent {
            val key=ai.tasksense.core.reminder.ReminderPolicy.digest("$kind|$target|$second|$tag|$id")
            return PendingIntent.getBroadcast(context,0,Intent(context,ReminderActionReceiver::class.java).setData("tasksense://action/$key".toUri())
                .putExtra(KIND,kind).putExtra(TARGET,target).putExtra(SECOND,second).putExtra(TAG,tag).putExtra(ID,id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        /** Anything that changes stored events asks for the unlocked phone. Snooze and dismiss do not. */
        fun button(context:Context,label:String,kind:String,target:String,second:String="",tag:String?=null,id:Int=0)=
            NotificationCompat.Action.Builder(0,label,intent(context,kind,target,second,tag,id)).setAuthenticationRequired(kind !in setOf(SNOOZE,DISMISS,HIDE,LATER)).build()
    }
}
