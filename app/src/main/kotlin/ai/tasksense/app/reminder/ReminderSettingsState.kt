package ai.tasksense.app.reminder

import ai.tasksense.core.calendar.Timetable
import ai.tasksense.core.recognition.*
import ai.tasksense.core.reminder.*
import java.time.*

data class ViewPreferences(
    val showPending:Boolean=true,val showArchived:Boolean=false,
    val calendarMode:String="月",val calendarType:EntityType?=null,
    val calendarZone:String?=null,val selectedDate:String?=null,
    val recognitionFilter:ReviewState?=null,
    /** Show what is next in the system's own live area. */
    val island:Boolean=true,
    /** Copy confirmed events into a separate calendar on this phone. Off until the user asks for it. */
    val phoneCalendar:Boolean=false,
) {
    fun validated():ViewPreferences {
        require(calendarMode in setOf("年","月","周","日"))
        calendarZone?.let{ZoneId.of(it)};selectedDate?.let{LocalDate.parse(it)}
        return this
    }
}
data class ReminderSettingsState(
    val loaded:Boolean=false,val storageError:Boolean=false,
    val config:ReminderConfig=ReminderConfig(enabled=false),val timetable:Timetable?=null,
    val auto:AutoCreateSettings=AutoCreateSettings(),val important:Boolean=true,
    val urgency:UrgencySettings=UrgencySettings(),val view:ViewPreferences=ViewPreferences(),
)
