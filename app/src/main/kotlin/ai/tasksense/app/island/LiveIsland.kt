package ai.tasksense.app.island

import ai.tasksense.app.MainActivity
import ai.tasksense.app.R
import ai.tasksense.app.TaskSenseApp
import ai.tasksense.app.reminder.*
import ai.tasksense.core.calendar.Lessons
import ai.tasksense.core.island.*
import ai.tasksense.core.reminder.*
import android.app.*
import android.content.*
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.*

/**
 * The phone's own live area. The app only posts one standard ongoing notification that asks to be promoted (Android 16 Live Update);
 * the system draws it as 超级岛 on HyperOS, as a status bar chip elsewhere, and as a normal notification on older versions.
 * No overlay window and no custom layout, so the system's own glass, colours and gestures apply.
 */
class LiveIsland(private val app:TaskSenseApp) {
    private val manager=app.getSystemService(NotificationManager::class.java);private val alarms=app.getSystemService(AlarmManager::class.java)
    private val memory=app.getSharedPreferences("live_island_v1",Context.MODE_PRIVATE);private val gate=Mutex()
    private var entries:List<LiveEntry> = emptyList();private var shown:String?=null
    init {manager.createNotificationChannel(NotificationChannel(CHANNEL,"灵动岛上的倒计时",NotificationManager.IMPORTANCE_DEFAULT).apply{
        description="快开始和正在进行的安排";lockscreenVisibility=Notification.VISIBILITY_PRIVATE})}
    private fun usable()=app.reminders.viewPreferences.value.island&&app.reminders.config.value.enabled&&
        AndroidReminderScheduler.notificationsAllowed(app)&&manager.getNotificationChannel(CHANNEL)?.importance!=NotificationManager.IMPORTANCE_NONE
    private fun remembered(name:String)=memory.getStringSet(name,emptySet()).orEmpty().map{it.substringAfter(' ')}.toSet()
    private fun remember(name:String,value:String) {
        // The stamp in front keeps the newest ones when the list is cut.
        val old=memory.getStringSet(name,emptySet()).orEmpty().filter{it.substringAfter(' ')!=value}.sorted().takeLast(63)
        memory.edit().putStringSet(name,(old+"${System.currentTimeMillis()} $value").toSet()).apply()
    }
    private suspend fun load(now:ZonedDateTime) {
        entries=app.database.events().allCanonical().mapNotNull{row->runCatching{IslandPlan.entry(app.recognition.fusion.snapshot(row))}.getOrNull()}
            .filter{it.start>now.minusDays(1).toInstant()&&app.reminders.preference(it.id).enabled}+
            Lessons.between(app.reminders.settingsState.value.timetable,now.toLocalDate().minusDays(1),now.toLocalDate().plusDays(14),now.zone).map{it.live()}
    }
    private fun card(now:ZonedDateTime)=if(!usable()||app.reminders.config.value.quiet.contains(now.toInstant(),now.zone))null
        else IslandPlan.card(entries,now.toInstant(),now.zone,remembered(HIDDEN))
    suspend fun refresh(reload:Boolean=true,now:ZonedDateTime=ZonedDateTime.now())=gate.withLock {
        if(reload||entries.isEmpty())load(now)
        val card=card(now)
        if(card==null){if(manager.activeNotifications.any{it.id==ID})manager.cancel(TAG,ID);shown=null}else post(card,now,false)
        lessonBell(now,card)
        schedule(now,card!=null)
    }
    /** A reminder whose event is already on the island sounds there instead of adding a second notification. */
    suspend fun ring(plan:ReminderPlan,audible:Boolean):Boolean=gate.withLock {
        val now=ZonedDateTime.now();load(now)
        val card=card(now)?.takeIf{it.entry.id==plan.entityId}?:return@withLock false
        post(card,now,audible&&!plan.quietly)
    }
    fun hide(key:String){remember(HIDDEN,key)}
    private fun lessonBell(now:ZonedDateTime,card:LiveCard?) {
        val config=app.reminders.config.value;val table=app.reminders.settingsState.value.timetable
        if(table?.remind!=true||!config.enabled||config.quiet.contains(now.toInstant(),now.zone)||!AndroidReminderScheduler.notificationsAllowed(app))return
        val rung=remembered(RUNG);val at=now.toInstant()
        val lesson=entries.filter{it.lesson&&it.id !in rung&&at>=it.start.minusSeconds(config.meetingLeadMinutes*60L)&&at<it.start}.minByOrNull{it.start}?:return
        remember(RUNG,lesson.id)
        if(card?.entry?.id==lesson.id)post(card,now,true)
        else IslandPlan.card(listOf(lesson),at,now.zone)?.let{own->
            try{manager.notify(lesson.id,LESSON_ID,base(own).setSilent(quietBuild()).setAutoCancel(true).setTimeoutAfter(Duration.between(at,lesson.start).toMillis().coerceAtLeast(1000)).build())}catch(_:SecurityException){}}
    }
    private fun quietBuild()=app.packageName.endsWith(".verification")
    private fun schedule(now:ZonedDateTime,visible:Boolean) {
        val at=now.toInstant();val lead=app.reminders.config.value.meetingLeadMinutes*60L
        val next=listOfNotNull(IslandPlan.nextChange(entries,at),entries.filter{it.lesson}.map{it.start.minusSeconds(lead)}.filter{it>at}.minOrNull(),
            app.reminders.config.value.quiet.takeIf{it.contains(at,now.zone)}?.nextAllowed(at,now.zone)).minOrNull()
        val change=ReminderActionReceiver.intent(app,ReminderActionReceiver.LIVE,"change");val tick=ReminderActionReceiver.intent(app,ReminderActionReceiver.LIVE,"tick")
        if(next==null)alarms.cancel(change)else ExactAlarms.set(alarms,next.toEpochMilli()+200,change)
        // The minutes and the bar move only while somebody can see them.
        if(visible)ExactAlarms.whenAwake(alarms,now.toInstant().toEpochMilli()/60_000*60_000+60_050,tick)else alarms.cancel(tick)
    }
    private fun open(entry:LiveEntry,edit:Boolean=false):PendingIntent {
        val intent=if(edit)Intent(app,QuickEditActivity::class.java)else Intent(app,MainActivity::class.java).setAction(Intent.ACTION_VIEW)
        return PendingIntent.getActivity(app,0,intent.setData("tasksense://live/${if(edit)"edit"else "open"}/${ReminderPolicy.digest(entry.id)}".toUri()).putExtra(if(entry.lesson)"lessonId"else "entityId",entry.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
    private fun base(card:LiveCard)=NotificationCompat.Builder(app,CHANNEL).setSmallIcon(R.drawable.ic_notice).setColor(AndroidReminderScheduler.ACCENT)
        .setContentTitle(card.title).setContentText(card.body).setStyle(NotificationCompat.BigTextStyle().bigText(card.body)).setContentIntent(open(card.entry)).setShowWhen(false)
        .setCategory(if(card.entry.task)NotificationCompat.CATEGORY_REMINDER else NotificationCompat.CATEGORY_EVENT).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setPublicVersion(NotificationCompat.Builder(app,CHANNEL).setSmallIcon(R.drawable.ic_notice).setContentTitle("有一件安排").setContentText("解锁后查看").build())
    private fun build(card:LiveCard,now:ZonedDateTime,loud:Boolean):Notification {
        val entry=card.entry;val builder=base(card).setOngoing(true).setRequestPromotedOngoing(true).setShortCriticalText(card.pill)
            .setOnlyAlertOnce(!loud).setSilent(!loud||quietBuild()).setDeleteIntent(ReminderActionReceiver.intent(app,ReminderActionReceiver.HIDE,card.key))
        // Collapsed, HyperOS shows only the small icon on the left and the short text on the right. The name takes the icon's place there.
        if(LiveName.supported())LiveName.icon(app,entry.title)?.let{builder.setSmallIcon(it)}
        if(Build.VERSION.SDK_INT>=36&&card.moving){val colors=LiveColors.of(card.phase)
            builder.setStyle(NotificationCompat.ProgressStyle().setStyledByProgress(true).setProgress(card.percent)
                .setProgressSegments(colors.zip(LiveColors.lengths(colors.size)).map{(color,length)->NotificationCompat.ProgressStyle.Segment(length).setColor(color)})
                .setProgressTrackerIcon(IconCompat.createWithResource(app,when{entry.lesson->R.drawable.live_lesson;entry.task->R.drawable.live_task;else->R.drawable.live_meeting})))}
        // If an alarm is lost, the system takes the notification away itself instead of leaving an old one.
        IslandPlan.nextChange(listOf(entry),maxOf(now.toInstant(),if(card.phase==LivePhase.BEFORE)entry.start.minusSeconds(1)else now.toInstant()))
            ?.let{builder.setTimeoutAfter(Duration.between(now.toInstant(),it).toMillis()+90_000)}
        fun act(label:String,kind:String,target:String,second:String="")=ReminderActionReceiver.button(app,label,kind,target,second)
        val change=NotificationCompat.Action.Builder(0,"改时间",open(entry,true)).build()
        when {
            entry.lesson->{builder.addAction(act("知道了",ReminderActionReceiver.HIDE,card.key));if(card.phase==LivePhase.BEFORE)builder.addAction(act("这次不上",ReminderActionReceiver.SKIP,entry.id))}
            entry.task->{builder.addAction(act("做完了",ReminderActionReceiver.DONE,entry.id)).addAction(change).addAction(act("10 分钟后再叫",ReminderActionReceiver.LATER,entry.id,card.key))}
            else->builder.addAction(change).addAction(act("收起",ReminderActionReceiver.HIDE,card.key))
        }
        return builder.build()
    }
    private fun post(card:LiveCard,now:ZonedDateTime,loud:Boolean):Boolean {
        val look=ReminderPolicy.digest(card.toString())
        if(!loud&&look==shown&&manager.activeNotifications.any{it.id==ID})return true
        return try{manager.notify(TAG,ID,build(card,now,loud));shown=look
            manager.activeNotifications.filter{it.id==AndroidReminderScheduler.NOTIFICATION_ID&&it.tag?.startsWith(card.entry.id+":")==true||it.id==LESSON_ID&&it.tag==card.entry.id}.forEach{manager.cancel(it.tag,it.id)}
            true}catch(_:SecurityException){false}
    }
    companion object {
        const val CHANNEL="live-island-v1";const val TAG="live";const val ID=304;const val LESSON_ID=305
        private const val HIDDEN="hidden";private const val RUNG="rung"
        /** Null when this Android version has no live area. The method is newer than the first Android 16 SDK, so it is looked up by name. */
        fun promotionAllowed(context:Context):Boolean? = if(Build.VERSION.SDK_INT<36)null else runCatching{
            NotificationManager::class.java.getMethod("canPostPromotedNotifications").invoke(context.getSystemService(NotificationManager::class.java)) as Boolean}.getOrNull()
        fun openPromotionSettings(context:Context) {
            fun start(action:String)=runCatching{context.startActivity(Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}.isSuccess
            if(!start("android.settings.MANAGE_APP_PROMOTED_NOTIFICATIONS"))start(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        }
    }
}
