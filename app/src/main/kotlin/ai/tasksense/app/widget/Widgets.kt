package ai.tasksense.app.widget

import ai.tasksense.app.MainActivity
import ai.tasksense.app.R
import ai.tasksense.app.TaskSenseApp
import ai.tasksense.app.ui.*
import ai.tasksense.core.calendar.*
import ai.tasksense.core.recognition.EntityType
import ai.tasksense.core.sky.SkyModel
import android.app.PendingIntent
import android.appwidget.*
import android.content.*
import android.graphics.*
import android.view.View
import android.widget.RemoteViews
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import java.time.*

/** Home screen widgets. They carry the same sky as the app and only fixed times, so nothing on them can go stale between updates. */
class Widgets(private val app:TaskSenseApp) {
    private val manager=AppWidgetManager.getInstance(app)
    private fun ids(type:Class<*>)=runCatching{manager.getAppWidgetIds(ComponentName(app,type))}.getOrNull()?:IntArray(0)
    suspend fun update(now:ZonedDateTime=ZonedDateTime.now()) {
        val next=ids(NextWidget::class.java);val today=ids(TodayWidget::class.java);val quick=ids(QuickWidget::class.java)
        if(next.isEmpty()&&today.isEmpty()&&quick.isEmpty())return
        try {
            val entities=app.database.events().allCanonical().mapNotNull{row->runCatching{app.recognition.fusion.snapshot(row)}.getOrNull()}
            val day=DayTimeline.build(entities,now,lessons=Lessons.between(app.reminders.settingsState.value.timetable,now.toLocalDate(),now.toLocalDate().plusDays(1),now.zone))
            if(next.isNotEmpty())manager.updateAppWidget(next,next(day,now));if(today.isNotEmpty())manager.updateAppWidget(today,today(day,now));if(quick.isNotEmpty())manager.updateAppWidget(quick,quick(now))
        }catch(e:CancellationException){throw e}catch(_:RuntimeException){/* The launcher may be restarting; the next change draws again. */}
    }
    private fun open(key:String,change:Intent.()->Unit={})=PendingIntent.getActivity(app,0,Intent(app,MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData("tasksense://widget/$key".toUri())
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).apply(change),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun openItem(item:DayItem)=open("item/${item.id}"){putExtra(if(Lessons.isLesson(item.id))"lessonId"else "entityId",item.id)}
    private fun views(layout:Int,now:ZonedDateTime)=RemoteViews(app.packageName,layout).apply{setImageViewBitmap(R.id.widget_sky,sky(now.hour*60+now.minute))}
    /** Text colours come from the same rule as in the app: dark or light by the brightness that is really behind them. */
    private fun ink(now:ZonedDateTime)=SkyModel.palette(now.hour*60+now.minute).bare
    private fun RemoteViews.text(id:Int,value:String?,color:Int){setViewVisibility(id,if(value.isNullOrBlank())View.GONE else View.VISIBLE);setTextViewText(id,value.orEmpty());setTextColor(id,color)}
    private fun time(item:DayItem,today:LocalDate)=item.start?.let{(if(it.toLocalDate()==today)""else nearDayText(it.toLocalDate(),today).substringBefore(" ")+" ")+it.format(Clock)}
        ?:if(item.type==EntityType.PARCEL)"待取"else if(item.type==EntityType.TASK)"抽空"else "全天"
    internal fun next(day:DayTimeline,now:ZonedDateTime)=views(R.layout.widget_next,now).apply {
        val ink=ink(now);val item=day.upcoming.firstOrNull()?:day.anytime.firstOrNull()?:day.nextDay.firstOrNull()
        val running=item?.status==DayStatus.STARTED
        text(R.id.widget_time,item?.let{if(running)(it.end?.let{end->"到 "+end.format(Clock)}?:"已开始")else time(it,day.date)}?:"今天",ink.link)
        text(R.id.widget_title,item?.title?:"没有安排",ink.text);text(R.id.widget_detail,item?.let{it.code?:it.place}?:if(item==null)"点一下加一件"else null,ink.soft)
        setOnClickPendingIntent(R.id.widget_root,if(item==null)open("add"){putExtra("openAdd",true)}else openItem(item))
    }
    internal fun today(day:DayTimeline,now:ZonedDateTime)=views(R.layout.widget_today,now).apply {
        val ink=ink(now);val list=(day.upcoming+day.anytime);val rows=listOf(Triple(R.id.widget_row1,R.id.widget_time1,R.id.widget_title1),Triple(R.id.widget_row2,R.id.widget_time2,R.id.widget_title2),Triple(R.id.widget_row3,R.id.widget_time3,R.id.widget_title3))
        text(R.id.widget_week,dayText(day.date,day.date).substringAfter(" "),ink.soft);text(R.id.widget_day,"${day.date.dayOfMonth}",ink.text)
        text(R.id.widget_left,if(day.remaining>0)"还剩 ${day.remaining} 件"else if(day.past.isEmpty())"今天没有安排"else "今天的事都过了",ink.soft)
        val shown=list.ifEmpty{day.nextDay};rows.forEachIndexed{index,(row,time,title)->val item=shown.getOrNull(index)
            setViewVisibility(row,if(item==null)View.GONE else View.VISIBLE)
            if(item!=null){text(time,time(item,day.date),if(item.code!=null)ink.warn else ink.soft);text(title,listOfNotNull(item.title,item.code).joinToString(" "),ink.text);setOnClickPendingIntent(row,openItem(item))}}
        setOnClickPendingIntent(R.id.widget_root,open("today"));setTextColor(R.id.widget_add,ink.link);setOnClickPendingIntent(R.id.widget_add,open("add"){putExtra("openAdd",true)})
    }
    internal fun quick(now:ZonedDateTime)=views(R.layout.widget_quick,now).apply{text(R.id.widget_title,"有什么安排？",ink(now).text);setOnClickPendingIntent(R.id.widget_root,open("add"){putExtra("openAdd",true)})}
    companion object {
        /** The app's sky drawn small; the launcher stretches it. */
        internal fun sky(minute:Int):Bitmap {
            val size=128;val frame=SkyModel.frame(minute);val bitmap=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);val canvas=Canvas(bitmap);val paint=Paint(Paint.ANTI_ALIAS_FLAG)
            fun opaque(color:Int)=color or (0xFF shl 24)
            paint.shader=LinearGradient(0f,0f,0f,size.toFloat(),intArrayOf(opaque(frame.top),opaque(frame.middle),opaque(frame.bottom)),floatArrayOf(0f,.5f,1f),Shader.TileMode.CLAMP);canvas.drawRect(0f,0f,size.toFloat(),size.toFloat(),paint)
            frame.blobs.forEach{blob->canvas.save();canvas.translate((blob.x/SkyModel.WIDTH*size).toFloat(),(blob.y/SkyModel.HEIGHT*size).toFloat());canvas.scale((blob.rx/SkyModel.WIDTH*size/100).toFloat(),(blob.ry/SkyModel.HEIGHT*size/100).toFloat())
                paint.shader=RadialGradient(0f,0f,100f,((blob.alpha*255).toInt() shl 24) or (blob.color and 0xFFFFFF),blob.color and 0xFFFFFF,Shader.TileMode.CLAMP);canvas.drawCircle(0f,0f,100f,paint);canvas.restore()}
            return bitmap
        }
    }
}
sealed class SkyWidget:AppWidgetProvider() {
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray) {
        val pending=goAsync();(context.applicationContext as TaskSenseApp).runReminderAction{try{kotlinx.coroutines.withTimeout(8000){awaitReminderReady();widgets.update()}}finally{pending.finish()}}
    }
}
class NextWidget:SkyWidget()
class TodayWidget:SkyWidget()
class QuickWidget:SkyWidget()
