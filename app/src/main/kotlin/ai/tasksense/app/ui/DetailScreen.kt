package ai.tasksense.app.ui

import ai.tasksense.app.fusion.UnifiedEntityView
import ai.tasksense.app.manual.EventEditorActivity
import ai.tasksense.app.recognition.*
import ai.tasksense.app.reminder.*
import ai.tasksense.core.PrivacyGuard
import ai.tasksense.core.SourceKind
import ai.tasksense.core.calendar.Clash
import ai.tasksense.core.calendar.durationText
import ai.tasksense.core.fusion.*
import ai.tasksense.core.manual.ManualCategory
import ai.tasksense.core.recognition.*
import ai.tasksense.core.reminder.ReminderStatus
import android.content.Intent
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.*

private fun lerp(a:Float,b:Float,t:Float)=a+(b-a)*t
/** The tapped card grows into the page and shrinks back into its place. Only drawing changes, no relayout per frame. */
@Composable internal fun ExpandingDetail(home:HomeController,views:List<UnifiedEntityView>,now:ZonedDateTime,unlocked:Boolean,clashes:Map<String,List<Clash>>) {
    val nav=home.nav;val open=nav.detail
    val progress=remember{Animatable(0f)};var shown by remember{mutableStateOf<String?>(null)};var from by remember{mutableStateOf<Rect?>(null)}
    LaunchedEffect(open) {
        if(open!=null){if(shown!=open){from=nav.detailFrom;progress.snapTo(0f)};shown=open;progress.animateTo(1f,tween(500,easing=Glide))}
        else {progress.animateTo(0f,tween(420,easing=Glide));shown=null}
    }
    val id=shown?:return
    val sky=LocalSky.current;val corner=with(LocalDensity.current){20.dp.toPx()}
    Box(Modifier.fillMaxSize().then(if(open!=null)Modifier.pointerInput(Unit){}else Modifier).drawWithContent {
        val p=progress.value
        if(p>=1f){drawContent();return@drawWithContent}
        val start=from?:Rect(size.width*.06f,size.height*.35f,size.width*.94f,size.height*.55f)
        val box=Rect(lerp(start.left,0f,p),lerp(start.top,0f,p),lerp(start.right,size.width,p),lerp(start.bottom,size.height,p))
        val path=Path().apply{addRoundRect(RoundRect(box,CornerRadius(lerp(corner,0f,p))))}
        drawRect(Color.Black.copy(alpha=.12f*p))
        clipPath(path){this@drawWithContent.drawContent();drawRect(sky.next.copy(alpha=(1f-p*2.2f).coerceIn(0f,1f)))}
    }.graphicsLayer{val p=progress.value;alpha=if(from==null)p else (p*3f).coerceIn(0f,1f);translationY=((from?.top?:0f)*(1f-p))}.testTag("event-detail-sheet")) {
        SkyBackground(sky.minute)
        if(unlocked)DetailPage(home,id,views,now,clashes[id].orEmpty())
    }
}
private fun sourceName(result:RecognitionResult,names:AppNames)=when(result.sourceKind) {
    SourceKind.MANUAL->"你自己填的";SourceKind.IMAGE_IMPORT->"照片";SourceKind.USER_INPUT->"你贴的文字";SourceKind.DEBUG_FIXTURE->"模拟消息"
    SourceKind.SYSTEM_NOTIFICATION->names.of(result.sourcePackage)
}
private fun historyText(action:String)=when(action) {
    "CREATE"->"加进来了";"AUTO_CREATED"->"自动加进来了";"USER_TIME_EDITED"->"你改了时间";"USER_COMPLETED"->"你标记做完";"ROLLBACK"->"恢复到之前";"USER_DROPPED"->"你说不做了"
    "UPDATE"->"有更新";"CANCEL"->"对方取消了";"ASSOCIATE","MERGE"->"和另一条消息合在一起";"SPLIT","SPLIT_TO_PENDING","DETACH"->"拆开了合并的消息"
    "MANUAL_REVOKED","AUTO_CREATE_REVOKED"->"你撤掉了";"REFRESH_PROPOSAL","REJECT_PROPOSAL"->null
    else->when{action.startsWith("MANUAL")->"你改了内容";action.startsWith("SEMANTIC_")->"按你确认的消息更新";else->null}
}
@Composable private fun DetailPage(home:HomeController,id:String,views:List<UnifiedEntityView>,now:ZonedDateTime,clashes:List<Clash>) {
    val sky=LocalSky.current;val app=home.app;val context=LocalContext.current;val names=rememberAppNames()
    val archived by app.recognition.fusion.archivedEntities.collectAsStateWithLifecycle()
    val reminders by app.reminders.reminders.collectAsStateWithLifecycle()
    val view=(views+archived).firstOrNull{it.entity.id==id}
    var history by remember(id){mutableStateOf<List<StoredEntityHistory>>(emptyList())}
    LaunchedEffect(id,view?.entity?.revision){history=runCatching{kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){app.recognition.fusion.history(id)}}.getOrDefault(emptyList())}
    var menu by remember{mutableStateOf(false)};var editing by remember(id){mutableStateOf(home.nav.detailAction=="edit")};var remind by remember{mutableStateOf(false)}
    val scroll=rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(scroll).padding(horizontal=20.dp).padding(top=78.dp,bottom=barSpace()).testTag("event-detail-list")) {
            if(view==null){Text("这件事已经不在了",color=sky.bare.text,fontSize=17.sp);return@Column}
            val entity=view.entity;val event=entity.event;val time=event.task?.deadline?:event.meeting?.scheduledTime
            Text(event.title,fontSize=28.sp,lineHeight=36.sp,fontWeight=FontWeight.Bold,color=sky.bare.text,modifier=Modifier.semantics{heading()})
            Text(whenText(event,time,entity,now),fontSize=17.sp,lineHeight=25.sp,color=sky.bare.soft,modifier=Modifier.padding(top=6.dp))
            statusText(entity)?.let{Text(it,fontSize=15.sp,fontWeight=FontWeight.Bold,color=sky.bare.now,modifier=Modifier.padding(top=6.dp))}
            clashes.forEach{Text(it.text,fontSize=15.sp,lineHeight=22.sp,fontWeight=FontWeight.Bold,color=sky.bare.now,modifier=Modifier.padding(top=6.dp).testTag("detail-clash"))}
            val schedule=event.schedule;val parcel=event.parcel
            val active=reminders.filter{it.plan.entityId==id&&it.status in setOf(ReminderStatus.SCHEDULED,ReminderStatus.IN_APP)}.minByOrNull{it.plan.fireAt}
            val rows=listOfNotNull(
                (schedule?.location?:event.meeting?.location?:parcel?.pickupLocation)?.let{"地点" to it},
                parcel?.pickupCode?.let{"取件码" to it},parcel?.carrier?.let{"快递" to it},
                parcel?.trackingNumber?.let{"单号" to "尾号 ${it.takeLast(4)}"},
                event.order?.productName?.let{"商品" to it},
                schedule?.takeIf{it.category==ManualCategory.TRIP}?.let{"行程" to "${it.departure?:"？"} 到 ${it.destination?:"？"}"},
                schedule?.transportNumber?.let{"班次" to it},schedule?.seatOrTerminal?.let{"座位" to it},
                (schedule?.materials?:event.task?.materials?.joinToString("、"))?.let{"带上" to it},
                (schedule?.requirements?:event.task?.requirements)?.takeIf{it!=event.title}?.let{"要求" to it},
                event.task?.responsibleParty?.takeIf{it!="本人"}?.let{"谁来做" to it},event.meeting?.organizer?.let{"谁约的" to it},
                schedule?.notes?.let{"备注" to it}).filter{it.second.isNotBlank()}
            SoftCard(Modifier.padding(top=22.dp)) {
                rows.forEach{(label,value)->DetailRow(label,value);HorizontalDivider(color=sky.card.soft.copy(alpha=.18f))}
                Row(Modifier.fillMaxWidth().heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text("提醒",Modifier.width(72.dp),fontSize=15.sp,color=sky.card.soft)
                    Text(active?.plan?.fireAt?.atZone(now.zone)?.let{nearDayText(it.toLocalDate(),now.toLocalDate())+" "+it.format(Clock)}?:"没有安排",Modifier.weight(1f),fontSize=16.sp,color=sky.card.text)
                    if(entity.state==CanonicalState.ACTIVE)QuietButton("更改",{remind=true},Modifier.testTag("detail-reminder"),filled=false,color=sky.card.link)
                }
            }
            Text("这件事的来龙去脉",fontSize=17.sp,fontWeight=FontWeight.Bold,color=sky.bare.text,modifier=Modifier.padding(top=26.dp,bottom=10.dp))
            SoftCard(padding=PaddingValues(horizontal=16.dp,vertical=12.dp)) {
                // The entity's own steps first, then the messages they came from.
                history.filterNot{it.action.startsWith("MANUAL")&&it.revisionBefore<0}.mapNotNull{step->historyText(step.action)?.let{step to it}}.take(8).forEach{(step,text)->StoryRow(Instant.ofEpochMilli(step.createdAt).atZone(now.zone),text+if(step.rolledBack)"（已撤销）"else "",null,now)}
                view.links.filter{it.row.active&&it.evidence.result.sourcePackage!="local.user"}.sortedByDescending{it.evidence.result.originalMessageTime}.take(8).forEach{link->val result=link.evidence.result
                    StoryRow(result.originalMessageTime.atZone(now.zone),if(result.sourceKind==SourceKind.MANUAL)"你自己填的"else "收到消息",
                        if(result.sourceKind==SourceKind.MANUAL)null else sourceName(result,names)+(quote(result)?.let{"：“$it”"}?:""),now)}
            }
        }
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal=16.dp,vertical=10.dp),horizontalArrangement=Arrangement.SpaceBetween) {
            RoundButton(Icons.BACK,"返回",home.nav::closeDetail,Modifier.testTag("detail-back"))
            if(view!=null)Box{RoundButton(Icons.MORE,"更多",{menu=true},Modifier.testTag("detail-more"))
                DropdownMenu(menu,{menu=false}) {
                    @Composable fun item(text:String,tag:String,onClick:()->Unit)=DropdownMenuItem({Text(text,fontSize=16.sp)},{menu=false;onClick()},Modifier.testTag(tag))
                    val entity=view.entity;val manual=view.links.any{it.evidence.reviewedBy=="MANUAL"};val auto=view.links.any{it.evidence.reviewedBy=="AUTO_CREATED"}
                    if(entity.state==CanonicalState.ACTIVE) {
                        if(entity.type in setOf(EntityType.TASK,EntityType.MEETING)&&entity.event.intent!=EventIntent.COMPLETE)item("改时间","detail-edit-time"){editing=true}
                        if(manual)item("撤掉这件事","detail-manual-revoke"){home.nav.closeDetail();home.change(Notice("已撤掉","撤销"){home.undo(id)}){app.recognition.fusion.archiveManual(id)}}
                        else if(auto)item("撤掉这件事","detail-revoke"){home.nav.closeDetail();home.change(Notice("已撤掉","撤销"){home.undo(id)}){app.recognition.fusion.revokeAutoCreation(id)}}
                        else item("撤掉这件事","detail-drop"){home.nav.closeDetail();home.drop(id)}
                    }
                    item("恢复上一步","detail-restore"){home.undo(id,"已恢复到上一步")}
                }
            }
        }
        if(view!=null&&view.entity.state==CanonicalState.ACTIVE)Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(horizontal=20.dp,vertical=20.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            val entity=view.entity;val finished=home.finished[id]==true||entity.event.intent==EventIntent.COMPLETE||entity.event.parcel?.status==LogisticsStatus.COLLECTED
            val parcel=entity.type==EntityType.PARCEL
            if(entity.type!=EntityType.ORDER) {
                if(finished)QuietButton(if(parcel)"已取件，点一下恢复"else "做完了，点一下恢复",{home.undo(id)},Modifier.weight(1f).testTag("detail-uncomplete").height(54.dp),color=sky.bar.text)
                else PrimaryButton(if(parcel)"我取到了"else "标记完成",{home.finish(id,parcel)},Modifier.weight(1f).testTag("detail-complete").height(54.dp))
            }
            if(entity.event.schedule!=null&&!finished)QuietButton("编辑",{context.startActivity(Intent(context,EventEditorActivity::class.java).putExtra("entityId",id))},Modifier.testTag("detail-edit-all").height(54.dp),color=sky.bar.text)
        }
    }
    val current=view?.entity
    if(editing&&current!=null)TimeFieldDialog(current.event.task?.deadline?:current.event.meeting?.scheduledTime,{editing=false},"time-edit"){value->editing=false
        home.change(Notice("时间改好了","撤销"){home.undo(id)},"没改成。如果填过结束时间，请用“编辑”一起改"){app.recognition.fusion.editTime(id,value)}}
    if(remind&&current!=null)EventReminderDialog(app,id,current.type){remind=false}
}
@Composable private fun DetailRow(label:String,value:String) {
    val sky=LocalSky.current
    Row(Modifier.fillMaxWidth().heightIn(min=52.dp).padding(vertical=14.dp)) {
        Text(label,Modifier.width(72.dp),fontSize=15.sp,lineHeight=24.sp,color=sky.card.soft);Text(value,Modifier.weight(1f),fontSize=16.sp,lineHeight=24.sp,color=sky.card.text)}
}
@Composable private fun StoryRow(at:ZonedDateTime,text:String,source:String?,now:ZonedDateTime) {
    val sky=LocalSky.current
    Row(Modifier.fillMaxWidth().padding(vertical=7.dp)) {
        Text((if(at.toLocalDate()==now.toLocalDate())"今天"else "${at.monthValue}/${at.dayOfMonth}")+" "+at.format(Clock),Modifier.width(86.dp),fontSize=13.sp,lineHeight=22.sp,color=sky.card.soft,style=Tabular)
        Column(Modifier.weight(1f)){Text(text,fontSize=15.sp,lineHeight=22.sp,fontWeight=FontWeight.Medium,color=sky.card.text)
            if(source!=null)Text(source,fontSize=14.sp,lineHeight=20.sp,color=sky.card.soft)}
    }
}
/** The shortest honest quote: the longest saved excerpt, already redacted. Never the full message. */
fun quote(result:RecognitionResult)=result.evidence.map{PrivacyGuard.redactFixture(it.excerpt).orEmpty().trim()}.filter{it.length>=2}.maxByOrNull{it.length}?.take(48)
private fun statusText(entity:CanonicalEntity)=when(entity.state) {
    CanonicalState.CANCELLED->"已取消";CanonicalState.ARCHIVED->"已撤掉";CanonicalState.CONFLICT->"几条消息说法不一样，请核对";CanonicalState.MERGED->"已并入另一件事"
    CanonicalState.ACTIVE->if(entity.event.intent==EventIntent.COMPLETE)"已做完"else null
}
private fun whenText(event:RecognizedEvent,time:TemporalField?,entity:CanonicalEntity,now:ZonedDateTime):String {
    val today=now.toLocalDate()
    event.parcel?.let{return when(it.status){LogisticsStatus.COLLECTED->"已取件";LogisticsStatus.AT_STATION,LogisticsStatus.READY_FOR_PICKUP->"到了，等你去取"
        LogisticsStatus.OUT_FOR_DELIVERY->"正在派送";LogisticsStatus.IN_TRANSIT->"在路上";LogisticsStatus.SHIPPED->"已发货";LogisticsStatus.SIGNED->"已签收，还没确认你拿到";LogisticsStatus.UNKNOWN->"状态还不清楚"}}
    if(event.order!=null)return event.order?.status?:"订单"
    val start=time?.instant?.atZone(now.zone)?:return time?.date?.let{nearDayText(it,today)+"，没说几点"}?:"没定时间"
    val end=event.schedule?.end?.instant?.atZone(now.zone)
    val span=start.format(Clock)+(end?.let{" 到 "+(if(it.toLocalDate()==start.toLocalDate())""else nearDayText(it.toLocalDate(),today)+" ")+it.format(Clock)}?:"")
    val left=Duration.between(now,start).toMinutes()
    val tail=if(entity.state!=CanonicalState.ACTIVE||event.intent==EventIntent.COMPLETE)""else if(left>0)"，还有 "+durationText(left) else if(event.type==EntityType.TASK)"，已经过点"else ""
    return nearDayText(start.toLocalDate(),today)+" "+span+tail
}
