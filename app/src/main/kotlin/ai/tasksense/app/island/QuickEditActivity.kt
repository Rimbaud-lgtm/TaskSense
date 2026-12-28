package ai.tasksense.app.island

import ai.tasksense.app.MainActivity
import ai.tasksense.app.TaskSenseApp
import ai.tasksense.app.recognition.TimeFieldDialog
import ai.tasksense.app.ui.*
import ai.tasksense.core.calendar.*
import ai.tasksense.core.fusion.*
import ai.tasksense.core.recognition.*
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import java.time.*

/** "改时间" from the island: a small sheet over whatever is on screen, gone after one tap. */
class QuickEditActivity:ComponentActivity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);enableEdgeToEdge()
        // The system blurs what is behind, where the phone supports it.
        if(Build.VERSION.SDK_INT>=31&&windowManager.isCrossWindowBlurEnabled){window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);window.attributes=window.attributes.apply{blurBehindRadius=60}}
        val id=intent.getStringExtra("entityId");if(id==null){finish();return}
        val app=application as TaskSenseApp
        setContent {
            val now by rememberMinute()
            SkyTheme(now.hour*60+now.minute) {
                var entity by remember{mutableStateOf<CanonicalEntity?>(null)};var busy by remember{mutableStateOf<List<Busy>>(emptyList())}
                LaunchedEffect(id){val all=withContext(Dispatchers.IO){app.database.events().allCanonical().mapNotNull{runCatching{app.recognition.fusion.snapshot(it)}.getOrNull()}}
                    val found=all.firstOrNull{it.id==id};if(found==null){finish();return@LaunchedEffect}
                    busy=Conflicts.busy(all)+Lessons.between(app.reminders.settingsState.value.timetable,now.toLocalDate(),now.toLocalDate().plusDays(8),now.zone).map{it.busy()};entity=found}
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=.18f)).clickable(onClickLabel="关闭"){finish()},contentAlignment=Alignment.BottomCenter) {
                    entity?.let{Sheet(app,it,busy,now)}
                }
            }
        }
    }
    @OptIn(ExperimentalLayoutApi::class)
    @Composable private fun Sheet(app:TaskSenseApp,entity:CanonicalEntity,busy:List<Busy>,now:ZonedDateTime) {
        val event=entity.event;val old=event.task?.deadline?:event.meeting?.scheduledTime;val start=old?.instant?.atZone(now.zone);val today=now.toLocalDate()
        var picking by remember{mutableStateOf(false)};var working by remember{mutableStateOf(false)}
        fun run(done:String,block:suspend ()->Unit) {
            if(working)return
            working=true
            app.runReminderAction {
                val fine=try{mutateEvent{block()};true}catch(e:CancellationException){throw e}catch(_:Exception){false}
                withContext(Dispatchers.Main){Toast.makeText(this@QuickEditActivity,if(fine)done else "没改成，请打开应用再试",Toast.LENGTH_SHORT).show();if(fine)finish()else working=false}
            }
        }
        fun move(at:ZonedDateTime)=run("改到 ${nearDayText(at.toLocalDate(),today)} ${at.format(Clock)}"){app.recognition.fusion.editTime(entity.id,Postpone.exact(at),moveEnd=true)}
        Column(Modifier.navigationBarsPadding().padding(12.dp).fillMaxWidth().clip(RoundedCornerShape(30.dp)).background(MaterialTheme.colorScheme.surface.copy(alpha=.94f)).clickable(enabled=false){}
            .padding(20.dp).testTag("quick-edit")) {
            Text(event.title,fontSize=21.sp,lineHeight=28.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onSurface,modifier=Modifier.semantics{heading()})
            if(start!=null)Text(nearDayText(start.toLocalDate(),today)+" "+start.format(Clock),fontSize=15.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.padding(top=2.dp))
            if(start!=null) {
                // Later than planned, counted from now when the time is already over.
                val base=if(start<now)now.withSecond(0).withNano(0)else start
                val choices=listOf("晚 10 分钟" to base.plusMinutes(10),"晚 30 分钟" to base.plusMinutes(30),"晚 1 小时" to base.plusHours(1),"明天同一时间" to start.plusDays(maxOf(1,Duration.between(start,now).toDays()+1)))
                val length=Conflicts.span(event,entity.id)
                FlowRow(Modifier.padding(top=16.dp),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalArrangement=Arrangement.spacedBy(10.dp),maxItemsInEachRow=2) {choices.forEach{(label,at)->
                    val clash=length?.let{Conflicts.of(it.copy(start=at.toInstant(),end=at.toInstant().plus(Duration.between(it.start,it.end))),busy)}?.firstOrNull()
                    Column(Modifier.weight(1f).heightIn(min=64.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.primaryContainer).clickable(enabled=!working,role=Role.Button){move(at)}
                        .padding(horizontal=14.dp,vertical=10.dp).testTag("quick-${label.replace(" ","")}"),verticalArrangement=Arrangement.Center) {
                        Text(label,fontSize=16.sp,fontWeight=FontWeight.Medium,color=MaterialTheme.colorScheme.onPrimaryContainer)
                        Text(clash?.text?:((if(at.toLocalDate()==today)""else nearDayText(at.toLocalDate(),today).substringBefore(" ")+" ")+at.format(Clock)),fontSize=13.sp,lineHeight=18.sp,
                            color=if(clash!=null)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onPrimaryContainer)
                    }}}
            }
            Row(Modifier.fillMaxWidth().padding(top=14.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                TextButton({picking=true},Modifier.weight(1f).heightIn(min=48.dp).testTag("quick-pick"),enabled=!working){Text("自己选时间",fontSize=16.sp)}
                if(event.task!=null)TextButton({run("做完了"){app.recognition.fusion.markDone(entity.id)}},Modifier.weight(1f).heightIn(min=48.dp),enabled=!working){Text("做完了",fontSize=16.sp)}
                TextButton({startActivity(Intent(this@QuickEditActivity,MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("entityId",entity.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP));finish()},
                    Modifier.weight(1f).heightIn(min=48.dp)){Text("看详情",fontSize=16.sp)}
            }
        }
        if(picking)TimeFieldDialog(old,{picking=false},"quick-time"){value->picking=false;run("时间改好了"){app.recognition.fusion.editTime(entity.id,value,moveEnd=true)}}
    }
}
