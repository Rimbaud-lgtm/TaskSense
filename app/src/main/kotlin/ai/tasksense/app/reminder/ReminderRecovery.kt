package ai.tasksense.app.reminder

import android.content.*
import ai.tasksense.app.TaskSenseApp
import androidx.work.*
import kotlinx.coroutines.*
import java.util.concurrent.TimeUnit

class ReminderAlarmReceiver:BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        val pending=goAsync()
        (context.applicationContext as TaskSenseApp).runReminderAction {
            try {withTimeout(8000){awaitReminderReady();reminders.deliverDue()}} finally {pending.finish()}
        }
    }
}
class ReminderRecoveryReceiver:BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        if(intent.action !in setOf(Intent.ACTION_BOOT_COMPLETED,Intent.ACTION_TIMEZONE_CHANGED,Intent.ACTION_TIME_CHANGED,Intent.ACTION_MY_PACKAGE_REPLACED))return
        // Deferrable recovery only. No activity is launched here.
        ReminderRecoveryWorker.enqueue(context)
    }
}
class ReminderRecoveryWorker(context:Context,parameters:WorkerParameters):CoroutineWorker(context,parameters) {
    override suspend fun doWork():Result = try {
        val app=applicationContext as TaskSenseApp
        app.awaitReminderReady()
        app.listenerRecovery.request()
        app.reminders.reconcile(restore=true)
        app.reminders.deliverDue()
        app.surfaces()
        if(app.reminders.error.value==null)Result.success()else Result.retry()
    } catch(e:CancellationException){throw e} catch(_:Exception){Result.retry()}
    companion object {
        fun enqueue(context:Context)=WorkManager.getInstance(context).enqueueUniqueWork("reminder-recovery",
            ExistingWorkPolicy.KEEP,OneTimeWorkRequestBuilder<ReminderRecoveryWorker>().build())
        fun maintain(context:Context)=WorkManager.getInstance(context).enqueueUniquePeriodicWork("reminder-maintenance",
            ExistingPeriodicWorkPolicy.KEEP,PeriodicWorkRequestBuilder<ReminderRecoveryWorker>(6,TimeUnit.HOURS).build())
    }
}
