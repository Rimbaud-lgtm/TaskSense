package ai.tasksense.app.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.os.Build

/** Reminders at the minute the user expects. If the system withdraws the permission they still arrive, only less punctually. */
object ExactAlarms {
    fun allowed(alarms:AlarmManager)=Build.VERSION.SDK_INT<31||alarms.canScheduleExactAlarms()
    fun set(alarms:AlarmManager,at:Long,intent:PendingIntent) {
        try{if(allowed(alarms)){alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,intent);return}}catch(_:SecurityException){/* Taken back between the check and the call. */}
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,intent)
    }
    /** Waits for the screen instead of waking the phone. Only for redrawing something that is visible. */
    fun whenAwake(alarms:AlarmManager,at:Long,intent:PendingIntent) {
        try{if(allowed(alarms)){alarms.setExact(AlarmManager.RTC,at,intent);return}}catch(_:SecurityException){/* Same fallback. */}
        alarms.set(AlarmManager.RTC,at,intent)
    }
}
