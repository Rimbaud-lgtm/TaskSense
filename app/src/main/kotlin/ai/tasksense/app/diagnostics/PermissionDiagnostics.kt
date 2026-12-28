package ai.tasksense.app.diagnostics

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import ai.tasksense.app.notification.TaskSenseNotificationListener

data class PermissionSnapshot(val notificationAccess: Boolean = false, val appNotificationsEnabled: Boolean = false)
object PermissionDiagnostics {
    fun component(context: Context) = ComponentName(context, TaskSenseNotificationListener::class.java)
    fun snapshot(context: Context): PermissionSnapshot {
        val manager = context.getSystemService(NotificationManager::class.java)
        val granted = if (Build.VERSION.SDK_INT >= 27) manager.isNotificationListenerAccessGranted(component(context))
        else Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            ?.split(':')?.mapNotNull(ComponentName::unflattenFromString)?.contains(component(context)) == true
        return PermissionSnapshot(granted, manager.areNotificationsEnabled())
    }
    fun accessIntent() = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
}
