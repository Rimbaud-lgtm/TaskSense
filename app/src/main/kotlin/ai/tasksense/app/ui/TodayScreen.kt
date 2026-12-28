package ai.tasksense.app.ui

import ai.tasksense.app.fusion.UnifiedEntityView
import ai.tasksense.core.calendar.*
import ai.tasksense.core.recognition.EntityType
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.*
import java.time.format.DateTimeFormatter

val Clock:DateTimeFormatter=DateTimeFormatter.ofPattern("H:mm")
private val WeekNames=listOf("周一","周二","周三","周四","周五","周六","周日")
fun dayText(date:LocalDate,today:LocalDate)=(if(date.year==today.year)""else "${date.year}年")+"${date.monthValue}月${date.dayOfMonth}日 ${WeekNames[date.dayOfWeek.value-1]}"
fun nearDayText(date:LocalDate,today:LocalDate)=when(date){today->"今天";today.plusDays(1)->"明天";today.minusDays(1)->"昨天";else->dayText(date,today)}
val Tabular=TextStyle(fontFeatureSettings="tnum")
/** Position of a card on screen, read only at the moment it is tapped. */
class CardSpot {var coordinates:LayoutCoordinates?=null;val rect:Rect? get()=coordinates?.takeIf{it.isAttached}?.boundsInRoot()}
fun Modifier.spot(spot:CardSpot)=onGloballyPositioned{spot.coordinates=it}

@Composable fun TodayScreen(home:HomeController,views:List<UnifiedEntityView>,now:ZonedDateTime,host:HostState,clashes:Map<String,List<Clash>>,lessons:List<Lesson>) {
    val sky=LocalSky.current;val nav=home.nav
    val loaded by home.app.recognition.fusion.loaded.collectAsStateWithLifecycle()
    val done=home.finished.keys.toSet()
    val near=remember(lessons,now.toLocalDate()){lessons.filter{it.start.toLocalDate() in now.toLocalDate()..now.toLocalDate().plusDays(1)}}
    val day=remember(views,now,done,near){DayTimeline.build(views.map{it.entity},now,done,near)}
    var showPast by rememberSaveable(day.date.toString()){mutableStateOf(false)}
    var showOld by rememberSaveable{mutableStateOf(false)}
    var showUndated by rememberSaveable{mutableStateOf(false)}
    LazyColumn(Modifier.fillMaxSize().testTag("today-list"),contentPadding=PaddingValues(start=20.dp,end=20.dp,top=topSpace()+16.dp,bottom=barSpace()),
        verticalArrangement=Arrangement.spacedBy(10.dp)) {
        item(key="title"){Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.Top){
            Column(Modifier.weight(1f)){
                Text("今天",fontSize=30.sp,lineHeight=38.sp,fontWeight=FontWeight.Bold,color=sky.bare.text,modifier=Modifier.semantics{heading()})
                Text(dayText(day.date,day.date)+if(!loaded)"" else when {
                    day.remaining>0->"，还剩 ${day.remaining} 件事";day.past.isEmpty()->"，今天没有安排";else->"，今天的事都过了"
                },fontSize=14.sp,lineHeight=20.sp,color=sky.bare.soft,modifier=Modifier.testTag("today-summary"))
            }
            RoundButton(Icons.SLIDERS,"设置",{nav.openPage(HomeNav.SETTINGS)},Modifier.testTag("open-settings"))
        }}
        if(!loaded)return@LazyColumn
        if(day.leftover.isNotEmpty()) {
            item(key="old"){FoldRow("之前没做完 ${day.leftover.size} 件",null,showOld,"today-leftover"){showOld=!showOld}}
            if(showOld)items(day.leftover,key={"old-"+it.id}){TimeRow(nearDayText((it.start?.toLocalDate()?:it.date)!!,day.date).substringBefore(" "),Modifier.animateItem()){UnfinishedCard(home,it,now)}}
        }
        if(day.past.isNotEmpty()) {
            item(key="past"){FoldRow("已经过去 ${day.past.size} 件",day.missed.takeIf{it>0}?.let{"$it 件没做"},showPast,"today-past"){showPast=!showPast}}
            if(showPast)items(day.past,key={"past-"+it.id}){TimeRow(it.start?.format(Clock)?:"今天",Modifier.animateItem()){if(it.status==DayStatus.MISSED)UnfinishedCard(home,it,now)else EventCard(home,it,quiet=true)}}
        }
        item(key="now"){NowLine(now.format(Clock),when{
            day.upcoming.isEmpty()->if(day.anytime.isEmpty())null else "后面没有定好时间的事"
            day.upcoming.first().status==DayStatus.STARTED->if(day.upcoming.first().end!=null)"正在进行"else "已经开始"
            else->"离下一件事还有 "+durationText(minutesUntil(now,day.upcoming.first().start!!))
        })}
        day.upcoming.firstOrNull()?.let{first->item(key=first.id){TimeRow(startText(first,day.date),Modifier.animateItem()){EventCard(home,first,next=true,clash=clashes[first.id])}}}
        val (parcels,flexible)=day.anytime.partition{it.type==EntityType.PARCEL}
        items(parcels,key={it.id}){TimeRow("顺路",Modifier.animateItem()){EventCard(home,it)}}
        day.upcoming.zipWithNext().forEach{(before,item)->
            val gap=before.end?.let{Duration.between(it,item.start).toMinutes()}?:0
            if(gap>=60)item(key="gap-"+item.id){Text("空 "+durationText(gap),fontSize=13.sp,color=sky.bare.soft,modifier=Modifier.padding(start=56.dp).animateItem())}
            item(key=item.id){TimeRow(startText(item,day.date),Modifier.animateItem()){EventCard(home,item,clash=clashes[item.id])}}
        }
        items(flexible,key={it.id}){TimeRow(if(it.type==EntityType.TASK)"抽空"else "全天",Modifier.animateItem()){EventCard(home,it)}}
        if(day.remaining==0) {
            if(day.nextDay.isNotEmpty()) {
                item(key="tomorrow"){Text("明天",fontSize=17.sp,fontWeight=FontWeight.Bold,color=sky.bare.text,modifier=Modifier.padding(top=10.dp))}
                items(day.nextDay.take(4),key={"next-"+it.id}){TimeRow(it.start!!.format(Clock),Modifier.animateItem()){EventCard(home,it)}}
            } else if(day.past.isEmpty())item(key="empty"){EmptyToday(home,host)}
        }
        if(now.hour>=20&&day.unfinished.isNotEmpty())item(key="wrap"){Row(Modifier.fillMaxWidth().padding(top=8.dp).heightIn(min=52.dp).clip(RoundedCornerShape(26.dp)).background(sky.pillFill)
            .clickable(role=Role.Button){nav.openPage(HomeNav.WRAP)}.padding(horizontal=16.dp).testTag("today-wrap"),verticalAlignment=Alignment.CenterVertically) {
            Text("今天收个尾，还有 ${day.unfinished.size} 件没做",Modifier.weight(1f),fontSize=15.sp,color=sky.pill.text);Text("看看",fontSize=15.sp,fontWeight=FontWeight.Bold,color=sky.pill.link)}}
        if(day.undated.isNotEmpty()) {
            item(key="undated"){FoldRow("没定日子 ${day.undated.size} 件",null,showUndated,"today-undated"){showUndated=!showUndated}}
            if(showUndated)items(day.undated,key={"undated-"+it.id}){TimeRow("",Modifier.animateItem()){EventCard(home,it,quiet=true)}}
        }
    }
}
/** Rounded up, so "1 分钟" stays until the event really starts. */
private fun minutesUntil(now:ZonedDateTime,start:ZonedDateTime)=Duration.between(now,start).plusSeconds(59).toMinutes()
private fun startText(item:DayItem,today:LocalDate)=item.start!!.let{if(it.toLocalDate()==today)it.format(Clock)else nearDayText(it.toLocalDate(),today).substringBefore(" ")}

