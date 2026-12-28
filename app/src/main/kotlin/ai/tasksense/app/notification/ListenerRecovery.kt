package ai.tasksense.app.notification

import android.content.Context
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import ai.tasksense.app.TaskSenseApp
import ai.tasksense.app.diagnostics.PermissionDiagnostics
import ai.tasksense.core.ListenerState
import ai.tasksense.core.manual.ListenerRecoveryPolicy
import androidx.work.*
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

class ListenerRecovery(private val app:TaskSenseApp) {
    private var lastAttempt=0L
    @Synchronized fun request():Boolean {
        val settings=app.settings.state.value
        if(!ListenerRecoveryPolicy.shouldRequest(settings.loaded,settings.effectivePolicy.enabled,
                PermissionDiagnostics.snapshot(app).notificationAccess,app.observations.diagnostics.value.listener==ListenerState.CONNECTED,
                SystemClock.elapsedRealtime(),lastAttempt))return false
        lastAttempt=SystemClock.elapsedRealtime()
        return runCatching{NotificationListenerService.requestRebind(PermissionDiagnostics.component(app));true}.getOrDefault(false)
    }
    fun maintain(enabled:Boolean) {
        val manager=WorkManager.getInstance(app)
        if(enabled)manager.enqueueUniquePeriodicWork("listener-recovery",ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<ListenerRecoveryWorker>(15,TimeUnit.MINUTES).setBackoffCriteria(BackoffPolicy.EXPONENTIAL,1,TimeUnit.MINUTES).build())
        else manager.cancelUniqueWork("listener-recovery")
    }
}
class ListenerRecoveryWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params) {
    override suspend fun doWork():Result=try {
        val app=applicationContext as TaskSenseApp
        app.awaitReminderReady();app.listenerRecovery.request()
        app.reminders.reconcile(restore=true);app.reminders.deliverDue();Result.success()
    }catch(e:CancellationException){throw e}catch(_:Exception){Result.retry()}
}
