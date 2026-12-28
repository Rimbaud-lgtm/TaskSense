package ai.tasksense.app.reminder

import ai.tasksense.app.MainActivity
import ai.tasksense.app.R
import ai.tasksense.app.TaskSenseApp
import ai.tasksense.core.calendar.DayTimeline
import ai.tasksense.core.calendar.Lessons
import ai.tasksense.core.reminder.*
import android.app.*
import android.content.*
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import java.time.*

/** The morning overview and the evening "没做完" notice. At most one of each per day. */
class DayBriefs(private val app:TaskSenseApp) {
    private val alarms=app.getSystemService(AlarmManager::class.java);private val manager=app.getSystemService(NotificationManager::class.java)
    private val shown=app.getSharedPreferences("day_briefs_v1",Context.MODE_PRIVATE)
    init {manager.createNotificationChannel(NotificationChannel(CHANNEL,"早上总览和晚上收尾",NotificationManager.IMPORTANCE_DEFAULT).apply{lockscreenVisibility=Notification.VISIBILITY_PRIVATE})}
    private suspend fun entities()=app.database.events().allCanonical().mapNotNull{row->runCatching{app.recognition.fusion.snapshot(row)}.getOrNull()}
    private fun lessons(date:LocalDate,zone:ZoneId)=Lessons.between(app.reminders.settingsState.value.timetable,date,date.plusDays(1),zone)
    private fun time(kind:String,date:LocalDate,entities:List<ai.tasksense.core.fusion.CanonicalEntity>,config:ReminderConfig,zone:ZoneId):ZonedDateTime? = when {
        !config.enabled->null
        kind==MORNING->if(config.morningBrief)DayBrief.morningAt(DayTimeline.build(entities,date.atStartOfDay(zone),lessons=lessons(date,zone)),zone,config.quiet)else null
        else->if(config.eveningWrap)DayBrief.eveningAt(date,zone,config.quiet)else null
    }
    /** Called whenever events or settings change. Only future times are scheduled; a missed one is not caught up later. */
    suspend fun refresh(now:ZonedDateTime=ZonedDateTime.now()) {
        val config=app.reminders.config.value;val entities=entities()
        listOf(MORNING,EVENING).forEach{kind->
            val next=listOf(now.toLocalDate(),now.toLocalDate().plusDays(1)).filter{shown.getString(kind,null)!=it.toString()}
                .firstNotNullOfOrNull{date->time(kind,date,entities,config,now.zone)?.takeIf{it>now}}
            val alarm=ReminderActionReceiver.intent(app,ReminderActionReceiver.BRIEF,kind)
            if(next==null)alarms.cancel(alarm)else ExactAlarms.set(alarms,next.toInstant().toEpochMilli(),alarm)
        }
    }
    suspend fun fire(kind:String,now:ZonedDateTime=ZonedDateTime.now()) {
        require(kind in setOf(MORNING,EVENING))
        val config=app.reminders.config.value;val entities=entities();val date=now.toLocalDate()
        val planned=time(kind,date,entities,config,now.zone)
        // An alarm can be late when the phone sleeps. Hours later it would only be confusing.
        if(planned!=null&&now>=planned.minusMinutes(1)&&now<=planned.plusHours(2)&&shown.getString(kind,null)!=date.toString()) {
            val day=DayTimeline.build(entities,now,lessons=lessons(date,now.zone));val text=if(kind==MORNING)DayBrief.morning(day)else DayBrief.evening(day)
            if(text!=null&&post(kind,text))shown.edit().putString(kind,date.toString()).apply()
        }
        refresh(now)
    }
    internal fun post(kind:String,text:NoticeText):Boolean {
        if(!AndroidReminderScheduler.notificationsAllowed(app)||manager.getNotificationChannel(CHANNEL)?.importance==NotificationManager.IMPORTANCE_NONE)return false
        val open=PendingIntent.getActivity(app,0,Intent(app,MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData("tasksense://brief/$kind".toUri())
            .putExtra("openWrap",kind==EVENING).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return try{manager.notify("brief:$kind",ID,NotificationCompat.Builder(app,CHANNEL).setSmallIcon(R.drawable.ic_notice).setColor(AndroidReminderScheduler.ACCENT)
            .setContentTitle(text.title).setContentText(text.body).setStyle(NotificationCompat.InboxStyle().also{style->text.lines.forEach(style::addLine)})
            .setContentIntent(open).setAutoCancel(true).setSilent(app.packageName.endsWith(".verification")).setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(NotificationCompat.Builder(app,CHANNEL).setSmallIcon(R.drawable.ic_notice).setContentTitle(if(kind==MORNING)"今天的安排"else "今天收个尾").setContentText("解锁后查看").build())
            .build());true}catch(_:SecurityException){false}
    }
    companion object {const val MORNING="morning";const val EVENING="evening";const val CHANNEL="day-brief-v1";const val ID=303}
}