@Composable fun FoldRow(text:String,warning:String?,open:Boolean,tag:String,onClick:()->Unit) {
    val sky=LocalSky.current
    Row(Modifier.fillMaxWidth().padding(top=4.dp).heightIn(min=48.dp).clip(RoundedCornerShape(24.dp)).background(sky.pillFill).clickable(role=Role.Button,onClick=onClick)
        .padding(horizontal=16.dp).testTag(tag),verticalAlignment=Alignment.CenterVertically) {
        Text(text+if(warning!=null)"，"else "",fontSize=15.sp,color=sky.pill.text)
        if(warning!=null)Text(warning,fontSize=15.sp,fontWeight=FontWeight.Bold,color=sky.pill.warn)
        Spacer(Modifier.weight(1f));Text(if(open)"收起"else "展开",fontSize=15.sp,fontWeight=FontWeight.Bold,color=sky.pill.link)
    }
}
@Composable private fun NowLine(clock:String,hint:String?) {
    val sky=LocalSky.current
    Column(Modifier.padding(top=6.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text(clock,Modifier.width(56.dp),fontSize=14.sp,lineHeight=20.sp,fontWeight=FontWeight.Bold,color=sky.bare.now,style=Tabular)
            Box(Modifier.size(9.dp).background(sky.bare.now,CircleShape));Box(Modifier.weight(1f).height(2.dp).background(sky.bare.now))
        }
        if(hint!=null)Text(hint,fontSize=13.sp,lineHeight=20.sp,color=sky.bare.soft,modifier=Modifier.padding(start=56.dp,top=6.dp).testTag("today-hint"))
    }
}
@Composable fun TimeRow(time:String,modifier:Modifier=Modifier,content:@Composable ()->Unit) {
    Row(modifier.fillMaxWidth()){
        Text(time,Modifier.width(56.dp).padding(top=17.dp),fontSize=14.sp,lineHeight=20.sp,color=LocalSky.current.bare.soft,style=Tabular,maxLines=1)
        Box(Modifier.weight(1f)){content()}
    }
}
@Composable fun EventCard(home:HomeController,item:DayItem,next:Boolean=false,quiet:Boolean=false,clash:List<Clash>?=null) {
    val sky=LocalSky.current;val spot=remember{CardSpot()}
    val ink=if(next)Color.White else sky.card.text;val finished=item.status==DayStatus.DONE
    val task=item.type==EntityType.TASK
    val detail=listOfNotNull(item.place,if(next&&item.end!=null&&!item.allDay)"到 "+item.end!!.format(Clock) else null).joinToString("，")
    Row(Modifier.fillMaxWidth().spot(spot).heightIn(min=56.dp).clip(CardShape).background(if(next)sky.next else sky.cardFill)
        .clickable{home.nav.openDetail(item.id,spot.rect)}.testTag("today-${item.id}").padding(start=if(task)4.dp else 16.dp,end=16.dp),verticalAlignment=Alignment.CenterVertically) {
        if(task)DoneCircle(finished,if(next)Color.White else sky.card.soft,item.title){if(finished)home.undo(item.id)else home.finish(item.id)}
        Column(Modifier.weight(1f).padding(vertical=if(next)14.dp else 8.dp)) {
            Text(item.title,color=if(finished)sky.card.soft else ink,fontSize=if(next)18.sp else 16.sp,lineHeight=26.sp,
                fontWeight=if(next)FontWeight.Bold else FontWeight.Medium,maxLines=2,overflow=TextOverflow.Ellipsis,
                textDecoration=if(finished)TextDecoration.LineThrough else null)
            if(detail.isNotEmpty())Text(detail,color=if(next)Color.White else sky.card.soft,fontSize=14.sp,lineHeight=20.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
            if(next&&item.bring!=null)Text("带上："+item.bring,color=Color.White,fontSize=14.sp,lineHeight=20.sp,maxLines=2,overflow=TextOverflow.Ellipsis,modifier=Modifier.padding(top=4.dp))
            clash?.firstOrNull()?.let{Text(it.text+if(clash.size>1)"，一共 ${clash.size} 处"else "",color=if(next)Color.White else sky.card.warn,fontSize=14.sp,lineHeight=20.sp,fontWeight=if(next)FontWeight.Bold else FontWeight.Normal,modifier=Modifier.padding(top=2.dp).testTag("clash-${item.id}"))}
            if(item.status==DayStatus.MISSED&&!finished)Text(if(quiet)"还没做"else "过点了，还没做",color=sky.card.warn,fontSize=14.sp,lineHeight=20.sp)
        }
        item.code?.let{Text(it,color=if(next)Color.White else sky.card.warn,fontSize=20.sp,fontWeight=FontWeight.Bold,style=Tabular,modifier=Modifier.padding(start=8.dp))}
    }
}
@Composable internal fun DoneCircle(done:Boolean,color:Color,title:String,onClick:()->Unit) {
    val sky=LocalSky.current
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role=Role.Checkbox,onClick=onClick).semantics{contentDescription=if(done)"$title，已做完，点一下恢复"else "$title，标记做完"}.testTag("done-circle"),contentAlignment=Alignment.Center) {
        if(done)Box(Modifier.size(24.dp).background(sky.next,CircleShape),contentAlignment=Alignment.Center){LineIcon(Icons.CHECK,Color.White,size=16.dp,width=3f)}
        else Canvas(Modifier.size(24.dp)){drawCircle(color,radius=size.minDimension/2-1.dp.toPx(),style=Stroke(2.dp.toPx()))}
    }
}
@Composable private fun EmptyToday(home:HomeController,host:HostState) {
    val settings by home.app.settings.state.collectAsStateWithLifecycle();val sky=LocalSky.current
    val ready=host.permissions.notificationAccess&&settings.effectivePolicy.enabled&&settings.localTextConsent
    SoftCard(Modifier.padding(top=8.dp),PaddingValues(18.dp)) {
        Text(if(ready)"今天空着"else "让它自己帮你找安排",fontSize=17.sp,fontWeight=FontWeight.Bold)
        Text(if(ready)"通知里出现新的安排时，会先放到“待确认”，你点头了才加进来。"else "允许读取通知后，聊天、邮件和快递里的安排会自动找出来，先给你确认。只在这台手机上处理。",
            fontSize=15.sp,lineHeight=23.sp,color=sky.card.soft,modifier=Modifier.padding(top=6.dp))
        Row(Modifier.padding(top=14.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            if(!ready&&settings.loaded)PrimaryButton("去开启",{home.nav.openPage(HomeNav.CAPTURE)},Modifier.testTag("today-setup"))
            QuietButton("自己加一件",{home.nav.adding=true})
        }
    }
}
