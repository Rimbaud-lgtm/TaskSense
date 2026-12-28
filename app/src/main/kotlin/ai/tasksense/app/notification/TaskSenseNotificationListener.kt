package ai.tasksense.app.notification

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import ai.tasksense.app.TaskSenseApp
import ai.tasksense.app.diagnostics.PermissionDiagnostics
import ai.tasksense.core.*

class TaskSenseNotificationListener : NotificationListenerService() {
    private val repository get() = (application as TaskSenseApp).observations
    private val mapper = NotificationMapper()
    override fun onListenerConnected() {
        super.onListenerConnected()
        repository.setNotificationAccess(PermissionDiagnostics.snapshot(this).notificationAccess)
        repository.listenerState(ListenerState.CONNECTED)
        // Do not enumerate pre-existing notifications or private history.
    }
    override fun onListenerDisconnected() {
        repository.setNotificationAccess(PermissionDiagnostics.snapshot(this).notificationAccess)
        repository.listenerState(ListenerState.DISCONNECTED)
        super.onListenerDisconnected()
        (application as TaskSenseApp).listenerRecovery.request()
    }
    override fun onDestroy() {
        repository.setNotificationAccess(PermissionDiagnostics.snapshot(this).notificationAccess)
        repository.listenerState(ListenerState.DISCONNECTED)
        super.onDestroy()
    }
    override fun onNotificationPosted(sbn: StatusBarNotification?) = accept(sbn, CaptureAction.POSTED)
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = accept(sbn, CaptureAction.REMOVED)
    private fun accept(sbn: StatusBarNotification?, action: CaptureAction) {
        if (sbn == null || !repository.admitCallback(sbn.packageName, action,
                PermissionDiagnostics.snapshot(this).notificationAccess)) return
        try { repository.enqueue(mapper.map(sbn, action)) }
        catch (_: RuntimeException) { repository.mappingError(sbn.packageName) }
        // Exceptions are counted, never logged with a third-party payload.
    }
}
