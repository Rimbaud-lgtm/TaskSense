package ai.tasksense.app.reminder

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import ai.tasksense.app.MainActivity
import ai.tasksense.app.R
import ai.tasksense.core.reminder.*

data class NoticeAction(val label:String,val kind:String,val target:String,val second:String="")
/** What was found, in words, with the choices that make sense for it. */
data class CandidateNoticeContent(val title:String,val body:String,val actions:List<NoticeAction>)
/** Something new that the user should hear about: a candidate to confirm, or an event that was added automatically. */
data class ImportantItem(val id:String,val title:String,val entityId:String?=null,val candidateId:String?=null,val simulated:Boolean=false,val detail:String?=null)
class AndroidReminderScheduler(private val context:Context,private val onIsland:suspend (ReminderPlan,Boolean)->Boolean={_,_->false}) : ReminderScheduler {
    private val alarms=context.getSystemService(AlarmManager::class.java)
    private val manager=context.getSystemService(NotificationManager::class.java)
    private val registry=context.getSharedPreferences("reminder_alarm_registry_v1",Context.MODE_PRIVATE)
    init {
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"到时间的提醒",NotificationManager.IMPORTANCE_DEFAULT).apply{
            description="已确认的任务、会议和快递";lockscreenVisibility=Notification.VISIBILITY_PRIVATE
        })
        manager.createNotificationChannel(NotificationChannel(REVIEW_CHANNEL,"待确认的数量",NotificationManager.IMPORTANCE_LOW).apply{
            description="安静地提示还有几件没确认";lockscreenVisibility=Notification.VISIBILITY_PRIVATE
        })
        manager.createNotificationChannel(NotificationChannel(IMPORTANT_CHANNEL,"找到新安排",NotificationManager.IMPORTANCE_HIGH).apply{
            description="从通知里找到新安排、改期或取消时提示";lockscreenVisibility=Notification.VISIBILITY_PRIVATE
        })
    }
    override fun canNotify()=notificationsAllowed(context)&&manager.getNotificationChannel(CHANNEL)?.importance!=NotificationManager.IMPORTANCE_NONE
    private fun alarmIntent(id:String)=Intent(context,ReminderAlarmReceiver::class.java).apply{
        action="${context.packageName}.REMINDER";data="tasksense://alarm/${ReminderPolicy.digest(id)}".toUri()
    }
    override fun schedule(plan:ReminderPlan) {
        check(registry.edit().putStringSet("ids",registry.getStringSet("ids",emptySet()).orEmpty()+plan.id).commit()){"Alarm registry unavailable"}
        val pending=PendingIntent.getBroadcast(context,0,alarmIntent(plan.id),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        ExactAlarms.set(alarms,maxOf(plan.fireAt.toEpochMilli(),System.currentTimeMillis()+1000),pending)
    }
    override fun cancel(id:String) {
        unschedule(id)
        manager.cancel(id,NOTIFICATION_ID)
    }
    override fun unschedule(id:String) {
        PendingIntent.getBroadcast(context,0,alarmIntent(id),PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let{
            alarms.cancel(it);it.cancel()
        }
        registry.edit().putStringSet("ids",registry.getStringSet("ids",emptySet()).orEmpty()-id).commit()
    }
    private fun contentIntent(plan:ReminderPlan)=PendingIntent.getActivity(context,0,Intent(context,MainActivity::class.java).apply{
        action=Intent.ACTION_VIEW;data="tasksense://entity/${plan.entityId}".toUri()
        putExtra("entityId",plan.entityId);flags=Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    },PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun buttons(plan:ReminderPlan):List<NotificationCompat.Action> {
        fun button(label:String,kind:String,second:String="")=ReminderActionReceiver.button(context,label,kind,plan.entityId,second,plan.id,NOTIFICATION_ID)
        val left=java.time.Duration.between(java.time.Instant.now(),plan.eventAt).toMinutes()
        val later=if(left>12)button("10 分钟后再叫",ReminderActionReceiver.SNOOZE,"10")else button("5 分钟后再叫",ReminderActionReceiver.SNOOZE,"5")
        return when(plan.kind) {
            ReminderKind.PICKUP->listOf(button("取到了",ReminderActionReceiver.DONE),button("1 小时后再叫",ReminderActionReceiver.SNOOZE,"60"))
            ReminderKind.AUTO_CREATED_NOTICE->listOf(button("不要这条",ReminderActionReceiver.DROP))
            ReminderKind.REVIEW,ReminderKind.CANDIDATE_NOTICE->emptyList()
            else->if(plan.task)listOf(button("做完了",ReminderActionReceiver.DONE),if(left>90)button("1 小时后再叫",ReminderActionReceiver.SNOOZE,"60")else if(left<=0)button("半小时后再叫",ReminderActionReceiver.SNOOZE,"30")else later)
                else listOf(button("知道了",ReminderActionReceiver.DISMISS),later)
        }
    }
    private fun notification(plan:ReminderPlan,silent:Boolean):Notification {
        val text=ReminderText.of(plan,java.time.Instant.now());val urgent=plan.kind==ReminderKind.DEADLINE_URGENT
        val builder=NotificationCompat.Builder(context,CHANNEL).setSmallIcon(R.drawable.ic_notice).setColor(ACCENT)
            .setContentTitle((if(plan.simulated)"模拟："else "")+text.title).setContentText(text.body).setStyle(NotificationCompat.BigTextStyle().bigText(text.body))
            .setContentIntent(contentIntent(plan)).setAutoCancel(true).setOnlyAlertOnce(true).setSilent(silent||plan.quietly)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(NotificationCompat.Builder(context,CHANNEL).setSmallIcon(R.drawable.ic_notice)
                .setContentTitle("有一件安排").setContentText("解锁后查看").build())
            .setCategory(if(plan.task)NotificationCompat.CATEGORY_REMINDER else NotificationCompat.CATEGORY_EVENT)
        // The system counts down by itself; the app does not have to wake up for it.
        if(urgent)builder.setWhen(plan.eventAt.toEpochMilli()).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            .setTimeoutAfter((plan.eventAt.toEpochMilli()-System.currentTimeMillis()).coerceAtLeast(1000))
        buttons(plan).forEach(builder::addAction)
        return builder.build()
    }
    /**
     * One event occupies one place in the shade. A newer stage replaces the older one; when several stages are due at once
     * after a long sleep, only the most urgent is shown. A reminder the user asked to repeat always shows.
     */
    @Synchronized private fun takePlace(plan:ReminderPlan):Boolean {
        // The system lists a notification only a moment after it is posted, so ones just posted are remembered here.
        val now=android.os.SystemClock.elapsedRealtime();justPosted.values.removeAll{now-it>5_000}
        val others=(manager.activeNotifications.filter{it.id==NOTIFICATION_ID}.mapNotNull{it.tag}+justPosted.keys).distinct()
            .filter{it!=plan.id&&it.startsWith(plan.entityId+":")}
        fun rank(tag:String)=ReminderKind.entries.firstOrNull{it.name==tag.substringAfterLast(':')}?.priority?:0
        if(plan.kind!=ReminderKind.SNOOZED&&others.any{rank(it)>plan.kind.priority})return false
        others.forEach{manager.cancel(it,NOTIFICATION_ID);justPosted.remove(it)};justPosted[plan.id]=now;return true
    }
    private val justPosted=mutableMapOf<String,Long>()
    override fun deliver(plan:ReminderPlan,audible:Boolean):Boolean {
        if(!canNotify())return false
        // Called from a background thread only; the island needs the stored events.
        if(plan.kind !in setOf(ReminderKind.PICKUP,ReminderKind.AUTO_CREATED_NOTICE)&&kotlinx.coroutines.runBlocking{onIsland(plan,audible)})return true
        return try {if(takePlace(plan))manager.notify(plan.id,NOTIFICATION_ID,notification(plan,!audible||context.packageName.endsWith(".verification")));true}
            catch(_:SecurityException){false}
    }
    override fun update(plan:ReminderPlan) {
        if(canNotify()&&manager.activeNotifications.any{it.tag==plan.id&&it.id==NOTIFICATION_ID})
            manager.notify(plan.id,NOTIFICATION_ID,notification(plan,true))
    }
    override fun cancelAll() {
        synchronized(this){justPosted.clear()}
        registry.getStringSet("ids",emptySet()).orEmpty().toList().forEach(::unschedule)
        manager.activeNotifications.filter{it.id==NOTIFICATION_ID||it.tag=="review-hints"}.forEach{manager.cancel(it.tag,it.id)}
    }
    fun reviewHint(count:Int,enabled:Boolean) {
        if(!enabled||count<=0||!notificationsAllowed(context)||manager.getNotificationChannel(REVIEW_CHANNEL)?.importance==NotificationManager.IMPORTANCE_NONE){
            manager.cancel("review-hints",NOTIFICATION_ID);return
        }
        val click=PendingIntent.getActivity(context,0,Intent(context,MainActivity::class.java).apply{
            action=Intent.ACTION_VIEW;data="tasksense://review".toUri();putExtra("openReview",true)
            flags=Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        try {manager.notify("review-hints",NOTIFICATION_ID,NotificationCompat.Builder(context,REVIEW_CHANNEL)
            .setSmallIcon(R.drawable.ic_notice).setColor(ACCENT).setContentTitle("有 $count 件安排等你确认")
            .setContentText("点开看看").setContentIntent(click).setAutoCancel(true)
            .setSilent(true).setOnlyAlertOnce(true).setVisibility(NotificationCompat.VISIBILITY_SECRET).build())}
        catch(_:SecurityException){ /* In-app inbox remains available. */ }
    }
    fun importantNotice(item:ImportantItem,content:CandidateNoticeContent?=null):Boolean {
        if(!notificationsAllowed(context)||manager.getNotificationChannel(IMPORTANT_CHANNEL)?.importance==NotificationManager.IMPORTANCE_NONE)return false
        fun open(action:String?=null)=PendingIntent.getActivity(context,0,Intent(context,MainActivity::class.java).apply{
            this.action=Intent.ACTION_VIEW;data="tasksense://important/${item.id}/${action.orEmpty()}".toUri()
            putExtra("candidateId",item.candidateId);putExtra("openReview",item.candidateId!=null);action?.let{putExtra("eventAction",it)}
            item.entityId?.let{putExtra("entityId",it)}
            flags=Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val tag="important:${item.id}";val title=content?.title?:if(item.candidateId!=null)"${item.title}，要记下吗？"else "已加入：${item.title}"
        val body=content?.body?:item.detail?:"点开看详情"
        val builder=NotificationCompat.Builder(context,IMPORTANT_CHANNEL).setSmallIcon(R.drawable.ic_notice).setColor(ACCENT)
            .setContentTitle((if(item.simulated)"模拟："else "")+title).setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open()).setAutoCancel(true).setOnlyAlertOnce(true)
            .setSilent(context.packageName.endsWith(".verification")).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(NotificationCompat.Builder(context,IMPORTANT_CHANNEL).setSmallIcon(R.drawable.ic_notice).setContentTitle("有一件新安排").setContentText("解锁后查看").build())
        content?.actions.orEmpty().forEach{(label,kind,target,second)->
            if(kind==EDIT||kind==OPEN)builder.addAction(NotificationCompat.Action.Builder(0,label,open(if(kind==EDIT)"edit"else "view")).build())
            else builder.addAction(ReminderActionReceiver.button(context,label,kind,target,second,tag,IMPORTANT_ID))}
        return try{manager.notify(tag,IMPORTANT_ID,builder.build());true}catch(_:SecurityException){false}
    }
    fun cancelImportant(key:String){manager.cancel("important:$key",IMPORTANT_ID)}
    companion object {
        const val ACCENT=0xFF1F5FD9.toInt()
        const val EDIT="edit"
        const val OPEN="open"
        const val CHANNEL="canonical-reminders-v1"
        const val REVIEW_CHANNEL="review-hints-v1"
        const val IMPORTANT_CHANNEL="important-items-v1"
        const val IMPORTANT_ID=302
        const val NOTIFICATION_ID=301
        fun notificationsAllowed(context:Context)=
            (Build.VERSION.SDK_INT<33||ContextCompat.checkSelfPermission(context,Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)&&
                NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
}
